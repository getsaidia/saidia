// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowMotionTest {

    private val screen = Box(0, 0, 2560, 1600)
    private fun app(box: Box) = CapturedWindow("Settings", WindowKind.App, "com.android.settings", box, true, ScreenNode(className = "View", box = box))

    @Test
    fun `panes growing out of the icon are floating, full panes are not`() {
        // Seen on the tablet mid-animation, then at full size.
        val growing = listOf(app(Box(267, 167, 944, 1433)), app(Box(944, 167, 2293, 1433)))
        val full = listOf(app(Box(0, 0, 860, 1600)), app(Box(860, 0, 2560, 1600)))
        assertEquals(2, WindowMotion.floating(growing, screen).size)
        assertEquals(emptyList<Box>(), WindowMotion.floating(full, screen))
    }

    @Test
    fun `a window that moved is moving, one that stayed put is not`() {
        val a = listOf(Box(267, 167, 944, 1433))
        val b = listOf(Box(200, 120, 900, 1500))
        assertTrue(WindowMotion.moving(b, a))
        assertFalse(WindowMotion.moving(a, a)) // a real dialog, read twice
        assertTrue(WindowMotion.moving(a, null)) // first sight: read once more to be sure
        assertFalse(WindowMotion.moving(emptyList(), a)) // nothing floating: nothing to wait for
    }

    @Test
    fun `system windows and empty windows don't count`() {
        val bar = CapturedWindow(null, WindowKind.System, "com.android.systemui", Box(93, 30, 313, 64), false, ScreenNode(className = "View", box = Box(93, 30, 313, 64)))
        val empty = CapturedWindow(null, WindowKind.App, "x", Box(500, 500, 900, 900), false, null)
        assertEquals(emptyList<Box>(), WindowMotion.floating(listOf(bar, empty), screen))
    }

    @Test
    fun `panes paused mid-animation are a shrunken screen, a real dialog is not`() {
        // Seen on the tablet: the panes held this size for over 300 ms without moving.
        val paused = listOf(Box(267, 167, 944, 1433), Box(944, 167, 2293, 1433))
        assertTrue(WindowMotion.shrunkenScreen(paused, screen))
        assertTrue(WindowMotion.shrunkenScreen(listOf(Box(424, 265, 2136, 1335)), screen)) // an earlier frame
        assertFalse(WindowMotion.shrunkenScreen(listOf(Box(780, 500, 1780, 1100)), screen)) // a 1000x600 dialog
        assertFalse(WindowMotion.shrunkenScreen(listOf(Box(1100, 1300, 1580, 1570)), screen)) // a floating video, 16:9
        assertFalse(WindowMotion.shrunkenScreen(emptyList(), screen))
    }

    @Test
    fun `a floating video doesn't count`() {
        val video = app(Box(1100, 1300, 1580, 1570)).copy(pip = true)
        val opening = listOf(app(Box(267, 167, 944, 1433)), app(Box(944, 167, 2293, 1433)))
        val floating = WindowMotion.floating(opening + video, screen)
        assertEquals(2, floating.size)
        assertTrue(WindowMotion.shrunkenScreen(floating, screen))
    }
}
