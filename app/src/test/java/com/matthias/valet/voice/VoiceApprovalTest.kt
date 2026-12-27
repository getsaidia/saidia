// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.hands.AskPerson
import com.matthias.valet.hands.ReadBack
import com.matthias.valet.voice.VoiceApproval.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Allow card asked aloud: what's said, and the only replies that count. */
class VoiceApprovalTest {

    private val send = AskPerson.Question("send", "sends a message for you", "WhatsApp", "Send",
        ReadBack("Send", "Mummy", "WhatsApp", "I'm running late."))
    private val call = AskPerson.Question("call", "could call someone", "Phone", "Call", ReadBack("Call", "Mum", "Phone", number = "+234 800"))
    private val delete = AskPerson.Question("tap \"Jordan: I'm quitting\"", "could delete something", "Messages", "Delete")
    private val sims = listOf("SIM 1 (Work)", "SIM 2 (Personal)")
    private val askCall = call.copy(readBack = call.readBack!!.copy(sims = sims))

    @Test
    fun `asked only for a spoken task with Valet's voice on`() {
        assertTrue(VoiceApproval.shouldAsk(byVoice = true, silent = false, talkBack = false))
        assertFalse(VoiceApproval.shouldAsk(byVoice = false, silent = false, talkBack = false))
        assertFalse(VoiceApproval.shouldAsk(byVoice = true, silent = true, talkBack = false))
        assertFalse(VoiceApproval.shouldAsk(byVoice = true, silent = false, talkBack = true))
    }

    @Test
    fun `a spoken OK counts only for a task started on an unlocked phone`() {
        assertTrue(VoiceApproval.voiceAllowed(startedUnlocked = true, lockedNow = false))
        // It locked while the person waited: still theirs to answer.
        assertTrue(VoiceApproval.voiceAllowed(startedUnlocked = true, lockedNow = true))
        // Started on a locked phone: anyone near it could have spoken. Unlock and tap, even once unlocked.
        assertFalse(VoiceApproval.voiceAllowed(startedUnlocked = false, lockedNow = true))
        assertFalse(VoiceApproval.voiceAllowed(startedUnlocked = false, lockedNow = false))
        assertEquals(VoiceApproval.Lock.Open, VoiceApproval.lock(startedUnlocked = true, lockedNow = false))
        assertEquals(VoiceApproval.Lock.LockedLater, VoiceApproval.lock(startedUnlocked = true, lockedNow = true))
        assertEquals(VoiceApproval.Lock.UnlockAndTap, VoiceApproval.lock(startedUnlocked = false, lockedNow = true))
        assertEquals(VoiceApproval.Lock.TapOnly, VoiceApproval.lock(startedUnlocked = false, lockedNow = false))
    }

    @Test
    fun `locked since the start, a send is asked without the message`() {
        val a = VoiceApproval.ask(send, lock = VoiceApproval.Lock.LockedLater)
        assertEquals("Send your message to Mummy?", a.line)
        assertTrue(a.voiceYes)
        val long = send.copy(readBack = send.readBack!!.copy(message = List(61) { "word" }.joinToString(" ")))
        val l = VoiceApproval.ask(long, lock = VoiceApproval.Lock.LockedLater)
        assertEquals("Your message to Mummy on WhatsApp is long, so it's on the card. Unlock your phone, check it and tap Send.", l.line)
        assertFalse(l.voiceYes)
        // Calls and other holds say no screen text anyway: the same line, and a spoken yes counts.
        assertEquals("Call Mum? Say yes or no.", VoiceApproval.ask(call, lock = VoiceApproval.Lock.LockedLater).line)
        assertTrue(VoiceApproval.ask(delete, lock = VoiceApproval.Lock.LockedLater).voiceYes)
    }

    @Test
    fun `a task started locked is told to unlock and tap, and nothing is listened for`() {
        for (q in listOf(send, call, delete)) {
            val a = VoiceApproval.ask(q, lock = VoiceApproval.Lock.UnlockAndTap)
            assertEquals("Unlock your phone and tap ${q.allowLabel} on the card.", a.line)
            assertFalse(a.voiceYes)
            assertFalse(a.line.contains("running late"))
        }
        val t = VoiceApproval.ask(send, lock = VoiceApproval.Lock.TapOnly)
        assertEquals("Check the card and tap Send.", t.line)
        assertFalse(t.voiceYes)
        assertFalse(VoiceApproval.ask(askCall, sims, lock = VoiceApproval.Lock.TapOnly).voiceYes)
        // A card with SIM buttons has no Call button: the line names the SIMs to tap.
        assertEquals("Unlock your phone and tap SIM 1 or SIM 2 on the card.",
            VoiceApproval.ask(askCall, sims, lock = VoiceApproval.Lock.UnlockAndTap).line)
        assertEquals("Check the card and tap SIM 1 or SIM 2.", VoiceApproval.ask(askCall, sims, lock = VoiceApproval.Lock.TapOnly).line)
    }

    @Test
    fun `a send reads back who, where and the message`() {
        val a = VoiceApproval.ask(send)
        assertEquals("Send \"I'm running late\" to Mummy on WhatsApp?", a.line)
        assertTrue(a.voiceYes)
        // Too long to hear in full: only a tap on the card can OK it.
        val long = send.copy(readBack = send.readBack!!.copy(message = List(61) { "word" }.joinToString(" ")))
        assertFalse(VoiceApproval.ask(long).voiceYes)
        assertFalse(VoiceApproval.ask(long).line.contains("word"))
    }

    @Test
    fun `a call says who, not the number, and other holds never say screen text`() {
        assertEquals("Call Mum? Say yes or no.", VoiceApproval.ask(call).line)
        val wa = call.copy(readBack = ReadBack("Call", "Mum", "WhatsApp", video = true))
        assertEquals("Video call Mum on WhatsApp? Say yes or no.", VoiceApproval.ask(wa).line)
        val line = VoiceApproval.ask(delete).line
        assertEquals("I need your OK: this could delete something, in Messages. Should I go ahead?", line)
        assertFalse(line.contains("quitting"))
    }

    @Test
    fun `only a short clear yes counts`() {
        val labels = VoiceApproval.labels(send)
        for (h in listOf("yes", "Yeah, send it.", "yes please", "go ahead", "send it now", "do it", "OK yes", "send"))
            assertEquals(h, Reply.Yes(null), VoiceApproval.reply(h, labels = labels))
        for (h in listOf("no", "don't send it", "don't", "cancel", "stop", "wait", "yes but change it to six", "hold on"))
            assertEquals(h, Reply.No, VoiceApproval.reply(h, labels = labels))
        for (h in listOf(null, "", "okay", "hmm", "what did it say", "yes yes yes yes yes yes", "send it to Jordan instead please"))
            assertEquals(h.toString(), Reply.Unclear, VoiceApproval.reply(h, labels = labels))
    }

    @Test
    fun `the card's own action word OKs it, and another card's word doesn't`() {
        assertEquals(Reply.Yes(null), VoiceApproval.reply("call", labels = VoiceApproval.labels(call)))
        assertEquals(Reply.Yes(null), VoiceApproval.reply("call her", labels = VoiceApproval.labels(call)))
        assertEquals(Reply.Yes(null), VoiceApproval.reply("delete", labels = VoiceApproval.labels(delete)))
        assertEquals(Reply.Yes(null), VoiceApproval.reply("yes delete it", labels = VoiceApproval.labels(delete)))
        // A button "Delete chat": its action is delete, and "chat" may go with it, but not alone.
        val chat = delete.copy(verb = "Delete chat")
        assertEquals(Reply.Yes(null), VoiceApproval.reply("delete chat", labels = VoiceApproval.labels(chat)))
        assertEquals(Reply.Unclear, VoiceApproval.reply("chat", labels = VoiceApproval.labels(chat)))
        assertEquals(Reply.Yes(null), VoiceApproval.reply("pay", labels = listOf("Pay £5")))
        // A WhatsApp video call: "call" (the read-back's verb) OKs it.
        val video = call.copy(verb = "Video call", readBack = ReadBack("Call", "Mum", "WhatsApp", video = true))
        assertEquals(Reply.Yes(null), VoiceApproval.reply("call", labels = VoiceApproval.labels(video)))
        // Another card's word is no answer: the mic may have heard something else.
        assertEquals(Reply.Unclear, VoiceApproval.reply("send", labels = VoiceApproval.labels(delete)))
        assertEquals(Reply.Unclear, VoiceApproval.reply("yes send it", labels = VoiceApproval.labels(delete)))
        assertEquals(Reply.Unclear, VoiceApproval.reply("call", labels = VoiceApproval.labels(send)))
        assertEquals(Reply.Unclear, VoiceApproval.reply("send"))
        // "Go ahead" is a yes already; "go" alone isn't, and a no-word button can't be OK'd by voice.
        assertEquals(Reply.Unclear, VoiceApproval.reply("go", labels = listOf("Go ahead")))
        assertEquals(Reply.No, VoiceApproval.reply("cancel", labels = listOf("Cancel order")))
        assertEquals(Reply.Unclear, VoiceApproval.reply("order", labels = listOf("Cancel order")))
    }

    @Test
    fun `the retry names the card's own word`() {
        assertEquals("Sorry, I didn't catch that. Say send or cancel.", VoiceApproval.again(send))
        assertEquals("Sorry, I didn't catch that. Say call or cancel.", VoiceApproval.again(call))
        assertEquals("Sorry, I didn't catch that. Say delete or cancel.", VoiceApproval.again(delete))
        assertEquals("Sorry, I didn't catch that. Say yes or cancel.", VoiceApproval.again(delete.copy(verb = "Go ahead")))
        assertEquals("Just say 1 or 2.", VoiceApproval.again(askCall, sims))
        assertEquals("Just say 1 or 2.", VoiceApproval.again(askCall, listOf("SIM 1", "SIM 2")))
    }

    @Test
    fun `a default SIM is named in the spoken question`() {
        val fromWork = call.copy(readBack = call.readBack!!.copy(from = "SIM 1 (Work)"))
        assertEquals("Call Mum from SIM 1? Say yes or no.", VoiceApproval.ask(fromWork).line)
        assertEquals(Reply.Yes(null), VoiceApproval.reply("yes", labels = VoiceApproval.labels(fromWork)))
    }

    @Test
    fun `asking every time, the SIMs are read out by their numbers only`() {
        assertEquals("Call Mum from SIM 1 or SIM 2?", VoiceApproval.ask(askCall, sims).line)
        assertEquals("Call Mum from SIM 1 or SIM 2?", VoiceApproval.ask(askCall, listOf("SIM 1", "SIM 2")).line)
        assertTrue(VoiceApproval.ask(askCall, sims).voiceYes)
    }

    @Test
    fun `a SIM is picked by its number, with or without SIM, as recognisers write it`() {
        val labels = VoiceApproval.labels(askCall)
        val slots = listOf("SIM 1 (MTN)", "SIM 2 (Airtel)")
        for ((h, pick) in listOf("SIM 2" to 1, "sim one please" to 0, "1" to 0, "two" to 1, "first" to 0, "the second one" to 1,
                "Simone" to 0, "some two" to 1, "seem 1" to 0, "use SIM 2" to 1, "yes, SIM 1" to 0))
            assertEquals(h, Reply.Yes(pick), VoiceApproval.reply(h, slots, labels))
        // "except just the number". A SIM's network name, two numbers, or a
        // number that isn't a SIM is no pick; Valet then says "Just say 1 or 2" once.
        for (h in listOf("MTN", "airtel please", "1 or 2", "SIM 3", "simone two", "call my mum"))
            assertEquals(h, Reply.Unclear, VoiceApproval.reply(h, slots, labels))
        assertEquals(Reply.No, VoiceApproval.reply("no, cancel", slots, labels))
        assertEquals("Call Mum from SIM 1 or SIM 2?", VoiceApproval.ask(askCall, slots).line)
    }

    @Test
    fun `asking every time, a plain yes picks no SIM and is asked again`() {
        val labels = VoiceApproval.labels(askCall)
        for (h in listOf("yes", "call", "yes call", "do it", "ok"))
            assertEquals(h, Reply.Unclear, VoiceApproval.reply(h, sims, labels))
        assertEquals("Just say 1 or 2.", VoiceApproval.again(askCall, sims))
    }

    @Test
    fun `asking every time, anything unclear places no call, and no cancels`() {
        val labels = VoiceApproval.labels(askCall)
        for (h in listOf(null, "", "either", "work or personal", "the other one", "call Jordan from work"))
            assertEquals(h.toString(), Reply.Unclear, VoiceApproval.reply(h, sims, labels))
        for (h in listOf("no", "cancel", "don't", "not work"))
            assertEquals(h, Reply.No, VoiceApproval.reply(h, sims, labels))
    }
}
