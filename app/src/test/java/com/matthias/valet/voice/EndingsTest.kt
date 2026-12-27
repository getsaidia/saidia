// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.Endings.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/** An action ends with Valet's own status, from the request; a question keeps the read-aloud rule. */
class EndingsTest {

    @Test
    fun `actions and questions by the request's words`() {
        for (g in listOf("play Burna Boy on Spotify", "Hey Valet, can you play me a song on Spotify please", "open WhatsApp",
            "turn on Wi-Fi", "call Mum", "tell my mother I'm running late", "send Matthias a message", "search for jollof on YouTube"))
            assertEquals(g, Kind.ACTION, Endings.kindOf(g))
        for (g in listOf("what's my battery", "is Wi-Fi on", "tell me my last message", "read my messages", "check my email",
            "how many notifications do I have", "play something?", "my next meeting"))
            assertEquals(g, Kind.QUESTION, Endings.kindOf(g))
    }

    @Test
    fun `opening an app to find something out is a question`() {
        for (g in listOf("Open Settings and find which Android version this phone has", "open Spotify and tell me what's playing",
            "Open Gmail then list my unread emails"))
            assertEquals(g, Kind.QUESTION, Endings.kindOf(g))
        for (g in listOf("open WhatsApp and call Mum", "open Settings and turn on Wi-Fi", "open Spotify"))
            assertEquals(g, Kind.ACTION, Endings.kindOf(g))
    }

    @Test
    fun `play says the thing asked for only when it was spoken`() {
        assertEquals("Playing Burna Boy on Spotify", Endings.actionLine("play Burna Boy on Spotify", byVoice = true))
        assertEquals("Playing on Spotify", Endings.actionLine("play Burna Boy on Spotify", byVoice = false))
        assertEquals("Playing a song on Spotify", Endings.actionLine("can you play me a song on spotify", byVoice = true))
        assertEquals("Playing your liked songs", Endings.actionLine("play my liked songs", byVoice = true))
        // "on the Brain" is part of the song, not an app.
        assertEquals("Playing Love on the Brain", Endings.actionLine("play Love on the Brain", byVoice = true))
        // Too long, or holding a number: left out.
        assertEquals("Playing on YouTube", Endings.actionLine("play that one song from the party last week on YouTube", byVoice = true))
        assertEquals("Playing", Endings.actionLine("play 08000004567", byVoice = true))
    }

    @Test
    fun `other actions`() {
        assertEquals("Opened WhatsApp", Endings.actionLine("open WhatsApp", byVoice = true))
        assertEquals("Turned Wi-Fi on", Endings.actionLine("turn on Wi-Fi", byVoice = false))
        assertEquals("Turned bluetooth off", Endings.actionLine("switch bluetooth off", byVoice = true))
        assertEquals("Done", Endings.actionLine("turn the volume up", byVoice = true))
        assertEquals("Paused", Endings.actionLine("pause the music", byVoice = true))
        assertEquals("Skipped", Endings.actionLine("skip this song", byVoice = true))
        assertEquals("Here are the results on YouTube", Endings.actionLine("search for jollof rice on YouTube", byVoice = true))
        // Never who or what: the run may have reached someone else, and the message is private.
        assertEquals("Message sent", Endings.actionLine("tell my mother I'm running late", byVoice = true))
        assertEquals("Done", Endings.actionLine("set a reminder for 5", byVoice = true))
    }

    @Test
    fun `a look-alike of the name is dropped only after a greeting or before a comma`() {
        assertEquals("what's the time", Endings.core("Hello Valley, what's the time?"))
        assertEquals("what's the time", Endings.core("Valley, what's the time"))
        assertEquals("Valley of the Kings documentary", Endings.core("Valley of the Kings documentary"))
        assertEquals("ballet music", Endings.core("ballet music"))
    }

    @Test
    fun `which goals ask for something to play`() {
        for (g in listOf("Play the current video", "Can you open YouTube and play the last video I was playing",
                "You didn't play the video", "put on some jazz", "Shuffle my liked songs", "resume the video"))
            org.junit.Assert.assertTrue(g, Endings.wantsPlayback(g))
        for (g in listOf("Open the Play Store", "Search the Play Store for WhatsApp", "How do I play chess", "Don't play anything",
                "Pause the video", "Open my playlist", "Open Google Play"))
            org.junit.Assert.assertFalse(g, Endings.wantsPlayback(g))
    }
}
