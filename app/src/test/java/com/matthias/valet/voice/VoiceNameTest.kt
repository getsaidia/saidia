// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** The voice name off the front of a request, before routing; never a real first word on a guess. */
class VoiceNameTest {

    private fun strip(s: String, name: String = "Felix") = VoiceName.strip(s, name)

    @Test
    fun `the name, with or without a greeting or a comma, comes off`() {
        for (s in listOf("Felix, call Mum", "Felix call Mum", "Hey Felix, call Mum", "Okay Felix call Mum", "ok felix. call Mum",
                "Hello Felix! call Mum", "felix's call Mum"))
            assertEquals(s, "call Mum", strip(s))
    }

    @Test
    fun `the recogniser's look-alikes come off after a greeting or before a comma`() {
        for (s in listOf("Hey Phelix, call Mum", "Hey Helix call Mum", "Phelix, call Mum", "Hey Félix call Mum", "Hey Feelix, call Mum", "Hey Feliks call Mum"))
            assertEquals(s, "call Mum", strip(s))
    }

    @Test
    fun `real first words stay`() {
        for (s in listOf("Helix piercing ideas", "Phoenix weather tomorrow", "Hey Phoenix, call Mum", "Call Felix", "Felix",
                "Hey Felix", "Turn on Wi-Fi", "Hey there, call Mum", "Felicity call Mum"))
            assertEquals(s, s, strip(s))
    }

    @Test
    fun `it goes by the name chosen, not a fixed word`() {
        assertEquals("call Mum", strip("Hey Clara, call Mum", name = "Clara"))
        assertEquals("Hey Felix, call Mum", strip("Hey Felix, call Mum", name = "Clara"))
        assertEquals("call Mum", strip("Bruno call Mum", name = "Bruno"))
    }
}
