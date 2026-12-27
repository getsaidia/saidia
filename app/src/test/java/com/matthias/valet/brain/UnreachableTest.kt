// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UnreachableTest {

    @Test
    fun `the laptop over USB is named as such, with what to do`() {
        assertEquals("can't reach 127.0.0.1:11435, the laptop over USB. Plug the laptop in with its tunnel running, " +
            "or choose another brain on the Brain screen.", Http.unreachable("http://127.0.0.1:11435/api/chat"))
    }

    @Test
    fun `another server gets plain advice and no socket error`() {
        val said = Http.unreachable("http://100.64.0.5:11434/api/chat")
        assertEquals("can't reach 100.64.0.5:11434. Check that the server is on and this phone is online, " +
            "or choose another brain on the Brain screen.", said)
        assertFalse("Failed to connect" in said)
    }
}
