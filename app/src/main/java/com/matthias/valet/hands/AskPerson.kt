// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The person's OK on the phone.
 *
 * When Valet holds an action back ([RiskCheck], send_message's hold) during a step that asks
 * for it (`"ask": "phone"`), it shows a card over the app being worked in: "Valet wants to
 * tap "Delete"", with Allow and Don't. Only the person's tap on that card can OK the action:
 * - the card is Valet's own window, which screen reads leave out (ScreenFilter), so the model
 *   never sees it and has no number to tap;
 * - nothing else runs while it's up (the script waits), so no action of Valet's can touch it;
 * - Allow only counts once the card has been on screen for [ARM_MS], so a tap meant for the
 *   app underneath doesn't land on it.
 * Without an answer in [TIMEOUT_MS] the card goes and the hold is reported as before, so the
 * tools can still ask in their own way.
 */
object AskPerson {

    /** How long the card waits: under the tools' 60 s wait for a script (play-model's LINK_WAIT). */
    const val TIMEOUT_MS = 45_000L

    /** Allow is ignored until the card has been on screen this long. */
    const val ARM_MS = 700L

    /**
     * What the card asks. [what]: "tap \"Delete chat\"", "send \"see you at 5\" to \"Matthias Testerson\"".
     * [why]: RiskCheck's reason, "could delete something". [app]: the app in front, if known.
     */
    data class Question(val what: String, val why: String, val app: String?, val verb: String = "Allow",
                        /** For a send or a call: exactly who, where and what, shown in full ([ReadBack]). */
                        val readBack: ReadBack? = null) {
        val title get() = readBack?.title ?: "Saidia wants to $what"
        /** The buttons name the action ("Delete" / "Don't delete"), so it's clear what each one does. */
        val allowLabel get() = verb
        val denyLabel get() = "Don\u2019t " + verb.replaceFirstChar { it.lowercase() }
        /**
         * When the person picks how, not only yes or no: a call's SIMs on a phone set to "Ask every
         * time" ("Work", "Personal"), one button each in place of Allow. Don't stays.
         */
        val choices: List<String> get() = readBack?.sims.orEmpty()
        /** Under the title. Picking a SIM: the mockup's "Android is asking which SIM". */
        val detail get() = if (choices.isNotEmpty()) PICK_SIM
            else listOfNotNull(app?.let { "In $it" }, why.replaceFirstChar { it.uppercase() }).joinToString(" \u00b7 ")
        /**
         * The line the card shows under the title: none for a send or a call, whose title and rows
         * already say who and where ("Calls Busoye Beispielmann (+1…)" said it a third time). The run's record keeps
         * [detail].
         */
        val shownDetail: String? get() = if (readBack != null && choices.isEmpty()) null else detail
    }

    const val PICK_SIM = "Android is asking which SIM"

    /**
     * What the person did on the card. Closing it with the X counts as Don't: it's the safe
     * choice, so a card moved out of the way never lets the action through.
     */
    enum class Choice(val allow: Boolean) { Allow(true), Deny(false), Close(false) }

    /** The X's words for TalkBack: that closing is the same as Don't. */
    fun closeLabel(q: Question) = "Close. Same as ${q.denyLabel}"

    /** The note logged when the person closed the card: it went as Don't. */
    fun closedNote(q: Question) = "(the person closed the card, so ${q.denyLabel}: ${q.what})"

    enum class Answer { Allow, Deny, Timeout }

    /** One card's answer: the first one that counts, and only one. */
    class Pending(val question: Question, private val shownAt: Long) {
        var answer: Answer? = null
            private set

        /** Which of the question's choices the Allow was for (the SIM picked); null when it has none. */
        var choice: Int? = null
            private set

        /**
         * The person tapped Allow ([allow]) or Don't at [now]; [choice]: which choice's button, on a
         * card with choices. Null if it doesn't count: too soon, already answered, or a yes on a card
         * with choices and none picked (a plain yes can't pick a SIM).
         */
        fun tap(allow: Boolean, now: Long, choice: Int? = null): Answer? {
            if (answer != null) return null
            if (allow && now - shownAt < ARM_MS) return null
            if (allow && question.choices.isNotEmpty()) {
                this.choice = choice?.takeIf { it in question.choices.indices } ?: return null
            }
            return (if (allow) Answer.Allow else Answer.Deny).also { answer = it }
        }

        /** The wait ran out. Null if it was answered first. */
        fun timeout(): Answer? = if (answer != null) null else Answer.Timeout.also { answer = it }
    }

    /**
     * The Allow button's word: the button's own label when it's short ("Delete chat", "Pay £5"),
     * else a verb from the reason ("could send something" -> "Send").
     */
    fun verbFor(label: String?, why: String): String {
        label?.trim()?.takeIf { it.length in 1..MAX_VERB && '\n' !in it && !it.contains(", ") }?.let { return it }
        val w = why.lowercase()
        return when {
            "send" in w || "message" in w -> "Send"
            "pay" in w || "buy" in w -> "Pay"
            "delete" in w -> "Delete"
            "call" in w || "dialler" in w -> "Call"
            "agree" in w -> "Agree"
            else -> "Go ahead"
        }
    }

    private const val MAX_VERB = 16

    /** RiskCheck's reason inside its refusal ("failed: not done: this could send something, so …" -> "could send something"). */
    fun reasonOf(hold: String): String =
        Regex("^failed: not done: this (.+?), so the person must OK it first").find(hold)?.groupValues?.get(1) ?: "needs your OK"

    /** The result when the person tapped Don't: the hold, exactly as before, then what they said. */
    fun saidNo(hold: String) = "$hold; the person said no on the phone"

    /** The note logged before an action the person OK'd on the card runs again. */
    fun okNote(q: Question) = "(the person OK'd on the phone: ${q.what})"

    /**
     * The read-back for a call: the contact, the number Valet will ring, and on a phone with two
     * SIMs the one it goes from ("From Work"), or the SIMs to pick from when the phone is set to
     * "Ask every time". No SIM named: one SIM, or the phone decides.
     */
    fun readBackFor(action: Action.Call) = ReadBack("Call", action.name, "Phone", number = action.number,
        from = action.sim?.label, sims = if (action.sim == null) action.sims.map { it.label } else emptyList())

    /** "Work or Personal", "SIM 1, SIM 2 or SIM 3". */
    fun orList(items: List<String>): String =
        if (items.size < 2) items.joinToString() else items.dropLast(1).joinToString(", ") + " or " + items.last()

    /** The read-back for a WhatsApp call: the contact, in WhatsApp, voice or video. */
    fun readBackFor(action: Action.WhatsAppCall) = ReadBack("Call", action.name, "WhatsApp", video = action.video)

    /**
     * The read-back for a held call of either kind, or the keypad for a number; null for anything
     * else. [emergency]: the number is an emergency number ([com.matthias.valet.people.Emergency]):
     * the keypad opens with it and the person taps Call, so no SIM is named or picked.
     */
    fun readBackForCall(action: Action?, emergency: Boolean = false): ReadBack? = when {
        emergency && action is Action.Call -> ReadBack(ReadBack.EMERGENCY_VERB, action.name, "Phone", number = action.number, emergency = true)
        emergency && action is Action.Dial -> ReadBack(ReadBack.EMERGENCY_VERB, action.number, "Phone", number = action.number, emergency = true)
        action is Action.Call -> readBackFor(action)
        action is Action.WhatsAppCall -> readBackFor(action)
        else -> null
    }

    /** A call or the keypad for a number: the number, so the service can check it ([readBackForCall]). */
    fun numberOf(action: Action?): String? = when (action) {
        is Action.Call -> action.number
        is Action.Dial -> action.number
        else -> null
    }

    /** "tap \"Delete chat\"" from the element's label, for the card. */
    fun whatFor(action: Action, label: String?): String {
        val target = label?.let { Clip.quoted(Clip.headTail(it, 40, 0)) } ?: "this"
        return when (action) {
            is Action.Tap -> "tap $target"
            is Action.LongPress -> "long-press $target"
            is Action.Submit -> "press Enter in $target"
            is Action.FindAndTap -> "tap ${Clip.quoted(Clip.headTail(action.text, 40, 0))}"
            is Action.Dial -> "open the dialler for ${action.number}"
            is Action.Call -> "call ${Clip.quoted(action.name)} (${action.number})" + when {
                action.sim != null -> " from ${action.sim.label}"
                action.sims.isNotEmpty() -> " from " + orList(action.sims.map { it.label })
                else -> ""
            }
            is Action.WhatsAppCall -> "call ${Clip.quoted(action.name)} on WhatsApp" + if (action.video) " (video)" else ""
            is Action.SendMessage -> "send ${Clip.quoted(Clip.headTail(action.text, 60, 20))} to ${Clip.quoted(label ?: action.name)}"
            else -> action.describe()
        }
    }

    /**
     * [action] again with the person's OK (only Valet's own code calls this, after Allow). [choice]:
     * the card's choice they picked; for a call with SIMs to pick from, that SIM, and with none
     * picked there's nothing to run.
     */
    fun confirmed(action: Action, choice: Int? = null): Action? = when (action) {
        is Action.Tap -> action.copy(confirmed = true)
        is Action.LongPress -> action.copy(confirmed = true)
        is Action.Submit -> action.copy(confirmed = true)
        is Action.FindAndTap -> action.copy(confirmed = true, scrolls = 0)
        is Action.Dial -> action.copy(confirmed = true)
        is Action.Call -> if (action.sims.isEmpty()) action.copy(confirmed = true)
            else choice?.let { action.sims.getOrNull(it) }?.let { action.copy(confirmed = true, sim = it, sims = emptyList()) }
        is Action.WhatsAppCall -> action.copy(confirmed = true)
        is Action.SendMessage -> action.copy(confirmed = true, step = 0, cancel = false)
        else -> null
    }
}
