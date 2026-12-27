// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.ui.MicState
import com.matthias.valet.ui.micState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ListeningStatesTest {
    @Test
    fun `the mic level runs from 0 in silence to 1 for loud speech`() {
        assertEquals(0f, Mic.levelOf(-2f))
        assertEquals(1f, Mic.levelOf(12f))
        assertTrue(Mic.levelOf(4f) in 0.3f..0.6f)
    }

    @Test
    fun `listening shows first, then getting ready, thinking and speaking`() {
        assertEquals(MicState.Listening, micState(listening = true, starting = true, thinking = true, speaking = true))
        assertEquals(MicState.Starting, micState(listening = false, starting = true, thinking = false, speaking = true))
        assertEquals(MicState.Thinking, micState(listening = false, starting = false, thinking = true, speaking = true))
        assertEquals(MicState.Speaking, micState(listening = false, starting = false, thinking = false, speaking = true))
        assertEquals(MicState.Ready, micState(listening = false, starting = false, thinking = false, speaking = false))
    }

    @Test
    fun `the sounds are short sweeps that start and end silent, with no click`() {
        val s = Earcons.sweep(660.0, 990.0, 130)
        assertEquals(44_100 * 130 / 1000, s.size)
        assertEquals(0, s.first().toInt())
        assertTrue(abs(s.last().toInt()) < 200)
        assertTrue(s.maxOf { abs(it.toInt()) } in 10_000..16_000) // about half volume
    }
}

class CallStateTest {
    @Test
    fun `no listening while a call rings or is on`() {
        assertTrue(SpeechInput.inCallMode(android.media.AudioManager.MODE_IN_CALL))
        assertTrue(SpeechInput.inCallMode(android.media.AudioManager.MODE_IN_COMMUNICATION))
        assertTrue(SpeechInput.inCallMode(android.media.AudioManager.MODE_RINGTONE))
        assertTrue(SpeechInput.inCallMode(4)) // call screening
        org.junit.Assert.assertFalse(SpeechInput.inCallMode(android.media.AudioManager.MODE_NORMAL))
    }
}

class FollowUpWindowTest {
    @Test
    fun `only a test build uses the picked window, and only one of the three`() {
        org.junit.Assert.assertEquals(3_000L, Conversation.followUpMs(debug = true, picked = 3_000L))
        org.junit.Assert.assertEquals(8_000L, Conversation.followUpMs(debug = false, picked = 3_000L))
        org.junit.Assert.assertEquals(8_000L, Conversation.followUpMs(debug = true, picked = null))
        org.junit.Assert.assertEquals(8_000L, Conversation.followUpMs(debug = true, picked = 1_000L))
    }
}

class NeedsOnlineMemoryTest {
    @Test
    fun `needing online is remembered for a week, for the same language only`() {
        val now = 1_000_000_000_000L
        org.junit.Assert.assertTrue(SpeechChoice.stillNeedsOnline("en-GB|${now - 3600_000}", "en-GB", now))
        org.junit.Assert.assertFalse(SpeechChoice.stillNeedsOnline("en-GB|${now - 3600_000}", "fr-FR", now))
        org.junit.Assert.assertFalse(SpeechChoice.stillNeedsOnline("en-GB|${now - SpeechChoice.NEEDS_ONLINE_FOR_MS}", "en-GB", now))
        org.junit.Assert.assertFalse(SpeechChoice.stillNeedsOnline(null, "en-GB", now))
        org.junit.Assert.assertFalse(SpeechChoice.stillNeedsOnline("garbage", "en-GB", now))
    }

    @Test
    fun `the dial shortcut says the number is ready`() {
        val dial = org.json.JSONObject().put("action", "shortcut").put("name", "dial").put("number", "123")
        org.junit.Assert.assertEquals("The number's ready. Tap the green Call button", VoiceLines.forOutcome("pattern", dial))
    }
}
