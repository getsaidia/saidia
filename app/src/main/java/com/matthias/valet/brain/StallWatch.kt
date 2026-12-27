// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

/**
 * A task where nothing moves stops, with the real reason: no step, no
 * status, no line from the screen for [LIMIT_MS], and nothing waiting on the person (a question,
 * the Allow card, Android's permission dialog, the phone taken over, the phone's model loading).
 * A model call in flight is working, not stuck: the 30 s clock waits for it,
 * and one call alone is cut at [MODEL_LIMIT_MS] (a cloud call already stops at 15 s:
 * [StepDeadline]). Pure, so it's tested without a phone: [Tasks] feeds it and acts on [check].
 */
class StallWatch(private val now: () -> Long, private val limitMs: Long = LIMIT_MS) {

    /** What the task is waiting on, for the reason. */
    enum class On { SCREEN, NOTHING }

    @Volatile private var since = now()
    @Volatile var on: On = On.NOTHING

    /** Something moved: a step, a status, a record, a line from Valet's service. */
    fun moved() { since = now() }

    /**
     * The reason to stop now, or null. While [waitingOnPerson], the clock starts again: their
     * time to answer is their own. [model]: how the brain is named aloud ([spokenName]).
     */
    fun check(waitingOnPerson: Boolean, model: String, modelCallMs: Long? = null): String? {
        if (waitingOnPerson) { since = now(); return null }
        if (modelCallMs != null) {
            since = now()
            // Not "the phone's model took …": to the person Saidia and its model are one.
            return if (modelCallMs >= MODEL_LIMIT_MS) "That was taking too long, so I stopped." else null
        }
        if (now() - since < limitMs) return null
        return reason(on, model)
    }

    companion object {
        const val LIMIT_MS = 30_000L
        /** One model call, at most. */
        const val MODEL_LIMIT_MS = 120_000L

        /** Valet's own words, said and shown (draft wording). */
        fun reason(on: On, model: String): String = when (on) {
            On.SCREEN -> "The phone's screen didn't respond for 30 seconds, so I stopped."
            On.NOTHING -> "Nothing happened for 30 seconds, so I stopped."
        }

        /** The brain as said aloud: never its technical label ("gemini … via Saidia Cloud"). */
        fun spokenName(where: Brain.Where, label: String): String = when {
            "Valet Cloud" in label -> "Saidia Cloud"
            where == Brain.Where.PHONE -> "The phone's model"
            where == Brain.Where.OWN_SERVER -> "Your model server"
            else -> "The cloud model"
        }
    }
}
