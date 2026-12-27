// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.voice.Endings

/**
 * Chat: a question or small talk that doesn't need the phone ("What's on your mind?", "How far is
 * the moon?"), answered by the model in its first reply, with nothing opened or tapped (an agreed model rule: done,
 * goal_met true, the answer in reason, in one or
 * two short sentences). The run ends as [TaskLoop.CHAT] and the answer is said in full
 * ([com.matthias.valet.voice.ReadAloud]): it's the model's own words, not a screen's.
 *
 * Not chat, and so the usual endings and read-aloud rule: an action's request ("open WhatsApp"),
 * a reply after any step ran, or an answer that repeats the screen the model was shown (a
 * widget's calendar entry, a message on the home screen, "HomeNet, Connected"): one of its
 * longer words or numbers from a label of two words or more, or two from one-word labels (app
 * icons: "Phone", "Clock"). Better to ask before reading than to read someone's message aloud.
 * And the answer is said in full only when the run read nothing but the home screen
 * ([com.matthias.valet.brain.Tasks]): chat asked from inside another app follows the usual rule.
 *
 * Where it runs is the brain's: with "This phone only", the phone's own model answers, never the
 * cloud. On Saidia Cloud each answer is one model request, counted
 * toward the daily limit like a task's step (decision 13b).
 */
object ChatAnswer {

    /** Whether the model's first reply, a done with [goalMet] and [reason], answers [goal] as chat. */
    fun isChat(goal: String, firstReply: Boolean, goalMet: Boolean, reason: String?, screen: String?): Boolean =
        firstReply && goalMet && !reason.isNullOrBlank() &&
            Endings.kindOf(goal) == Endings.Kind.QUESTION && !NEEDS_PHONE.containsMatchIn(Endings.core(goal)) &&
            !quotes(reason, screen.orEmpty())

    /** Whether [answer] repeats [screen] (see above). */
    fun quotes(answer: String, screen: String): Boolean {
        val labels = screen.lines().filter { ELEMENT.containsMatchIn(it) }
            .flatMap { line -> LABEL.findAll(line).map { it.groupValues[1].lowercase() }.toList() }
        val (long, single) = labels.partition { WORD.findAll(it).count() >= 2 }
        fun words(t: String) = WORD.findAll(t).map { it.value }.filter { it.length >= 4 && it !in COMMON }.toSet()
        fun numbers(t: String) = NUMBER.findAll(CLOCK.replace(t, " ")).map { it.value }.toSet()
        val said = answer.lowercase()
        val saidWords = words(said)
        val saidNumbers = numbers(said)
        val fromLong = saidWords.count { w -> long.any { w in words(it) } } + saidNumbers.count { n -> long.any { n in numbers(it) } }
        val fromSingle = saidWords.count { w -> single.any { w in words(it) } }
        return fromLong >= 1 || fromSingle >= 2
    }

    /** The headline beside a chat answer (draft wording). */
    const val HEADLINE = "Answered."

    /**
     * Questions that ask the phone, not the model: "read my messages", "check my email", "show me
     * my photos", "open Wi-Fi settings and read the network name". A done on the first reply to
     * these isn't chat, whatever the model wrote.
     */
    private val NEEDS_PHONE = Regex("^(?:read|check|show me|find out|list|any|summari[sz]e|look up|open|launch|go to)\\b" +
        "|\\b(?:my|on (?:my|the) (?:phone|screen))\\b.*\\b(?:messages?|emails?|mail|notifications?|texts?|chats?|photos?|calendar|contacts?)\\b" +
        "|\\bon (?:my|the|this) (?:screen|phone)\\b", RegexOption.IGNORE_CASE)

    private val ELEMENT = Regex("^\\s*\\[\\d+]\\s*")
    /** A label as the screen text quotes it: [3] item "HomeNet, Connected". */
    private val LABEL = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
    /** The clock's time, which every home screen shows: "It's 22:11" isn't from a message. */
    private val CLOCK = Regex("(?<![\\d:.])\\d{1,2}:\\d{2}(?![\\d:])")
    private val WORD = Regex("\\p{L}[\\p{L}']*")
    /** Two digits or more, as written ("384,400", "10:30"): a single digit is too common to tell. */
    private val NUMBER = Regex("\\d[\\d,.:]*\\d")

    /** Words every screen and answer share: element kinds and everyday words. */
    private val COMMON = setOf(
        "button", "text", "item", "switch", "field", "image", "checkbox", "list", "selected", "checked", "unchecked",
        "about", "after", "again", "also", "back", "been", "before", "being", "could", "does", "doing", "down",
        "each", "even", "every", "from", "have", "here", "into", "just", "know", "like", "make", "many", "more",
        "most", "much", "must", "need", "never", "only", "other", "over", "same", "should", "some", "such",
        "than", "that", "their", "them", "then", "there", "these", "they", "thing", "things", "this", "those",
        "through", "time", "very", "want", "well", "were", "what", "when", "where", "which", "while", "will",
        "with", "would", "your", "yours", "you're", "it's", "that's", "there's", "today", "good", "great",
    )
}
