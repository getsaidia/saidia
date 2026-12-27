// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.people.PersonRequest.Kind
import com.matthias.valet.people.PersonRequest.Split
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PRD tasks 6 and 7, read by code: who, and the exact words to send. */
class PersonRequestTest {

    private fun only(s: String): Split {
        val r = PersonRequest.parse(s) ?: throw AssertionError("no request in \"$s\"")
        assertEquals(s, 1, r.splits.size)
        return r.splits[0]
    }

    @Test
    fun `tell my mother I'm running late`() {
        val r = PersonRequest.parse("tell my mother I'm running late")!!
        assertEquals(Kind.Message, r.kind)
        assertEquals(Split("my mother", "mother", "I'm running late"), r.splits.single())
    }

    @Test
    fun `text mum that I'll be home at 8`() {
        assertEquals(Split("mum", "mother", "I'll be home at 8"), only("text mum that I'll be home at 8"))
    }

    @Test
    fun `call my dad`() {
        val r = PersonRequest.parse("call my dad")!!
        assertEquals(Kind.Call, r.kind)
        assertEquals(Split("my dad", "father", null), r.splits.single())
        assertEquals("father", only("Please ring my father now").relation)
        assertEquals("mother", only("call mum").relation)
        assertEquals("mother", only("can you call my mummy for me").relation)
        assertEquals("mother", only("call my mum on her phone").relation)
    }

    @Test
    fun `the message is the person's words, tidied only at the start`() {
        assertEquals("I'm running late", only("Tell my mother i'm running late").text)
        assertEquals("On my way, see you soon!", only("message my wife saying on my way, see you soon!").text)
        assertEquals("Please call me back", only("tell my brother to call me back").text)
        assertEquals("I'm outside", only("WhatsApp my sister: \"I'm outside\"").text)
        assertEquals("I'm late", only("tell mum I'm late on WhatsApp").text)
        assertEquals("I'm late", only("send my mother a message saying I'm late").text)
        assertEquals("Running late", only("send a message to my mother saying running late").text)
        assertEquals("Hello", only("Hey Valet, please tell my dad hello").text)
        // Words that look like separators inside the message stay.
        assertEquals("That's fine", only("tell my mother that's fine").text)
        assertEquals("I want to go home now", only("tell mum I want to go home now").text)
    }

    @Test
    fun `a name runs into the message, so every split is kept, longest first`() {
        val r = PersonRequest.parse("text Matthias Testerson see you at 5")!!
        assertEquals(Kind.Message, r.kind)
        assertEquals(listOf(Split("Matthias Testerson see", null, "You at 5"), Split("Matthias Testerson", null, "See you at 5"), Split("Matthias", null, "Testerson see you at 5")),
            r.splits)
        // A comma ends the name.
        assertEquals(listOf(Split("Gift", null, "I'm late, sorry")), PersonRequest.parse("text Gift, I'm late, sorry")!!.splits)
        // Words that can't be in a name end it too.
        assertEquals(listOf(Split("Gift", null, "I'm on my way")), PersonRequest.parse("message Gift that I'm on my way")!!.splits)
        assertEquals(Split("Matthias", null, null), only("call Matthias"))
        assertEquals(Split("Matthias Testerson", null, null), only("call Matthias Testerson"))
    }

    @Test
    fun `numbers, apps, WhatsApp calls and other requests aren't calls or messages to a person`() {
        for (s in listOf("call +44 20 7946 0000", "call 08000004567", "open WhatsApp", "call it", "call back", "call log",
            "tell me a joke", "message", "tell my mother", "text mum",
            "set a timer for 5 minutes", "call my friend", "search YouTube for cats", "how do I call my mother",
            "call my mother and tell her I'm late", "message +2348000004567 hi")) {
            assertNull(s, PersonRequest.parse(s))
        }
    }

    // ----- calls in a named app -----

    private fun call(s: String): PersonRequest {
        val r = PersonRequest.parse(s) ?: throw AssertionError("no request in \"$s\"")
        assertEquals(s, Kind.Call, r.kind)
        return r
    }

    @Test
    fun `call my mother alone is still a phone call`() {
        for (s in listOf("call my mother", "call mum", "ring my mother", "call my mum on her phone", "voice call mum", "call Matthias Testerson")) {
            val r = call(s)
            assertNull(s, r.app)
            assertFalse(s, r.video)
            assertTrue(s, r.callable)
        }
    }

    @Test
    fun `a WhatsApp call, said every usual way`() {
        for (s in listOf("call my mother on WhatsApp", "call mum via WhatsApp", "call mum over whatsapp", "call mum using WhatsApp",
            "ring mum through the WhatsApp app", "WhatsApp call mum", "whatsapp voice call my mother", "voice call mum on WhatsApp",
            "call mum on Whats App", "please call my mum on WhatsApp", "WhatsApp mum")) {
            val r = call(s)
            assertEquals(s, PersonRequest.WHATSAPP, r.app)
            assertFalse(s, r.video)
            assertEquals(s, "mother", r.splits.single().relation)
            assertTrue(s, r.callable)
        }
        assertEquals(Split("Matthias Testerson", null, null), call("call Matthias Testerson on WhatsApp").splits.single())
        assertEquals(Split("Matthias", null, null), call("WhatsApp Matthias").splits.single())
    }

    @Test
    fun `a WhatsApp video call`() {
        for (s in listOf("video call mum on WhatsApp", "WhatsApp video call mum", "call mum on WhatsApp video",
            "make a video call to my mother on WhatsApp")) {
            val r = call(s)
            assertEquals(s, PersonRequest.WHATSAPP, r.app)
            assertTrue(s, r.video)
            assertTrue(s, r.callable)
        }
    }

    @Test
    fun `a call in any other app is read, and isn't a call Valet can make`() {
        for ((s, app) in listOf("call mum on Telegram" to "Telegram", "call my dad on Zoom" to "Zoom", "call Matthias on Signal" to "Signal",
            "call mum on Teams" to "Microsoft Teams", "Telegram call mum" to "Telegram", "video call mum on Skype" to "Skype",
            "call mum via Jitsi" to "Jitsi", "call mum on the Wire app" to "Wire", "call mum using Google Meet" to "Google Meet")) {
            val r = call(s)
            assertEquals(s, app, r.app)
            assertFalse(s, r.callable)
        }
    }

    @Test
    fun `a video call with no app named isn't a call Valet can make`() {
        val r = call("video call mum")
        assertNull(r.app)
        assertTrue(r.video)
        assertFalse(r.callable)
        assertFalse(call("video call my mother on her phone").callable)
    }

    @Test
    fun `WhatsApp with a message is still a message`() {
        val r = PersonRequest.parse("whatsapp mum I'm late")!!
        assertEquals(Kind.Message, r.kind)
        assertEquals(Split("mum", "mother", "I'm late"), r.splits.single())
        assertEquals(Kind.Message, PersonRequest.parse("tell mum to call me on WhatsApp")!!.kind)
        assertEquals(Kind.Message, PersonRequest.parse("WhatsApp my sister: \"call me\"")!!.kind)
    }

    @Test
    fun `things that aren't one call in one app stay out`() {
        for (s in listOf("call mum on speaker", "call mum via speaker", "call mum on Monday", "call mum on WhatsApp and Telegram",
            "WhatsApp call mum on Telegram", "open WhatsApp", "whatsapp", "call mum on WhatsApp?", "WhatsApp +2348000004567")) {
            assertNull(s, PersonRequest.parse(s))
        }
    }

    // ----- tidying, or the words as said -----

    @Test
    fun `with tidying off, the message is the person's words exactly, only the command taken off`() {
        fun raw(s: String) = PersonRequest.parse(s, tidy = false)!!.splits.single().text
        assertEquals("call me", raw("tell Mum to call me"))
        assertEquals("i'm running late", raw("tell my mother i'm running late"))
        assertEquals("on my way, see you soon!", raw("message my wife saying on my way, see you soon!"))
        assertEquals("I'm outside", raw("WhatsApp my sister: \"I'm outside\""))
        assertEquals("i'm late", raw("tell mum i'm late on WhatsApp"))
        assertEquals("that's fine", raw("tell my mother that's fine"))
    }

    @Test
    fun `with tidying on, the same requests are tidied`() {
        fun tidy(s: String) = PersonRequest.parse(s, tidy = true)!!.splits.single().text
        assertEquals("Please call me", tidy("tell Mum to call me"))
        assertEquals("I'm running late", tidy("tell my mother i'm running late"))
        assertEquals("That's fine", tidy("tell my mother that's fine"))
        assertEquals(PersonRequest.parse("tell Mum to call me"), PersonRequest.parse("tell Mum to call me", tidy = true)) // on by default
    }

    @Test
    fun `Valet's name as recognisers hear it, before a person request`() {
        assertEquals("mother", only("Hey Valley, call my mum").relation)
        assertEquals("father", only("Valerie, ring my dad").relation)
    }

    @Test
    fun `misheard words in front of call Mum are read past`() {
        for (heard in listOf("Fias call Mum", "I share call Mum")) {
            val r = PersonRequest.fromSpeech(heard) as PersonRequest.Heard.Clear
            assertEquals(heard, "call Mum", r.text)
            assertEquals(PersonRequest.Kind.Call, r.request.kind)
            assertEquals("mother", r.request.splits.first().relation)
        }
    }

    @Test
    fun `only Mum clear, with no verb, is a question, never a call`() {
        assertEquals(PersonRequest.Heard.Guess("call Mum"), PersonRequest.fromSpeech("Oracle mum"))
        assertEquals(PersonRequest.Heard.Guess("call my mother"), PersonRequest.fromSpeech("Oracle my mother"))
    }

    @Test
    fun `the other tablet garbles, and words that change the meaning, are left alone`() {
        for (heard in listOf("Riley", "Morgan", "Casey Como", "Don't call Mum", "Remind me to call Mum", "Tell Matthias call Mum",
                "I'll call Mum later", "Never call Mum", "Ask Matthias to call Mum", "Open Gmail and read me the subject of my latest email",
                "call Mum")) // already a plain request: parse has it
            assertEquals(heard, null, PersonRequest.fromSpeech(heard))
    }

    @Test
    fun `a yes to did you say is a plain yes`() {
        for (a in listOf("yes", "Yes, call her", "yeah", "Okay.", "correct")) assertTrue(a, PersonRequest.isYes(a))
        for (a in listOf("no", "not yes", "yes no", "don't", "", null, "call Dad")) assertFalse(a.toString(), PersonRequest.isYes(a))
    }

    @Test
    fun `settings requests about the phone are never a call`() {
        // A Xiaomi tablet: "Turn my phone into light mode" went to Contacts.
        for (said in listOf("Turn my phone into light mode", "Turn my phone into lights mode", "Put my phone on silent",
                "Switch the phone to dark mode", "Set my phone to vibrate", "Make my phone louder", "Change the phone to light mode",
                "Lock my phone", "My phone into dark mode", "phone into light mode")) {
            assertNull(said, PersonRequest.parse(said))
            assertNull(said, PersonRequest.fromSpeech(said))
        }
        // A misheard word in front of a real call still works.
        assertTrue(PersonRequest.fromSpeech("Fias call Mum") is PersonRequest.Heard.Clear)
    }

    @Test
    fun `by SMS - its verb, or the channel after who or at the end, taken off the text`() {
        fun sms(s: String) = PersonRequest.parse(s) ?: throw AssertionError("no request in \"$s\"")
        for (s in listOf("text my mother by SMS: I'm running late", "text my mother by SMS I'm running late",
                "tell my mother I'm running late by SMS", "SMS my mother I'm running late", "send an SMS to my mother saying I'm running late",
                "send my mother an SMS saying I'm running late", "send my mother a text message: I'm running late",
                "text my mother via SMS that I'm running late", "message my mother in Messages: I'm running late")) {
            val r = sms(s)
            assertTrue(s, r.sms)
            assertEquals(s, Kind.Message, r.kind)
            assertEquals(s, listOf(Split("my mother", "mother", "I'm running late")), r.splits)
        }
        // A name: "by" ends it.
        assertEquals("Running late", sms("text Matthias by SMS: running late").splits.first { it.who == "Matthias" }.text)
        assertTrue(sms("text Matthias by SMS: running late").splits.none { it.who.contains("by", ignoreCase = true) })
        // Not by SMS: WhatsApp, as before.
        for (s in listOf("text my mother I'm running late", "tell mum I'll text her later", "send my mother a message saying hi"))
            assertFalse(s, sms(s).sms)
    }

}
