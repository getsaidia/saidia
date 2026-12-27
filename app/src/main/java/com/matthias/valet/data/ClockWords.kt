// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Every clock time Saidia says or shows, as the phone shows its own ("16:52 might be robotic for the clock, can it
 * match how the phone saves it"): "16:52" on a 24-hour
 * phone, "4:52 pm" on a 12-hour one. Android's 24-hour setting already follows the locale when the
 * person hasn't chosen ([android.text.format.DateFormat.is24HourFormat]), and am/pm is written as
 * the phone's English writes it ("pm" in en-GB, "PM" in en-US); other languages get English's,
 * since Saidia speaks English for now.
 *
 * [use] is set once from the app ([Tasks]); the tests set [is24] and [locale] themselves.
 * Durations (a timer's "5 minutes", the bubble's 0:42) aren't clock times and don't come here.
 */
object ClockWords {
    @Volatile var is24: () -> Boolean = { true }
    @Volatile var locale: () -> Locale = { Locale.getDefault() }

    fun use(context: android.content.Context) {
        val app = context.applicationContext
        is24 = { android.text.format.DateFormat.is24HourFormat(app) }
    }

    /**
     * One of Saidia's own lines as it's said aloud: "It's 18:27." is said "It's 6:27 pm.", whatever
     * the phone shows (said the way people say it, shown in the phone's format). A 12-hour time in the line already
     * says am or pm and stays. Not for a message read
     * back or an answer read out: those words aren't Saidia's to change ("John 14:16").
     */
    fun spoken(line: String): String = HH_MM.replace(line) { m ->
        LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.UK)).lowercase()
    }

    private val HH_MM = Regex("(?<![\\d:.])([01]\\d|2[0-3]):([0-5]\\d)(?![\\d:]|\\s?[ap]\\.?m\\b)", RegexOption.IGNORE_CASE)

    /** "16:52" or "4:52 pm", by the phone's setting, or [h24] when given. */
    fun time(hour: Int, minute: Int, h24: Boolean = runCatching(is24).getOrDefault(true)): String =
        time(LocalTime.of(hour, minute), h24)

    fun time(t: LocalTime, h24: Boolean = runCatching(is24).getOrDefault(true)): String {
        if (h24) return t.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
        val l = runCatching(locale).getOrDefault(Locale.ENGLISH).takeIf { it.language == "en" } ?: Locale.ENGLISH
        return t.format(DateTimeFormatter.ofPattern("h:mm a", l))
    }
}
