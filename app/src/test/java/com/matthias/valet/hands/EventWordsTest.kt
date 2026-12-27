// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.EventWords.Spec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class EventWordsTest {

    private fun p(s: String) = EventWords.parse(s)
    private fun at(h: Int, m: Int = 0) = h * 60 + m

    @Test
    fun `the request the model failed on the tablet`() {
        assertEquals(Spec("Saidia design session", "today", at(19), 60,
                "Joint review of the website and the app's whole flow, all ends"),
            p("Add a calendar event called Saidia design session, today from 7 pm to 8 pm, with the note: Joint review of the website and the app's whole flow, all ends"))
    }

    @Test
    fun `days, times and lengths said in other ways`() {
        assertEquals(Spec("Dentist", "friday", at(15), 60, null), p("add dentist to my calendar on Friday at 3"))
        assertEquals(Spec("Dentist", "friday", at(15), 60, null), p("put dentist in my calendar on friday at 3 pm"))
        assertEquals(Spec("Team call", "tomorrow", at(9, 30), 30, null), p("create an event called Team call tomorrow at 9:30 for 30 minutes"))
        assertEquals(Spec("Dinner", "today", at(19), 60, null), p("add an event called Dinner tonight at 7"))
        assertEquals(Spec("Lunch", null, at(13), 90, null), p("add an event Lunch at 1 for an hour and a half"))
        assertEquals(Spec("Workshop", "monday", at(11), 120, null), p("schedule an event called Workshop on Monday from 11 to 1 pm"))
        assertEquals(Spec("Review", "tomorrow", at(19), 60, null), p("add an event called Review from 19:00 to 20:00 tomorrow"))
        assertEquals(Spec("Meeting with Matthias", "tomorrow", at(15), 60, null), p("set up a meeting with Matthias tomorrow at 3"))
        assertEquals(Spec("Mum's birthday", "sunday", null, 60, null), p("add an event called Mum's birthday on Sunday"))
        assertEquals(Spec("Buy cake", null, null, 60, "the chocolate one and candles"),
            p("add an event called Buy cake, note: the chocolate one and candles"))
    }

    @Test
    fun `not a calendar event, or more than one thing, goes to the model`() {
        for (s in listOf("add Matthias to my contacts", "add milk to my shopping list", "book a table at 7", "schedule a call with Matthias",
                "add an event called Lunch and set a timer for 5 minutes", "add an event", "make a call", "add an event called ")) {
            assertNull(s, p(s))
        }
    }

    @Test
    fun `days become dates, and the line says when`() {
        val fri = LocalDate.of(2026, 12, 25) // a Friday
        assertEquals(fri, EventWords.date("today", fri))
        assertEquals(fri.plusDays(1), EventWords.date("tomorrow", fri))
        assertEquals(LocalDate.of(2027, 1, 1), EventWords.date("friday", fri)) // next week's
        assertEquals(LocalDate.of(2026, 12, 28), EventWords.date("monday", fri))
        assertEquals(LocalDateTime.of(2026, 12, 25, 19, 0), EventWords.begin(Action.AddEvent("x", "today", at(19)), fri))
        assertNull(EventWords.begin(Action.AddEvent("x", "sunday"), fri))
        assertEquals("on Sunday all day", EventWords.whenWords("sunday", null))
    }

    @Test
    fun `the line's time is as the phone shows times, 12-hour or 24-hour`() {
        try {
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.UK }
            com.matthias.valet.data.ClockWords.is24 = { false }
            assertEquals("today at 7:00 pm", EventWords.whenWords("today", at(19)))
            assertEquals("at 1:00 pm", EventWords.whenWords(null, at(13)))
            com.matthias.valet.data.ClockWords.is24 = { true }
            assertEquals("today at 19:00", EventWords.whenWords("today", at(19)))
            assertEquals("at 13:00", EventWords.whenWords(null, at(13)))
        } finally {
            com.matthias.valet.data.ClockWords.is24 = { true }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.getDefault() }
        }
    }
}
