// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.time.LocalDateTime

/**
 * Whether an alarm Saidia asked the Clock app for is set, from Android's next alarm
 * ([android.app.AlarmManager.getNextAlarmClock]), read before and after.
 *
 * Xiaomi's Clock (HyperOS, Android 16, Xiaomi tablet) reports a reminder before the alarm as
 * the next alarm: 18:50 set, "next alarm" 17:50, an hour early. So an exact time can't be asked
 * for there. The alarm counts as set when Android's next alarm:
 * - is the asked time (an alarm then exists, whether or not it was there before), or
 * - changed since before the ask, and is the asked time or up to [EARLY_MINUTES] before it, or
 * - changed, its own app is a clock app, and it's between now and the asked time.
 * Never when it's another app's (Redmi: a Calendar reminder, com.android.providers.calendar, held Android's next
 * alarm), nor when it's after the asked time: Android gives the earliest alarm, and the one just set is
 * at the asked time. Otherwise it isn't confirmed (an earlier alarm hides ours, say), and the
 * route says it couldn't check.
 */
object AlarmCheck {
    /** Android's next alarm: when it rings, and the app whose intent shows it (showIntent's creator). */
    data class Next(val at: LocalDateTime, val creator: String?)

    const val EARLY_MINUTES = 60L

    /** When [hour]:[minute] next comes after [now]: today, or tomorrow once it has passed. */
    fun due(hour: Int, minute: Int, now: LocalDateTime): LocalDateTime {
        val t = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        return if (t.isAfter(now)) t else t.plusDays(1)
    }

    fun isSet(hour: Int, minute: Int, before: Next?, after: Next?, now: LocalDateTime): Boolean {
        val next = after ?: return false
        if (next.creator != null && !isClockApp(next.creator)) return false
        val due = due(hour, minute, now)
        if (next.at == due) return true
        if (next.at == before?.at || next.at.isAfter(due)) return false
        if (!next.at.isBefore(due.minusMinutes(EARLY_MINUTES))) return true
        return next.creator != null && next.at.isAfter(now)
    }

    fun isClockApp(pkg: String?): Boolean = pkg != null && Regex("clock|alarm", RegexOption.IGNORE_CASE).containsMatchIn(pkg)

    /**
     * Whether Android's next alarm is known to be early on this phone, so no time should be spoken
     * from it ("your next alarm is 5:50 pm" for a 6:50 alarm could make someone late): a Xiaomi,
     * Redmi or POCO phone whose next alarm comes from Xiaomi's Clock (com.android.deskclock).
     */
    fun earlyOn(manufacturer: String?, brand: String?, creator: String?): Boolean =
        creator == XIAOMI_CLOCK && listOfNotNull(manufacturer, brand).any { it.lowercase() in XIAOMI }

    /**
     * Whether Android's next alarm can't be said as the person's next alarm: known early here
     * ([earlyOn]), or another app's, such as a Calendar reminder (the Redmi), which hides the Clock's.
     */
    fun unsure(manufacturer: String?, brand: String?, creator: String?): Boolean =
        earlyOn(manufacturer, brand, creator) || (creator != null && !isClockApp(creator))

    const val XIAOMI_CLOCK = "com.android.deskclock"
    private val XIAOMI = setOf("xiaomi", "redmi", "poco")
}
