// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.data.RunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "You said: …" over the bubble's asking and ending cards, so a mishearing shows. */
class BubbleHeardTest {

    @Test
    fun `shown while Saidia asks and at the ending`() {
        val said = "You said: \u201cAlarm set for 6:30\u201d"
        assertEquals(said, Bubble.heardLine(Bubble.Asking("Should I turn on the 6:30 alarm?", 0), "Alarm set for 6:30"))
        assertEquals(said, Bubble.heardLine(Bubble.Working(2, "tapping", 0, 0), "Alarm set for 6:30", card = "This changes one of your alarms"))
        assertEquals(said, Bubble.heardLine(Bubble.Ended(RunStatus.Stopped, "Stopped by you.", 9), " Alarm set for 6:30 "))
    }

    @Test
    fun `not on a typed task, the working pill or an answer`() {
        assertNull(Bubble.heardLine(Bubble.Asking("Which one?", 0), null))
        assertNull(Bubble.heardLine(Bubble.Asking("Which one?", 0), "  "))
        assertNull(Bubble.heardLine(Bubble.Working(1, "opening Clock", 0, 0), "Open Clock"))
        assertNull(Bubble.heardLine(Bubble.Ended(RunStatus.Done, "", 3, answer = "It's 19:40"), "What time is it"))
    }

    @Test
    fun `a long request is cut short`() {
        val line = Bubble.heardLine(Bubble.Asking("OK?", 0), "a".repeat(200))!!
        assertEquals(Bubble.YOU_SAID.length + 2 + 80 + 2, line.length)
    }
}
