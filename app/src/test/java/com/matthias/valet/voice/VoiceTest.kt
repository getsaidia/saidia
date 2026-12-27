// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.speech.SpeechRecognizer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTest {

    @Test
    fun `which recogniser`() {
        assertEquals(SpeechChoice.Recogniser.ON_DEVICE, SpeechChoice.choose(34, onDeviceAvailable = true, anyAvailable = true))
        assertEquals(SpeechChoice.Recogniser.DEFAULT_ASK_FIRST, SpeechChoice.choose(34, onDeviceAvailable = false, anyAvailable = true))
        assertEquals(SpeechChoice.Recogniser.DEFAULT_ASK_FIRST, SpeechChoice.choose(30, onDeviceAvailable = true, anyAvailable = true))
        assertEquals(SpeechChoice.Recogniser.NONE, SpeechChoice.choose(34, onDeviceAvailable = false, anyAvailable = false))
        assertTrue(SpeechChoice.whyNotOnDevice(34, SpeechChoice.Recogniser.DEFAULT_ASK_FIRST).contains("may send your voice to Google"))
    }

    @Test
    fun `which language`() {
        assertEquals("en-NG", SpeechChoice.language("en-NG", emptyList())) // unknown before Android 13: ask for the phone's own
        assertEquals("en-NG", SpeechChoice.language("en-NG", listOf("en-NG", "en-US")))
        assertEquals("en-GB", SpeechChoice.language("en-NG", listOf("en-US", "en-GB")))
        assertEquals("en-US", SpeechChoice.language("en-NG", listOf("en-US")))
        assertEquals("fr-FR", SpeechChoice.language("fr-FR", listOf("en-US")))
    }

    @Test
    fun `errors in plain words`() {
        assertTrue(SpeechChoice.message(SpeechRecognizer.ERROR_NO_MATCH).startsWith("I didn't catch that"))
        assertTrue(SpeechChoice.message(SpeechChoice.ERROR_LANGUAGE_UNAVAILABLE).contains("isn't downloaded"))
        assertTrue(SpeechChoice.isRetryable(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertFalse(SpeechChoice.isRetryable(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
    }

    @Test
    fun `spoken lines are Valet's own words`() {
        assertEquals("Opened WhatsApp", VoiceLines.forOutcome("pattern", JSONObject("""{"action":"open_app","name":"WhatsApp"}""")))
        assertEquals("Timer set for 10 minutes",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"set_timer","seconds":600}""")))
        assertEquals("Alarm set for 06:30",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"set_alarm","hour":6,"minute":30}""")))
        assertEquals("Wi-Fi settings are open",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"settings_page","page":"wifi"}""")))
        assertEquals("The battery is at 68%.", VoiceLines.forOutcome("answer", answer = "The battery is at 68%."))
        assertEquals("Done", VoiceLines.forOutcome("done"))
        assertEquals("Done, but I couldn't check it", VoiceLines.forOutcome("done", checked = false))
        // A sent message says who, never the message (PRD "Voice out").
        assertEquals("Sent to Mummy",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"send_message","name":"Mummy","text":"I'm running late"}""")))
        assertEquals("Calling Mummy",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"call","number":"+234 800","contact":"Mummy"}""")))
        assertEquals("Calling Mum on WhatsApp",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"whatsapp_call","row":42,"contact":"Mum"}""")))
        assertEquals("Video calling Mum on WhatsApp",
            VoiceLines.forOutcome("pattern", JSONObject("""{"action":"shortcut","name":"whatsapp_call","row":42,"contact":"Mum","video":true}""")))
        assertEquals("Okay, I didn't do it", VoiceLines.forOutcome("declined"))
        // The model's own words (which may quote a message) are never spoken.
        assertEquals("I couldn't do that", VoiceLines.forOutcome("gave_up", answer = "Mum said: secret"))
        // The run's own reason, in Valet's words, instead of "the details are on screen".
        assertEquals("No contact is called \u201cMom\u201d, so nothing was done",
            VoiceLines.forOutcome("no_contact", reason = "No contact is called \u201cMom\u201d, so nothing was done."))
        assertEquals("I couldn't do that", VoiceLines.forOutcome("gave_up", reason = com.matthias.valet.brain.TaskLoop.COULDNT))
        assertFalse(VoiceLines.forOutcome("whatever").contains("on screen"))
        assertEquals("I couldn't do that", VoiceLines.forOutcome("error", answer = "Mum said: secret"))
        assertEquals("I couldn't do that", VoiceLines.forOutcome("loop_stop"))
        // Never "the model" aloud.
        for (e in listOf("brain_offline", "step_limit", "loop_stop", "false_done", "gave_up", "error"))
            assertFalse(e, VoiceLines.forOutcome(e).contains("model", ignoreCase = true))
        assertEquals("1 hour 30 minutes", VoiceLines.duration(5400))
        assertEquals("45 seconds", VoiceLines.duration(45))
    }

    @Test
    fun `the done line never quotes the model's answer`() {
        assertEquals("Done", VoiceLines.forOutcome("done", answer = "Jordan says: see you at 6", shown = true))
        assertEquals("Done", VoiceLines.forOutcome("done"))
        assertEquals("Done, but I couldn't check it", VoiceLines.forOutcome("done", checked = false))
        // A phone question's answer is Valet's own words (battery, time): it's said.
        assertEquals("Battery is at 67%", VoiceLines.forOutcome("answer", answer = "Battery is at 67%"))
    }
}
