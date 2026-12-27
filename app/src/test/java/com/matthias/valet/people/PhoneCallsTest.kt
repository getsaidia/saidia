// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.people.PhoneCalls.Line
import com.matthias.valet.people.PhoneCalls.SimState
import com.matthias.valet.people.PhoneCalls.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone calls that ring: the device check, which SIM, the permission step and the plain lines. */
class PhoneCallsTest {

    private val telephony = "com.android.phone/com.android.services.telephony.TelephonyConnectionService"
    private val sim1 = PhoneCalls.Sim(telephony, "1", 0)
    private val sim2 = PhoneCalls.Sim(telephony, "2", 1)

    @Test
    fun `a phone upgraded to Android 13 can call without the calling feature`() {
        // A Redmi (HyperOS, Android 13, upgraded from 12): no FEATURE_TELEPHONY_CALLING, the rest say phone.
        assertTrue(PhoneCalls.canCall(callingFeature = false, telephonyFeature = true, phoneType = true, voiceCapable = true, dialer = true))
        // Any one signal is enough.
        assertTrue(PhoneCalls.canCall(callingFeature = false, telephonyFeature = false, phoneType = false, voiceCapable = true, dialer = false))
        assertTrue(PhoneCalls.canCall(callingFeature = false, telephonyFeature = false, phoneType = false, voiceCapable = false, dialer = true))
        assertTrue(PhoneCalls.canCall(callingFeature = true, telephonyFeature = false, phoneType = false, voiceCapable = false, dialer = false))
        // A Wi-Fi-only tablet: none of them.
        assertFalse(PhoneCalls.canCall(callingFeature = false, telephonyFeature = false, phoneType = false, voiceCapable = false, dialer = false))
    }

    @Test
    fun `a tablet or a phone with no SIM can't call, and says so plainly`() {
        assertEquals(Line.NoPhone, PhoneCalls.line(voiceCapable = false, slots = listOf(SimState.Ready)))
        assertEquals(Line.NoSim, PhoneCalls.line(true, listOf(SimState.Absent, SimState.Absent)))
        assertEquals(Line.NoSim, PhoneCalls.line(true, emptyList()))
        assertEquals(Line.SimLocked, PhoneCalls.line(true, listOf(SimState.Locked, SimState.Absent)))
        assertEquals(Line.Ready, PhoneCalls.line(true, listOf(SimState.Absent, SimState.Ready)))
        // A slot still starting up isn't held against the phone: the call is tried.
        assertEquals(Line.Ready, PhoneCalls.line(true, listOf(SimState.Other)))
        assertEquals("This device can't make phone calls. No call was made. You can say \u201ccall my mother on WhatsApp\u201d instead.",
            PhoneCalls.cantCall(Line.NoPhone, "my mother"))
        assertEquals("There's no SIM card in this phone, so it can't make phone calls. No call was made.", PhoneCalls.cantCall(Line.NoSim, "Matthias"))
        assertEquals("The SIM card is locked. Unlock it with its PIN, then try again. No call was made.", PhoneCalls.cantCall(Line.SimLocked, "Matthias"))
        assertNull(PhoneCalls.cantCall(Line.Ready, "Matthias"))
        assertEquals("no_phone", PhoneCalls.endedBy(Line.NoPhone))
    }

    @Test
    fun `two SIMs follow the phone's own default`() {
        assertEquals(PhoneCalls.SimPlan.Use(sim2), PhoneCalls.plan(listOf(sim1, sim2), phoneDefault = sim2.key))
    }

    @Test
    fun `with no default the person picks from both SIMs, in slot order, nothing remembered`() {
        assertEquals(PhoneCalls.SimPlan.Ask(listOf(sim1, sim2)), PhoneCalls.plan(listOf(sim2, sim1), phoneDefault = null))
        // A default for a SIM that's been taken out counts as none.
        assertEquals(PhoneCalls.SimPlan.Ask(listOf(sim1, sim2)), PhoneCalls.plan(listOf(sim1, sim2), PhoneCalls.Sim(telephony, "9", 1).key))
        // Valet may not place calls: the dialler opens and the person picks there, so Valet doesn't ask first.
        assertEquals(PhoneCalls.SimPlan.Phone, PhoneCalls.plan(listOf(sim1, sim2), null, mayCall = false))
        assertEquals(PhoneCalls.SimPlan.Use(sim2), PhoneCalls.plan(listOf(sim1, sim2), sim2.key, mayCall = false))
    }

    @Test
    fun `one SIM, or SIMs Valet can't read yet, leave it to the phone`() {
        assertEquals(PhoneCalls.SimPlan.Phone, PhoneCalls.plan(listOf(sim1), sim1.key))
        assertEquals(PhoneCalls.SimPlan.Phone, PhoneCalls.plan(listOf(sim1), null))
        assertEquals(PhoneCalls.SimPlan.Phone, PhoneCalls.plan(null, sim2.key))
        assertEquals(PhoneCalls.SimPlan.Phone, PhoneCalls.plan(emptyList(), null))
    }

    @Test
    fun `a SIM leads with its slot, then the name the phone gives it`() {
        val named = PhoneCalls.named(listOf(sim1.copy(name = "Work"), sim2.copy(name = " Personal ")))
        assertEquals(listOf("SIM 1 (Work)", "SIM 2 (Personal)"), named.map { it.label })
    }

    @Test
    fun `a SIM with a blank name goes by its slot`() {
        val named = PhoneCalls.named(listOf(sim1.copy(name = "Work"), sim2.copy(name = "  ")))
        assertEquals(listOf("SIM 1 (Work)", "SIM 2"), named.map { it.label })
        assertEquals(listOf("SIM 1", "SIM 2"), PhoneCalls.named(listOf(sim1, sim2.copy(name = ""))).map { it.label })
    }

    @Test
    fun `two SIMs with the same name both go by their slots`() {
        assertEquals(listOf("SIM 1", "SIM 2"), PhoneCalls.named(listOf(sim1.copy(name = "Vodafone"), sim2.copy(name = "vodafone"))).map { it.label })
        // A name that is the other SIM's slot name would read the same too.
        assertEquals(listOf("SIM 1", "SIM 2"), PhoneCalls.named(listOf(sim1, sim2.copy(name = "SIM 1"))).map { it.label })
        // One SIM keeps its name.
        assertEquals(listOf("SIM 1 (Work)"), PhoneCalls.named(listOf(sim1.copy(name = "Work"))).map { it.label })
    }

    @Test
    fun `a SIM goes to the card and back unchanged, with its name`() {
        assertEquals(sim2, PhoneCalls.Sim.fromJson(sim2.toJson()))
        val work = sim2.copy(name = "Work")
        assertEquals(work, PhoneCalls.Sim.fromJson(work.toJson()))
        assertEquals(sim2, PhoneCalls.Sim.fromJson(sim2.toJson().put("name", " ")))
        assertNull(PhoneCalls.Sim.fromJson(org.json.JSONObject().put("id", "1")))
    }

    @Test
    fun `the call goes through the chosen SIM's phone account`() {
        assertEquals(telephony to "2", PhoneCalls.account(sim2.copy(name = "Personal")))
    }

    @Test
    fun `after Allow, Valet rings, or asks Android's own question in place, every time it's needed`() {
        assertEquals(Step.Call, PhoneCalls.step(granted = true))
        assertEquals(Step.AskFirst, PhoneCalls.step(granted = false))
        assertEquals("To ring Mum now, Saidia needs to make phone calls. You still OK every call.", PhoneCalls.permissionReason("Mum"))
    }

    @Test
    fun `each ending has a plain line, and only the dialler says to tap Call`() {
        val n = "555 0142"
        assertEquals("Calling Mum (555 0142).", PhoneCalls.doneLine(PhoneCalls.calling("Mum", null), "Mum", n))
        assertEquals("Calling Mum (555 0142) from SIM 2.", PhoneCalls.doneLine(PhoneCalls.calling("Mum", sim2), "Mum", n))
        assertEquals("Calling Mum (555 0142) from SIM 2 (Work).", PhoneCalls.doneLine(PhoneCalls.calling("Mum", sim2.copy(name = "Work")), "Mum", n))
        // A contact whose name has "from" in it isn't read as a SIM.
        assertEquals("Calling Leo from Accounts (555 0142).", PhoneCalls.doneLine(PhoneCalls.calling("Leo from Accounts", null), "Leo from Accounts", n))
        assertEquals("SIM 2 (Work)", PhoneCalls.from(PhoneCalls.calling("Leo from Accounts", sim2.copy(name = "Work")), "Leo from Accounts"))
        assertEquals("Calling Mum (555 0142). Your phone asks which SIM: pick one on the screen.",
            PhoneCalls.doneLine(PhoneCalls.callingPhonePicks("Mum"), "Mum", n))
        val dial = PhoneCalls.dialler("Mum")
        assertTrue(dial.startsWith("ok"))
        assertTrue(PhoneCalls.onlyDialler(dial))
        assertFalse(PhoneCalls.onlyDialler(PhoneCalls.calling("Mum", sim2)))
        assertEquals("The dialler is open with Mum's number (555 0142). Tap the green Call button.", PhoneCalls.doneLine(dial, "Mum", n))
        assertEquals("failed: SIM 2 isn't in the phone any more", PhoneCalls.simGone(sim2))
    }
    @Test
    fun `an emergency number's dialler line says why Valet didn't ring it, not to allow calls`() {
        val dial = PhoneCalls.emergencyDialler("Rescue")
        assertTrue(dial.startsWith("ok"))
        assertTrue(PhoneCalls.onlyDialler(dial)) // nothing rings: the person taps Call
        assertEquals("The dialler is open with Rescue's number (112). It's an emergency number, so Saidia doesn't ring it: " +
            "tap the green Call button.", PhoneCalls.doneLine(dial, "Rescue", "112"))
    }

    @Test
    fun `calling is said only once a call has started`() {
        assertEquals("ok: calling Mum", PhoneCalls.afterPlace(inCall = true, name = "Mum", sim = null, phonePicks = false))
        assertEquals("ok: calling Mum", PhoneCalls.afterPlace(inCall = null, name = "Mum", sim = null, phonePicks = false)) // can't tell: as before
        val notStarted = PhoneCalls.afterPlace(inCall = false, name = "Mum", sim = null, phonePicks = false)
        assertTrue(notStarted.startsWith("ok: the phone didn't start the call"))
        assertTrue(PhoneCalls.onlyDialler(notStarted))
        assertEquals("Your phone didn't start the call to Mum (555 0142). If the keypad is open with the number, tap the green Call button.",
            PhoneCalls.doneLine(notStarted, "Mum", "555 0142"))
        assertTrue(PhoneCalls.afterPlace(inCall = false, name = "Mum", sim = null, phonePicks = true).contains("the phone asks which SIM"))
    }
}
