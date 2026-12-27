// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each settings step is a short instruction with its verb, in the phone's own names. */
class AccessStepsTest {
    @Test
    fun `a Samsung's list is a row to tap, a Pixel's is a heading, and an unknown phone gets one sentence right either way`() {
        assertEquals(listOf("Tap \u201cInstalled apps\u201d.", "Tap \u201cSaidia\u201d.", "Turn on \u201cUse Saidia\u201d, the switch at the top.",
            "Android asks if you\u2019re sure. Tap \u201cAllow\u201d."), AccessSteps.turnOn("Installed apps"))
        assertEquals("Under \u201cDownloaded apps\u201d, tap \u201cSaidia\u201d.", AccessSteps.turnOn("Downloaded apps").first())
        assertEquals("Find \u201cSaidia\u201d, under \u201cDownloaded apps\u201d or \u201cInstalled apps\u201d, and tap it.", AccessSteps.turnOn(null).first())
        for (h in listOf("Installed apps", "Installed services", "Downloaded apps", "Downloaded services", null))
            assertTrue("$h", "switch" in AccessSteps.turnOn(h)[AccessSteps.switchRow(h)])
    }

    @Test
    fun `a direct download, the block first, then App info`() {
        assertEquals(listOf("Under \u201cDownloaded apps\u201d, tap \u201cSaidia\u201d. It looks greyed out; tap it anyway.",
            "Android shows a warning. Tap \u201cOK\u201d to close it, then come back here."), AccessSteps.seeBlock("Downloaded apps"))
        assertEquals("Tap \u201cAllow restricted settings\u201d.", AccessSteps.ALLOW[1])
        for (step in AccessSteps.turnOn(null) + AccessSteps.seeBlock(null) + AccessSteps.ALLOW) assertTrue(step, step.endsWith("."))
    }
}
