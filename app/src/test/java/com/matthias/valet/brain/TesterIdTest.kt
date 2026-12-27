// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Tester ID is what the relay's tierOf compares: SHA-256 of the lowercased token, first 16 hex. */
class TesterIdTest {

    @Test
    fun `matches the relay's hash`() {
        // A made-up token; its hash computed the relay's way (crypto.subtle SHA-256, lowercased token).
        val token = "00000000-0000-4000-8000-000000000001"
        assertEquals(RELAY_HASH.take(16), TesterId.of(token))
        assertEquals(TesterId.of(token), TesterId.of(token.uppercase()))
        assertEquals(16, TesterId.of(token).length)
    }

    private companion object {
        const val RELAY_HASH = "11e594f481958c10e3015d0bf0447a22f068a8a647f475df15ce2c7ab4b8f3f1"
    }
}
