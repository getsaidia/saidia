// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Process
import org.json.JSONObject

/**
 * The battery line in each run log's start and end records, for measuring Valet's battery use: a run's cost is its
 * end line minus its start line.
 *
 * Only the phone's battery and Valet's own counters: never another app's. The charge counter
 * means something only with the cable out (on USB the phone is charging); CPU time and bytes
 * count either way. The phone model's GPU work isn't in the CPU time.
 */
object BatteryLine {

    fun read(context: Context): JSONObject {
        val bm = context.getSystemService(BatteryManager::class.java)
        // A null receiver returns the last battery broadcast without registering anything.
        val sticky = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        return of(
            level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            chargeUah = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            currentUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            tenthsC = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE),
            millivolts = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE),
            plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 },
            cpuMs = Process.getElapsedCpuTime(),
            rxBytes = TrafficStats.getUidRxBytes(Process.myUid()),
            txBytes = TrafficStats.getUidTxBytes(Process.myUid()),
        )
    }

    /**
     * The line from raw readings. A reading the phone doesn't give (null, Int.MIN_VALUE, or
     * Android's UNSUPPORTED -1 for bytes) is left out rather than written as a number.
     */
    fun of(
        level: Int?, chargeUah: Int?, currentUa: Int?, tenthsC: Int?, millivolts: Int?, plugged: Boolean?,
        cpuMs: Long?, rxBytes: Long?, txBytes: Long?,
    ): JSONObject = JSONObject().apply {
        fun known(i: Int?) = i?.takeIf { it != Int.MIN_VALUE && it != Int.MAX_VALUE }
        known(level)?.takeIf { it in 0..100 }?.let { put("level", it) }
        // 0 is what many phones report for a counter they don't have.
        known(chargeUah)?.takeIf { it > 0 }?.let { put("charge_uah", it) }
        known(currentUa)?.takeIf { it != 0 }?.let { put("current_ua", it) }
        known(tenthsC)?.let { put("temp_c", it / 10.0) }
        known(millivolts)?.takeIf { it > 0 }?.let { put("mv", it) }
        plugged?.let { put("plugged", it) }
        cpuMs?.takeIf { it >= 0 }?.let { put("cpu_ms", it) }
        rxBytes?.takeIf { it >= 0 }?.let { put("rx_bytes", it) }
        txBytes?.takeIf { it >= 0 }?.let { put("tx_bytes", it) }
    }

    /** End minus start, for the fields both have: what one run used. */
    fun used(start: JSONObject, end: JSONObject): JSONObject = JSONObject().apply {
        for (k in listOf("charge_uah", "cpu_ms", "rx_bytes", "tx_bytes", "level")) {
            if (start.has(k) && end.has(k)) {
                // The charge counter goes down as the battery is used: report what was used.
                val d = end.getLong(k) - start.getLong(k)
                put(k, if (k == "charge_uah" || k == "level") -d else d)
            }
        }
    }
}
