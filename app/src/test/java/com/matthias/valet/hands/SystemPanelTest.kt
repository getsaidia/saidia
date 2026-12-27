// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPanelTest {
    private val statusBar = SystemPanel.Win(systemUi = true, system = true, focused = false, active = false, heightShare = 0.04f)
    private val launcher = SystemPanel.Win(systemUi = false, system = false, focused = true, active = true, heightShare = 1f)

    @Test
    fun `the shade is found when it has focus even if the app below is still active`() {
        // Pixel 6 emulator, Android 13: mCurrentFocus was the shade, the active window the launcher.
        val shade = SystemPanel.Win(systemUi = true, system = true, focused = true, active = false, heightShare = 1f)
        assertTrue(SystemPanel.inFront(listOf(statusBar, shade, launcher.copy(focused = false)), activePackage = "com.google.android.apps.nexuslauncher"))
    }

    @Test
    fun `an active System UI window is a panel`() {
        assertTrue(SystemPanel.inFront(listOf(statusBar), activePackage = SystemPanel.SYSTEM_UI))
    }

    @Test
    fun `the status bar alone is no panel`() {
        assertFalse(SystemPanel.inFront(listOf(statusBar.copy(focused = true), launcher), activePackage = "com.google.android.apps.nexuslauncher"))
        assertFalse(SystemPanel.inFront(listOf(statusBar, launcher), activePackage = null))
    }

    @Test
    fun `an app's own full-screen window is no panel`() {
        assertFalse(SystemPanel.inFront(listOf(launcher.copy(system = true)), activePackage = "com.android.settings"))
    }

    /** The Samsung A10s left the shade open after a task: a big focused system window whose root can't be read is the panel. */
    @Test
    fun `a big focused system window with no readable package is a panel`() {
        val shade = SystemPanel.Win(systemUi = false, system = true, focused = true, active = false, heightShare = 1f, packageKnown = false)
        assertTrue(SystemPanel.inFront(listOf(statusBar, shade, launcher.copy(focused = false)), activePackage = "com.sec.android.app.launcher"))
        // Unreadable but small (a strip), or not a system window: still no panel.
        assertFalse(SystemPanel.inFront(listOf(shade.copy(heightShare = 0.04f), launcher), activePackage = "com.sec.android.app.launcher"))
        assertFalse(SystemPanel.inFront(listOf(shade.copy(system = false)), activePackage = "com.sec.android.app.launcher"))
    }

    @Test
    fun `the log line for the windows has kinds and sizes only`() {
        val shade = SystemPanel.Win(systemUi = false, system = true, focused = true, active = false, heightShare = 1f, packageKnown = false)
        assertEquals("sysui/system/0.04, pkg?/system/focused/1.00, other/app/focused/active/1.00", listOf(statusBar, shade, launcher).joinToString(", "))
    }
}
