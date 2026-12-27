// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "I'm 18 or older": exactly those words, asked until it's given, then never again. */
class AgeCheckTest {
    @Test
    fun `the tick says exactly the approved words`() {
        assertEquals("I\u2019m 18 or older", AgeCheck.LINE)
    }

    @Test
    fun `it's asked until a date is saved, then not again`() {
        assertTrue(AgeCheck.due(null))
        assertTrue(AgeCheck.due(""))
        assertFalse(AgeCheck.due("2026-12-27"))
    }
}
