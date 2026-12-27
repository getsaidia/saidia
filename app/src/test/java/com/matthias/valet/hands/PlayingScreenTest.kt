// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayingScreenTest {
    @Test
    fun `the player's own control says whether it plays`() {
        assertEquals(true, PlayingScreen.of("App: YouTube\n[1] image \"Video player\"\n[10] button \"Pause video\""))
        assertEquals(true, PlayingScreen.of("[4] button \"Pause\""))
        assertEquals(false, PlayingScreen.of("App: YouTube\n[10] button \"Play video\"\n[11] button \"Next video\""))
        assertEquals(null, PlayingScreen.of("App: YouTube\n[1] image \"Video player\""))
        assertEquals(null, PlayingScreen.of("[3] button \"Pause video\" (disabled)"))
        assertEquals(null, PlayingScreen.of("[3] text \"Pause\""))
        assertEquals(null, PlayingScreen.of(null))
    }
}
