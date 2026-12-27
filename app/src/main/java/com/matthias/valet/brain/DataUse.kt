// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.Context
import org.json.JSONObject

/**
 * The mobile data one task used (PRD, "Mobile data": show data used per task, and let me set a
 * monthly limit). [sent]/[received]: bytes; from Android's count of the app's own traffic when
 * the phone gives it ([measured] true), which includes headers, encryption and retries;
 * otherwise the request and answer bodies Valet counted itself, a slight undercount.
 */
data class DataUsed(val sent: Long, val received: Long, val screenshots: Int, val screenshotBytes: Long, val measured: Boolean) {
    val total get() = sent + received

    fun toJson(): JSONObject = JSONObject().put("sent_bytes", sent).put("received_bytes", received)
        .put("screenshots", screenshots).put("screenshot_bytes", screenshotBytes)
        .put("counted", if (measured) "the app's traffic (Android's TrafficStats)" else "request and answer bodies")

    /** "Data used: 46 KB (2 screenshots)". */
    fun line(): String = "Data used: ${format(total)}" +
        if (screenshots > 0) " (${screenshots} screenshot${if (screenshots == 1) "" else "s"})" else ""

    companion object {
        /** Bytes for people: "820 B", "46 KB", "1.3 MB". */
        fun format(bytes: Long): String = when {
            bytes < 1_000 -> "$bytes B"
            bytes < 1_000_000 -> "${Math.round(bytes / 1_000.0)} KB"
            else -> "%.1f MB".format(java.util.Locale.ROOT, bytes / 1_000_000.0)
        }
    }
}

/**
 * The month's total, kept on the phone, against the person's limit. A first version only
 * warns: nothing is stopped when the limit is passed.
 */
class MonthlyData(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("data_use", Context.MODE_PRIVATE)

    /** The limit in MB; 0 means none. */
    var limitMb: Int
        get() = prefs.getInt("limit_mb", 0)
        set(v) = prefs.edit().putInt("limit_mb", v.coerceAtLeast(0)).apply()

    /** Bytes used this calendar month by tasks with a brain off the phone. */
    fun thisMonth(today: java.time.LocalDate = java.time.LocalDate.now()): Long =
        if (prefs.getString("month", null) == month(today)) prefs.getLong("bytes", 0) else 0

    fun add(bytes: Long, today: java.time.LocalDate = java.time.LocalDate.now()) {
        prefs.edit().putString("month", month(today)).putLong("bytes", thisMonth(today) + bytes).apply()
    }

    /** "This month: 3.2 MB of 50 MB", with a warning once past the limit. */
    fun line(): String = MonthlyData.line(thisMonth(), limitMb)

    fun over(): Boolean = limitMb > 0 && thisMonth() >= limitMb * 1_000_000L

    companion object {
        fun month(day: java.time.LocalDate) = "%04d-%02d".format(day.year, day.monthValue)

        fun line(used: Long, limitMb: Int): String = when {
            limitMb <= 0 -> "This month: ${DataUsed.format(used)}"
            used >= limitMb * 1_000_000L -> "This month: ${DataUsed.format(used)}, over your $limitMb MB limit"
            else -> "This month: ${DataUsed.format(used)} of $limitMb MB"
        }
    }
}

/**
 * Whether to offer "Try with Gemini?" after a run (PRD: Valet may suggest cloud when local
 * gets stuck; it never switches without asking). Only for the model on the phone, only when
 * the run didn't finish, and only for runs where the model did work.
 */
object CloudOffer {

    /** Endings where the model went round or gave up. */
    private val STUCK = setOf("loop_stop", "step_limit", "gave_up", "false_done", "brain_offline")
    /** The person stopped it after this long: probably too slow for them. */
    const val SLOW_S = 30.0

    fun shouldOffer(where: Brain.Where, endedBy: String, steps: Int, seconds: Double): Boolean {
        if (where != Brain.Where.PHONE) return false
        if (endedBy in STUCK) return true
        return endedBy == "stopped" && steps >= 1 && seconds >= SLOW_S
    }
}
