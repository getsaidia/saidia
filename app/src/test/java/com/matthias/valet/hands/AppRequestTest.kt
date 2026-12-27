// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.brain.ValetLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's waiting request always hears its end: the "Don't call" hang on the tablet. */
class AppRequestTest {

    @Test
    fun `lines go to the app until the script's last line`() {
        val r = AppRequest()
        val got = mutableListOf<String>()
        r.start { got.add(it) }
        r.send(">>> shortcut call \"Mum\" 0800 -> failed: not done: this calls Mum (0800), so the person must OK it first; the person said no on the phone")
        r.send("Script stopped")
        r.send("late line")
        assertEquals(2, got.size)
        assertFalse(r.waiting)
    }

    @Test
    fun `a request on the link ends the app's request with a reason, instead of leaving it waiting`() {
        val r = AppRequest()
        val got = mutableListOf<String>()
        r.start { got.add(it) }
        r.replace("a request on the tools' debug link replaced this one")
        assertFalse(r.waiting)
        assertEquals("Script stopped", got.last())
        val lines = ValetLines(got)
        assertTrue(lines.finished)
        assertEquals("failed: a request on the tools' debug link replaced this one", lines.results.single())
        r.replace("again") // nothing waiting: nothing said
        assertEquals(2, got.size)
    }

    @Test
    fun `a new request from the app ends the one still waiting`() {
        val r = AppRequest()
        val first = mutableListOf<String>()
        val second = mutableListOf<String>()
        r.start { first.add(it) }
        r.start { second.add(it) }
        assertEquals("Script stopped", first.last())
        r.send("Script finished")
        assertEquals(listOf("Script finished"), second)
    }

    @Test
    fun `WhatsApp before it's set up is recognised from its screen`() {
        assertTrue(WhatsAppScreens.notSetUp("App: WhatsApp\n[1] text \"Welcome to WhatsApp\"\n[2] button \"Agree and continue\""))
        assertTrue(WhatsAppScreens.notSetUp("App: WhatsApp\n[1] heading \"Enter your phone number\""))
        assertFalse(WhatsAppScreens.notSetUp("App: WhatsApp\n[1] text \"Mum\"\n[2] text field \"Message\""))
        // Only WhatsApp's own screen counts, not a message about it elsewhere.
        assertFalse(WhatsAppScreens.notSetUp("App: Messages\n[1] text \"Welcome to WhatsApp\""))
    }

    @Test
    fun `only WhatsApp's chat window ends the wait after opening a chat`() {
        assertTrue(WhatsAppScreens.isChatWindow("com.whatsapp", "com.whatsapp.Conversation"))
        assertFalse(WhatsAppScreens.isChatWindow("com.whatsapp", "com.whatsapp.contact.ui.picker.ContactPicker"))
        assertFalse(WhatsAppScreens.isChatWindow("com.whatsapp", "com.whatsapp.home.ui.HomeActivity"))
        assertFalse(WhatsAppScreens.isChatWindow("com.whatsapp.w4b", "com.whatsapp.Conversation"))
        assertFalse(WhatsAppScreens.isChatWindow("com.whatsapp", null))
    }
}
