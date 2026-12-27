// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.os.Handler
import android.os.SystemClock

/**
 * Decides when the screen has finished changing, so it's read once it's ready.
 *
 * A fixed delay is either too short (a list still loading from the network) or
 * too long (wasted time on every step). Instead:
 *
 * 1. Something big happens: a new screen or window. [screenChanged] starts a wait.
 * 2. While waiting, every bit of content that changes ([contentChanged]) restarts
 *    a short quiet timer.
 * 3. When nothing has changed for [quietMs], the screen counts as settled.
 * 4. A screen that never stops changing (a video, a clock, an animation) would wait
 *    forever, so after [maxWaitMs] it counts as settled anyway.
 *
 * Content changes on their own don't start a wait, so a ticking clock on an idle
 * screen doesn't trigger endless reads.
 *
 * After Valet acts, [actionDone] starts a fresh wait counted from the action, not
 * from some earlier event still being waited on, so the cap can't arrive straight
 * after the action. Whether the action has shown yet is for [onSettled] to judge
 * (the service keeps waiting while the screen looks unchanged): a fixed minimum
 * wait would cost time on every step, even when the app reacts at once.
 *
 * Quiet isn't always ready: an app that's still opening can show an empty window
 * with nothing changing for a moment. So [onSettled] reads the screen and says
 * whether it was ready; if not, the wait goes on, still within the cap.
 *
 * @param onSettled called with how long the wait took and whether it hit the cap;
 *   returns false if the screen wasn't ready yet.
 */
class ScreenSettler(
    private val clock: Clock,
    private val quietMs: Long = 300,
    private val maxWaitMs: Long = 3000,
    /** How often [textSteady] is asked while waiting after an action (option B). */
    private val pollMs: Long = 150,
    /**
     * Reads the screen and says whether its text is the same as at the last poll. When it
     * is, the wait ends without waiting for movement to stop: the model only needs the final
     * text, and element positions are found again when the next action runs. Null: off.
     */
    private val textSteady: (() -> Boolean)? = null,
    private val onSettled: (waitedMs: Long, hitCap: Boolean) -> Boolean,
) {
    /** Time and timers, swappable so the settler can be tested without a phone. */
    interface Clock {
        fun now(): Long
        fun post(delayMs: Long, task: Runnable)
        fun cancel(task: Runnable)
    }

    /** The real clock: the service's main-thread handler. */
    class HandlerClock(private val handler: Handler) : Clock {
        override fun now() = SystemClock.uptimeMillis()
        override fun post(delayMs: Long, task: Runnable) { handler.postDelayed(task, delayMs) }
        override fun cancel(task: Runnable) = handler.removeCallbacks(task)
    }

    constructor(handler: Handler, onSettled: (waitedMs: Long, hitCap: Boolean) -> Boolean) :
        this(HandlerClock(handler), onSettled = onSettled)

    constructor(handler: Handler, textSteady: () -> Boolean, onSettled: (waitedMs: Long, hitCap: Boolean) -> Boolean) :
        this(HandlerClock(handler), textSteady = textSteady, onSettled = onSettled)

    private var polling = false
    /** How the last wait ended, for the log: "text steady" or "quiet". */
    var endedBy = "quiet"
        private set

    private val poll: Runnable = object : Runnable {
        override fun run() {
            if (!waiting || !polling) return
            if (textSteady?.invoke() == true) {
                clock.cancel(settle)
                endedBy = "text steady"
                settle.run()
                endedBy = "quiet"
            }
            if (waiting && polling) clock.post(pollMs, this)
        }
    }

    private var waiting = false
    private var startedAt = 0L
    private var lastChangeAt = 0L
    private var changes = 0
    /** Pauses between changes longer than [GAP_NOTED_MS], as "pause@at", for tuning [quietMs]. */
    private val pauses = mutableListOf<String>()

    /** How the wait went, for the log: "last change at 840 ms, 23 changes, pauses 180@420". */
    fun detail(): String {
        val last = if (changes == 0) "no changes" else "last change at ${lastChangeAt - startedAt} ms, $changes changes"
        return last + if (pauses.isEmpty()) "" else ", pauses " + pauses.joinToString(" ")
    }

    private fun noteChange() {
        val now = clock.now()
        val since = now - (if (changes == 0) startedAt else lastChangeAt)
        if (since >= GAP_NOTED_MS && changes > 0) pauses += "$since@${now - startedAt}"
        lastChangeAt = now
        changes++
    }

    /** This wait's cap: [maxWaitMs], unless [extendCap] raised it. */
    private var capMs = maxWaitMs

    /**
     * Lets this wait run up to [ms] in all, for a launch that's known to be slow: Android 10
     * starts an app up to about 5 s after Home, and the usual cap read the launcher instead
     * (valet_old_29). Called from [onSettled], which then
     * returns false; the next wait starts with the usual cap again.
     */
    fun extendCap(ms: Long) { if (ms > capMs) capMs = ms }

    private fun freshStart() {
        capMs = maxWaitMs
        deadlineAt = null
        startedAt = clock.now()
        lastChangeAt = startedAt
        changes = 0
        pauses.clear()
    }
    private var currentQuietMs = quietMs

    /** When this wait ends at the latest, whatever still changes ([settleWithin]); null: only the cap. */
    private var deadlineAt: Long? = null

    private val settle: Runnable = object : Runnable {
        override fun run() {
            val waited = clock.now() - startedAt
            // A deadline from [settleWithin] ends the wait like the cap: read it now, ready or not.
            // A page that hides its contents never reads as ready (Pixel 7).
            val pastDeadline = deadlineAt?.let { clock.now() >= it } == true
            val hitCap = waited >= capMs || pastDeadline
            waiting = false
            val ready = onSettled(waited, hitCap)
            // onSettled may have raised the cap ([extendCap]): then the wait goes on.
            if (!ready && !(waited >= capMs || pastDeadline)) {
                waiting = true // keep the original start time, so the cap still counts from it
                restartQuietTimer()
            } else if (!waiting) {
                stopPolling() // settled (a retry that started a new wait keeps its own polling)
            }
        }
    }

    /**
     * A new screen or window appeared: start waiting, or keep waiting.
     * [quietFor] can be longer than usual for one wait.
     */
    fun screenChanged(quietFor: Long = quietMs) {
        if (!waiting) {
            waiting = true
            freshStart()
            currentQuietMs = quietFor
        } else {
            currentQuietMs = maxOf(currentQuietMs, quietFor)
            noteChange()
        }
        restartQuietTimer()
    }

    /**
     * Valet just acted: start a fresh wait from now. [quietFor] can be longer than usual,
     * e.g. after typing into a search box, which waits a moment before it searches.
     */
    fun actionDone(quietFor: Long = quietMs, pollText: Boolean = false) {
        waiting = true
        freshStart()
        currentQuietMs = quietFor
        restartQuietTimer()
        stopPolling()
        if (pollText && textSteady != null) {
            polling = true
            clock.post(pollMs, poll)
        }
    }

    /**
     * End this wait within [ms] from now, even if the screen keeps changing: for a page Valet
     * opened itself, once its app is in front (a Wi-Fi page redraws for seconds while it scans,
     * but "the page is open" is all that's asked). Only shortens a wait that's under way.
     */
    fun settleWithin(ms: Long) {
        if (!waiting) return
        val at = clock.now() + ms
        if (deadlineAt?.let { it <= at } == true) return
        deadlineAt = at
        restartQuietTimer()
    }

    private fun stopPolling() {
        polling = false
        clock.cancel(poll)
    }

    /** Something on screen changed: if we're waiting, wait a little longer. */
    fun contentChanged() {
        if (!waiting) return
        noteChange()
        restartQuietTimer()
    }

    fun cancel() {
        clock.cancel(settle)
        stopPolling()
        waiting = false
    }

    private companion object {
        const val GAP_NOTED_MS = 100L
    }

    private fun restartQuietTimer() {
        clock.cancel(settle)
        val now = clock.now()
        val untilCap = capMs - (now - startedAt)
        val untilDeadline = deadlineAt?.let { it - now } ?: Long.MAX_VALUE
        clock.post(minOf(currentQuietMs, untilCap, untilDeadline).coerceAtLeast(0), settle)
    }
}
