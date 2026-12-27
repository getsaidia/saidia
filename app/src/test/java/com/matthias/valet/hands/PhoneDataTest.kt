// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDataTest {

    @Test
    fun `queries are told apart from scripts`() {
        assertTrue(PhoneData.isQuery("""{"query":"battery"}"""))
        assertFalse(PhoneData.isQuery("""{"action":"home"}"""))
        assertFalse(PhoneData.isQuery("""[{"action":"home"}]"""))
        assertFalse(PhoneData.isQuery("""{"step":{"n":1},"actions":[]}"""))
    }

    @Test
    fun `a query names known values only`() {
        assertEquals(PhoneData.Parsed.Query(listOf("battery", "screen_brightness")),
            PhoneData.parse("""{"query":["battery","screen_brightness","battery"]}"""))
        assertEquals(PhoneData.Parsed.Query(PhoneData.ALL), PhoneData.parse("""{"query":"all"}"""))
        val bad = PhoneData.parse("""{"query":["android_id"]}""") as PhoneData.Parsed.Bad
        assertTrue(bad.message, bad.message.startsWith("unknown \"android_id\"; known: battery"))
    }

    @Test
    fun `every setting the task suite checks can be read`() {
        for (name in listOf("bluetooth_on", "accelerometer_rotation", "screen_brightness", "screen_brightness_mode", "screen_off_timeout")) {
            assertTrue(name, name in PhoneData.ALL)
        }
        assertTrue("dark_mode" in PhoneData.ALL) // the suite's `cmd uimode night`
    }

    @Test
    fun `answers say unknown rather than guess`() {
        assertEquals("Data: battery=68% charging", PhoneData.line("battery", PhoneData.battery(68, true)))
        assertEquals("Data: battery=unknown", PhoneData.line("battery", PhoneData.battery(-1, null)))
        assertEquals("Data: screen_brightness=43", PhoneData.line("screen_brightness", "43"))
    }
}
