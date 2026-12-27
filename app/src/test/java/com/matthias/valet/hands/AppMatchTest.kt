// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatchTest {
    private val labels = listOf("Chowdeck", "Chrome", "WhatsApp", "WhatsApp Business", "Settings", "WiFi Analyzer", "Phone", "Bolt", "Spotify")
    private val packages = listOf("com.chowdeck.app", "com.android.chrome", "com.whatsapp", "com.whatsapp.w4b", "com.android.settings",
        "com.example.wifi", "com.google.android.dialer", "ee.mtakso.client", "com.spotify.music")
    private fun pick(w: String, strict: Boolean) = AppMatch.pick(labels, packages, w, strict)?.let { labels[it] }

    @Test
    fun `an app named in a request is found by its very name, give or take spaces, case and a letter`() {
        assertEquals("Chowdeck", pick("chow deck", strict = true))
        assertEquals("Chowdeck", pick("Chow Deck", strict = true))
        assertEquals("Chowdeck", pick("chowdek", strict = true))
        assertEquals("Spotify", pick("spotify", strict = true))
        assertEquals("WhatsApp", pick("whats app", strict = true))
        assertEquals("Bolt", pick("bolt", strict = true))
    }

    @Test
    fun `strict never takes an app the name is only part of`() {
        assertNull(pick("wifi", strict = true))      // not WiFi Analyzer
        // "whats" does give WhatsApp: a recogniser writes "whats app", and a last "app" is dropped (Spoken.sameApp).
        assertNull(pick("tuesday", strict = true))
        assertNull(pick("dark mode", strict = true))
        assertNull(pick("bot", strict = true))       // too short for a spelling slip
    }

    @Test
    fun `ordinary open_app still takes the start of a name, a package, and now a close spelling`() {
        assertEquals("WhatsApp", pick("whats", strict = false))
        assertEquals("WiFi Analyzer", pick("wifi", strict = false))
        assertEquals("Chrome", pick("com.android.chrome", strict = false))
        assertEquals("Chowdeck", pick("chowdek", strict = false))
    }

    @Test
    fun `two apps equally close are neither`() {
        assertNull(AppMatch.pick(listOf("Glovo", "Globo"), listOf("a", "b"), "Glogo", strict = true))
    }
}
