// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * What the person said after double-tapping the bubble to talk, from any app.
 * A running task is paused first, so the words are about it or something new:
 * "carry on" hands back, "stop" stops it, anything else is a new task in its place. With no
 * task running, a goodbye ([Conversation.meaning]) ends it and anything else is a new task.
 */
object TalkTurn {

    sealed interface Meant {
        /** Nothing said, or "never mind" with nothing paused. */
        data object Nothing : Meant
        /** Hand the paused task back. */
        data object Resume : Meant
        /** Stop the paused task. */
        data object StopTask : Meant
        /** A new task ([text]); a paused one stops first. */
        data class Goal(val text: String) : Meant
    }

    fun meaning(heard: String?, paused: Boolean): Meant {
        val t = heard?.trim()?.lowercase()?.trimEnd('.', '!', '?', ',')?.trim().orEmpty()
        if (t.isEmpty()) return Meant.Nothing
        if (paused) {
            if (STOP.matches(t)) return Meant.StopTask
            if (RESUME.matches(t)) return Meant.Resume
        }
        return when (Conversation.meaning(heard)) {
            // "Never mind", "that's all": while paused, the task goes on as it was.
            Conversation.Heard.End -> if (paused) Meant.Resume else Meant.Nothing
            Conversation.Heard.Nothing -> Meant.Nothing
            is Conversation.Heard.Goal -> Meant.Goal(heard!!.trim())
        }
    }

    /** After a miss: [line] is said (null: nothing), then the mic opens once more if [again], else the talk ends. */
    data class Miss(val line: String?, val again: Boolean)

    /**
     * What follows the [misses]-th miss in a row. The first listens again; the second ends the talk.
     * Nothing is ever said after "Hey Felix" ([byName]), only the start sound of the second listen:
     * it may have woken to people talking nearby, or to a call on a speaker, and apologising to them
     * is noise ("Yes, quiet after Hey Felix").
     */
    fun afterMiss(misses: Int, byName: Boolean): Miss = when {
        misses < 2 -> Miss(if (byName) null else SpeechChoice.MISSED, again = true)
        byName -> Miss(null, again = false)
        else -> Miss(SpeechChoice.MISSED_TALK, again = false)
    }

    /**
     * Words that read like an assistant's reply ("Alarm set for 6:30", "Timer started", "Here's what
     * I found"), not a request: after "Hey Felix" they count as nothing heard. Seen in testing: a reply through
     * another phone's speaker was taken as a task, and the model went to
     * switch on an alarm. Only the whole line's own shape counts, so "set an alarm for 6:30" and
     * "alarm for 6:30" stay requests; a double tap or the mic never comes here.
     */
    fun soundsLikeReply(heard: String): Boolean = REPLY.containsMatchIn(heard.trim().lowercase().replace('\u2019', '\''))

    private val REPLY = Regex("^(?:(?:ok(?:ay)?|sure|alright|done|got it)[,.!]?\\s+)?(?:" +
        "(?!(?:is|are|was|were|has|have|do|does|did|can|what|when|which|how|why|who|where|tell|find|show|set|start|cancel|turn|make|add|create|delete)\\b)" +
        "(?:your |the |an? )?(?:\\S+ ){0,2}?(?:alarm|timer|reminder)(?:'s| is| has been| was)? (?:now )?(?:set|started|cancell?ed|created|added|deleted|turned (?:on|off))\\b|" +
        "(?:i've|i have) (?:set|started|added|created|cancell?ed|turned|opened|sent)\\b|" +
        "here's what i found\\b|here are (?:the|some) (?:\\S+ )?results\\b|" +
        "sorry,? i (?:didn't|did not|can't|cannot|couldn't)\\b)")

    private val STOP = Regex("^(?:(?:ok(?:ay)?|no),?\\s+)?(?:stop|stop it|stop that|stop the task|cancel|cancel it|cancel that|cancel the task)$")
    private val RESUME = Regex("^(?:(?:ok(?:ay)?|yes|yeah),?\\s+)?(?:carry on|continue|go on|keep going|go ahead|resume|hand back|you can carry on)$")

    /**
     * Said when Android won't let Valet open the mic over another app: it allows that only while
     * Valet's own voice session runs, which starts from Valet's screen. Draft.
     */
    const val NO_MIC = "I can't listen from here. Open Saidia and tap the mic."
}
