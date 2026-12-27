// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.Phase2Fixtures.el
import com.matthias.valet.hands.Phase2Fixtures.screen
import org.junit.Assert.assertEquals
import org.junit.Test

class HintsTest {

    private val chat = screen(
        el(1, "text field", "Search"),
        el(2, "list", "", scrollable = true, states = listOf("scrollable: down")),
        el(3, "item", "Matthias"),
        el(5, "button", "Attach"),
        el(9, "text field", "Message"),
    )

    @Test
    fun `typing into a button names the text fields there are`() {
        assertEquals("failed: [5] is a button, not a text field; text fields here: [1] \"Search\", [9] \"Message\"",
            Hints.notATextField(chat.element(5)!!, chat))
        assertEquals("failed: [3] is an item, not a text field; there's no text field on this screen",
            Hints.notATextField(chat.element(3)!!, screen(el(3, "item", "Matthias"))))
    }

    @Test
    fun `a scroll on something that can't names the lists`() {
        assertEquals("lists here: [2] list (scrollable: down)", Hints.lists(chat))
        assertEquals("nothing on this screen scrolls: try swipe", Hints.lists(screen(el(1, "button", "OK"))))
        val panel = ScreenText(ScreenFilter.PANEL_LINE + "\n[1] button \"OK\"", listOf(el(1, "button", "OK")))
        assertEquals("nothing in this panel scrolls: all of it is already on screen", Hints.lists(panel))
    }

    @Test
    fun `the closest apps share a word or are a slip away, and unrelated apps aren't offered`() {
        val apps = listOf("WhatsApp", "WhatsApp Business", "Settings", "Slack", "Spotify", "YouTube", "YouTube Music")
        assertEquals(listOf("WhatsApp Business", "WhatsApp"), Hints.closestApps("Whatsap Business", apps))
        assertEquals("WhatsApp", Hints.closestApps("Whatsap", apps).first())
        assertEquals(setOf("YouTube", "YouTube Music"), Hints.closestApps("youtube studio", apps).take(2).toSet())
        assertEquals(emptyList<String>(), Hints.closestApps("Banking", apps))
        assertEquals(Hints.MAX, Hints.closestApps("YouTub", apps + listOf("YouTube Kids", "YouTube TV")).size)
    }

    @Test
    fun `only a search bar may be tapped to type into it`() {
        assertEquals(true, Hints.tapsToType(el(1, "button", "Search settings")))
        assertEquals(true, Hints.tapsToType(el(1, "item", "id: search bar")))
        assertEquals(false, Hints.tapsToType(el(1, "button", "Add Cc/Bcc")))
        assertEquals(false, Hints.tapsToType(el(1, "text", "To")))
        assertEquals(false, Hints.tapsToType(el(1, "button", "Send")))
        assertEquals(false, Hints.tapsToType(el(1, "button", "Researcher")))
    }
}
