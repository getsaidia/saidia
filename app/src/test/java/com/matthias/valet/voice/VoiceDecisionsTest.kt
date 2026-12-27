// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.data.ClockWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voice side's decisions. */
class VoiceDecisionsTest {

    @Test
    fun `a 24-hour time is said as people say it`() {
        assertEquals("It's 6:27 pm.", ClockWords.spoken("It's 18:27."))
        assertEquals("Alarm set for 6:30 am", ClockWords.spoken("Alarm set for 06:30"))
        assertEquals("It's 12:05 am.", ClockWords.spoken("It's 00:05."))
        assertEquals("From 9:00 am to 5:15 pm", ClockWords.spoken("From 09:00 to 17:15"))
    }

    @Test
    fun `a 12-hour time, a duration and other numbers stay as they are`() {
        for (s in listOf("It's 6:27 pm.", "Alarm set for 10:30 AM", "Alarm set for 10:30 a.m.", "Alarm set for 11:45pm", "0:42 left",
            "10:30:15 left", "The battery is at 28%.", "16:9")) assertEquals(s, ClockWords.spoken(s))
    }

    @Test
    fun `woken by name, a miss listens once more and then ends, with nothing said`() {
        assertEquals(TalkTurn.Miss(null, again = true), TalkTurn.afterMiss(1, byName = true))
        assertEquals(TalkTurn.Miss(null, again = false), TalkTurn.afterMiss(2, byName = true))
    }

    @Test
    fun `after a tap, a miss is still said`() {
        assertEquals(TalkTurn.Miss(SpeechChoice.MISSED, again = true), TalkTurn.afterMiss(1, byName = false))
        assertEquals(TalkTurn.Miss(SpeechChoice.MISSED_TALK, again = false), TalkTurn.afterMiss(2, byName = false))
    }

    @Test
    fun `only Felix has a wake model`() {
        assertTrue(WakeWordSetting.hasModel("Felix"))
        assertTrue(WakeWordSetting.hasModel("felix "))
        assertFalse(WakeWordSetting.hasModel("Nia"))
    }

    @Test
    fun `the wake switch is titled with the name chosen`() {
        assertEquals(WakeWordSetting.TITLE, WakeWordSetting.title("Felix"))
        assertEquals("Listen for \u201cHey Nia\u201d", WakeWordSetting.title("Nia"))
    }

    @Test
    fun `a name of your own is one word that no request starts with`() {
        for (n in listOf("Nia", "No\u00eblle", "B\u00fcro", "Ìnès", " Max ")) assertNull(n, VoiceName.problem(n))
        for (n in listOf("", "N", "Jamie Robin", "R2D2", "Open", "call", "Hey", "a".repeat(21))) assertNotNull(n, VoiceName.problem(n))
        assertEquals("call Mum", VoiceName.strip("Hey Nia, call Mum", "Nia"))
        assertEquals("call Mum", VoiceName.strip("Nia call Mum", "Nia"))
    }

    @Test
    fun `another assistant's reply isn't a request`() {
        for (r in listOf("Alarm set for 6:30", "Okay, your alarm is set for 6:30", "Timer started", "OK, 10 minute timer started", "Your timer has been cancelled",
            "Here\u2019s what I found", "Here are some results", "I've set an alarm for 7", "Sorry, I didn't catch that"))
            assertTrue(r, TalkTurn.soundsLikeReply(r))
        for (r in listOf("Set an alarm for 6:30", "Alarm for 6:30", "Is my alarm set", "Was the timer started", "What time is my alarm set for", "What's my battery level", "Start a timer for one minute",
            "Cancel my alarm", "Turn on my 6:30 alarm", "Open the calculator", "Tell Mum I've started cooking", "Find the timer set on the cooker"))
            assertFalse(r, TalkTurn.soundsLikeReply(r))
    }

    @Test
    fun `a general card says what was heard first, but not when locked, long or about a person`() {
        val q = com.matthias.valet.hands.AskPerson.Question("switch the 06:30 alarm on", "changes one of your alarms", "Clock")
        val plain = "I need your OK: this changes one of your alarms, in Clock. Should I go ahead?"
        assertEquals("You said: Alarm set for 6:30. $plain", VoiceApproval.ask(q, heard = "Alarm set for 6:30.").line)
        assertEquals(plain, VoiceApproval.ask(q).line)
        assertEquals(plain, VoiceApproval.ask(q, heard = "word ".repeat(13)).line)
        assertFalse("You said" in VoiceApproval.ask(q, lock = VoiceApproval.Lock.LockedLater, heard = "Alarm set").line)
        val call = q.copy(readBack = com.matthias.valet.hands.ReadBack("Call", "Matthias", "Phone", number = "0800"))
        assertFalse("You said" in VoiceApproval.ask(call, heard = "call Matthias").line)
    }
}
