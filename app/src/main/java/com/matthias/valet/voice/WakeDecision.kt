// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * When a stream of wake-word scores (one per 80 ms audio frame, 0 to 1, from the on-device
 * model) means "Hey Felix" was said: [frames] scores in a row at or above [threshold], then
 * nothing more for [debounceMs], so one "Hey Felix" is one hit. Only numbers pass through here:
 * no audio.
 */
class WakeDecision(
    val threshold: Float = DEFAULT_THRESHOLD,
    val frames: Int = DEFAULT_FRAMES,
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    private var run = 0
    private var quietUntil = Long.MIN_VALUE

    /** One frame's [score] at [nowMs]; true once, when the wake word is heard. */
    fun offer(score: Float, nowMs: Long): Boolean {
        if (nowMs < quietUntil) { run = 0; return false }
        run = if (score >= threshold) run + 1 else 0
        if (run < frames) return false
        run = 0
        quietUntil = nowMs + debounceMs
        return true
    }

    /** Start afresh, as after a pause: no half-heard word carries over. */
    fun reset() { run = 0 }

    /** No hit before [untilMs], whatever the scores: just after a turn, or any pause ([WakeFresh]). */
    fun hold(untilMs: Long) { quietUntil = maxOf(quietUntil, untilMs) }

    companion object {
        /** Until the trainer's own figure comes with the model. */
        const val DEFAULT_THRESHOLD = 0.5f
        /** Before a model's note says otherwise (format.json trigger_frames, holdoff_ms). */
        const val DEFAULT_FRAMES = 2
        const val DEFAULT_DEBOUNCE_MS = 2_000L
    }
}

/**
 * Every listen starts with nothing from before it. On a Xiaomi tablet Saidia woke
 * by itself about 1 s after each quiet ending: the mic had been closed at the name without clearing
 * the model's windows, so the next listen still held the "Hey Felix" that began the turn.
 *
 * [closed] as the mic closes, so nothing made from the sound is kept through a turn; [opened] as it
 * opens again, whatever closed it. The model can't score until its windows are full (2 s for ours),
 * and [HOLD_MS] says the same for any model, so the end of Saidia's own sound can't wake it either.
 */
class WakeFresh(private val scorer: WakeWord.Scorer, private val decision: WakeDecision, private val breath: OneBreath?) {

    fun closed() {
        decision.reset()
        scorer.reset()
        breath?.drop()
    }

    fun opened(nowMs: Long) {
        closed()
        decision.hold(nowMs + HOLD_MS)
    }

    companion object {
        /** The time the model's windows take to fill anyway, so it costs the person nothing more. */
        const val HOLD_MS = 2_000L
    }
}
