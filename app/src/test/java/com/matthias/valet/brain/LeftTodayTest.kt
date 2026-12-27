// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The Brain screen's "N left today" from Saidia Cloud's last answer. */
class LeftTodayTest {

    private val lagos = ZoneId.of("Africa/Lagos") // UTC+1: the reset at midnight UTC is 1:00 local
    private val now = ZonedDateTime.of(2026, 12, 25, 18, 0, 0, 0, lagos)

    @Test
    fun `today's count, with when it resets in the phone's own time`() {
        val at = now.minusMinutes(5).toInstant().toEpochMilli()
        assertEquals("37 left today \u00b7 resets at 01:00 tonight", BrainSettings.leftLine(37, at, now, is24Hour = true))
        assertEquals("0 left today \u00b7 resets at 1:00 AM tonight", BrainSettings.leftLine(0, at, now, is24Hour = false))
    }

    @Test
    fun `a count from before the last reset says nothing`() {
        val yesterday = ZonedDateTime.of(2026, 12, 24, 23, 59, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertNull(BrainSettings.leftLine(5, yesterday, now, is24Hour = true))
    }
}
