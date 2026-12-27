// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.people.ContactMatch
import com.matthias.valet.people.Relations
import com.matthias.valet.voice.VoiceApproval.Lock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AskAloudTest {

    private val mother = Relations.question("mother")

    @Test fun `the relation question is Valet's own, in step with Relations`() {
        assertTrue(AskAloud.ownQuestion(mother))
        assertTrue(AskAloud.ownQuestion(Relations.question("big brother")))
        assertFalse(AskAloud.ownQuestion("Which Matthias? Answer with its number."))
    }

    @Test fun `an open phone hears the question and Valet listens`() {
        assertEquals(AskAloud.Line(mother, true), AskAloud.question(mother, Lock.Open))
        assertEquals(AskAloud.Line("Which network?", true), AskAloud.question("Which network?", Lock.Open))
    }

    @Test fun `a phone locked since hears only Valet's own question`() {
        assertEquals(AskAloud.Line(mother, true), AskAloud.question(mother, Lock.LockedLater))
        val pick = ContactMatch.question("Matthias", ContactMatch.Pick.Ask(emptyList(), exact = true))
        assertEquals(AskAloud.Line(AskAloud.LOCKED_QUESTION, false), AskAloud.question(pick, Lock.LockedLater))
    }

    @Test fun `a task started locked says only that there is a question and never listens`() {
        assertEquals(AskAloud.Line(AskAloud.LOCKED_QUESTION, false), AskAloud.question(mother, Lock.UnlockAndTap))
        assertEquals(AskAloud.Line(AskAloud.CARD_QUESTION, false), AskAloud.question(mother, Lock.TapOnly))
    }

    @Test fun `silence asks once more with the same words`() {
        assertEquals("Sorry, I didn't catch that. $mother", AskAloud.again(AskAloud.Line(mother, true)))
    }

    @Test fun `what is heard becomes the answer, cancel is no answer, no stays an answer`() {
        assertEquals("Mummy", AskAloud.answer(" Mummy. "))
        assertEquals("", AskAloud.answer("Never mind"))
        assertEquals("", AskAloud.answer("cancel"))
        assertEquals("no", AskAloud.answer("no"))
        assertNull(AskAloud.answer(null))
        assertNull(AskAloud.answer("  "))
    }

    @Test fun `the permission reason comes before what to tap, never a name on a phone started locked`() {
        val reason = "To ring Mum now, Valet needs to make phone calls. You still OK every call."
        assertEquals("$reason Tap Allow if that's OK.", AskAloud.permission(reason, Lock.Open))
        assertEquals("$reason Unlock your phone and tap Allow.", AskAloud.permission(reason, Lock.LockedLater))
        assertFalse("Mum" in AskAloud.permission(reason, Lock.UnlockAndTap))
        assertFalse("Mum" in AskAloud.permission(reason, Lock.TapOnly))
    }

    private val three = listOf("Busoye Exemplo (Mobile, ending 1111)", "Busoye Brook (ending 2222)", "Busoye Placeholm (ending 3333)")

    @Test fun `a which-one question is said and shown short, its list read only when asked`() {
        val pick = ContactMatch.question("Busoye", ContactMatch.Pick.Ask(emptyList(), exact = true)).replace("I found 0", "I found 3")
        assertEquals("I found 3 people called \u201cBusoye\u201d. Which one?", AskAloud.shortQuestion(pick, three))
        assertEquals("I didn't catch which one. Say its number or its name, or no.",
            AskAloud.shortQuestion("I didn't catch which one. 1. A; 2. B. Say its number or its name, or no.", three))
        assertEquals("Who is your mother in your contacts?", AskAloud.shortQuestion(mother, emptyList()))
        assertTrue(AskAloud.wantsList("Read them."))
        assertTrue(AskAloud.wantsList("can you read them out"))
        assertFalse(AskAloud.wantsList("the second one"))
        assertFalse(AskAloud.wantsList(null))
        assertEquals("1, Busoye Exemplo (Mobile, ending 1111). 2, Busoye Brook (ending 2222). 3, Busoye Placeholm (ending 3333). Which one?",
            AskAloud.listLine(three))
    }

    @Test fun `face down and locked since, Valet's own questions are still said and heard`() {
        val pick = "I found 3 for \u201cBusoye\u201d: 1. …. Which one? Answer with its number."
        assertEquals(AskAloud.Line("I found 3 people called \u201cBusoye\u201d. Which one?", true),
            AskAloud.question(pick, Lock.LockedLater, three))
        assertEquals(AskAloud.Line("Did you say \u201ccall Mum\u201d?", true), AskAloud.question("Did you say \u201ccall Mum\u201d?", Lock.LockedLater))
        // A model's question may quote the screen: not on a locked phone.
        assertEquals(AskAloud.Line(AskAloud.LOCKED_QUESTION, false), AskAloud.question("Which of these messages?", Lock.LockedLater))
    }

    @Test fun `the box says when it listens and when it waits`() {
        assertEquals("Listening\u2026", com.matthias.valet.hands.AskBoxBoard.micLine(com.matthias.valet.hands.AskBoxBoard.Mic.Listening))
        assertEquals("Waiting for you", com.matthias.valet.hands.AskBoxBoard.micLine(com.matthias.valet.hands.AskBoxBoard.Mic.Waiting))
        assertNull(com.matthias.valet.hands.AskBoxBoard.micLine(com.matthias.valet.hands.AskBoxBoard.Mic.Off))
    }

    @Test
    fun `one match is said by name with yes or no, and past 20 asks for a surname even when locked later`() {
        val one = "I found 1 for \u201cOreoluwa\u201d: 1. Oreoluwa Orchard (ending 1015). Is that the one? Answer yes or no."
        val choices = listOf("Oreoluwa Orchard (ending 1015)")
        assertEquals("I found one: Oreoluwa Orchard. Is that the one?", AskAloud.question(one, Lock.Open, choices).say)
        // Locked since the task started: the name the person said, not the contact's full name.
        assertEquals(AskAloud.Line("I found one for \u201cOreoluwa\u201d. Is that the one?", listen = true),
            AskAloud.question(one, Lock.LockedLater, choices))
        val many = "I found 24 people called \u201cOreoluwa\u201d. Say their surname or the last 4 digits of their number."
        assertEquals(AskAloud.Line(many, listen = true), AskAloud.question(many, Lock.LockedLater))
        assertEquals(many, AskAloud.question(many, Lock.Open).say)
        // A list still gets the short question.
        val list = "I found 2 for \u201cMatthias\u201d: 1. Matthias Testerson; 2. Matthias Ember. Which one? Answer with its number."
        assertEquals("I found 2 people called \u201cMatthias\u201d. Which one?", AskAloud.question(list, Lock.Open, listOf("Matthias Testerson", "Matthias Ember")).say)
    }

    @Test fun `quick answers go at once, open ones can be fixed first`() {
        for (a in listOf("", "yes", "no", "yes please", "2")) assertEquals(a, true, AskAloud.sendAtOnce(a, emptyList()))
        assertEquals(true, AskAloud.sendAtOnce("the second one", listOf("Matthias Work", "Matthias Home")))
        for (a in listOf("I'll be there at five", "tell her no problem", "half past six", "Burna Boy")) assertEquals(a, false, AskAloud.sendAtOnce(a, emptyList()))
    }
}
