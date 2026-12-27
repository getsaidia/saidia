// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchWaitTest {
    private val afterHome = ValetAccessibilityService.LAUNCH_AFTER_HOME_MS
    private val usual = ValetAccessibilityService.LAUNCH_WAIT_MS

    @Test
    fun `a launch within 5 s of Valet's Home waits longer, on every Android`() {
        // API 29 emulator: open_app about 1 s after Home failed 2 times in 3 with a 3 s wait.
        assertEquals(afterHome, ValetAccessibilityService.launchWaitMs(1000))
        // Samsung A10s, Android 11: Settings showed 5.0 s after Home; the launch was 1.6 s after it.
        assertEquals(afterHome, ValetAccessibilityService.launchWaitMs(1600))
        assertEquals(afterHome, ValetAccessibilityService.launchWaitMs(0))
    }

    @Test
    fun `a launch long after Home, or with no Home, keeps the usual wait`() {
        assertEquals(usual, ValetAccessibilityService.launchWaitMs(5000))
        assertEquals(usual, ValetAccessibilityService.launchWaitMs(7000))
        assertEquals(usual, ValetAccessibilityService.launchWaitMs(Long.MAX_VALUE / 2))
        assertEquals(usual, ValetAccessibilityService.launchWaitMs(-1))
    }
}
