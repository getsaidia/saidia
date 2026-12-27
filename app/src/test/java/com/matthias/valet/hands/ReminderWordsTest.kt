// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.ReminderWords.Reminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class ReminderWordsTest {
    /** Sunday 27 December 2026, 3 pm. */
    private val now = LocalDateTime.of(2026, 12, 27, 15, 0)
    private fun p(s: String, at: LocalDateTime = now) = ReminderWords.parse(s, at)

    @Test
    fun `in a while is a labelled timer, what first or last`() {
        assertEquals(Reminder.Timer(1200, "Check the oven"), p("remind me to check the oven in 20 minutes"))
        assertEquals(Reminder.Timer(1200, "Check the oven"), p("remind me in 20 minutes to check the oven"))
        assertEquals(Reminder.Timer(3600, "The meeting"), p("remind me about the meeting in an hour"))
        assertNull(p("remind me to rest in 30 hours"))
    }

    @Test
    fun `a time is an alarm at the next such time`() {
        // No am or pm: at 3 pm, 6 is 6 pm; at 5 am, 6 is 6 am.
        assertEquals(Reminder.Alarm(18, 0, "Call Mum"), p("remind me to call Mum at 6"))
        assertEquals(Reminder.Alarm(6, 0, "Call Mum"), p("remind me to call Mum at 6", now.withHour(5)))
        assertEquals(Reminder.Alarm(18, 0, "Call Mum"), p("remind me at 6 to call Mum"))
        assertEquals(Reminder.Alarm(6, 30, "Take my pills"), p("remind me to take my pills at 6:30 am"))
        assertEquals(Reminder.Alarm(19, 0, "Call Matthias"), p("remind me to call Matthias tonight at 7"))
        assertEquals(Reminder.Alarm(19, 0, "Call Matthias"), p("remind me to call Matthias at 7 tonight"))
        // "at" inside what: the time is the last that reads as one.
        assertEquals(Reminder.Alarm(15, 30, "Pick up the kids at school"), p("remind me to pick up the kids at school at 3:30"))
        // Gone today at 9 am: the next 9 am is tomorrow's, which an alarm does.
        assertEquals(Reminder.Alarm(9, 0, "Take the bins out"), p("remind me to take the bins out tomorrow at 9 am"))
    }

    @Test
    fun `another day, or tomorrow before its time has come today, is a calendar event`() {
        assertEquals(Reminder.Event("tomorrow", 21 * 60, "Call Gift"), p("remind me to call Gift tomorrow at 9 pm"))
        // Another day with no am or pm: 9 is 9 am, 3 is 3 pm. At 8 am, tomorrow's 9 am isn't the alarm's next ring.
        assertEquals(Reminder.Event("tomorrow", 9 * 60, "Call Gift"), p("remind me to call Gift tomorrow at 9", now.withHour(8)))
        assertEquals(Reminder.Alarm(9, 0, "Call Gift"), p("remind me to call Gift tomorrow at 9"))
        assertEquals(Reminder.Event("friday", 15 * 60, "Dentist"), p("remind me about the dentist on Friday at 3 pm")?.let {
            (it as Reminder.Event).copy(label = it.label.removePrefix("The ").replaceFirstChar { c -> c.uppercaseChar() }) })
    }

    @Test
    fun `no time, no what, or not a reminder is null`() {
        assertNull(p("remind me to call Mum"))
        assertNull(p("remind me at 6"))
        assertNull(p("set a timer for 5 minutes"))
        assertNull(p("remind me to call in sick"))
    }
}
