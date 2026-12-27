// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

/**
 * Where a model's answer came from on the screen it last saw:
 * "Name the actual sender, like 'It's from TechCabal', never the app. And don't ask permission to
 * read a subject line, just say it. Keep the 'shall I read it?' check only for email bodies and
 * private messages."
 *
 * Read from Valet's own text of the screen, never from the model's words about it: the answer
 * only picks which row. [Kind.LIST_ROW], the one kind read straight, needs all of these:
 * - no opened message on screen (no Reply/Forward, no long block of text) and no chat (no
 *   message box);
 * - the answer matches exactly one row of a list;
 * - nearly every word of the answer is in that row's sender and subject, its first two parts.
 *   A row's later parts are the body's first line (Gmail's preview), which still asks.
 * Anything short of that is the safer kind, which asks. Generic, not per app: a list row's
 * label is its texts joined by ", " (ScreenFilter), sender first, as mail and chat lists show them.
 */
object AnswerSource {

    enum class Kind { LIST_ROW, BODY, CHAT, UNKNOWN }

    /** [sender]: who the answer is from, null if not sure. */
    data class Source(val sender: String?, val kind: Kind)

    private val UNSURE = Source(null, Kind.UNKNOWN)

    private val LINE = Regex("""^\[(\d+)] ([a-z ]+?)(?: "((?:[^"\\]|\\.)*)")?(?: \((.*)\))?$""")

    private data class Line(val kind: String, val label: String)

    private val STATUS = com.matthias.valet.hands.RowParts.STATES

    private val TIME = com.matthias.valet.hands.RowParts.TIME

    /** An opened message's own buttons. */
    private val OPENED = Regex("""(?i)^(reply|reply all|forward)$""")

    /** A box for writing a message (a chat's), not a search box. */
    private val SEARCH = Regex("""(?i)\bsearch\b""")

    /** A block this long that isn't a row is an opened message's body. */
    private const val BODY_WORDS = 25

    /** Share of the answer's words that must be in the row's sender and subject for LIST_ROW. */
    private const val COVER = 0.8

    /** Words that say nothing about a row: the model's own framing ("your latest email is from …"). */
    private val FRAMING = setOf("the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "is", "it", "its", "it's",
        "from", "your", "you", "my", "me", "i", "this", "that", "with", "by", "about", "was", "has", "have", "says", "said",
        "latest", "newest", "last", "recent", "most", "top", "first", "email", "mail", "message", "subject", "titled",
        "called", "sender", "sent", "new", "inbox", "there", "which", "reads", "read", "are", "be")

    fun of(answer: String?, screen: String?): Source {
        if (answer.isNullOrBlank() || screen.isNullOrBlank()) return UNSURE
        val lines = screen.lineSequence().mapNotNull { LINE.matchEntire(it.trim()) }
            .map { Line(it.groupValues[2], unescape(it.groupValues[3])) }.toList()
        val chat = lines.any { (it.kind == "text field") && !SEARCH.containsMatchIn(it.label) }
        // Gmail shows them as items, not buttons (Play emulator).
        val opened = lines.any { (it.kind == "button" || it.kind == "item") && OPENED.matches(it.label.trim()) } ||
            lines.any { it.kind == "text" && words(it.label).size >= BODY_WORDS }
        val kindSeen = when {
            chat -> Kind.CHAT
            opened -> Kind.BODY
            else -> null
        }
        val all = words(answer).toSet()
        val said = all.filter { it !in FRAMING }.toSet()
        if (said.isEmpty()) return Source(null, kindSeen ?: Kind.UNKNOWN)
        // The rows the answer names: its sender is said, or most of its subject.
        val rows = lines.filter { it.kind == "item" }.mapNotNull { row ->
            val head = heading(row.label) ?: return@mapNotNull null
            val sender = words(head.first)
            val subject = words(head.second ?: "").filter { it !in FRAMING }
            val named = sender.isNotEmpty() && all.containsAll(sender)
            val subjectHits = subject.count { it in said }
            if (!named && (subject.isEmpty() || subjectHits * 2 < subject.size)) return@mapNotNull null
            Triple(row, head, (if (named) sender.size else 0) + subjectHits)
        }
        val best = rows.maxByOrNull { it.third }
        val unique = best != null && rows.count { it.third == best.third } == 1
        val sender = if (unique) best!!.second.first else null
        if (kindSeen != null) return Source(sender ?: named(lines, all), kindSeen)
        if (!unique) return UNSURE
        val headWords = (words(best!!.second.first) + words(best.second.second ?: "")).toSet()
        val covered = said.count { it in headWords }.toDouble() / said.size
        return Source(sender, if (covered >= COVER) Kind.LIST_ROW else Kind.UNKNOWN)
    }

    /** Things on screen that are never a sender: a chat's and a mail's own controls. */
    private val CONTROLS = Regex("""(?i)^(back|navigate up|more options|more|menu|search|reply|reply all|forward|archive|delete|""" +
        """mark as unread|move to|call|video call|voice call|attach|camera|emoji|send|voice message|star|starred|not starred|""" +
        """inbox|important|open navigation drawer|show details|hide details)$""")

    /**
     * For an opened message or a chat: the one short name on screen (a chat's title, a mail's
     * "from" line) that the answer says in full. Null when none or several do.
     */
    private fun named(lines: List<Line>, said: Set<String>): String? { // said: all the answer's words
        // A name stands alone: a short element in all (a quoted short message can still tie, and then no one is named).
        val names = lines.filter { it.kind in setOf("text", "button", "heading", "image") }
            .filter { line -> words(line.label.split(", ").filter { it.lowercase() !in STATUS && !TIME.matches(it.trim()) }.joinToString(" ")).size <= 4 }
            .mapNotNull { heading(it.label)?.first }
            .filter { !CONTROLS.matches(it) }
            .filter { name -> val w = words(name); w.size in 1..4 && w.any { it !in FRAMING } && said.containsAll(w) }
            .distinct()
        return names.singleOrNull()
    }

    /** A row's sender and subject: its first two parts that aren't a state or a time. */
    private fun heading(label: String): Pair<String, String?>? {
        val parts = label.split(", ").map { it.trim() }.filter { it.isNotEmpty() && it.lowercase() !in STATUS && !TIME.matches(it) }
        val sender = parts.firstOrNull() ?: return null
        return sender to parts.getOrNull(1)
    }

    private fun words(s: String): List<String> =
        Regex("""[\p{L}\p{N}][\p{L}\p{N}'’]*""").findAll(s.lowercase()).map { it.value.replace('’', '\'').removeSuffix("'s") }.toList()

    private fun unescape(s: String) = s.replace("\\\"", "\"").replace("\\\\", "\\")
}
