// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Allow / Don't card's rules. */
class AskPersonTest {

    private val q = AskPerson.Question("tap \"Delete chat\"", "could delete something", "Messages")

    @Test
    fun `the card says what, where and why`() {
        assertEquals("Saidia wants to tap \"Delete chat\"", q.title)
        assertEquals("In Messages \u00b7 Could delete something", q.detail)
        assertEquals("Could delete something", q.copy(app = null).detail)
        assertEquals(q.detail, q.shownDetail) // a tap's card keeps its line
    }

    @Test
    fun `Allow counts only after the card has been seen, and only the first answer counts`() {
        val p = AskPerson.Pending(q, shownAt = 1_000)
        assertNull(p.tap(allow = true, now = 1_000 + AskPerson.ARM_MS - 1)) // too soon: ignored
        assertNull(p.answer)
        assertEquals(AskPerson.Answer.Allow, p.tap(allow = true, now = 1_000 + AskPerson.ARM_MS))
        assertNull(p.tap(allow = false, now = 5_000)) // already answered
        assertNull(p.timeout())
        assertEquals(AskPerson.Answer.Allow, p.answer)
    }

    @Test
    fun `Don't counts at once, and the wait running out counts only without an answer`() {
        val no = AskPerson.Pending(q, shownAt = 0)
        assertEquals(AskPerson.Answer.Deny, no.tap(allow = false, now = 1))
        val none = AskPerson.Pending(q, shownAt = 0)
        assertEquals(AskPerson.Answer.Timeout, none.timeout())
        assertNull(none.tap(allow = true, now = 60_000))
    }

    @Test
    fun `the hold keeps its exact wording, then the person's no`() {
        val hold = RiskCheck.refusal("could delete something")
        assertEquals("could delete something", AskPerson.reasonOf(hold))
        val no = AskPerson.saidNo(hold)
        assertTrue(no.startsWith("failed: not done: this could delete something, so the person must OK it first"))
        assertTrue(no.endsWith("; the person said no on the phone"))
        assertEquals("needs your OK", AskPerson.reasonOf("failed: something else"))
    }

    @Test
    fun `only held kinds of action can be OK'd, and the OK resets a send to its start`() {
        assertEquals(Action.Tap(7, confirmed = true), AskPerson.confirmed(Action.Tap(7)))
        assertEquals(Action.Dial("5550101", confirmed = true), AskPerson.confirmed(Action.Dial("5550101")))
        val send = AskPerson.confirmed(Action.SendMessage("Matthias", "hi", step = 4, cancel = true)) as Action.SendMessage
        assertEquals(Action.SendMessage("Matthias", "hi", confirmed = true, step = 0, cancel = false), send)
        assertEquals(0, (AskPerson.confirmed(Action.FindAndTap("Delete", scrolls = 3)) as Action.FindAndTap).scrolls)
        assertNull(AskPerson.confirmed(Action.Home))
        assertNull(AskPerson.confirmed(Action.Type(3, "x")))
    }

    @Test
    fun `what the card names`() {
        assertEquals("tap \"Delete chat\"", AskPerson.whatFor(Action.Tap(4), "Delete chat"))
        assertEquals("send \"see you at 5\" to \"Matthias Testerson\"", AskPerson.whatFor(Action.SendMessage("Matthias", "see you at 5"), "Matthias Testerson"))
        assertEquals("open the dialler for 5550101", AskPerson.whatFor(Action.Dial("5550101"), null))
        assertEquals("tap this", AskPerson.whatFor(Action.Tap(4), null))
    }

    @Test
    fun `the buttons name the action`() {
        val del = AskPerson.Question("tap \"Delete\"", "could delete something", "Clock", AskPerson.verbFor("Delete", "could delete something"))
        assertEquals("Delete", del.allowLabel)
        assertEquals("Don\u2019t delete", del.denyLabel)
        assertEquals("Pay \u00a35", AskPerson.verbFor("Pay \u00a35", "could pay or buy something"))
        assertEquals("Send", AskPerson.verbFor("Send message to the whole family group", "could send something")) // too long
        assertEquals("Send", AskPerson.verbFor(null, "sends a message for you"))
        assertEquals("Call", AskPerson.verbFor(null, "opens the dialler to call 5550101"))
        assertEquals("Delete", AskPerson.verbFor("Delete, 3 items", "could delete something")) // a list row's label
        assertEquals("Go ahead", AskPerson.verbFor(null, "can't easily be undone"))
        assertEquals("Don\u2019t send", AskPerson.Question("x", "y", null, "Send").denyLabel)
    }

    @Test
    fun `closing the card with the X is Don't, and says so`() {
        assertEquals(false, AskPerson.Choice.Close.allow)
        val p = AskPerson.Pending(q, shownAt = 0)
        // At once, like Don't: it isn't held back like Allow.
        assertEquals(AskPerson.Answer.Deny, p.tap(AskPerson.Choice.Close.allow, now = 1))
        val call = q.copy(verb = "Call")
        assertEquals("Close. Same as Don\u2019t call", AskPerson.closeLabel(call))
        assertEquals("(the person closed the card, so Don\u2019t call: tap \"Delete chat\")", AskPerson.closedNote(call))
    }

    /** A call's card: the title and the To / In rows say who, so no third line. */
    @Test
    fun `a call's card shows no line under the title, the record keeps it`() {
        val call = AskPerson.Question("call Busoye Beispielmann", "calls Busoye Beispielmann (+12025550102)", "Home screen", "Call",
            readBack = ReadBack("Call", "Busoye Beispielmann", "Phone", number = "+12025550102"))
        assertNull(call.shownDetail)
        assertEquals("In Home screen \u00b7 Calls Busoye Beispielmann (+12025550102)", call.detail)
    }
}
