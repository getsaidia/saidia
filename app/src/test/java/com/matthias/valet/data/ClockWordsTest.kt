// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import java.util.Locale

/** Clock times as the phone shows its own: its 24-hour setting, its English. */
class ClockWordsTest {
    @After fun reset() { ClockWords.is24 = { true }; ClockWords.locale = { Locale.getDefault() } }

    @Test
    fun `a 24-hour phone gets 16 52 and a 12-hour phone 4 52 pm`() {
        ClockWords.locale = { Locale.UK }
        ClockWords.is24 = { true }
        assertEquals("16:52", ClockWords.time(16, 52))
        assertEquals("06:30", ClockWords.time(6, 30))
        assertEquals("00:05", ClockWords.time(0, 5))
        ClockWords.is24 = { false }
        assertEquals("4:52 pm", ClockWords.time(16, 52))
        assertEquals("6:30 am", ClockWords.time(6, 30))
        assertEquals("12:05 am", ClockWords.time(0, 5))
        assertEquals("12:15 pm", ClockWords.time(LocalTime.of(12, 15)))
    }

    @Test
    fun `am and pm as the phone's English writes them, and English's for other languages`() {
        ClockWords.is24 = { false }
        ClockWords.locale = { Locale.US }
        assertEquals("4:52 PM", ClockWords.time(16, 52))
        ClockWords.locale = { Locale.forLanguageTag("sw-KE") }
        assertEquals("4:52 PM", ClockWords.time(16, 52))
        assertEquals("16:52", ClockWords.time(16, 52, h24 = true))
    }

    @Test
    fun `a setting Android won't give leaves the 24-hour form`() {
        ClockWords.is24 = { throw IllegalStateException("no context") }
        assertEquals("16:52", ClockWords.time(16, 52))
    }
}
