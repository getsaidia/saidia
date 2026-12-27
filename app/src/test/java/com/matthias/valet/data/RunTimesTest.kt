// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import com.matthias.valet.data.RunTimes.Range
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RunTimesTest {

    private val today = LocalDate.of(2026, 12, 26)
    private val time = { t: LocalDateTime -> "%02d:%02d".format(t.hour, t.minute) }
    private val date = { t: LocalDateTime -> "${t.dayOfMonth} ${t.month.name.take(3).lowercase()}" }

    @Test
    fun `a card says when its run started`() {
        assertEquals(LocalDateTime.of(2026, 12, 26, 14, 18, 3), RunTimes.started("2026-12-26T14-18-03"))
        assertEquals("Today 14:18", RunTimes.label("2026-12-26T14-18-03", today, time, date))
        assertEquals("Yesterday 09:02", RunTimes.label("2026-12-25T09-02-00", today, time, date))
        assertEquals("24 dec, 21:40", RunTimes.label("2026-12-24T21-40-00", today, time, date))
        assertNull(RunTimes.label(null, today, time, date))
        assertNull(RunTimes.label("sample", today, time, date))
    }

    @Test
    fun `the ranges are today, the last 7 days, this month and all`() {
        assertTrue(RunTimes.inRange("2026-12-26T00-01-00", Range.TODAY, today))
        assertFalse(RunTimes.inRange("2026-12-25T23-59-00", Range.TODAY, today))
        assertTrue(RunTimes.inRange("2026-12-20T10-00-00", Range.WEEK, today))
        assertFalse(RunTimes.inRange("2026-12-19T10-00-00", Range.WEEK, today))
        assertTrue(RunTimes.inRange("2026-12-01T10-00-00", Range.MONTH, today))
        assertFalse(RunTimes.inRange("2026-11-30T10-00-00", Range.MONTH, today))
        assertFalse(RunTimes.inRange("2025-12-10T10-00-00", Range.MONTH, today))
        assertTrue(RunTimes.inRange(null, Range.ALL, today))
        assertFalse(RunTimes.inRange(null, Range.WEEK, today))
    }

    private fun run(id: String, status: RunStatus) = Run("goal", "", status, "", emptyList(), "0:01", "model", id = id)

    @Test
    fun `the summary counts the range's runs by how they went`() {
        val runs = listOf(
            run("2026-12-26T10-00-00", RunStatus.Done), run("2026-12-26T09-00-00", RunStatus.Stopped),
            run("2026-12-26T08-00-00", RunStatus.Failed), run("2026-12-20T08-00-00", RunStatus.Done),
        )
        val day = RunTimes.summary(runs, Range.TODAY, today)
        assertEquals(3, day.total)
        assertEquals(1, day.done)
        assertEquals(2, day.notDone)
        assertEquals(4, RunTimes.summary(runs, Range.ALL, today).total)
        assertEquals(listOf(RunStatus.Stopped, RunStatus.Failed), day.runs.filter { RunTimes.ofKind(it, RunTimes.Kind.NOT_DONE) }.map { it.status })
        assertEquals("1 run", RunTimes.runsLine(1))
        assertEquals("2 stopped or didn\u2019t finish", RunTimes.notDoneLine(2))
    }
}
