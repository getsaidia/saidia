// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.Conversation.Heard
import com.matthias.valet.voice.Conversation.Next
import org.junit.Assert.assertEquals
import org.junit.Test

/** When Valet listens again after speaking, and what a follow-up means. */
class ConversationTest {

    private fun next(on: Boolean = true, byVoice: Boolean = true, locked: Boolean = false, silent: Boolean = false,
                     talkBack: Boolean = false, media: Boolean = false, mic: Boolean = true, finished: Boolean = true) =
        Conversation.next(on, byVoice, locked, silent, talkBack, media, mic, finished)

    @Test
    fun `listens again only in a spoken conversation it can hear`() {
        assertEquals(Next.LISTEN, next())
        assertEquals(Next.END, next(on = false))
        assertEquals(Next.END, next(byVoice = false))
        assertEquals(Next.END, next(locked = true))
        assertEquals(Next.END, next(silent = true))
        assertEquals(Next.END, next(talkBack = true))
        assertEquals(Next.END, next(mic = false))
        // Music playing: the mic would take the song for the person (Assistant and Alexa don't reopen over media).
        assertEquals(Next.END, next(media = true))
    }

    @Test
    fun `after a failure or a stop the mic stays closed`() {
        assertEquals(Next.END, next(finished = false))
    }

    @Test
    fun `what a follow-up means`() {
        for (h in listOf("stop", "Thanks.", "thank you", "That's all", "no thanks", "okay, that's it", "I'm done", "never mind", "bye valet"))
            assertEquals(h, Heard.End, Conversation.meaning(h))
        assertEquals(Heard.Nothing, Conversation.meaning(null))
        assertEquals(Heard.Nothing, Conversation.meaning("  "))
        // Whole replies only: these are requests.
        assertEquals(Heard.Goal("stop the music"), Conversation.meaning("stop the music"))
        assertEquals(Heard.Goal("thanks, now call Mum"), Conversation.meaning("thanks, now call Mum"))
        assertEquals(Heard.Goal("turn on Wi-Fi"), Conversation.meaning(" turn on Wi-Fi "))
    }
}
