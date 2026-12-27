// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * "Remind me to call Mum at 6", "remind me in 20 minutes to check the oven": read by code into a
 * labelled Clock alarm or timer. The label
 * is what to be reminded of, as said ("Call Mum"); the Clock app shows it when it rings.
 *
 * - "in 20 minutes": a timer of that length.
 * - "at 6", "at 6:30 pm", "tonight at 7": an alarm at the next such time (with no am or pm, the
 *   next 6 o'clock to come: 6 pm at 3 pm, 6 am at 5 am). "Tonight" and "this evening" are pm,
 *   "this morning" am.
 * - "tomorrow at 9", "on Friday at 3" (no am or pm: 7 to 11 am, 1 to 6 pm, 12 noon, as the calendar
 *   reads it): an alarm only rings at the next such time, so when that's
 *   the day asked for (tomorrow's 9 when today's 9 has gone) it's an alarm; else a calendar
 *   event, filled in for the person to save ([Reminder.Event]).
 * - No time ("remind me to call Mum"): null, and the model asks.
 */
object ReminderWords {

    sealed class Reminder {
        abstract val label: String
        data class Timer(val seconds: Int, override val label: String) : Reminder()
        data class Alarm(val hour: Int, val minute: Int, override val label: String) : Reminder()
        /** [day]: "tomorrow" or a weekday's name; [start]: minutes after midnight. */
        data class Event(val day: String, val start: Int, override val label: String) : Reminder()
    }

    fun parse(request: String, now: LocalDateTime): Reminder? {
        val rest = REMIND.matchEntire(request.trim().trimEnd('.', '!'))?.groupValues?.get(1)?.trim() ?: return null
        val words = rest.split(Regex("\\s+"))
        // What first ("to call Mum at 6"): the shortest what whose rest is a time.
        if (WHAT_LEAD.containsMatchIn(rest)) {
            for (i in 2 until words.size) {
                val what = words.take(i).joinToString(" ")
                val whenSaid = words.drop(i).joinToString(" ")
                build(whenSaid, what, now)?.let { return it }
            }
        }
        // When first ("in 20 minutes to check the oven", "at 6 to call Mum").
        for (i in 1 until words.size) {
            val what = words.drop(i).joinToString(" ")
            if (!WHAT_LEAD.containsMatchIn(what)) continue
            build(words.take(i).joinToString(" "), what, now)?.let { return it }
        }
        return null
    }

    private fun build(whenSaid: String, what: String, now: LocalDateTime): Reminder? {
        val label = label(what) ?: return null
        IN.matchEntire(whenSaid)?.let { m ->
            val seconds = Spoken.duration(m.groupValues[1]) ?: return null
            return if (seconds in 1..Shortcuts.MAX_TIMER_SECONDS) Reminder.Timer(seconds, label) else null
        }
        var t = whenSaid.trim()
        var day: String? = null
        var half: String? = null
        DAY_BEFORE.matchEntire(t)?.let { m -> day = m.groupValues[1].lowercase(); t = m.groupValues[2] }
            ?: DAY_AFTER.matchEntire(t)?.let { m -> day = m.groupValues[2].lowercase(); t = m.groupValues[1] }
        when (day) {
            "tonight", "this evening", "this afternoon" -> { half = "pm"; day = null }
            "this morning" -> { half = "am"; day = null }
            "today" -> day = null
        }
        t = AT.replace(t.trim(), "")
        if (t.isEmpty() || !t.first().isDigit() && !t.startsWith("noon") && !t.startsWith("midnight")) return null
        val clock = Spoken.clock(t) ?: return null
        val said = clock.half ?: half
        var hour = clock.hour
        if (said == "pm" && hour in 1..11) hour += 12
        if (said == "am" && hour == 12) hour = 0
        val minute = clock.minute
        // Another day, no am or pm: as the calendar reads it (EventWords): 7 to 11 am, 1 to 6 pm, 12 noon.
        if (said == null && day != null && hour in 1..12) hour = if (hour in 7..12) hour else hour + 12
        // Today, no am or pm: the next such time to come, within 12 hours.
        else if (said == null && hour in 1..12) {
            val am = hour % 12
            val first = listOf(am, am + 12).map { now.toLocalDate().atTime(it, minute) }.firstOrNull { it.isAfter(now) }
            hour = first?.hour ?: am
        }
        val at = now.toLocalDate().atTime(hour, minute)
        val nextRing = if (at.isAfter(now)) at else at.plusDays(1)
        val wanted = when (day) {
            null -> return Reminder.Alarm(hour, minute, label)
            "tomorrow" -> now.toLocalDate().plusDays(1)
            else -> {
                val dow = DayOfWeek.valueOf(day!!.uppercase())
                var d = now.toLocalDate().plusDays(1)
                while (d.dayOfWeek != dow) d = d.plusDays(1)
                d
            }
        }
        return if (nextRing.toLocalDate() == wanted) Reminder.Alarm(hour, minute, label)
            else Reminder.Event(day!!, hour * 60 + minute, label)
    }

    /** "to call Mum" -> "Call Mum"; "about the meeting" -> "The meeting". Null if nothing's left. */
    private fun label(what: String): String? {
        val t = WHAT_LEAD.replace(what.trim(), "").trim().trim('"', '\u201c', '\u201d').trim()
        if (t.isEmpty() || t.length > MAX_LABEL || t.split(Regex("\\s+")).size > 12) return null
        return t.replaceFirstChar { it.uppercaseChar() }
    }

    private const val MAX_LABEL = 60
    private const val DAYS = "tomorrow|today|tonight|this evening|this afternoon|this morning|monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private val REMIND = Regex("^(?:please\\s+)?remind me\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val WHAT_LEAD = Regex("^(?:to|that|about|of)\\s+", RegexOption.IGNORE_CASE)
    private val IN = Regex("^in\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val AT = Regex("^(?:at|for|by)\\s+", RegexOption.IGNORE_CASE)
    private val DAY_BEFORE = Regex("^(?:on\\s+)?($DAYS)(?:\\s+(?:at|by)\\s+|\\s+)(.+)$", RegexOption.IGNORE_CASE)
    private val DAY_AFTER = Regex("^(.+?)\\s+(?:on\\s+)?($DAYS)$", RegexOption.IGNORE_CASE)
}
