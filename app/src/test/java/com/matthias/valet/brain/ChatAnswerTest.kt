// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chat ([ChatAnswer]): a first-reply answer to a question, unless it repeats the screen. */
class ChatAnswerTest {

    private val home = "App: Pixel Launcher\n[1] text \"22:11\"\n[2] item \"Phone\"\n[3] item \"Clock\"\n[4] item \"Spotify\"\n[5] item \"WhatsApp\""

    @Test
    fun `a question answered in the first reply is chat`() {
        assertTrue(ChatAnswer.isChat("What's on your mind?", true, true, "Not much. I'm here to help with your phone.", home))
        assertTrue(ChatAnswer.isChat("how far is the moon", true, true, "About 384,400 km, on average.", home))
        assertTrue(ChatAnswer.isChat("Tell me a joke", true, true, "I'd tell you a UDP joke, but you might not get it.", home))
        // The clock on the home screen isn't a quote.
        assertTrue(ChatAnswer.isChat("what time do people usually eat dinner?", true, true, "Often around 19:00 or 20:00.", home))
    }

    @Test
    fun `not chat - an action, a later reply, not met, no answer`() {
        assertFalse(ChatAnswer.isChat("open WhatsApp", true, true, "WhatsApp is open.", home))
        assertFalse(ChatAnswer.isChat("What's on your mind?", false, true, "Not much.", home))
        assertFalse(ChatAnswer.isChat("What's on your mind?", true, false, "Not much.", home))
        assertFalse(ChatAnswer.isChat("What's on your mind?", true, true, " ", home))
        // Asking the phone, not the model.
        assertFalse(ChatAnswer.isChat("Open Wi-Fi settings and read the network name", true, true, "ok", home))
        assertFalse(ChatAnswer.isChat("read my messages", true, true, "You have none.", home))
        assertFalse(ChatAnswer.isChat("check my email", true, true, "Nothing new.", home))
        assertFalse(ChatAnswer.isChat("what's on my screen?", true, true, "Your home screen.", home))
        assertFalse(ChatAnswer.isChat("who sent my last message?", true, true, "Matthias did.", home))
    }

    @Test
    fun `an answer that repeats the screen isn't chat`() {
        // A widget's entry or a message: one word or number of a longer label is enough.
        val widget = home + "\n[6] text \"Dentist at 3:00 pm, Dr Testerson\""
        assertTrue(ChatAnswer.quotes("You have the dentist later.", widget))
        assertTrue(ChatAnswer.quotes("You're on HomeNet.", "App: Settings\n[4] item \"HomeNet, Connected\""))
        assertTrue(ChatAnswer.quotes("Your total was 2,450.", "App: Bank\n[3] text \"Total due 2,450\""))
        // App icons, one word each: one named is fine, two look like reading the screen.
        assertFalse(ChatAnswer.quotes("I can help you make a phone call.", home))
        assertTrue(ChatAnswer.quotes("You have Spotify and WhatsApp here.", home))
    }
}
