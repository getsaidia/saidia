// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * Conversation mode's decisions, kept free of Android so they can be tested ([VoiceTurns] does
 * the listening). With it on, after Valet has said how a spoken task ended it listens again for
 * a few seconds, so the person can go on without touching the phone, the way Google Assistant's
 * Continued Conversation and Alexa's Follow-Up Mode do. Like both, it is off until the person
 * turns it on, and it ends on silence, on "stop", "that's all" or "thanks", or on End.
 */
object Conversation {

    /** How long Valet listens for a follow-up once it has spoken: Assistant's and Alexa's window is about 5-8 s. */
    const val FOLLOW_UP_MS = 8_000L

    /** Track G's test windows (test builds only: Settings, Test builds). */
    val TEST_WINDOWS_MS = listOf(3_000L, 5_000L, 8_000L)

    /** The follow-up window: [FOLLOW_UP_MS], or in a test build the one picked for track G's test. */
    fun followUpMs(debug: Boolean, picked: Long?): Long =
        if (debug && picked != null && picked in TEST_WINDOWS_MS) picked else FOLLOW_UP_MS

    /** What Valet does after a task's ending line has been said. */
    enum class Next {
        /** Listen for a follow-up. */
        LISTEN,
        /** Nothing more: the conversation is over (or was never on). */
        END,
    }

    /**
     * Whether to listen again after a task ended. [on]: conversation mode is on and this
     * conversation hasn't been ended. [byVoice]: the task was spoken (a typed task never opens
     * the mic). [locked], [silent], [talkBack]: as for [ReadAloud]; without Valet's voice there's
     * no turn to answer, and TalkBack users drive the phone their own way. [mediaPlaying]: the
     * task left music or a video playing, whose sound the mic would take for the person's words.
     * [micAllowed]: Valet may use the mic now (permission, on-device recogniser, a microphone
     * foreground service while another app is in front). [finished]: the task ended "done"; after
     * a failure or a stop the mic stays closed (after "couldn't reach the model" it listened again for the next task).
     */
    fun next(on: Boolean, byVoice: Boolean, locked: Boolean, silent: Boolean, talkBack: Boolean,
             mediaPlaying: Boolean, micAllowed: Boolean, finished: Boolean = true): Next = when {
        !finished -> Next.END
        !on || !byVoice || locked || silent || talkBack || !micAllowed -> Next.END
        mediaPlaying -> Next.END
        else -> Next.LISTEN
    }

    sealed interface Heard {
        /** "stop", "that's all", "thanks", "no thanks", "never mind": end the conversation. */
        data object End : Heard
        /** Nothing said (silence, or the recogniser caught nothing): end quietly. */
        data object Nothing : Heard
        /** A new request: run it as a spoken task. */
        data class Goal(val text: String) : Heard
    }

    /** What a follow-up means. */
    fun meaning(heard: String?): Heard {
        val t = heard?.trim()?.lowercase()?.trimEnd('.', '!', '?', ',')?.trim().orEmpty()
        if (t.isEmpty()) return Heard.Nothing
        if (END.matches(t)) return Heard.End
        return Heard.Goal(heard!!.trim())
    }

    /**
     * Whole replies that end it. Whole, so "stop the music" or "thanks, now call Mum" stay
     * requests; and "stop" alone ends the conversation rather than stopping something.
     */
    private val END = Regex(
        "^(?:(?:ok(?:ay)?|alright|no|nope|great|cool|perfect|good),?\\s+)?" +
            "(?:stop|stop listening|cancel|that'?s all|that is all|that'?s it|that'?s everything|nothing|nothing else|" +
            "no thanks?|no thank you|thanks?|thank you|thank you very much|thanks a lot|cheers|bye|goodbye|good bye|" +
            "never ?mind|end|end conversation|i'?m done|i'?m good|we'?re done|all done|done|not now|go away|quiet|be quiet|shut up)" +
            "(?:,?\\s+(?:valet|thanks|thank you|bye))?$")
}
