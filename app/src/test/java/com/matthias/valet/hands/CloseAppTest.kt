// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloseAppTest {
    private fun n(text: String? = null, desc: String? = null, vararg actions: String) = CloseApp.Node(text, desc, actions.toList())
    private fun card(nodes: List<CloseApp.Node>, label: String) = CloseApp.card(nodes, label) { it }

    @Test
    fun `the card is the node described as the app, as Pixel's Recents has it`() {
        // The Android 15 emulator's Recents: a "task" view described "YouTube", its icon, a "Home" view.
        val nodes = listOf(n(desc = "Home"), n(desc = "Settings", actions = arrayOf("Close")), n(desc = "YouTube", actions = arrayOf("Close")), n(text = "Screenshot"))
        assertEquals("YouTube", card(nodes, "YouTube")?.description)
        assertEquals("YouTube", card(nodes, "youtube")?.description)
        assertNull(card(nodes, "WhatsApp"))
        // "YouTube Music" is another app, never YouTube's card.
        assertNull(card(listOf(n(desc = "YouTube Music")), "YouTube"))
        // Some launchers add a state after a comma.
        assertEquals("WhatsApp, locked", card(listOf(n(desc = "WhatsApp, locked")), "WhatsApp")?.description)
        // A text label only when no card is described.
        assertEquals("Chrome", card(listOf(n(text = "Chrome")), "Chrome")?.text)
    }

    @Test
    fun `the home screen's icon is never a card`() {
        // Pixel draws Recents and Home in one tree: the "YouTube" icon is small.
        val icon = CloseApp.Node("YouTube", "YouTube", listOf("Close"), big = false)
        assertNull(card(listOf(icon), "YouTube"))
        assertFalse(CloseApp.showsCards(listOf(icon)) { it })
        assertTrue(CloseApp.showsCards(listOf(icon, n(desc = "Settings"))) { it })
    }

    @Test
    fun `a card's own way to go is found by its label`() {
        assertEquals("Close", CloseApp.closeAction(listOf("App info", "Close")))
        assertEquals("Dismiss", CloseApp.closeAction(listOf("Dismiss")))
        assertEquals("Remove from recents", CloseApp.closeAction(listOf("Split screen", "Remove from recents")))
        assertNull(CloseApp.closeAction(listOf("App info", "Split screen", "Pin")))
    }

    @Test
    fun `Recents is the launcher's or the system UI's`() {
        assertTrue(CloseApp.isRecentsPackage("com.google.android.apps.nexuslauncher", "com.google.android.apps.nexuslauncher"))
        assertTrue(CloseApp.isRecentsPackage("com.miui.home", null))
        assertTrue(CloseApp.isRecentsPackage("com.sec.android.app.launcher", null))
        assertFalse(CloseApp.isRecentsPackage("com.google.android.youtube", "com.google.android.apps.nexuslauncher"))
        assertFalse(CloseApp.isRecentsPackage(null, null))
    }
}
