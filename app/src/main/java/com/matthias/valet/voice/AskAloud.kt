// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * What Valet says aloud when a spoken task needs the person: a question during the task ("Who is
 * your mother in your contacts?", "Which one?", the model's own questions), and the reason before
 * Android's permission question. Seen on a Redmi: "the audio should
 * be there in a hands free mode". A question that's only on a card looks idle to someone who
 * isn't looking at the phone.
 *
 * The lock rules are [VoiceApproval.lock]'s:
 * - Started unlocked and still unlocked: the question in full, then Valet listens for the answer.
 * - Started unlocked, locked since: only Valet's own relation question, which holds nothing from
 *   the screen, is said and heard. Any other question may quote the screen (a contact's number, a
 *   model's question about a message), so Valet only says there is one.
 * - Started on a locked phone: Valet says there is a question and doesn't listen. Anyone can talk to
 *   a phone left on a table.
 *
 * 
 * Kept free of Android so it can be tested.
 */
object AskAloud {

    /** What to say, and whether to listen for the answer after it. */
    data class Line(val say: String, val listen: Boolean)

    /** Said instead of a question that may hold private words, on a locked phone. Draft. */
    const val LOCKED_QUESTION = "I have a question for you. Unlock your phone to see it."
    /** A task started on a locked phone, unlocked since: the card answers it. Draft. */
    const val CARD_QUESTION = "I have a question for you on the card."
    /** The second try, after silence. Draft. */
    const val AGAIN = "Sorry, I didn't catch that."
    /**
     * After two answers Valet couldn't use: the box stays open for typing.
     * After silence nothing is said: the mic goes off and the box says "Waiting for you".
     */
    const val TYPE_INSTEAD = "You can type it instead."
    /** The bubble's title while Valet listens for the answer. Draft. */
    const val LISTENING_TITLE = "Listening for your answer"

    /** Valet's own question for a relation (Relations.question): "Who is your mother in your contacts?". */
    private val RELATION_QUESTION = Regex("^Who is your [\\p{L}' -]+ in your contacts\\?$")

    /** "Did you say “call Mum”?": the person's own words back (TaskLoop's misheard request). */
    private val DID_YOU_SAY = Regex("^Did you say \u201c[^\u201d]{1,120}\u201d\\?$")

    /**
     * Valet's own questions, which hold nothing read off a screen: the relation question, "Did you
     * say …?", and which-one ([choices]: names and last digits from the person's own contacts).
     * The phone face down locks while they answer, so these are still said.
     */
    fun ownQuestion(q: String, choices: List<String> = emptyList()) =
        choices.isNotEmpty() || RELATION_QUESTION.matches(q.trim()) || DID_YOU_SAY.matches(q.trim()) || TOO_MANY.matches(q.trim())

    /** Past 20 matches, no list: "I found 24 people called “Oreoluwa”. Say their surname or …". */
    private val TOO_MANY = Regex("^I found \\d+ people called “[^”]+”\\.[^:]*$")

    /** One match: "I found 1 for “Oreoluwa”: 1. Oreoluwa Orchard (ending 1015). Is that the one? …". */
    private val ONE_MATCH = Regex("^I found 1 for (“[^”]+”): 1\\. (.+?)(?: \\(.*)?\\. Is that the one\\?")

    /** The spoken [q] (the short one for a which-one question, [shortQuestion]), as the [lock] allows. */
    fun question(q: String, lock: VoiceApproval.Lock, choices: List<String> = emptyList()): Line = when (lock) {
        VoiceApproval.Lock.Open -> Line(shortQuestion(q, choices), listen = true)
        // One match on a phone that locked since: the name the person said, never the contact's full name.
        VoiceApproval.Lock.LockedLater -> ONE_MATCH.find(q.trim())?.let { Line("I found one for ${it.groupValues[1]}. Is that the one?", listen = true) }
            ?: if (ownQuestion(q, choices)) Line(shortQuestion(q, choices), listen = true)
            else Line(LOCKED_QUESTION, listen = false)
        VoiceApproval.Lock.UnlockAndTap -> Line(LOCKED_QUESTION, listen = false)
        VoiceApproval.Lock.TapOnly -> Line(CARD_QUESTION, listen = false)
    }

    /**
     * A which-one question without its list, which the box shows and Valet reads only when asked
     * ([wantsList]): "I found 3 people called “Busoye”. Which one?". Any
     * other question as it is. Draft wording.
     */
    fun shortQuestion(q: String, choices: List<String>): String {
        val t = q.trim()
        // One match: its name, then yes or no. Draft wording.
        ONE_MATCH.find(t)?.let { return "I found one: ${it.groupValues[2]}. Is that the one?" }
        if (choices.isEmpty()) return t
        Regex("^I found (\\d+) for (\u201c[^\u201d]+\u201d):").find(t)?.let { m ->
            return "I found ${m.groupValues[1]} people called ${m.groupValues[2]}. Which one?"
        }
        Regex("^(No contact is called \u201c[^\u201d]+\u201d exactly\\.)").find(t)?.let { m ->
            return "${m.groupValues[1]} I found ${choices.size} close ones. Which one?"
        }
        if (t.startsWith("I didn't catch which one")) return "I didn't catch which one. Say its number or its name, or no."
        return t.substringBefore(":").trimEnd('.') + ". Which one?"
    }

    /** "Read them", "what are they": the person asks for the list. */
    fun wantsList(heard: String?): Boolean {
        val t = heard?.lowercase()?.replace(Regex("[^\\p{L}\\p{N}' ]"), " ")?.trim()?.replace(Regex("\\s+"), " ") ?: return false
        return LIST_ASKS.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") }
    }

    private val LIST_ASKS = listOf("read them", "read them out", "read them out loud", "read the list", "read out",
        "what are they", "who are they", "say them", "list them", "which ones", "what are the options")

    /** The list read out, by number: "1, Busoye Exemplo (Mobile, ending 1111). 2, …. Which one?" */
    fun listLine(choices: List<String>): String =
        choices.mapIndexed { i, c -> "${i + 1}, $c." }.joinToString(" ") + " Which one?"

    /** The second try after silence: the question again, once. */
    fun again(line: Line) = "$AGAIN ${line.say}"

    /** Words that mean "no answer" rather than a name or a choice. "No" stays an answer: a question may want it. */
    private val NEVER_MIND = setOf("cancel", "never mind", "nevermind", "forget it", "stop", "nothing")

    /** Whether a spoken [answer] goes with no moment to fix it: "cancel", a yes or no, a number, or a pick from a list. */
    fun sendAtOnce(answer: String, choices: List<String>): Boolean =
        answer.isBlank() || choices.isNotEmpty() || answer.all { it.isDigit() } ||
            (answer.trim().split(Regex("\\s+")).size <= 2 && ReadAloud.yesOrNo(answer) != null)

    /** The answer to hand on, from what was heard: blank (no answer) for "cancel", null when nothing was said. */
    fun answer(heard: String?): String? {
        val t = heard?.trim()?.trimEnd('.', '!', '?')?.trim()
        if (t.isNullOrEmpty()) return null
        return if (t.lowercase() in NEVER_MIND) "" else t
    }

    /**
     * Before Android's permission question: Valet's [reason] ("To ring Mum now, Valet needs to make
     * phone calls. You still OK every call.") and what to tap. The question is Android's, so it's a
     * tap, never a spoken yes. A task started on a locked phone hears no reason: the reason may
     * name a contact. Drafts.
     */
    fun permission(reason: String, lock: VoiceApproval.Lock): String = when (lock) {
        VoiceApproval.Lock.Open -> "${reason.trim()} Tap Allow if that's OK."
        VoiceApproval.Lock.LockedLater -> "${reason.trim()} Unlock your phone and tap Allow."
        VoiceApproval.Lock.UnlockAndTap -> "Saidia needs a permission. Unlock your phone and tap Allow."
        VoiceApproval.Lock.TapOnly -> "Saidia needs a permission. Tap Allow on the screen."
    }
}
