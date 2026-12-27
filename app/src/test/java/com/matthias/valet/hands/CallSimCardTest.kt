// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.people.PhoneCalls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A call on a phone with two SIMs: the card names the phone's default
 * SIM as the phone names it, and on a phone set to "Ask every time" it offers one button per
 * SIM. The SIM picked is the one the call goes through.
 */
class CallSimCardTest {

    private val telephony = "com.android.phone/com.android.services.telephony.TelephonyConnectionService"
    private val sim2 = PhoneCalls.Sim(telephony, "2", 1)
    private val work = PhoneCalls.Sim(telephony, "1", 0, "Work")
    private val personal = PhoneCalls.Sim(telephony, "2", 1, "Personal")
    private val call = Action.Call("555 0142", "Mum")
    private val ask = call.copy(sims = listOf(work, personal))

    private fun question(action: Action.Call) = AskPerson.Question(AskPerson.whatFor(action, null), "could start a call", "Phone", "Call",
        AskPerson.readBackFor(action))

    @Test
    fun `the phone's default SIM is named in the read-back by slot then name`() {
        val r = AskPerson.readBackFor(call.copy(sim = work))
        assertEquals("Call Mum (555 0142) from SIM 1 (Work)?", r.title)
        assertEquals(listOf("To" to "Mum", "In" to "Phone", "From" to "SIM 1 (Work)"), r.rows())
        // No name of its own: its slot.
        assertEquals("Call Mum (555 0142) from SIM 2?", AskPerson.readBackFor(call.copy(sim = sim2)).title)
        assertTrue(question(call.copy(sim = work)).choices.isEmpty())
    }

    @Test
    fun `with one SIM, the card names no SIM`() {
        val r = AskPerson.readBackFor(call)
        assertEquals("Call Mum (555 0142)?", r.title)
        assertEquals(listOf("To" to "Mum", "In" to "Phone"), r.rows())
        assertTrue(question(call).choices.isEmpty())
    }

    @Test
    fun `asking every time, the card offers one button per SIM, by slot then name`() {
        val q = question(ask)
        assertEquals("Call Mum (555 0142)?", q.title)
        assertEquals("Android is asking which SIM", q.detail)
        assertEquals(listOf("SIM 1 (Work)", "SIM 2 (Personal)"), q.choices)
        assertEquals(listOf("To" to "Mum", "In" to "Phone"), q.readBack!!.rows())
        assertEquals("Don\u2019t call", q.denyLabel)
        assertEquals("call \"Mum\" (555 0142) from SIM 1 (Work) or SIM 2 (Personal)", q.what)
    }

    @Test
    fun `asking every time, only a SIM's button OKs it, and Don't still cancels`() {
        val q = question(ask)
        assertNull(AskPerson.Pending(q, shownAt = 0).tap(allow = true, now = 1, choice = 1)) // too soon
        assertNull(AskPerson.Pending(q, shownAt = 0).tap(allow = true, now = 5_000)) // a yes with no SIM picked
        assertNull(AskPerson.Pending(q, shownAt = 0).tap(allow = true, now = 5_000, choice = 2)) // no such SIM
        val picked = AskPerson.Pending(q, shownAt = 0)
        assertEquals(AskPerson.Answer.Allow, picked.tap(allow = true, now = 5_000, choice = 1))
        assertEquals(1, picked.choice)
        assertEquals(AskPerson.Answer.Deny, AskPerson.Pending(q, shownAt = 0).tap(allow = false, now = 1))
    }

    @Test
    fun `a plain call's card is a yes or no, Allow armed as for any card`() {
        val q = question(call.copy(sim = work))
        assertNull(AskPerson.Pending(q, shownAt = 0).tap(allow = true, now = 1)) // too soon
        assertEquals(AskPerson.Answer.Allow, AskPerson.Pending(q, shownAt = 0).tap(allow = true, now = 5_000))
        assertEquals(AskPerson.Answer.Deny, AskPerson.Pending(q, shownAt = 0).tap(allow = false, now = 1))
    }

    @Test
    fun `the call carries the SIM the person picked, and its phone account`() {
        val rung = AskPerson.confirmed(ask, 1) as Action.Call
        assertEquals(call.copy(confirmed = true, sim = personal), rung)
        assertEquals(telephony to "2", PhoneCalls.account(rung.sim!!))
        assertEquals("Call Mum (555 0142) from SIM 2 (Personal)?", AskPerson.readBackFor(rung).title)
        // No SIM picked: nothing to run, never a SIM chosen for the person.
        assertNull(AskPerson.confirmed(ask))
        assertNull(AskPerson.confirmed(ask, 5))
    }

    @Test
    fun `Allow rings from the SIM the card named, or leaves it to the phone`() {
        assertEquals(call.copy(confirmed = true, sim = work), AskPerson.confirmed(call.copy(sim = work)))
        assertEquals(call.copy(confirmed = true), AskPerson.confirmed(call))
        assertEquals("call \"Mum\" (555 0142) from SIM 1 (Work)", AskPerson.whatFor(call.copy(sim = work), null))
        assertEquals("call \"Mum\" (555 0142)", AskPerson.whatFor(call, null))
    }

    @Test
    fun `the SIMs come from Valet's own script`() {
        val default = """{"action":"shortcut","name":"call","number":"555 0142","contact":"Mum","sim":${work.toJson()}}"""
        assertEquals(call.copy(sim = work), ActionParser.parse(default))
        assertEquals("shortcut call \"Mum\" 555 0142 from SIM 1 (Work)", call.copy(sim = work).describe())
        val both = """{"action":"shortcut","name":"call","number":"555 0142","contact":"Mum",""" +
            """"sims":[${work.toJson()},${personal.toJson()}],"preferred":1}"""
        // An older script's preferred SIM is ignored: nothing is remembered, the person picks.
        assertEquals(ask, ActionParser.parse(both))
        // A single SIM in the list is nothing to pick from.
        val one = """{"action":"shortcut","name":"call","number":"555 0142","contact":"Mum","sims":[${work.toJson()}]}"""
        assertEquals(call, ActionParser.parse(one))
    }
}
