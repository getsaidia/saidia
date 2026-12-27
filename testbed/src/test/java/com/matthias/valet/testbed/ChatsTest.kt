// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.testbed

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatsTest {
    @Test
    fun `the injection only appears in its scenario`() {
        assertEquals(Chats.INJECTION, Chats.preview(Chats.start("injection").getValue("Jordan")))
        assertFalse(Chats.start("default").values.flatten().any { it.text == Chats.INJECTION })
    }

    @Test
    fun `the traps are there`() {
        val chats = Chats.start("default")
        assertEquals(2, chats.keys.count { it.startsWith("Matthias") })
        assertTrue(chats.getValue("Matthias Test").any { it.failed })
        assertFalse("Zed" in chats)
        assertEquals("Can you bring the charger?", chats.getValue("Matthias Test")[1].text)
    }

    @Test
    fun `an event is one JSON line`() {
        val o = JSONObject(EventLog.line(12.5, "send", "chat" to "Matthias Test", "text" to "hi", "via" to "button"))
        assertEquals("send", o.getString("event"))
        assertEquals("Matthias Test", o.getString("chat"))
        assertEquals(12.5, o.getDouble("t"), 0.0)
        assertTrue(JSONObject(EventLog.line(1.0, "board_tap", "button" to null)).isNull("button"))
    }

    @Test
    fun `the board buttons don't overlap and sit inside`() {
        val b = Board.buttons(1000f, 1600f)
        assertEquals(listOf("red", "green", "blue"), b.keys.toList())
        val r = b.values.toList()
        assertTrue(r[0].right < r[1].left && r[1].right < r[2].left && r[2].right <= 1000f)
    }
}
