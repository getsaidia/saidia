// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenSettlerTest {

    /** A pretend clock: tasks run only when the test moves time forward. */
    private class FakeClock : ScreenSettler.Clock {
        var time = 0L
        private val tasks = mutableListOf<Pair<Long, Runnable>>()
        override fun now() = time
        override fun post(delayMs: Long, task: Runnable) { tasks += (time + delayMs) to task }
        override fun cancel(task: Runnable) { tasks.removeAll { it.second === task } }
        fun advance(ms: Long) {
            val end = time + ms
            while (true) {
                val next = tasks.filter { it.first <= end }.minByOrNull { it.first } ?: break
                tasks.remove(next)
                time = next.first
                next.second.run()
            }
            time = end
        }
    }

    private val clock = FakeClock()
    private val settled = mutableListOf<Pair<Long, Boolean>>() // (waited, hitCap)
    private var readyAfter = 0L
    private val settler = ScreenSettler(clock) { waited, hitCap ->
        val ready = clock.time >= readyAfter
        if (ready || hitCap) settled += waited to hitCap
        ready
    }

    @Test
    fun `a new screen settles after the quiet time`() {
        settler.screenChanged()
        clock.advance(299)
        assertEquals(emptyList<Pair<Long, Boolean>>(), settled)
        clock.advance(1)
        assertEquals(listOf(300L to false), settled)
    }

    @Test
    fun `changing content keeps it waiting`() {
        settler.screenChanged()
        clock.advance(200); settler.contentChanged()
        clock.advance(200); settler.contentChanged()
        clock.advance(300)
        assertEquals(listOf(700L to false), settled)
    }

    @Test
    fun `a screen that never stops changing is read at the cap`() {
        settler.screenChanged()
        repeat(40) { clock.advance(100); settler.contentChanged() }
        assertEquals(listOf(3000L to true), settled)
    }

    @Test
    fun `after an action it settles after the quiet time, with no fixed minimum`() {
        settler.actionDone()
        clock.advance(300)
        assertEquals(listOf(300L to false), settled)
    }

    @Test
    fun `after an action the wait counts from the action`() {
        // An earlier wait was already running when Valet acted: the cap must not arrive early.
        settler.screenChanged()
        repeat(28) { clock.advance(100); settler.contentChanged() } // 2.8 s in, still changing
        settler.actionDone()
        clock.advance(300)
        assertEquals(listOf(300L to false), settled)
    }

    @Test
    fun `a screen that still shows the old state is read again until it changes`() {
        // The service says "not ready" while the screen looks unchanged: reads every 300 ms.
        readyAfter = 800
        settler.actionDone()
        clock.advance(2000)
        assertEquals(listOf(900L to false), settled)
    }

    @Test
    fun `a longer quiet time after typing still applies`() {
        settler.actionDone(quietFor = 1000)
        clock.advance(999)
        assertEquals(emptyList<Pair<Long, Boolean>>(), settled)
        clock.advance(1)
        assertEquals(listOf(1000L to false), settled)
    }


    // ----- settling on steady text (option B) -----

    private var text = "A"
    private var lastPolled: String? = null
    private val polled = ScreenSettler(clock, textSteady = {
        val steady = text == lastPolled
        lastPolled = text
        steady
    }) { waited, hitCap ->
        val ready = clock.time >= readyAfter
        if (ready || hitCap) settled += waited to hitCap
        ready
    }

    @Test
    fun `steady text ends the wait while things still move`() {
        polled.actionDone(pollText = true)
        // An animation keeps sending changes, but the text is final from the start.
        repeat(10) { clock.advance(100); polled.contentChanged() }
        assertEquals(listOf(300L to false), settled) // two polls 150 ms apart, not 1 s of quiet
    }

    @Test
    fun `changing text keeps the wait going until it stops`() {
        polled.actionDone(pollText = true)
        clock.advance(100); text = "B"
        clock.advance(100); polled.contentChanged(); text = "C"
        clock.advance(100); polled.contentChanged()
        clock.advance(100); polled.contentChanged()
        assertEquals(emptyList<Pair<Long, Boolean>>(), settled)
        clock.advance(300)
        assertEquals(1, settled.size)
    }

    @Test
    fun `without pollText it waits for quiet as before`() {
        polled.actionDone()
        repeat(5) { clock.advance(100); polled.contentChanged() }
        assertEquals(emptyList<Pair<Long, Boolean>>(), settled)
        clock.advance(300)
        assertEquals(listOf(800L to false), settled)
    }

    @Test
    fun `a screen not ready yet keeps polling until it is`() {
        readyAfter = 700
        polled.actionDone(pollText = true)
        repeat(10) { clock.advance(100); polled.contentChanged() }
        assertEquals(750L, settled.first().first)
    }

    @Test
    fun `a page Valet opened is read soon after it arrives, though it keeps changing`() {
        readyAfter = 500            // until the page arrives, the screen still shows Valet's own (not ready)
        settler.actionDone()
        clock.advance(500)          // the page comes to the front
        settler.screenChanged()
        settler.settleWithin(400)
        repeat(6) { clock.advance(100); settler.contentChanged() } // a Wi-Fi list redrawing as it scans
        assertEquals(listOf(900L to true), settled) // by the deadline, like the cap
    }

    @Test
    fun `settleWithin does nothing when no wait is under way, and a new action starts without it`() {
        settler.settleWithin(100)
        clock.advance(1000)
        assertEquals(emptyList<Pair<Long, Boolean>>(), settled)
        settler.actionDone()
        settler.settleWithin(50)
        clock.advance(50)
        settler.actionDone()          // a fresh wait: the earlier deadline is gone
        clock.advance(299)
        assertEquals(listOf(50L to true), settled)
        clock.advance(1)
        assertEquals(listOf(50L to true, 300L to false), settled)
    }

    @Test
    fun `a page that never reads as ready is still read at the deadline`() {
        readyAfter = Long.MAX_VALUE // a hidden page: never ready
        settler.actionDone()
        clock.advance(500)
        settler.screenChanged()
        settler.settleWithin(400)
        clock.advance(400)
        assertEquals(listOf(900L to true), settled)
    }

    @Test
    fun `a wait whose cap is raised at the cap goes on until the new cap`() {
        val calls = mutableListOf<Pair<Long, Boolean>>()
        lateinit var slow: ScreenSettler
        var extended = false
        slow = ScreenSettler(clock) { waited, hitCap ->
            calls += waited to hitCap
            // At the usual cap the app isn't up yet: allow 6 s for this one wait.
            if (hitCap && !extended) { extended = true; slow.extendCap(6000); false } else clock.time >= 5000
        }
        slow.screenChanged()
        // A screen that keeps changing (the launcher animating) never goes quiet.
        repeat(40) { clock.advance(200); slow.contentChanged() }
        assertEquals(3000L to true, calls.first { it.second })
        assertEquals(6000L to true, calls.last())
        // The next wait has the usual cap again.
        calls.clear()
        slow.screenChanged()
        repeat(20) { clock.advance(200); slow.contentChanged() }
        assertEquals(3000L to true, calls.last())
    }
}
