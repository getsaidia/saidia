// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.ScreenCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a step carries a screenshot, how it's shrunk, and what counts as a blacked-out screen. */
class ScreenshotRuleTest {

    private val full = "App: Settings\n[1] list (scrollable: down)\n[2] item \"Display\"\n[3] switch \"Wi-Fi\" (off)\n[4] item \"Sound\""

    @Test
    fun `a full screen going well gets text only`() {
        assertNull(ScreenshotRule.why(full, listOf("tap [2] item \"Display\" -> ok; now in Settings"), null, 0))
        assertNull(ScreenshotRule.why(full, emptyList(), "Saidia: 5 steps left.", 0)) // a step count isn't being stuck
    }

    @Test
    fun `a nearly empty text list gets a screenshot`() {
        assertEquals("only 1 element in the text", ScreenshotRule.why("App: Game\n[1] button \"Pause\"", emptyList(), null, 0))
        assertEquals("only 0 elements in the text", ScreenshotRule.why("App: Maps\n(nothing to act on)", emptyList(), null, 0))
        assertEquals("no screen text", ScreenshotRule.why("", emptyList(), null, 0))
    }

    @Test
    fun `being stuck gets a screenshot`() {
        assertTrue(ScreenshotRule.why(full, emptyList(), "Saidia: the last 2 actions failed. Look for another way.", 0)!!.startsWith("stuck"))
        assertTrue(ScreenshotRule.why(full, emptyList(), "Saidia: stuck for 3 steps. If the goal can't be reached, reply done with goal_met false and say why.", 0)!!.startsWith("stuck"))
        assertEquals("the last action changed nothing",
            ScreenshotRule.why(full, listOf("tap [4] item \"Sound\" -> ok, but nothing changed on screen"), null, 0))
        assertEquals("the last two actions failed", ScreenshotRule.why(full,
            listOf("tap [9] -> failed: no element 9", "(invalid reply) -> failed: not JSON"), null, 0))
    }

    @Test
    fun `no more than the cap a task`() {
        assertNull(ScreenshotRule.why("", emptyList(), null, ScreenshotRule.MAX_PER_TASK))
        assertEquals("no screen text", ScreenshotRule.why("", emptyList(), null, ScreenshotRule.MAX_PER_TASK - 1))
    }

    @Test
    fun `screenshots are shrunk to 1024 on the longer side`() {
        assertEquals(461 to 1024, ScreenCapture.fit(1080, 2400))
        assertEquals(1024 to 640, ScreenCapture.fit(2560, 1600))
        assertEquals(800 to 600, ScreenCapture.fit(800, 600))
    }

    @Test
    fun `a blacked-out screen is told from a dark one`() {
        assertTrue(ScreenCapture.mostlyBlack(IntArray(10_000) { 0xFF000000.toInt() }))
        // Dark mode: black, with 5% white text.
        assertFalse(ScreenCapture.mostlyBlack(IntArray(10_000) { if (it % 20 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }))
        assertFalse(ScreenCapture.mostlyBlack(IntArray(10_000) { 0xFF202124.toInt() }))
    }
}
