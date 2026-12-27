// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CloudFailureTest {

    @Test
    fun `no answer is offline without a connection and not responding with one`() {
        assertEquals(CloudFailure.OFFLINE, CloudFailure.of(Unreachable("no route"), online = false))
        assertEquals(CloudFailure.NOT_RESPONDING, CloudFailure.of(Unreachable("no route"), online = true))
        assertEquals(CloudFailure.NOT_RESPONDING, CloudFailure.of(BrainTimeout(15, "Valet Cloud"), online = true))
        assertEquals(CloudFailure.OFFLINE, CloudFailure.of(BrainTimeout(15, "Valet Cloud"), online = false))
    }

    @Test
    fun `the cloud's own refusals map to the PRD's cases or to none`() {
        assertEquals(CloudFailure.DAILY_LIMIT, CloudFailure.of(CloudProblem(GeminiErrors.Kind.QUOTA_DAY, "used up"), online = true))
        assertEquals(CloudFailure.NOT_RESPONDING, CloudFailure.of(CloudProblem(GeminiErrors.Kind.BUSY, "trouble"), online = true))
        assertEquals(CloudFailure.NOT_RESPONDING, CloudFailure.of(CloudProblem(GeminiErrors.Kind.QUOTA_MINUTE, "slow down"), online = true))
        assertEquals(CloudFailure.NOT_RESPONDING, CloudFailure.of(HttpFailed(503, "", "busy"), online = true))
        // The phone wouldn't fix these: no offer.
        assertNull(CloudFailure.of(CloudProblem(GeminiErrors.Kind.KEY, "bad key"), online = true))
        assertNull(CloudFailure.of(HttpFailed(400, "", "bad request"), online = true))
        assertNull(CloudFailure.of(CloudNotAgreed("not agreed"), online = true))
        assertNull(CloudFailure.of(BrainOffline("blocked"), online = true))
    }

    @Test
    fun `the phone is offered only when it can take the whole goal again`() {
        assertEquals("I'm offline. Shall I try it on the phone?",
            CloudFailure.offerFor(CloudFailure.OFFLINE, onPhone = false, mayRerun = true) { true })
        assertNull(CloudFailure.offerFor(CloudFailure.OFFLINE, onPhone = false, mayRerun = true) { false }) // no model, or can't run here
        assertNull(CloudFailure.offerFor(CloudFailure.DAILY_LIMIT, onPhone = false, mayRerun = false) { true }) // it sent or called something
        assertNull(CloudFailure.offerFor(CloudFailure.NOT_RESPONDING, onPhone = true, mayRerun = true) { true })
    }

    @Test
    fun `a quick step answers with no still-trying`() {
        val slow = AtomicInteger()
        StepDeadline(slowMs = 200, limitMs = 600).use { d ->
            assertEquals("ok", d.run("Valet Cloud", { slow.incrementAndGet() }) { "ok" })
        }
        assertEquals(0, slow.get())
    }

    @Test
    fun `a slow step says still trying once and still answers`() {
        val slow = AtomicInteger()
        StepDeadline(slowMs = 100, limitMs = 1000).use { d ->
            assertEquals("late", d.run("Valet Cloud", { slow.incrementAndGet() }) { Thread.sleep(300); "late" })
        }
        assertEquals(1, slow.get())
    }

    @Test
    fun `past the limit the step stops with a timeout`() {
        val slow = AtomicInteger()
        val started = System.nanoTime()
        StepDeadline(slowMs = 100, limitMs = 300).use { d ->
            try {
                d.run("Valet Cloud", { slow.incrementAndGet() }) { Thread.sleep(5_000); "never" }
                fail("no timeout")
            } catch (e: BrainTimeout) {
                assertTrue(e.message!!.contains("Valet Cloud"))
            }
        }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        assertEquals(1, slow.get())
    }

    @Test
    fun `the step's own failure comes through as it is`() {
        StepDeadline(slowMs = 100, limitMs = 300).use { d ->
            try {
                d.run("Valet Cloud", {}) { throw CloudProblem(GeminiErrors.Kind.QUOTA_DAY, "used up") }
                fail("no failure")
            } catch (e: CloudProblem) {
                assertEquals(GeminiErrors.Kind.QUOTA_DAY, e.kind)
            }
        }
    }

    private fun at(zone: String, hour: Int, minute: Int = 0) =
        java.time.ZonedDateTime.of(2026, 12, 25, hour, minute, 0, 0, java.time.ZoneId.of(zone))

    @Test
    fun `Valet Cloud's reset is said in the phone's own time and clock format`() {
        // Lagos (UTC+1) in the afternoon: midnight UTC is 1:00 in the small hours.
        assertEquals("You've used today's cloud limit. It resets at 01:00 tonight.", CloudFailure.capLine(at("Africa/Lagos", 15), is24Hour = true))
        assertEquals("You've used today's cloud limit. It resets at 1:00 AM tonight.", CloudFailure.capLine(at("Africa/Lagos", 15), is24Hour = false))
        // New York (UTC-5) in the morning: 19:00 the same evening.
        assertEquals("7:00 PM tonight", CloudFailure.resetWhen(at("America/New_York", 10), java.time.ZoneOffset.UTC, is24Hour = false))
        // Kiribati (UTC+14): 14:00 the same day.
        assertEquals("14:00 today", CloudFailure.resetWhen(at("Pacific/Kiritimati", 10), java.time.ZoneOffset.UTC, is24Hour = true))
        // Tokyo (UTC+9) in the evening: 9:00 the next morning.
        assertEquals("09:00 tomorrow", CloudFailure.resetWhen(at("Asia/Tokyo", 20), java.time.ZoneOffset.UTC, is24Hour = true))
        // Tokyo just after midnight UTC (9:30): the next reset is the next day's.
        assertEquals("09:00 tomorrow", CloudFailure.resetWhen(at("Asia/Tokyo", 9, 30), java.time.ZoneOffset.UTC, is24Hour = true))
    }

    @Test
    fun `Gemini's own cap resets at midnight Pacific, said in the phone's time`() {
        // Midnight in Los Angeles on 26 Dec (UTC-8) is 9:00 in Lagos.
        assertEquals("You've used today's Gemini limit for your key. It resets at 09:00 tomorrow.",
            CloudFailure.capLine(at("Africa/Lagos", 15), is24Hour = true, gemini = true))
    }

    @Test
    fun `still trying comes at 7 s, the stop at 15 s`() {
        assertEquals(7_000L, StepDeadline.SLOW_MS)
        assertEquals(15_000L, StepDeadline.LIMIT_MS)
    }

    @Test
    fun `everyone's limit isn't the phone's own`() {
        // A tester was told "You've used today's cloud limit" when the shared 450 ran out.
        val everyone = CloudProblem(GeminiErrors.Kind.QUOTA_DAY, "x", code = "429 relay VALET_BUSY_TODAY")
        val mine = CloudProblem(GeminiErrors.Kind.QUOTA_DAY, "x", code = "429 relay VALET_DAILY_CAP")
        assertEquals(CloudFailure.EVERYONE_LIMIT, CloudFailure.of(everyone, online = true))
        assertEquals(CloudFailure.DAILY_LIMIT, CloudFailure.of(mine, online = true))
        assertEquals(CloudFailure.DAILY_LIMIT, CloudFailure.of(CloudProblem(GeminiErrors.Kind.QUOTA_DAY, "x"), online = true))
        assertEquals("Saidia Cloud has reached today's limit for everyone. Shall I try it on the phone?",
            CloudFailure.offer(CloudFailure.EVERYONE_LIMIT))
        val evening = java.time.ZonedDateTime.of(2026, 12, 25, 20, 0, 0, 0, java.time.ZoneId.of("Africa/Lagos"))
        assertEquals("Saidia Cloud has reached today's limit for everyone. It resets at 01:00 tonight.",
            CloudFailure.everyoneLine(evening, is24Hour = true))
        assertTrue(CloudFailure.isLimit(CloudFailure.EVERYONE_LIMIT))
        assertTrue(CloudFailure.isLimit(CloudFailure.DAILY_LIMIT))
        assertFalse(CloudFailure.isLimit(CloudFailure.NOT_RESPONDING))
    }
}
