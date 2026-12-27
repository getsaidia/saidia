// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** An alarm asked for, checked from Android's next alarm before and after. */
class AlarmCheckTest {
    private val now = LocalDateTime.of(2026, 12, 26, 16, 52)
    private fun at(h: Int, m: Int, day: Int = 26) = LocalDateTime.of(2026, 12, day, h, m)
    private val clock = "com.google.android.deskclock"
    private fun next(h: Int, m: Int, day: Int = 26, creator: String? = clock) = AlarmCheck.Next(at(h, m, day), creator)

    @Test
    fun `the asked time is due today, or tomorrow once it has passed`() {
        assertEquals(at(18, 50), AlarmCheck.due(18, 50, now))
        assertEquals(at(6, 30, 27), AlarmCheck.due(6, 30, now))
        assertEquals(at(16, 52, 27), AlarmCheck.due(16, 52, now))
    }

    @Test
    fun `the next alarm at the asked time is set, even one that was there before`() {
        assertTrue(AlarmCheck.isSet(18, 50, null, next(18, 50), now))
        assertTrue(AlarmCheck.isSet(18, 50, next(18, 50), next(18, 50), now))
        assertTrue(AlarmCheck.isSet(6, 30, null, next(6, 30, 27), now))
    }

    @Test
    fun `Xiaomi's next alarm an hour early counts, once it changed`() {
        // A Xiaomi tablet, HyperOS: 18:50 set, Android's next alarm 17:50.
        val xiaomi = "com.android.deskclock"
        assertTrue(AlarmCheck.isSet(18, 50, null, next(17, 50, creator = xiaomi), now))
        assertTrue(AlarmCheck.isSet(18, 50, next(7, 0, 27, xiaomi), next(17, 50, creator = xiaomi), now))
        assertTrue(AlarmCheck.isSet(18, 50, null, next(17, 50, creator = null), now)) // the window alone
        assertFalse(AlarmCheck.isSet(18, 50, next(17, 50), next(17, 50), now)) // unchanged: an older alarm
    }

    @Test
    fun `more than an hour early counts only from a clock app`() {
        assertTrue(AlarmCheck.isSet(18, 50, null, next(17, 49), now))
        assertFalse(AlarmCheck.isSet(18, 50, null, next(17, 49, creator = "com.example.reminders"), now))
        assertFalse(AlarmCheck.isSet(18, 50, null, next(17, 49, creator = null), now))
    }

    @Test
    fun `a later next alarm, none, or an earlier one unchanged isn't ours`() {
        assertFalse(AlarmCheck.isSet(18, 50, null, next(18, 51), now))
        assertFalse(AlarmCheck.isSet(18, 50, null, next(7, 0, 27), now))
        assertFalse(AlarmCheck.isSet(18, 50, null, null, now))
        assertFalse(AlarmCheck.isSet(18, 50, next(17, 30), next(17, 30), now))
    }

    @Test
    fun `Android's next alarm is known to be early only with Xiaomi's Clock on a Xiaomi phone`() {
        assertTrue(AlarmCheck.earlyOn("Xiaomi", "Redmi", "com.android.deskclock"))
        assertTrue(AlarmCheck.earlyOn("Xiaomi", "POCO", "com.android.deskclock"))
        assertFalse(AlarmCheck.earlyOn("Xiaomi", "Xiaomi", "com.google.android.deskclock"))
        assertFalse(AlarmCheck.earlyOn("Google", "google", "com.android.deskclock")) // the emulator's own Clock
        assertFalse(AlarmCheck.earlyOn("samsung", "samsung", "com.sec.android.app.clockpackage"))
        assertFalse(AlarmCheck.earlyOn("Xiaomi", "Redmi", null))
    }

    @Test
    fun `another app's next alarm is never ours, and isn't said as the next alarm`() {
        // The Redmi: a Calendar reminder held Android's next alarm.
        val calendar = "com.android.providers.calendar"
        assertFalse(AlarmCheck.isSet(18, 50, null, next(18, 50, creator = calendar), now))
        assertFalse(AlarmCheck.isSet(18, 50, null, next(18, 0, creator = calendar), now))
        assertTrue(AlarmCheck.unsure("Xiaomi", "Redmi", calendar))
        assertTrue(AlarmCheck.unsure("Google", "google", calendar))
        assertTrue(AlarmCheck.unsure("Xiaomi", "Redmi", "com.android.deskclock"))
        assertFalse(AlarmCheck.unsure("Google", "google", "com.google.android.deskclock"))
        assertFalse(AlarmCheck.unsure("samsung", "samsung", "com.sec.android.app.clockpackage"))
        assertFalse(AlarmCheck.unsure("Google", "google", null))
    }
}
