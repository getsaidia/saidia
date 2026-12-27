// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The decisions behind send_message, kept apart
 * from Android so they can be tested on a laptop. The model says who and what; Valet finds
 * the chat, checks it's the right one, puts the text in the box, holds for the person's OK,
 * and only reports "ok" once the box is empty and the text shows in the chat.
 *
 * Names match exactly (ignoring case, emoji, spaces and punctuation), or as the start of a
 * row's name in whole words ("Sam" finds "Sam Lee"), never in the middle: PokeClaw's
 * "contains" opened "Samira" for "Sam". A header must match exactly, never by its start.
 */
object MessageFlow {

    /** The strip along the top counted as the header bar: 12% of the screen, as in [LookAlikes]. */
    private const val BAR_SHARE = 0.12

    /** Top-bar controls that are never a chat's title. */
    private val CONTROLS = Regex(
        "^(back|go back|navigate up|up|more options|more|menu|search|clear search|call|make a call|voice call|video call|audio call|options|more conversation options|close|done|edit|new chat|start chat|archived)$",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_KINDS = setOf("text", "heading", "item", "button", "link")
    private val ROW_KINDS = setOf("item", "text", "button", "heading", "link")
    private val SEARCH = Regex("(?i)\\bsearch")
    private val SEND = Regex("(?i)^send\\b")

    fun norm(s: String) = Hints.norm(s)

    /** The name part of a row or header label: "Matthias" of "Matthias, online" or "Matthias, See you at 5, 10:30". */
    fun namePart(label: String) = label.substringBefore(", ")

    /** The label is [name], or starts with it followed by a comma ("Matthias, online"). */
    fun sameName(label: String, name: String): Boolean {
        val n = norm(name)
        return n.isNotEmpty() && (norm(label) == n || norm(namePart(label)) == n)
    }

    /**
     * The chat is theirs: titled with [name], or with their [number] (WhatsApp titles a chat the
     * link opened with the number when it has no name for it). Numbers match on their last nine
     * digits, so "+234 800 000 4567" is "08000004567".
     */
    fun sameChat(label: String, name: String, number: String?): Boolean {
        if (sameName(label, name)) return true
        val want = number?.filter { it.isDigit() }?.takeLast(NUMBER_MATCH) ?: return false
        val got = namePart(label).filter { it.isDigit() }
        return want.length == NUMBER_MATCH && got.length >= NUMBER_MATCH && got.takeLast(NUMBER_MATCH) == want &&
            namePart(label).none { it.isLetter() }
    }
    private const val NUMBER_MATCH = 9

    /** The row's name starts with [name] as whole words ("Sam" → "Sam Lee"); exact names are [sameName]. */
    fun startsWithName(label: String, name: String): Boolean {
        val n = norm(name)
        return n.isNotEmpty() && norm(namePart(label)).startsWith("$n ")
    }

    private fun inTopBar(e: ScreenElement, screen: Box) = e.box.centerY < screen.top + (screen.height * BAR_SHARE).toInt()

    private fun titleCandidates(s: ScreenText, screen: Box) = s.elements.filter { e ->
        inTopBar(e, screen) && e.kind in TITLE_KINDS && e.label.isNotBlank() && !CONTROLS.matches(e.label.trim()) &&
            !Regex("^\\d{1,2}:\\d{2}").containsMatchIn(e.label) // a clock
    }

    /**
     * The open chat's title: the top-bar label that is exactly [name] if there is one (Google
     * Messages lists other buttons first, such as "6:00 AM, Texting with Test (SMS/MMS)"),
     * else the first top-bar label that isn't a control, or null.
     */
    fun title(s: ScreenText, screen: Box, name: String? = null, number: String? = null): ScreenElement? {
        val candidates = titleCandidates(s, screen)
        return name?.let { n -> candidates.firstOrNull { sameChat(it.label, n, number) } } ?: candidates.firstOrNull()
    }

    /** The box messages are typed into: the lowest text field that isn't a search box, in the bottom half. */
    fun messageBox(s: ScreenText, screen: Box): ScreenElement? =
        s.elements.filter { it.kind == "text field" && !SEARCH.containsMatchIn(it.label) && it.box.centerY >= screen.centerY }
            .maxByOrNull { it.box.centerY }

    /** In the chat with [name]: its title matches exactly, and there's a box to type in. */
    fun inChat(s: ScreenText, screen: Box, name: String, number: String? = null): Boolean =
        title(s, screen, name, number)?.let { sameChat(it.label, name, number) } == true && messageBox(s, screen) != null

    /**
     * In the chat with [name] on a new-chat screen that has become the chat without a header
     * (Google Messages: after picking a contact, the "To" field stays, holding the name, above
     * the conversation and its message box). Counts only when the To field holds exactly
     * [name] (not its placeholder), the contact list has closed (no row "[name], <number>…"
     * any more: before the pick, the typed name sits in the To field too), and there's a box.
     */
    fun inNewChat(s: ScreenText, screen: Box, name: String): Boolean {
        val box = messageBox(s, screen) ?: return false
        val to = s.elements.firstOrNull {
            it.kind == "text field" && it !== box && !it.node.showingHint && sameName(it.node.text.orEmpty(), name) &&
                norm(it.node.text.orEmpty()) == norm(name)
        } ?: return false
        val pickerOpen = s.elements.any { it.kind != "text field" && it.label.contains(", ") && sameName(it.label, name) }
        return !pickerOpen && to.box.centerY < box.box.centerY
    }

    /** In the chat with [name], by its header or as Messages' new-chat view ([inNewChat]). */
    fun chatOpen(s: ScreenText, screen: Box, name: String, number: String? = null): Boolean =
        inChat(s, screen, name, number) || inNewChat(s, screen, name)

    /** In some other chat: there's a message box, but it isn't [name]'s chat. Search there only searches that chat. */
    fun inOtherChat(s: ScreenText, screen: Box, name: String, number: String? = null): Boolean =
        messageBox(s, screen) != null && !chatOpen(s, screen, name, number)

    /** The app's button for a new chat, whose "To" field finds contacts by name. */
    fun newChatButton(s: ScreenText): ScreenElement? =
        s.elements.firstOrNull { it.node.actionable && it.kind != "text field" && NEW_CHAT.containsMatchIn(it.label.trim()) }

    private val NEW_CHAT = Regex("(?i)^(start chat|new chat|new message|new conversation|compose|start a conversation)\\b")

    /** Where to type the name on a new-chat screen: the focused text field, else the first one. */
    fun recipientField(s: ScreenText): ScreenElement? {
        val fields = s.elements.filter { it.kind == "text field" }
        return fields.firstOrNull { "focused" in it.states } ?: fields.firstOrNull()
    }

    /**
     * The send started with no chat app in front: the home screen (an app that hadn't come up
     * yet). Its icons and page dots are never chats. Draft wording (a result the model may see).
     */
    const val NOT_OPEN = "failed: the chat app isn't in front: the home screen is"

    /** Whether [s] is the home screen, whose items are never chats. */
    fun onHomeScreen(s: ScreenText?): Boolean = s?.text?.lineSequence()?.firstOrNull() == "App: Home screen"

    fun searchField(s: ScreenText): ScreenElement? = s.elements.firstOrNull { it.kind == "text field" && SEARCH.containsMatchIn(it.label) }

    fun searchButton(s: ScreenText): ScreenElement? =
        s.elements.firstOrNull { it.kind != "text field" && it.node.actionable && Regex("(?i)^search\\b").containsMatchIn(it.label.trim()) }

    sealed class Rows {
        data class One(val row: ScreenElement) : Rows()
        data class Several(val rows: List<ScreenElement>) : Rows()
        data class None(val seen: List<String>) : Rows()
    }

    /**
     * The rows below the top bar naming [name]: exact names first, then names starting with it.
     * Rows (items) win over buttons: Google Messages' search shows contacts as "People" chips,
     * and tapping one only filters the search. Anything inside a carousel (filter chips such as
     * "Starred", "Images") is never a chat.
     */
    fun rows(s: ScreenText, screen: Box, name: String, exactOnly: Boolean = false): Rows {
        val carousels = s.elements.filter { it.kind == "carousel" }.map { it.box }
        val candidates = s.elements.filter { e ->
            e.kind in ROW_KINDS && e.label.isNotBlank() && !inTopBar(e, screen) && !SEARCH.matches(e.label.trim()) &&
                carousels.none { it.contains(e.box.centerX, e.box.centerY) }
        }
        fun preferItems(found: List<ScreenElement>) = found.filter { it.kind == "item" }.ifEmpty { found }
        val exact = preferItems(candidates.filter { sameName(it.label, name) })
        val chosen = exact.ifEmpty { if (exactOnly) emptyList() else preferItems(candidates.filter { startsWithName(it.label, name) }) }
            // An item and the text inside it name the same chat: keep the outer one.
            .let { found -> found.filterNot { inner -> found.any { it !== inner && it.box.contains(inner.box.centerX, inner.box.centerY) && it.box != inner.box && it.box.width >= inner.box.width } } }
        return when {
            chosen.size == 1 -> Rows.One(chosen[0])
            chosen.size > 1 -> Rows.Several(chosen)
            else -> Rows.None(candidates.filter { it.kind == "item" }.map { namePart(it.label) }.distinct().take(Hints.MAX))
        }
    }

    /** The Send button for [box]: labelled "Send…", nearest to the box. */
    fun sendButton(s: ScreenText, box: ScreenElement): ScreenElement? =
        s.elements.filter { it !== box && it.kind != "text field" && it.node.actionable && SEND.containsMatchIn(it.label.trim()) }
            .minByOrNull { Math.abs(it.box.centerY - box.box.centerY).toLong() * 4 + Math.abs(it.box.centerX - box.box.right) }

    /** Whether [box] holds exactly [text] (not its placeholder). */
    fun boxHolds(box: ScreenElement, text: String): Boolean =
        !box.node.showingHint && norm(box.node.text.orEmpty()) == norm(text)

    /** How many lines outside the box show [text]: one more after sending means it's in the chat. */
    fun copies(s: ScreenText, text: String): Int {
        val t = norm(text)
        if (t.isEmpty()) return 0
        return s.elements.count { it.kind != "text field" && norm(it.label).contains(t) }
    }

    // ----- results -----

    fun several(name: String, rows: List<ScreenElement>) =
        "failed: ${rows.size} chats match ${Clip.quoted(name)}: " +
            rows.take(5).joinToString(", ") { Clip.quoted(Clip.headTail(namePart(it.label), 30, 0)) } + ". Ask which one"

    /** One contact only starts with [name] ("Robin" → "Robin Sampleton"): not picked, the person is asked. */
    fun onlyClose(name: String, row: ScreenElement) =
        "failed: no contact called ${Clip.quoted(name)}; the only close match is " +
            "${Clip.quoted(Clip.headTail(namePart(row.label), 30, 0))}. Ask if that's who they mean"

    fun noChat(name: String, seen: List<String>, where: String) =
        "failed: no chat called ${Clip.quoted(name)} $where" +
            if (seen.isEmpty()) "" else "; chats seen: " + seen.joinToString(", ") { Clip.quoted(Clip.headTail(it, 30, 0)) }

    /** The hold, in RiskCheck's form, with what the person needs to decide: the chat that was checked and the exact text. */
    fun hold(title: String, text: String) =
        RiskCheck.refusal("would send ${Clip.quoted(Clip.headTail(text, 80, 20))} to the chat ${Clip.quoted(title)}")

    fun sent(title: String) = "ok: sent in the chat ${Clip.quoted(title)}; it shows in the chat"

    // After the person said no (send_message with cancel): every outcome starts "ok: not sent".
    fun cleared(title: String) = "ok: not sent, and the draft is cleared from the box in ${Clip.quoted(title)}"
    fun notInChat(name: String) = "ok: not sent; the chat ${Clip.quoted(name)} isn't open, so nothing was cleared"
    const val LEFT_ALONE = "ok: not sent; the box doesn't hold that text any more, so it was left as it is"
    const val STILL_THERE = "failed: not sent, but the text is still in the box: clearing it didn't take"
}
