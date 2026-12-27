// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * "Add a calendar event called Design session today from 7 pm to 8 pm, with the note: …" read
 * into an [Action.AddEvent] (Xiaomi tablet: the model got the title into Google Calendar, then stuck on its hour
 * wheel for 15 steps). The calendar's own editor opens filled
 * in, and the person checks it and taps Save, so a time read wrong is seen before it's kept.
 *
 * Read from the end: the note (everything after "note:"), then the time, the day and "to my
 * calendar", in any order; what's left after "add an event called" is the title. Anything it
 * can't read whole goes to the model, as before.
 */
object EventWords {

    /** What was said: [day] null (no day said: the editor's own default), [start] minutes after midnight or null (all day). */
    data class Spec(val title: String, val day: String?, val start: Int?, val minutes: Int, val note: String?)

    private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private const val DAY_WORDS = "today|tonight|this evening|this afternoon|this morning|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday"

    private val NOTE = Regex(",?\\s+(?:with\\s+)?(?:the\\s+|a\\s+)?(?:note|notes|description|details)\\s*(?::|saying|that says)?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val CALENDAR = Regex(",?\\s+(?:to|in|on|into)\\s+(?:my|the)\\s+calendar$", RegexOption.IGNORE_CASE)
    private val DAY = Regex(",?\\s+(?:on\\s+|for\\s+)?(?:this\\s+(?=(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)))?($DAY_WORDS)$", RegexOption.IGNORE_CASE)
    private val RANGE = Regex(",?\\s+(?:from\\s+|between\\s+)?(\\S+(?:\\s*[ap]\\.?\\s?m\\.?)?)\\s+(?:to|until|till|and|-|\u2013)\\s+(\\S+(?:\\s*[ap]\\.?\\s?m\\.?)?)$", RegexOption.IGNORE_CASE)
    private val AT = Regex(",?\\s+at\\s+(\\S+(?:\\s*[ap]\\.?\\s?m\\.?)?)$", RegexOption.IGNORE_CASE)
    private val FOR = Regex(",?\\s+for\\s+((?:an?|one|two|three|four|half|\\d+)\\b.*?(?:hours?|minutes?|mins?|hrs?)(?:\\s+and\\s+a\\s+half)?)$", RegexOption.IGNORE_CASE)

    private val EVENT = Regex("^(?:add|create|make|put|schedule|set up|book)\\s+(?:a\\s+|an\\s+|the\\s+|new\\s+)*(?:calendar\\s+)?" +
        "(event|appointment|meeting|entry)(?:\\s+(?:called|named|titled|for|about))?\\s*:?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ANYTHING = Regex("^(?:add|put|schedule)\\s+(.+)$", RegexOption.IGNORE_CASE)
    /** A second task inside the title ("Lunch and set a timer"): the model's. */
    private val SECOND_TASK = Regex("\\b(?:and|then)\\s+(?:also\\s+)?(?:set|send|text|call|open|play|turn|remind|message|email|add)\\b", RegexOption.IGNORE_CASE)
    private const val MAX_TITLE = 100

    fun parse(request: String): Spec? {
        var t = request.trim()
        var note: String? = null
        NOTE.find(t)?.let { m -> note = m.groupValues[1].trim().removeSurrounding("\"").trim().ifEmpty { null }; t = t.substring(0, m.range.first) }
        var day: String? = null
        var range: Pair<Spoken.Clock, Spoken.Clock>? = null
        var at: Spoken.Clock? = null
        var minutes: Int? = null
        var onCalendar = false
        while (true) {
            val before = t
            CALENDAR.find(t)?.let { onCalendar = true; t = t.substring(0, it.range.first) }
            if (day == null) DAY.find(t)?.let { day = it.groupValues[1].lowercase(); t = t.substring(0, it.range.first) }
            if (range == null && at == null) RANGE.find(t)?.let { m ->
                val a = Spoken.clock(m.groupValues[1]); val b = Spoken.clock(m.groupValues[2])
                if (a != null && b != null) { range = a to b; t = t.substring(0, m.range.first) }
            }
            if (range == null && at == null) AT.find(t)?.let { m -> Spoken.clock(m.groupValues[1])?.let { at = it; t = t.substring(0, m.range.first) } }
            if (minutes == null) FOR.find(t)?.let { m -> Spoken.duration(m.groupValues[1])?.let { minutes = it / 60; t = t.substring(0, m.range.first) } }
            if (t == before) break
        }
        t = t.trim().trimEnd(',').trim()
        val title = EVENT.matchEntire(t)?.let { m ->
            val rest = m.groupValues[2].trim()
            // "Set up a meeting with Matthias": the title keeps what it is.
            if (rest.lowercase().startsWith("with ")) m.groupValues[1].replaceFirstChar { it.uppercase() } + " " + rest else rest
        } ?: if (onCalendar) ANYTHING.matchEntire(t)?.groupValues?.get(1)?.trim() else null
        if (title.isNullOrBlank() || title.length > MAX_TITLE || SECOND_TASK.containsMatchIn(title) ||
            title.lowercase() in setOf("called", "named", "titled", "for", "about")) return null
        val evening = day in setOf("tonight", "this evening", "this afternoon")
        val start: Int?
        var length = minutes ?: 60
        when {
            range != null -> {
                val (a, b) = range!!
                val end = hours(b, null, evening)
                val begin = hours(a, b.half, evening, before = end)
                start = begin
                var e = end
                if (e <= begin) e += 12 * 60
                if (e <= begin || e - begin > 24 * 60) return null
                length = e - begin
            }
            at != null -> start = hours(at!!, null, evening)
            else -> start = null
        }
        if (length !in 1..24 * 60) return null
        // A recogniser writes "dentist"; the calendar shows "Dentist".
        return Spec(title.trim().removeSurrounding("\"").trim().replaceFirstChar { it.uppercase() }, day?.let { normalDay(it) }, start, length, note)
    }

    /**
     * A said time in minutes after midnight. No am or pm: the end's ([halfOfEnd]: "from 7 to 8 pm"),
     * unless that puts it after the end; "tonight" means pm; else 1 to 6 o'clock is the afternoon
     * and 7 to 11 the morning (the editor shows it before Save).
     */
    private fun hours(c: Spoken.Clock, halfOfEnd: String?, evening: Boolean, before: Int? = null): Int {
        if (c.hour > 12 || c.hour == 0) return c.hour * 60 + c.minute
        val half = c.half ?: halfOfEnd?.takeIf { h ->
            before == null || to24(c.hour, h) * 60 + c.minute < before
        } ?: if (evening) "pm" else if (c.hour == 12 || c.hour in 1..6) "pm" else "am"
        return to24(c.hour, half) * 60 + c.minute
    }

    private fun to24(hour: Int, half: String): Int = when {
        half == "pm" && hour != 12 -> hour + 12
        half == "am" && hour == 12 -> 0
        else -> hour
    }

    private fun normalDay(d: String): String = when (d) {
        "tonight", "this evening", "this afternoon", "this morning" -> "today"
        else -> d
    }

    /** [day] as a date from [today]: a weekday is the next one after today ("on Friday" said on a Friday is next week's). */
    fun date(day: String?, today: LocalDate): LocalDate = when (day) {
        null, "today" -> today
        "tomorrow" -> today.plusDays(1)
        else -> {
            val want = DayOfWeek.of(DAYS.indexOf(day) + 1)
            var d = today.plusDays(1)
            while (d.dayOfWeek != want) d = d.plusDays(1)
            d
        }
    }

    /** When the event begins, or null for an all-day one. */
    fun begin(spec: Action.AddEvent, today: LocalDate): LocalDateTime? =
        spec.start?.let { date(spec.day, today).atStartOfDay().plusMinutes(it.toLong()) }

    /** "today at 7:00 pm", "on Friday", "tomorrow, all day": for the ending's line. */
    fun whenWords(day: String?, start: Int?): String {
        val d = when (day) { null -> null; "today", "tomorrow" -> day; else -> "on " + day.replaceFirstChar { it.uppercase() } }
        val time = start?.let { "at " + com.matthias.valet.brain.StepWords.clock(it / 60, it % 60) }
        return listOfNotNull(d, time ?: d?.let { "all day" }).joinToString(" ")
    }
}
