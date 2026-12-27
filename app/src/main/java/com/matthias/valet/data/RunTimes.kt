// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * When each run started, and the runs list's filters: every
 * card says when its run started ("Today 14:18", "Yesterday 9:02 pm", then a date), and the full
 * list can show Today, the last 7 days, this month or all, with a count of how they went.
 *
 * The start time is the run log's name ("2026-12-25T09-41-00", the phone's local time): no new data.
 */
object RunTimes {

    /** When the run whose log is [id] started; null for a run without a log (the previews' samples). */
    fun started(id: String?): LocalDateTime? = id?.takeIf { it.length >= 19 }?.let {
        runCatching { LocalDateTime.parse(it.take(10) + "T" + it.substring(11, 19).replace('-', ':')) }.getOrNull()
    }

    /**
     * The card's start line: "Today 14:18", "Yesterday 14:18", else the date and time, with the
     * phone's own [time] and [date] formats (Valet is for any country). Null without a start time.
     */
    fun label(id: String?, today: LocalDate, time: (LocalDateTime) -> String, date: (LocalDateTime) -> String): String? {
        val at = started(id) ?: return null
        return when (at.toLocalDate()) {
            today -> "$TODAY ${time(at)}"
            today.minusDays(1) -> "$YESTERDAY ${time(at)}"
            else -> "${date(at)}, ${time(at)}"
        }
    }

    /** The full list's ranges. Drafts. */
    enum class Range(val title: String) {
        TODAY("Today"), WEEK("Last 7 days"), MONTH("This month"), ALL("All"),
    }

    /** What the count's taps narrow the list to: every run, the done ones, or those that stopped or didn't finish. */
    enum class Kind { ALL, DONE, NOT_DONE }

    /** Whether the run whose log is [id] falls in [range]. A run without a start time shows only under All. */
    fun inRange(id: String?, range: Range, today: LocalDate): Boolean {
        if (range == Range.ALL) return true
        val day = started(id)?.toLocalDate() ?: return false
        return when (range) {
            Range.TODAY -> day == today
            Range.WEEK -> !day.isAfter(today) && day.isAfter(today.minusDays(7))
            Range.MONTH -> day.year == today.year && day.month == today.month && !day.isAfter(today)
            Range.ALL -> true
        }
    }

    fun ofKind(run: Run, kind: Kind): Boolean = when (kind) {
        Kind.ALL -> true
        Kind.DONE -> run.status == RunStatus.Done
        Kind.NOT_DONE -> run.status != RunStatus.Done
    }

    /** The runs in [range], and how many of them were done and how many stopped or didn't finish. */
    data class Summary(val runs: List<Run>, val done: Int, val notDone: Int) {
        val total get() = runs.size
    }

    fun summary(all: List<Run>, range: Range, today: LocalDate): Summary {
        val runs = all.filter { inRange(it.id, range, today) }
        val done = runs.count { it.status == RunStatus.Done }
        return Summary(runs, done, runs.size - done)
    }

    /** "12 runs", "1 run". Drafts. */
    fun runsLine(n: Int) = if (n == 1) "1 run" else "$n runs"
    fun doneLine(n: Int) = "$n done"
    fun notDoneLine(n: Int) = "$n stopped or didn\u2019t finish"

    const val TODAY = "Today"
    const val YESTERDAY = "Yesterday"
}
