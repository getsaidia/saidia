// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.hands.Action
import com.matthias.valet.hands.Box
import com.matthias.valet.hands.ScreenElement
import com.matthias.valet.hands.ScreenNode
import com.matthias.valet.hands.ScreenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyTest {

    /** A label of "Phone Number=112" is a field labelled Phone Number with 112 typed in it. */
    private fun screen(vararg labels: Pair<String, String>, hint: Boolean = false) = ScreenText(
        "",
        labels.mapIndexed { i, (kind, label) ->
            val box = Box(0, 100 * i, 1080, 100 * i + 100)
            val (name, typed) = if ('=' in label) label.substringBefore('=') to label.substringAfter('=') else label to null
            ScreenElement(i + 1, kind, name, emptyList(), box, ScreenNode(className = "View", text = typed, showingHint = hint, box = box))
        },
    )

    /** Stands in for Android's list: 112, 911 and one country's own number. */
    private val emergency = { n: String -> Emergency.everywhere(n) || Emergency.digits(n) == "999" }

    // As Google's Phone app shows it (Android 15): the digits are the field's text, not its label.
    private val dialler = screen("text field" to "Phone Number=999", "button" to "Call, dial", "button" to "Contacts")

    @Test
    fun `112 and 911 count however they are written`() {
        assertTrue(Emergency.everywhere("112"))
        assertTrue(Emergency.everywhere(" 9-1-1 "))
        assertTrue(Emergency.everywhere("(112)"))
        assertFalse(Emergency.everywhere("1120"))
        assertFalse(Emergency.everywhere("+44 112"))
        assertFalse(Emergency.everywhere(""))
    }

    @Test
    fun `a Call button with an emergency number in the dialler is never tapped, OK or not`() {
        assertEquals("999", Emergency.wouldRing(Action.Tap(2), dialler, emergency))
        assertEquals("999", Emergency.wouldRing(Action.Tap(2, confirmed = true), dialler, emergency))
        assertEquals("999", Emergency.wouldRing(Action.LongPress(2, confirmed = true), dialler, emergency))
        assertEquals("999", Emergency.wouldRing(Action.Type(2, "x"), dialler, emergency))
    }

    @Test
    fun `a contact saved with an emergency number counts too`() {
        val contact = screen("text" to "Police", "item" to "112", "button" to "Call")
        assertEquals("112", Emergency.wouldRing(Action.Tap(3, confirmed = true), contact, emergency))
    }

    @Test
    fun `other taps and other numbers are left alone`() {
        assertNull(Emergency.wouldRing(Action.Tap(3), dialler, emergency)) // Contacts
        assertNull(Emergency.wouldRing(Action.Tap(1), dialler, emergency)) // the digits field
        val friend = screen("text field" to "Phone Number=+44 20 7946 0958", "button" to "Call, dial")
        assertNull(Emergency.wouldRing(Action.Tap(2, confirmed = true), friend, emergency))
        assertNull(Emergency.wouldRing(Action.Scroll(com.matthias.valet.hands.Direction.Down), dialler, emergency))
        assertNull(Emergency.wouldRing(Action.Tap(2), null, emergency))
    }

    @Test
    fun `a hint that looks like a number isn't a typed number`() {
        val empty = screen("text field" to "Phone Number=112", "button" to "Call, dial", hint = true)
        assertNull(Emergency.wouldRing(Action.Tap(2, confirmed = true), empty, emergency))
    }

    @Test
    fun `a number inside other text isn't taken for the dialler's number`() {
        val chat = screen("text" to "Call 112 if it gets worse", "button" to "Call")
        assertNull(Emergency.wouldRing(Action.Tap(2, confirmed = true), chat, emergency))
    }

    @Test
    fun `an emergency number's card says so and offers only the keypad`() {
        val call = Action.Call("112", "Rescue", confirmed = false)
        val card = com.matthias.valet.hands.AskPerson.readBackForCall(call, emergency = true)!!
        assertTrue(card.emergency)
        assertEquals("Rescue's number, 112, is an emergency number. Open the keypad with it?", card.title)
        assertEquals(com.matthias.valet.hands.ReadBack.EMERGENCY_VERB, card.verb)
        assertTrue(card.sims.isEmpty() && card.from == null) // the keypad, not a SIM, decides
        val dial = com.matthias.valet.hands.AskPerson.readBackForCall(Action.Dial("112"), emergency = true)!!
        assertEquals("112 is an emergency number. Open the keypad with it?", dial.title)
        // An ordinary number keeps the ordinary card; a keypad for one has none.
        assertEquals("Call Rescue (555 1234)?", com.matthias.valet.hands.AskPerson.readBackForCall(Action.Call("555 1234", "Rescue", confirmed = false))!!.title)
        assertNull(com.matthias.valet.hands.AskPerson.readBackForCall(Action.Dial("555 1234")))
    }

    @Test
    fun `the spoken question names it an emergency number, and open is a yes`() {
        val card = com.matthias.valet.hands.AskPerson.readBackForCall(Action.Call("112", "Rescue", confirmed = false), emergency = true)!!
        val q = com.matthias.valet.hands.AskPerson.Question("call", "could call someone", "Phone", com.matthias.valet.hands.ReadBack.EMERGENCY_VERB, card)
        assertEquals("Rescue's number, 112, is an emergency number. Shall I open the keypad with it, so you can tap Call?",
            com.matthias.valet.voice.VoiceApproval.ask(q).line)
        val labels = com.matthias.valet.voice.VoiceApproval.labels(q)
        assertEquals(true, com.matthias.valet.voice.VoiceApproval.answer("yes", labels))
        assertEquals(true, com.matthias.valet.voice.VoiceApproval.answer("open it", labels))
        assertEquals(false, com.matthias.valet.voice.VoiceApproval.answer("no", labels))
        assertNull(com.matthias.valet.voice.VoiceApproval.answer("hmm what", labels))
    }
}
