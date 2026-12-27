// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTest {

    @Test
    fun `numbers in digits and words`() {
        assertEquals(10, Spoken.number("10"))
        assertEquals(10, Spoken.number("ten"))
        assertEquals(45, Spoken.number("forty five"))
        assertEquals(45, Spoken.number("Forty-Five"))
        assertEquals(17, Spoken.number("seventeen"))
        assertNull(Spoken.number("twenty twelve"))
        assertNull(Spoken.number("lots"))
    }

    @Test
    fun durations() {
        assertEquals(600, Spoken.duration("10 minutes"))
        assertEquals(600, Spoken.duration("ten minute"))
        assertEquals(60, Spoken.duration("a minute"))
        assertEquals(3600, Spoken.duration("an hour"))
        assertEquals(5400, Spoken.duration("1 hour and 30 minutes"))
        assertEquals(5400, Spoken.duration("one and a half hours"))
        assertEquals(5400, Spoken.duration("1.5 hours"))
        assertEquals(1020, Spoken.duration("seventeen minutes"))
        assertEquals(3725, Spoken.duration("1 hour, 2 minutes and 5 seconds"))
        assertNull(Spoken.duration("10"))
        assertNull(Spoken.duration("10 minutes and open WhatsApp"))
        assertNull(Spoken.duration("some minutes"))
    }

    @Test
    fun `clock times`() {
        assertEquals(Spoken.Clock(6, 30, false, null), Spoken.clock("6:30"))
        assertEquals(Spoken.Clock(6, 30, false, "am"), Spoken.clock("6:30 a.m."))
        assertEquals(Spoken.Clock(6, 30, false, "pm"), Spoken.clock("6:30PM"))
        assertEquals(Spoken.Clock(6, 0, true, null), Spoken.clock("6"))
        assertEquals(Spoken.Clock(6, 0, true, null), Spoken.clock("six o'clock"))
        assertEquals(Spoken.Clock(6, 5, false, null), Spoken.clock("six oh five"))
        assertEquals(Spoken.Clock(6, 15, false, null), Spoken.clock("a quarter past six"))
        assertEquals(Spoken.Clock(6, 40, false, null), Spoken.clock("twenty to seven"))
        assertEquals(Spoken.Clock(12, 45, false, null), Spoken.clock("quarter to one"))
        assertEquals(Spoken.Clock(6, 30, false, null), Spoken.clock("half six"))
        assertEquals(Spoken.Clock(18, 0, false, null), Spoken.clock("1800"))
        assertNull(Spoken.clock("13 pm"))
        assertNull(Spoken.clock("6:75"))
        assertNull(Spoken.clock("6 pm in the morning"))
        assertNull(Spoken.clock("soon"))
    }

    @Test
    fun `app names by their letters`() {
        assertEquals("whatsapp", Spoken.squash("What's App"))
        assertEquals(Spoken.squash("WhatsApp"), Spoken.squash("whats app"))
        assertTrue(Spoken.sameApp("WhatsApp", "whats app"))
        assertTrue(Spoken.sameApp("WhatsApp", "What's")) // "open What's App": the router dropped the last "App"
        assertTrue(Spoken.sameApp("YouTube", "You Tube"))
        assertFalse(Spoken.sameApp("WhatsApp Business", "What's"))
        assertFalse(Spoken.sameApp("Maps", "M"))
    }
}
