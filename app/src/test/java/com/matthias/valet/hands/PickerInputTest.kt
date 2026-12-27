// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerInputTest {

    @Test
    fun `a number picker's box is known by its parent or Android's id`() {
        assertTrue(PickerInput.isPickerInput("android.widget.NumberPicker", null))
        assertTrue(PickerInput.isPickerInput("androidx.picker.widget.SeslNumberPicker", null)) // Samsung
        assertTrue(PickerInput.isPickerInput("android.widget.LinearLayout", "android:id/numberpicker_input"))
        assertFalse(PickerInput.isPickerInput("android.widget.LinearLayout", "com.whatsapp:id/entry"))
        assertFalse(PickerInput.isPickerInput(null, null))
    }

    @Test
    fun `the wheel's value comes from the numbers beside it, not the box`() {
        // Samsung A10s, One UI 3.1: the box read "00, Minute" while the wheel showed 05 between 04 and 06.
        assertEquals(5, PickerInput.value(PickerInput.number("04"), PickerInput.number("06"), PickerInput.number("00, Minute")))
        assertEquals(0, PickerInput.value(59, 1, 33)) // a minute wheel wrapping round
        assertEquals(59, PickerInput.value(58, 0, null))
        assertEquals(1, PickerInput.value(12, 2, null)) // a 12-hour wheel wrapping
        assertEquals(7, PickerInput.value(6, null, null)) // at one end only one neighbour shows
        assertEquals(7, PickerInput.value(null, 8, null))
        assertEquals(3, PickerInput.value(null, null, 3)) // no neighbours: the box is all there is
        assertNull(PickerInput.value(null, null, null))
    }

    @Test
    fun `numbers are read from labels`() {
        assertEquals(5, PickerInput.number("05, Minute"))
        assertEquals(4, PickerInput.number("4"))
        assertNull(PickerInput.number("Minute"))
        assertNull(PickerInput.number(null))
    }

    @Test
    fun `a box's unit is its label without the number`() {
        assertEquals("Minute", PickerInput.unit("05, Minute"))
        assertEquals("Minute", PickerInput.unit("7, Minute"))
        assertEquals("Hour", PickerInput.unit("00, Hour"))
        assertEquals("", PickerInput.unit("12"))
        assertEquals("", PickerInput.unit(null))
    }
}
