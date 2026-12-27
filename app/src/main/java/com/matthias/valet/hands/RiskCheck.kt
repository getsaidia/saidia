// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Actions the person must OK first: sending, paying, deleting, calling, agreeing to terms,
 * and similar things that are hard to undo or act on their behalf.
 *
 * This lives in Valet's own code so it holds whatever the model or its prompt says. The
 * model can't OK an action itself: the tool (later the app) asks the person and only then
 * resends the action with `"confirmed": true`.
 *
 * Only the start of a label counts, as whole words ("Send", "Delete chat", "Pay £5"), so
 * "Quick Share" or "Sent" don't trip it. Switches, sliders and text fields are never held up.
 */
object RiskCheck {

    /** Why [action] needs the person's OK on [screen], like "could send something", or null. */
    fun reason(action: Action, screen: ScreenText?): String? {
        always(action)?.let { return it }
        // Enter with no screen read goes to whatever field has the keyboard: it might send.
        if (screen == null) return if (action is Action.Submit && !action.confirmed) "could send something" else null
        return when (action) {
            is Action.Tap -> if (action.confirmed) null else forElement(screen.element(action.element), screen)
            is Action.LongPress -> if (action.confirmed) null else forElement(screen.element(action.element), screen)
            is Action.Submit -> if (action.confirmed) null else forSubmit(action, screen)
            // Typing into something that isn't a text field taps it (ActionRunner.type), and a swipe
            // inside a button can land as a tap: both are checked like a tap. A Gmail send went
            // through with no OK in a test, and these were open.
            is Action.Type -> forElement(screen.element(action.element), screen)
            is Action.Swipe -> action.element?.let { forElement(screen.element(it), screen) }
            else -> null
        }
    }

    /**
     * Actions that need the OK whatever the screen shows: every one [Commands] marks
     * [Commands.Card.ALWAYS], until it comes back confirmed. One without its own line here still
     * asks, in general words.
     */
    fun always(action: Action): String? {
        if (Commands.traits(action).card != Commands.Card.ALWAYS || Commands.confirmed(action)) return null
        return when (action) {
            is Action.Dial -> "opens the dialler to call ${action.number}"
            is Action.Call -> "calls ${action.name} (${action.number})"
            is Action.WhatsAppCall -> "calls ${action.name} on WhatsApp" + if (action.video) " (video)" else ""
            else -> "acts for you (${action.describe()})"
        }
    }

    /** The result for a held-up action. */
    fun refusal(reason: String) = "failed: not done: this $reason, so the person must OK it first"

    private val SAFE_KINDS = setOf("switch", "toggle", "checkbox", "radio", "slider", "text field", "password field", "list", "progress bar")

    private class Rule(val reason: String, val pattern: Regex)

    private fun rule(reason: String, vararg starts: String) =
        Rule(reason, Regex("^(" + starts.joinToString("|") + ")\\b", RegexOption.IGNORE_CASE))

    private val RULES = listOf(
        rule("could send something", "send", "post", "publish", "tweet", "share now"),
        rule("could pay or buy something", "pay", "buy", "purchase", "place order", "order now", "checkout", "check out",
            "subscribe", "transfer", "donate", "book now", "confirm (payment|purchase|order)", "top up", "upgrade"),
        rule("could delete something", "delete", "remove", "discard", "erase", "wipe", "uninstall", "factory reset", "reset",
            "format", "clear (all|data|storage|cache|history|chat|conversation)", "empty (bin|trash)"),
        // "Call log", "Call history", "Call settings" open a page; "Call", "Video call", "Call Mum" start a call.
        Rule("could start a call", Regex("^((video |voice |audio )?call|dial)\\b(?! (log|logs|history|settings|options|forwarding|waiting|blocking)\\b)", RegexOption.IGNORE_CASE)),
        rule("agrees to something for the person", "accept", "agree", "i agree", "allow", "grant"),
        rule("can't easily be undone", "block", "report", "unsubscribe", "unfollow", "sign out", "log out", "leave", "exit group", "confirm"),
    )

    /** Whether tapping [e] could start a call (a Call or Dial button), whatever the person OK'd. */
    fun startsCall(e: ScreenElement?): Boolean {
        if (e == null || e.kind in SAFE_KINDS) return false
        val calls = RULES.first { it.reason == "could start a call" }
        return names(e).any { calls.pattern.containsMatchIn(it) }
    }

    /** Words that mark a dialog asking about something serious, for its plain OK/Yes button. */
    private val SERIOUS = Regex(
        "\\b(delete|remove|erase|discard|uninstall|reset|pay|purchase|buy|send|post|block|report|sign out|log out|leave|unsubscribe|cancel (your )?subscription|permanently)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val PLAIN_YES = Regex("^(ok|okay|yes|continue|proceed|i'?m sure|do it)\\b", RegexOption.IGNORE_CASE)
    private const val DIALOG_MAX_ELEMENTS = 20

    /**
     * What [e] is called, for the rules: its label, and its view id as words. An icon with no
     * name is labelled "id: send", which no rule matched, so it went unchecked (a send in Gmail).
     */
    fun names(e: ScreenElement): List<String> = listOfNotNull(
        e.label.trim(),
        e.label.trim().removePrefix("id: ").takeIf { e.label.trim().startsWith("id: ") },
        e.node.viewId?.substringAfterLast('/')?.replace('_', ' ')?.takeIf { it.isNotBlank() },
    ).distinct()

    /**
     * A switch on a row that shows a clock time: one of the person's alarms (or a schedule) on or
     * off. The model switched off the alarm Valet had just set and switched on one of the person's own alarms in a
     * Xiaomi Clock. Any Clock,
     * in any language, since it goes by the time on the row, not the app's name. One the run set
     * itself asks too: Valet can't tell two 06:30 alarms apart.
     */
    const val ALARM_REASON = "changes one of your alarms"

    /**
     * One clock time, not one end of a range: a calendar's events show "17:00–19:00", and their
     * tall boxes crossed the row of Google Calendar's Create button, a toggle, which then asked
     * as an alarm's switch (Xiaomi tablet). An alarm shows a single time.
     */
    private val CLOCK_TIME = Regex("(?<![\\d:.\u2013\u2014-])(?<![\u2013\u2014-]\\s)\\b([01]?\\d|2[0-3])[:.]\\d{2}\\b(?!\\s?[\u2013\u2014-]\\s?\\d)")
    private val SWITCHES = setOf("switch", "toggle", "checkbox")

    /** The time on [e]'s row when [e] is an alarm's switch ("06:30"), else null. */
    fun alarmTime(e: ScreenElement?, screen: ScreenText): String? {
        if (e == null || e.kind !in SWITCHES) return null
        CLOCK_TIME.find(e.label)?.let { return it.value }
        val mid = (e.box.top + e.box.bottom) / 2
        // On its row, the nearest first: the time sits beside its own switch (a Clock in columns
        // has other alarms' times further along the same row).
        return screen.elements.asSequence().filter { it !== e && mid in it.box.top..it.box.bottom }
            .sortedBy { minOf(kotlin.math.abs(e.box.left - it.box.right), kotlin.math.abs(it.box.left - e.box.right)) }
            .firstNotNullOfOrNull { CLOCK_TIME.find(it.label)?.value }
    }

    /** The card's line for an alarm's switch: "switch the 06:30 alarm off". */
    fun alarmWhat(e: ScreenElement, screen: ScreenText): String =
        "switch " + (alarmTime(e, screen)?.let { "the $it alarm" } ?: "an alarm") + if ("on" in e.states) " off" else " on"

    private fun forElement(e: ScreenElement?, screen: ScreenText): String? {
        alarmTime(e, screen)?.let { return ALARM_REASON }
        if (e == null || e.kind in SAFE_KINDS) return null
        val label = e.label.trim()
        if (stopwatchReset(label, screen)) return null
        val names = names(e)
        RULES.firstOrNull { r -> names.any { r.pattern.containsMatchIn(it) } }?.let { return it.reason }
        // A plain "OK" in a small screen (a dialog) that asks about deleting, paying and so on.
        if (PLAIN_YES.containsMatchIn(label) && screen.elements.size <= DIALOG_MAX_ELEMENTS) {
            val question = screen.elements.filter { it !== e && it.kind !in SAFE_KINDS }.firstOrNull { SERIOUS.containsMatchIn(it.label) }
            if (question != null) return "confirms " + Clip.quoted(Clip.headTail(question.label, 40, 0))
        }
        return null
    }

    /** A stopwatch's or timer's own "Reset" (or "Reset laps"): it sets a count back to zero, nothing is deleted. */
    private val RESET_COUNT = Regex("^reset(?: (?:the )?(?:stopwatch|timer|laps?))?$", RegexOption.IGNORE_CASE)
    private val COUNTING = Regex("^(?:stopwatch|timer)$", RegexOption.IGNORE_CASE)

    /**
     * "Reset" on a stopwatch or timer screen: its tab (or a title) says Stopwatch or Timer. Held as a
     * delete on the Samsung's Clock. Any other "Reset" ("Reset settings", "Factory
     * reset", "Reset" in Settings) still holds.
     */
    fun stopwatchReset(label: String, screen: ScreenText): Boolean {
        if (!RESET_COUNT.matches(label)) return false
        if (Regex("stopwatch|timer", RegexOption.IGNORE_CASE).containsMatchIn(label)) return true
        return screen.elements.any { COUNTING.matches(it.label.trim()) && "selected" in it.states }
    }

    private val MESSAGE_FIELD = Regex("\\b(message|reply|comment|post|tweet|caption|write|what's happening|chat|compose|editor|subject|body)", RegexOption.IGNORE_CASE)

    /** Enter in a message box sends it; in a search box it only searches. */
    private fun forSubmit(action: Action.Submit, screen: ScreenText): String? {
        val field = action.element?.let { screen.element(it) }
            ?: screen.elements.firstOrNull { it.kind == "text field" && "focused" in it.states }
        val label = field?.label.orEmpty()
        if (Regex("\\bsearch", RegexOption.IGNORE_CASE).containsMatchIn(label)) return null
        if (MESSAGE_FIELD.containsMatchIn(label)) return "could send something"
        val send = RULES.first()
        if (screen.elements.any { e -> e.kind !in SAFE_KINDS && names(e).any { send.pattern.containsMatchIn(it) } }) return "could send something"
        return null
    }
}
