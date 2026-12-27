// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The run log's battery line (track J): what's written, what's left out, and a run's use. */
class BatteryLineTest {

    @Test
    fun `the readings a phone gives are written`() {
        val line = BatteryLine.of(level = 81, chargeUah = 2_950_000, currentUa = -412_000, tenthsC = 312, millivolts = 4012,
            plugged = false, cpuMs = 15_230, rxBytes = 1_048_576, txBytes = 204_800)
        assertEquals(81, line.getInt("level"))
        assertEquals(2_950_000, line.getInt("charge_uah"))
        assertEquals(-412_000, line.getInt("current_ua"))
        assertEquals(31.2, line.getDouble("temp_c"), 0.001)
        assertEquals(4012, line.getInt("mv"))
        assertEquals(false, line.getBoolean("plugged"))
        assertEquals(15_230L, line.getLong("cpu_ms"))
        assertEquals(1_048_576L, line.getLong("rx_bytes"))
        assertEquals(204_800L, line.getLong("tx_bytes"))
    }

    @Test
    fun `readings the phone doesn't have are left out, not written as numbers`() {
        val line = BatteryLine.of(level = Int.MIN_VALUE, chargeUah = 0, currentUa = Int.MIN_VALUE, tenthsC = Int.MIN_VALUE,
            millivolts = null, plugged = null, cpuMs = 900, rxBytes = -1, txBytes = -1)
        for (k in listOf("level", "charge_uah", "current_ua", "temp_c", "mv", "plugged", "rx_bytes", "tx_bytes")) assertFalse(k, line.has(k))
        assertEquals(900L, line.getLong("cpu_ms"))
    }

    @Test
    fun `a run's use is the end minus the start, with the charge used counted up`() {
        val start = JSONObject().put("level", 81).put("charge_uah", 2_950_000).put("cpu_ms", 15_230).put("rx_bytes", 1000).put("tx_bytes", 500)
        val end = JSONObject().put("level", 80).put("charge_uah", 2_941_500).put("cpu_ms", 19_730).put("rx_bytes", 61_000)
        val used = BatteryLine.used(start, end)
        assertEquals(1L, used.getLong("level"))
        assertEquals(8_500L, used.getLong("charge_uah"))
        assertEquals(4_500L, used.getLong("cpu_ms"))
        assertEquals(60_000L, used.getLong("rx_bytes"))
        assertFalse(used.has("tx_bytes")) // the end line didn't have it
    }
}
