// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context

/**
 * The name the assistant answers to (Felix by default, picked in Settings and stored here), and taking it off the
 * front of a request
 * before routing: "Hey Felix, call Mum" is "call Mum".
 *
 * As with misheard words in front of a call ([com.matthias.valet.people.PersonRequest.fromSpeech]),
 * a real first word is never dropped on a guess: the name itself goes, with or without a greeting
 * or a comma; a look-alike the recogniser writes ("Phelix", "Helix") only after a greeting or
 * before a comma, so "Helix piercing ideas" keeps its first word. A different name that only
 * sounds a little like it ("Phoenix") is left alone.
 */
object VoiceName {
    const val DEFAULT = "Felix"

    /**
     * The names Settings offers ("Voice name" drop-down): a list so names can be added. A name of the person's own
     * is typed in instead
     * ([problem]); it works everywhere but "Hey [name]" with Saidia closed, which needs a model
     * trained on that name ([WakeWordSetting.hasModel]).
     */
    val CHOICES = listOf(DEFAULT)

    /** Why [name] can't be the voice name, in Saidia's words, or null if it can. Drafts. */
    fun problem(name: String): String? {
        val n = name.trim()
        return when {
            n.length < 2 -> "Type a name"
            n.any { it.isWhitespace() } -> "Use one word"
            !n.all { it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(it) == Character.COMBINING_SPACING_MARK.toInt() } -> "Use letters only"
            n.length > MAX_LENGTH -> "Use a shorter name"
            // It's dropped from the front of a request, so "Open" would turn "open YouTube" into "YouTube".
            n.lowercase() in COMMAND_WORDS || n.lowercase() in GREETING -> "Requests start with that word. Pick another name"
            else -> null
        }
    }

    const val MAX_LENGTH = 20
    private val COMMAND_WORDS = setOf("add", "answer", "ask", "book", "bring", "call", "can", "cancel", "change", "check", "clear",
        "close", "continue", "copy", "could", "create", "delete", "dial", "dim", "disable", "do", "download", "enable", "find", "get",
        "give", "go", "help", "how", "in", "increase", "is", "launch", "let", "list", "look", "lower", "make", "message", "mute",
        "navigate", "next", "no", "on", "open", "order", "pause", "phone", "play", "please", "put", "raise", "read", "remind",
        "reply", "resume", "ring", "save", "say", "scroll", "search", "send", "set", "share", "show", "skip", "snooze", "start",
        "stop", "switch", "take", "tell", "text", "the", "turn", "type", "unmute", "video", "wake", "what", "when", "where", "which",
        "who", "will", "write", "yes")
    private const val PREFS = "voice"
    private const val KEY = "voice_name"

    /** The name now: the one set in Settings, else [DEFAULT]. */
    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.takeIf { it.isNotBlank() } ?: DEFAULT

    fun set(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, name.trim()).apply()
    }

    private val GREETING = setOf("hey", "hi", "hello", "ok", "okay", "oi", "yo")

    /** [request] without the voice [name] (and a greeting before it) at its start; unchanged if it isn't there. */
    fun strip(request: String, name: String): String {
        val words = request.trim().split(Regex("\\s+"))
        if (words.size < 2) return request.trim()
        var i = 0
        val greeted = bare(words[0]) in GREETING
        if (greeted) i = 1
        if (i >= words.size - 1) return request.trim()
        val said = words[i]
        val comma = said.endsWith(",") || said.endsWith(".") || said.endsWith("!")
        val exact = bare(said) == bare(name) || bare(said) == bare(name) + "s" // "Felix's" as heard
        val alike = !exact && looksLike(bare(said), bare(name))
        if (!(exact || (alike && (greeted || comma)))) return request.trim()
        return words.drop(i + 1).joinToString(" ").trimStart(',', ' ')
    }

    /**
     * What came after the name in words heard with it ("so then hey Felix, what's my battery" is
     * "what's my battery"). Blank: the name and nothing more. Null: no name in it, so the words may
     * not have been meant for Saidia. Looser than [strip] on how the name is spelled ("Phoenix"): the
     * wake model heard it too. The last one counts, if words follow it.
     */
    fun afterName(heard: String, name: String): String? {
        val words = heard.trim().split(Regex("\\s+"))
        val want = fold(bare(name))
        val at = words.indices.filter { i ->
            val w = fold(bare(words[i]))
            w == want || (want.length >= 4 && distance(w, want) <= if (i > 0 && bare(words[i - 1]) in GREETING) 2 else 1)
        }
        val i = at.lastOrNull { it < words.size - 1 } ?: at.lastOrNull() ?: return null
        return words.drop(i + 1).joinToString(" ").trimStart(',', ' ')
    }

    /**
     * The request in words heard with the name, once the wake model has fired (Xiaomi tablet: the recogniser often
     * wrote the name as something else, and good requests were thrown away). With the name found, what came after it
     * ([afterName]). Without it, all the words,
     * less a greeting and a word or two at the start that could be the name misheard. Blank: nothing
     * but that. A word requests start with is never dropped. Up to [NAME_WORDS] words right before the
     * first such word go if together they could be the name, heard more loosely ("If Alex open YouTube").
     */
    fun request(heard: String, name: String): String {
        afterName(heard, name)?.let { return it }
        var words = heard.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val greeted = words.firstOrNull()?.let { bare(it) in GREETING } == true
        if (greeted) words = words.drop(1)
        val want = fold(bare(name))
        fun near(w: String, most: Int) = want.length >= 4 && distance(fold(bare(w)), want) <= most
        val first = words.firstOrNull() ?: return ""
        val command = words.indexOfFirst(::starts)
        if (command in 1..NAME_WORDS && near(words.take(command).joinToString("") { bare(it) }, 3)) words = words.drop(command)
        else if (!starts(first)) {
            // Two words for the name ("fee licks"), nearer to it together than the first alone.
            val two = words.getOrNull(1)?.takeUnless { starts(it) }?.let { bare(first) + bare(it) }
            words = when {
                two != null && near(two, 1) -> words.drop(2)
                near(first, if (greeted || words.size == 1) 3 else 2) -> words.drop(1)
                else -> words
            }
        }
        return words.joinToString(" ").trimStart(',', ' ')
    }

    private const val NAME_WORDS = 2

    /** A word requests start with ("open", "what's"). */
    private fun starts(w: String) = bare(w) in COMMAND_WORDS || w.lowercase().replace('\u2019', '\'').substringBefore('\'').trim(',', '.') in COMMAND_WORDS

    fun startsWithCommand(request: String): Boolean = starts(request.trim().substringBefore(' '))

    private fun bare(w: String) = w.lowercase().trim(',', '.', '!', '?', '\'', '’').replace("’s", "").replace("'s", "")

    /** Written the way recognisers garble it: one letter off once sounds are folded (ph → f, ks → x, é → e). */
    private fun looksLike(a: String, b: String): Boolean {
        val x = fold(a)
        val y = fold(b)
        if (x == y) return true
        if (y.length < 4) return false
        return distance(x, y) <= 1
    }

    private fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        .replace("ph", "f").replace("ks", "x").replace("ck", "k").replace(Regex("(.)\\1"), "$1")

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
