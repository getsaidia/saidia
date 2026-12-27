// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualAppsTest {
    private fun el(n: Int, kind: String, label: String): ScreenElement {
        val box = Box(0, n * 120, 1080, n * 120 + 120)
        return ScreenElement(n, kind, label, emptyList(), box, ScreenNode(className = "View", text = label, box = box, clickable = true))
    }
    private fun screen(app: String, vararg e: ScreenElement) =
        ScreenText((listOf("App: $app") + e.map { it.describe() }).joinToString("\n"), e.toList())

    /** The Redmi's picker as Saidia read it (HyperOS 1.0). */
    private val redmi = screen("Security Core Component",
        el(1, "button", "id: dialog dim bg"), el(2, "button", "Select app"), el(3, "button", "WhatsApp"), el(4, "button", "WhatsApp"))

    @Test
    fun `the Redmi's picker opens the main WhatsApp, and the second only when it's named`() {
        assertEquals(3, DualApps.choice(redmi, "WhatsApp", second = false))
        assertEquals(4, DualApps.choice(redmi, "WhatsApp", second = true))
        // Made up: a picker of items, as Android's own chooser shows apps.
        val items = screen("Android System", el(1, "text", "Open with"), el(2, "item", "WhatsApp"), el(3, "item", "WhatsApp"), el(4, "button", "Just once"))
        assertEquals(2, DualApps.choice(items, "whatsapp", second = false))
    }

    @Test
    fun `screens that only show the app twice aren't pickers`() {
        // MIUI's home screen shows a dual app's two icons.
        assertNull(DualApps.choice(screen("Home screen", el(1, "icon", "WhatsApp"), el(2, "icon", "WhatsApp")), "WhatsApp", false))
        // Inside the app itself.
        assertNull(DualApps.choice(screen("WhatsApp", el(1, "button", "WhatsApp"), el(2, "button", "WhatsApp")), "WhatsApp", false))
        // Once only, or another app's name, or a long list of it.
        assertNull(DualApps.choice(screen("Security Core Component", el(1, "button", "WhatsApp")), "WhatsApp", false))
        assertNull(DualApps.choice(redmi, "Telegram", false))
        assertNull(DualApps.choice(screen("Files", *(1..5).map { el(it, "item", "WhatsApp") }.toTypedArray()), "WhatsApp", false))
        // Text that only says the name isn't a choice.
        assertNull(DualApps.choice(screen("Security Core Component", el(1, "text", "WhatsApp"), el(2, "text", "WhatsApp")), "WhatsApp", false))
        assertNull(DualApps.choice(null, "WhatsApp", false))
    }

    @Test
    fun `the second copy is asked for only by name`() {
        listOf("open my second WhatsApp", "message Sam on the other WhatsApp", "Open WhatsApp 2", "open dual whatsapp",
            "call Matthias on my 2nd WhatsApp").forEach { assertTrue(it, DualApps.wantsSecond(it, "WhatsApp")) }
        listOf("open WhatsApp", "message Sam on WhatsApp", "set a timer for 2 minutes", "message the other Sam on WhatsApp",
            "WhatsApp Sam 2 photos").forEach { assertFalse(it, DualApps.wantsSecond(it, "WhatsApp")) }
        assertEquals("WhatsApp", DualApps.baseName("my second WhatsApp"))
        assertEquals("WhatsApp", DualApps.baseName("WhatsApp 2"))
        assertEquals("WhatsApp", DualApps.baseName("the other WhatsApp"))
        assertEquals("WhatsApp", DualApps.baseName("WhatsApp"))
        assertEquals("Second", DualApps.baseName("Second"))
        // The route opens the app itself; its picker takes the copy asked for.
        assertEquals(Action.OpenApp("WhatsApp"), Router.route("open my second WhatsApp")?.action)
        assertEquals(Action.OpenApp("WhatsApp"), Router.route("open WhatsApp 2")?.action)
        assertEquals(Action.OpenApp("WhatsApp"), Router.route("open WhatsApp")?.action)
    }
}
