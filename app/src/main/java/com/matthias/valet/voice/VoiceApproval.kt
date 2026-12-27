// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.hands.AskPerson
import com.matthias.valet.hands.ReadBack

/**
 * The Allow card, asked out loud too, when the person is working by voice (PRD "Safety": exact
 * read-back; research: Siri, Assistant and Alexa read a message back with who it
 * goes to and ask "Send it?", and send only on a clear yes).
 *
 * - The question names who, where and what: for a send, the message word for word (private
 *   text, said only while the person approves it, as the PRD allows), for a call who and how.
 *   Any other held action says only Valet's own reason and the app, never screen text.
 * - Only a short, clear yes counts ([reply]): the whole reply must be yes-words. "Yes" or the
 *   card's own action word ("send", "call", "delete") OKs it; another
 *   card's word doesn't ("send" to a delete card is no answer). A no denies. Anything else, or
 *   silence, is no answer: nothing is done, and the card stays up to tap.
 * - A message too long to read out in full can't be OK'd by voice ([Ask.voiceYes] false): the
 *   person must see what they approve.
 * - The lock ([lock]): a spoken reply counts only if the task was started
 *   on an unlocked phone. If the phone locked since, the message's words aren't said. A task
 *   started on a locked phone is OK'd only by unlocking and a tap, and Valet says so.
 * - A card with choices (which SIM to call from, on a phone set to "Ask every time") reads
 *   them out by number: "Call Mummy from SIM 1 or SIM 2?" (Redmi). The person must name
 *   one ("Work", "SIM 2", "the second one"). A plain yes picks none and is asked again, and
 *   anything unclear is no answer, so no call.
 *
 * Kept free of Android so it can be tested; the service asks and listens.
 */
object VoiceApproval {

    /** What to say, and whether a spoken reply may OK it. */
    data class Ask(val line: String, val voiceYes: Boolean)

    sealed interface Reply {
        /** A clear yes; [choice]: the index of the choice it picks, null when the card has none. */
        data class Yes(val choice: Int?) : Reply
        data object No : Reply
        /** Not a clear yes or no (or silence): no answer, so nothing is done. */
        data object Unclear : Reply
    }

    /** What the lock allows ([lock]). */
    enum class Lock {
        /** Unlocked at the start and now: the read-back in full, and a spoken reply counts. */
        Open,
        /** Started unlocked, locked since (the screen timed out mid-task): asked without the message's words; a spoken reply counts. */
        LockedLater,
        /** Started on a locked phone, still locked: Valet says to unlock and tap, and doesn't listen. */
        UnlockAndTap,
        /** Started on a locked phone, unlocked since: still a tap only, and Valet says so. */
        TapOnly,
    }

    /**
     * The lock's say, from whether the task was started on an unlocked phone ([startedUnlocked],
     * noted when it starts) and whether it's locked now, when the card is asked. Someone else, or a
     * TV, can talk to a phone left locked on a table; a task begun on an unlocked phone was begun by
     * whoever unlocked it, so their spoken yes still counts if it locks while they wait
     * (mockup "Asking: out loud").
     */
    fun lock(startedUnlocked: Boolean, lockedNow: Boolean): Lock = when {
        startedUnlocked && !lockedNow -> Lock.Open
        startedUnlocked -> Lock.LockedLater
        lockedNow -> Lock.UnlockAndTap
        else -> Lock.TapOnly
    }

    /** Whether a spoken reply may OK the card: only for a task started on an unlocked phone ([lock]). */
    fun voiceAllowed(startedUnlocked: Boolean, lockedNow: Boolean): Boolean =
        lock(startedUnlocked, lockedNow).let { it == Lock.Open || it == Lock.LockedLater }

    /** Past this many words a message isn't read out: the card shows it, and only a tap OKs it. */
    const val MAX_MESSAGE_WORDS = 60

    /**
     * Whether to say anything aloud at all. [byVoice]: the task was spoken, or a conversation is on.
     * Never in Silent, or with TalkBack (it reads the card itself, and two voices at once help no
     * one). A locked phone is [lock]'s to decide: it changes what's said, not whether.
     */
    fun shouldAsk(byVoice: Boolean, silent: Boolean, talkBack: Boolean): Boolean =
        byVoice && !silent && !talkBack

    /**
     * Valet stays quiet now: spoken updates are off ([silentSetting]) and the request wasn't
     * spoken. "When you speak it should speak back": a spoken request
     * gets its questions, the mic for the answer and its ending aloud whatever the setting; the
     * setting mutes typed requests, and progress chatter ("Still trying") in any.
     */
    fun muted(silentSetting: Boolean, spokenTask: Boolean): Boolean = silentSetting && !spokenTask

    /**
     * Why a task's question is asked by the box alone, with nothing said and no mic, or null when
     * it's said: a typed task, or a screen reader that speaks. [silent]: [muted]. For the log.
     */
    fun notAloud(spokenTask: Boolean, silent: Boolean, talkBack: Boolean): String? = when {
        !spokenTask -> "a typed task"
        silent -> "spoken updates are off"
        talkBack -> "a screen reader is on"
        else -> null
    }

    /**
     * The spoken question for the card's [q], with its [choices] (the SIMs to pick from), if any,
     * as the [lock] allows. The send's wording: "Send 'I'm running late' to Mummy on WhatsApp?", and locked, "Send your
     * message to Mummy?" with no words of the message. A card that names no person starts with what
     * was [heard], so a mishearing is plain ("You said: alarm set for 6:30."); not on a locked phone, and not when
     * it's long.
     */
    fun ask(q: AskPerson.Question, choices: List<String> = emptyList(), lock: Lock = Lock.Open, heard: String? = null): Ask {
        val r = q.readBack
        val locked = lock == Lock.LockedLater
        return when {
            lock == Lock.UnlockAndTap -> Ask("Unlock your phone and tap ${tapWhat(q, choices)} on the card.", voiceYes = false)
            lock == Lock.TapOnly -> Ask("Check the card and tap ${tapWhat(q, choices)}.", voiceYes = false)
            r?.message != null -> {
                val where = r.app?.let { " on $it" } ?: ""
                when {
                    r.message.trim().split(Regex("\\s+")).size > MAX_MESSAGE_WORDS ->
                        Ask("Your message to ${r.person}$where is long, so it's on the card. " +
                            (if (locked) "Unlock your phone, check it and tap" else "Check it there and tap") + " ${q.allowLabel}.", voiceYes = false)
                    locked -> Ask("Send your message to ${r.person}?", voiceYes = true)
                    else -> Ask("Send \"${r.message.trim().trimEnd('.')}\" to ${r.person}$where?", voiceYes = true)
                }
            }
            // An emergency number: named as one, and only the keypad opens.
            r?.emergency == true -> Ask(ReadBack.emergencyLine(r.person, r.number) + " Shall I open the keypad with it, so you can tap Call?", voiceYes = true)
            // "Call Mummy from SIM 1 or SIM 2?": by number; people answer "SIM one", which recognisers
            // may write "Simone" ([simNumber]). "Just say 1 or 2" comes only after a miss (Redmi).
            r != null && choices.size > 1 -> Ask("${callLine(r)} from ${AskPerson.orList(choices.map { spoken(it) })}?", voiceYes = true)
            r != null -> Ask("${callLine(r)}? Say yes or no.", voiceYes = true)
            else -> Ask(youSaid(heard).takeIf { lock == Lock.Open }.orEmpty() + "I need your OK: this ${q.why}" + (q.app?.let { ", in $it" } ?: "") + ". Should I go ahead?", voiceYes = true)
        }
    }

    /** "You said: alarm set for 6:30. ", or nothing. Draft. */
    private fun youSaid(heard: String?): String = heard?.trim()?.trimEnd('.', '?', '!')
        ?.takeIf { it.isNotEmpty() && it.split(Regex("\\s+")).size <= MAX_HEARD_WORDS }?.let { "You said: $it. " }.orEmpty()

    private const val MAX_HEARD_WORDS = 12

    /** "1 or 2", "1, 2 or 3": what to say to pick a SIM. */
    private fun numbersToSay(choices: List<String>) = AskPerson.orList(choices.indices.map { (it + 1).toString() })

    /** Two misses on a card: said as it closes, nothing done. Draft. */
    const val NOT_HEARD = "I still didn't catch that, so I haven't done it."
    /** After a second answer that wasn't a SIM's number: nothing is called. */
    const val NO_SIM_HEARD = "I still didn't catch 1 or 2, so I haven't called."

    /** The button to tap: Allow's word, or on a card with SIM buttons, a SIM ("SIM 1 or SIM 2"). */
    private fun tapWhat(q: AskPerson.Question, choices: List<String>) =
        if (choices.size > 1) AskPerson.orList(choices.map { spoken(it) }) else q.allowLabel

    /**
     * "Call Mum", "Call Mum from Work", "Call Mum on WhatsApp", "Video call Mum on WhatsApp". The
     * number stays on the card; the SIM is named as on the card.
     */
    private fun callLine(r: ReadBack): String = (if (r.video) "Video call " else "${r.verb} ") + r.person +
        (r.app?.takeIf { it != "Phone" }?.let { " on $it" } ?: "") + (r.from?.let { " from ${spoken(it)}" } ?: "")

    /**
     * A SIM aloud by its number only: "SIM 1 (MTN)" -> "SIM 1". Other
     * brackets read badly aloud: "Work (old)" -> "Work, old".
     */
    private fun spoken(label: String): String {
        Regex("^(SIM \\d+)\\s*\\(.*\\)$").find(label.trim())?.let { return it.groupValues[1] }
        return label.replace(Regex("\\s*\\(([^)]*)\\)"), ", $1").trim()
    }

    /** The card's action labels, for [reply]: the read-back's verb and the Allow button's word ("Call", "Video call"). */
    fun labels(q: AskPerson.Question): List<String> = listOfNotNull(q.readBack?.verb, q.allowLabel)

    /**
     * The words that OK a card with these [labels] as a yes does: each label's first word, the
     * action ("send", "call", "delete" from "Delete chat", "pay" from "Pay £5"). Not a no-word
     * ("Cancel order" can't be OK'd by voice), and not a short one like "go" from "Go ahead".
     */
    fun actionWords(labels: List<String>): Set<String> = labels.mapNotNull { words(it).firstOrNull() }
        .filter { it.length > 2 && it.all(Char::isLetter) && it !in NO_WORDS && it !in YES_WORDS }.toSet()

    /**
     * Said once after silence or an unclear reply, naming the card's own word: "Sorry, I didn't
     * catch that. Say send or cancel." With SIMs to pick from, a plain yes is unclear too:
     * "Sorry, which SIM? Say SIM 1 or SIM 2.".
     */
    fun again(q: AskPerson.Question, choices: List<String> = emptyList()): String =
        if (choices.size > 1) "Just say ${numbersToSay(choices)}."
        else "Sorry, I didn't catch that. Say ${actionWords(labels(q)).firstOrNull() ?: "yes"} or cancel."

    /**
     * The person's spoken reply. Strict on purpose: the mic may hear a song or a video, and
     * "yes, but change it to six" is not a yes to the message as read. [labels]: the card's own
     * ([labels] of it); its action word OKs it as "yes" does, and the labels' other words may be
     * said with it ("delete chat"). With [choices], a reply naming exactly one of them picks it, and
     * a plain yes, naming none, is unclear: Valet never picks a SIM for the person.
     */
    fun reply(heard: String?, choices: List<String> = emptyList(), labels: List<String> = emptyList()): Reply {
        val words = words(heard)
        if (words.isEmpty()) return Reply.Unclear
        val joined = words.joinToString(" ")
        if (words.any { it in NO_WORDS } || NO_PHRASES.any { it in joined }) return Reply.No
        val action = actionWords(labels)
        val own = labels.flatMap { words(it) }.filter { it.all(Char::isLetter) }
        if (choices.size > 1) return simNumber(words, choices.size)?.let { Reply.Yes(it) } ?: Reply.Unclear
        if (words.size > MAX_YES_WORDS || words.any { it !in YES_WORDS && it !in own }) return Reply.Unclear
        return if (clearYes(words, action)) Reply.Yes(null) else Reply.Unclear
    }

    /**
     * The SIM picked by its number alone: "1", "one", "first", "SIM 2", "the second one", and
     * "Simone" (how recognisers write "SIM one"), with a few words around it ("use", "please").
     * Anything else, two numbers, or a plain yes is no pick ("except just the number").
     */
    private fun simNumber(words: List<String>, count: Int): Int? {
        val heard = words.flatMap { HEARD_AS[it] ?: listOf(it) }
        if (heard.size > MAX_CHOICE_WORDS || heard.any { it !in NUMBER_WORDS && it !in AROUND_NUMBER }) return null
        val counted = if (heard.any { it in ORDINALS }) heard - "one" else heard
        val picks = counted.mapNotNull { w ->
            w.toIntOrNull() ?: NUMBERS.indexOf(w).takeIf { it > 0 } ?: ORDINALS.indexOf(w).takeIf { it > 0 }
        }.distinct()
        return picks.singleOrNull()?.takeIf { it in 1..count }?.minus(1)
    }

    /** Recognisers' spellings of a SIM's number: "Simone" is "SIM one"; "won" one; "to", "too" two. */
    private val HEARD_AS = mapOf("simone" to listOf("sim", "one"), "simon" to listOf("sim", "one"), "won" to listOf("one"),
        "to" to listOf("two"), "too" to listOf("two"), "sim1" to listOf("sim", "1"), "sim2" to listOf("sim", "2"),
        // "SIM" as recognisers write it: "some two", "seem 1", "sims one".
        "some" to listOf("sim"), "seem" to listOf("sim"), "sin" to listOf("sim"), "sims" to listOf("sim"), "simm" to listOf("sim"))
    private val NUMBER_WORDS = setOf("1", "2", "3", "4", "one", "two", "three", "four", "first", "second", "third", "fourth")
    private val AROUND_NUMBER = setOf("sim", "number", "the", "use", "with", "from", "on", "line", "card", "please", "ok", "okay",
        "yes", "yeah", "call", "it's", "its", "is", "one")

    /** True for a clear yes, false for a no, null otherwise: [reply] for a card without choices. */
    fun answer(heard: String?, labels: List<String> = emptyList()): Boolean? = when (reply(heard, labels = labels)) {
        is Reply.Yes -> true
        Reply.No -> false
        Reply.Unclear -> null
    }

    private fun clearYes(words: List<String>, action: Set<String>) =
        words.any { it in STRONG_YES || it in action } || "do it" in words.joinToString(" ")

    private fun words(text: String?): List<String> =
        // Any alphabet's letters, so a SIM named "Büro" can be said: Valet is for any country.
        text?.lowercase()?.replace(Regex("[^\\p{L}\\p{N}' ]"), " ")?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()

    private const val MAX_YES_WORDS = 5
    private const val MAX_CHOICE_WORDS = 7
    private val NUMBERS = listOf("zero", "one", "two", "three", "four")
    private val ORDINALS = listOf("zeroth", "first", "second", "third", "fourth")
    /**
     * Yes in any card. "Send" and "call" aren't here: they OK only a card whose action they are
     * ([actionWords]), so "send it" can't OK a delete.
     */
    private val STRONG_YES = setOf("yes", "yeah", "yep", "yup", "yea", "sure", "confirm", "correct", "ahead")
    private val YES_WORDS = STRONG_YES + setOf("ok", "okay", "please", "go", "do", "it", "that's", "right", "him", "her", "them",
        "now", "valet")
    /** Words around a named choice: "use SIM 2", "call with the second one", "on Airtel". */
    private val CHOICE_WORDS = setOf("sim", "use", "with", "on", "from", "the", "line", "card", "one", "1", "2", "3", "4",
        "two", "three", "four", "first", "second", "third", "fourth")
    private val NO_WORDS = setOf("no", "nope", "nah", "don't", "dont", "cancel", "stop", "wait", "not", "never", "change", "wrong")
    private val NO_PHRASES = listOf("hold on", "never mind")
}
