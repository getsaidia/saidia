// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenOnTest {
    private val early = SpeechChoice.EARLY_MS

    @Test
    fun `a held mic listens on whatever the recogniser does, until let go`() {
        // The Samsung: empty results 0.9 s after the mic opened, the person still holding.
        assertTrue(SpeechChoice.listenOn(held = true, words = false, sinceOpenMs = 900, keepOpenMs = early, restarts = 0))
        // A pause mid-sentence: the words so far are kept, and it listens on.
        assertTrue(SpeechChoice.listenOn(held = true, words = true, sinceOpenMs = 6_000, keepOpenMs = early, restarts = 3))
    }

    @Test
    fun `a tap listens past an early end with no words, not past the person's silence`() {
        assertTrue(SpeechChoice.listenOn(held = false, words = false, sinceOpenMs = 900, keepOpenMs = early, restarts = 0))
        assertFalse(SpeechChoice.listenOn(held = false, words = false, sinceOpenMs = 5_500, keepOpenMs = early, restarts = 1))
        // Words heard: that's the person's request, done.
        assertFalse(SpeechChoice.listenOn(held = false, words = true, sinceOpenMs = 900, keepOpenMs = early, restarts = 0))
    }

    @Test
    fun `the practice card's answer is listened for longer`() {
        assertTrue(SpeechChoice.listenOn(held = false, words = false, sinceOpenMs = 5_500, keepOpenMs = SpeechChoice.ANSWER_MS, restarts = 1))
        assertFalse(SpeechChoice.listenOn(held = false, words = false, sinceOpenMs = 10_500, keepOpenMs = SpeechChoice.ANSWER_MS, restarts = 2))
    }

    @Test
    fun `a recogniser that keeps failing can't loop, held or not`() {
        assertFalse(SpeechChoice.listenOn(held = true, words = false, sinceOpenMs = 100, keepOpenMs = early, restarts = SpeechChoice.MAX_RESTARTS))
    }

    @Test
    fun `an end before the mic ever opened is not listened past unless held`() {
        // No ready yet: the time since it opened is unknown, passed as negative.
        assertFalse(SpeechChoice.listenOn(held = false, words = false, sinceOpenMs = -1, keepOpenMs = early, restarts = 0))
    }

    @Test
    fun `a held listen's parts join into one request`() {
        assertEquals("send Hi to myself", SpeechChoice.joinHeard("send Hi", " to myself "))
        assertEquals("send Hi", SpeechChoice.joinHeard("send Hi", ""))
        assertEquals("to myself", SpeechChoice.joinHeard("", "to myself"))
        assertEquals("", SpeechChoice.joinHeard("", " "))
    }

    @Test
    fun `a sentence that stops mid-phrase waits a moment for the rest`() {
        // A Xiaomi tablet, on-device en-GB: the pause before the name ended the listen.
        for (t in listOf("Can you play my", "Can you call", "send a message to", "Felix, can you", "open the", "tell me"))
            assertTrue(t, SpeechChoice.soundsUnfinished(t))
        for (t in listOf("Can you play my playlist", "call Mum", "turn Wi-Fi on", "turn off the flashlight", "1", "yes", "play", "Close YouTube app"))
            assertFalse(t, SpeechChoice.soundsUnfinished(t))
    }
}
