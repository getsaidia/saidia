// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The data lines people see, and when Valet offers to try a run again with Gemini. */
class DataUseTest {

    @Test
    fun `bytes read as people say them`() {
        assertEquals("820 B", DataUsed.format(820))
        assertEquals("46 KB", DataUsed.format(46_200))
        assertEquals("1.3 MB", DataUsed.format(1_340_000))
        assertEquals("Data used: 152 KB (2 screenshots)", DataUsed(40_000, 112_000, 2, 130_000, true).line())
        assertEquals("Data used: 12 KB", DataUsed(10_000, 2_000, 0, 0, false).line())
    }

    @Test
    fun `the month against the limit`() {
        assertEquals("This month: 3.2 MB", MonthlyData.line(3_200_000, 0))
        assertEquals("This month: 3.2 MB of 50 MB", MonthlyData.line(3_200_000, 50))
        assertEquals("This month: 52.0 MB, over your 50 MB limit", MonthlyData.line(52_000_000, 50))
        assertEquals("2026-12", MonthlyData.month(java.time.LocalDate.of(2026, 12, 24)))
    }

    @Test
    fun `Gemini is offered only after a stuck or slow run on the phone`() {
        assertTrue(CloudOffer.shouldOffer(Brain.Where.PHONE, "loop_stop", 6, 80.0))
        assertTrue(CloudOffer.shouldOffer(Brain.Where.PHONE, "step_limit", 15, 200.0))
        assertTrue(CloudOffer.shouldOffer(Brain.Where.PHONE, "stopped", 3, 45.0))
        assertFalse(CloudOffer.shouldOffer(Brain.Where.PHONE, "stopped", 1, 8.0)) // stopped quickly: changed their mind
        assertFalse(CloudOffer.shouldOffer(Brain.Where.PHONE, "done", 4, 60.0))
        assertFalse(CloudOffer.shouldOffer(Brain.Where.PHONE, "pattern", 1, 1.0))
        assertFalse(CloudOffer.shouldOffer(Brain.Where.CLOUD, "loop_stop", 6, 30.0)) // already in the cloud
        assertFalse(CloudOffer.shouldOffer(Brain.Where.OWN_SERVER, "gave_up", 6, 30.0))
    }
}
