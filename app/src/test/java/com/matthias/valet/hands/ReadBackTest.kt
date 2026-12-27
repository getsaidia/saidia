// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** PRD "exact read-back": who, where and the full message; any change is a different approval. */
class ReadBackTest {

    private val send = ReadBack("Send", "Mummy", "WhatsApp", "I'm running late, start eating without me. Sorry!")

    @Test
    fun `the card shows who, where and the whole message`() {
        assertEquals("Send this message?", send.title)
        assertEquals("Send to Mummy in WhatsApp?", send.short) // the bubble's line; the card has the message
        assertEquals(listOf("To" to "Mummy", "In" to "WhatsApp", "Message" to "I'm running late, start eating without me. Sorry!"), send.rows())
        val q = AskPerson.Question("send …", "sends a message for you", "WhatsApp", "Send", send)
        assertEquals("Send this message?", q.title)
        assertEquals("Don\u2019t send", q.denyLabel)
    }

    @Test
    fun `a call reads back the name and number`() {
        val call = AskPerson.readBackFor(Action.Call("+234 800 000 4567", "Mummy"))
        assertEquals("Call Mummy (+234 800 000 4567)?", call.title)
        assertEquals(listOf("To" to "Mummy", "In" to "Phone"), call.rows())
        assertEquals("Call", AskPerson.verbFor(null, RiskCheck.always(Action.Call("+234 800 000 4567", "Mummy"))!!))
    }

    @Test
    fun `a different person, app or message is a different approval`() {
        assertNotEquals(send, send.copy(person = "Mummy Lagos"))
        assertNotEquals(send, send.copy(app = "Messages"))
        assertNotEquals(send, send.copy(message = "I'm running late, start eating without me. Sorry"))
        assertEquals(send, send.copy())
    }

    @Test
    fun `the app comes from the screen's first line`() {
        assertEquals("WhatsApp", ReadBack.appOf("App: WhatsApp\n[1] text \"Mummy\""))
        assertEquals(null, ReadBack.appOf("[1] text \"Mummy\""))
    }

    @Test
    fun `a call always needs the OK, and only Valet's code confirms it`() {
        val call = Action.Call("+234 800 000 4567", "Mummy")
        assertEquals("calls Mummy (+234 800 000 4567)", RiskCheck.reason(call, null))
        assertEquals(null, RiskCheck.reason(call.copy(confirmed = true), null))
        assertEquals(call.copy(confirmed = true), AskPerson.confirmed(call))
        assertEquals(true, call.trustedOnly)
        assertEquals(true, Action.WhatsAppChat("2348000004567", "hi").trustedOnly)
        assertEquals(null, RiskCheck.reason(Action.WhatsAppChat("2348000004567", "hi"), null)) // it only fills the box
    }

    @Test
    fun `a WhatsApp call reads back who, in WhatsApp, and video`() {
        val voice = AskPerson.readBackFor(Action.WhatsAppCall(42, "Mum"))
        assertEquals("Call Mum on WhatsApp?", voice.title)
        assertEquals(listOf("To" to "Mum", "In" to "WhatsApp"), voice.rows())
        val video = AskPerson.readBackForCall(Action.WhatsAppCall(42, "Mum", video = true))!!
        assertEquals("Call Mum on WhatsApp (video)?", video.title)
        assertEquals(listOf("To" to "Mum", "In" to "WhatsApp"), video.rows())
        assertNotEquals(voice, video) // an OK for a voice call isn't an OK for video
        assertEquals("Call Mummy (+234 800 000 4567)?", AskPerson.readBackForCall(Action.Call("+234 800 000 4567", "Mummy"))!!.title)
        assertEquals(null, AskPerson.readBackForCall(Action.Home))
    }

    @Test
    fun `a WhatsApp call always needs the OK, and only Valet's code confirms it`() {
        val call = Action.WhatsAppCall(42, "Mum", video = true)
        assertEquals("calls Mum on WhatsApp (video)", RiskCheck.reason(call, null))
        assertEquals("Call", AskPerson.verbFor(null, RiskCheck.reason(call, null)!!))
        assertEquals("call \"Mum\" on WhatsApp (video)", AskPerson.whatFor(call, null))
        assertEquals(null, RiskCheck.reason(call.copy(confirmed = true), null))
        assertEquals(call.copy(confirmed = true), AskPerson.confirmed(call))
        assertEquals(true, call.trustedOnly)
    }

    @Test
    fun `the WhatsApp call shortcut reads from Valet's JSON`() {
        assertEquals(Action.WhatsAppCall(42, "Mum", video = true),
            ActionParser.parse("""{"action":"shortcut","name":"whatsapp_call","row":42,"contact":"Mum","video":true}"""))
        assertEquals(Action.WhatsAppCall(42, "Mum"), ActionParser.parse("""{"action":"shortcut","name":"whatsapp_call","row":42,"contact":"Mum"}"""))
        for (bad in listOf("""{"action":"shortcut","name":"whatsapp_call","contact":"Mum"}""",
            """{"action":"shortcut","name":"whatsapp_call","row":0,"contact":"Mum"}""",
            """{"action":"shortcut","name":"whatsapp_call","row":42,"contact":" "}""")) {
            try { ActionParser.parse(bad); throw AssertionError("parsed $bad") } catch (e: ActionParser.BadAction) {}
        }
    }
}
