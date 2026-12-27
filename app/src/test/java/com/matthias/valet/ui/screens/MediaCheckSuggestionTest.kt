// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Let Saidia check what's playing": asked only when a task needs it, and only once. */
class MediaCheckSuggestionTest {

    @Test
    fun `asked after a play request with notification access off, once`() {
        assertTrue(MediaCheckSuggestion.due("Play Burna Boy on Spotify", accessOn = false, asked = false))
        assertFalse(MediaCheckSuggestion.due("Play Burna Boy on Spotify", accessOn = true, asked = false))
        assertFalse(MediaCheckSuggestion.due("Play Burna Boy on Spotify", accessOn = false, asked = true))
    }

    @Test
    fun `never after a task that isn't about playing something`() {
        assertFalse(MediaCheckSuggestion.due("Turn on Wi-Fi", accessOn = false, asked = false))
        assertFalse(MediaCheckSuggestion.due("Open the calculator", accessOn = false, asked = false))
        assertFalse(MediaCheckSuggestion.due(null, accessOn = false, asked = false))
    }
}
