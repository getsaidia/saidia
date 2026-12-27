// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** Run auto-delete, with a fake clock and fake free space. */
class RunCleanupTest {

    @get:Rule val tmp = TemporaryFolder()

    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024
    private val now = LocalDateTime.of(2026, 12, 26, 20, 0)
    private val plenty = 50 * gb
    private val disk = 128 * gb

    private fun id(t: LocalDateTime) = t.toString().replace(':', '-').let { if (it.length == 16) "$it-00" else it }

    /** A run started [daysAgo] days (and [hoursAgo] hours) before [now], with [shot] bytes of screenshots. */
    private fun run(sessions: File, daysAgo: Long, hoursAgo: Long = 0, log: Long = 1_000, shot: Long = 0): String {
        val id = id(now.minusDays(daysAgo).minusHours(hoursAgo))
        File(sessions, "$id.jsonl").writeBytes(ByteArray(log.toInt()))
        if (shot > 0) File(sessions, id).apply { mkdirs() }.resolve("screen-000.jpg").writeBytes(ByteArray(shot.toInt()))
        return id
    }

    private fun exists(sessions: File, id: String) = File(sessions, "$id.jsonl").isFile
    private fun hasShots(sessions: File, id: String) = File(sessions, id).exists()

    @Test
    fun `30 days normally, 7 when low on storage, 1 when very low, both limits true`() {
        assertEquals(30, RunCleanup.keepDays(plenty, disk))
        assertEquals(7, RunCleanup.keepDays(gb * 3 / 2, 16 * gb))  // under 2 GB and 9%
        assertEquals(1, RunCleanup.keepDays(gb / 2, 16 * gb))      // under 1 GB and 3%
        // Only one limit true: not low.
        assertEquals(30, RunCleanup.keepDays(gb * 3 / 2, 8 * gb))  // under 2 GB, but 19% free
        assertEquals(30, RunCleanup.keepDays(10 * gb, disk))       // 8% free, but 10 GB
        assertEquals(7, RunCleanup.keepDays(gb / 2, 8 * gb))       // under 1 GB, 6%: low, not very low
    }

    @Test
    fun `a 224 GB tablet with 8 GB free keeps 30 days, and the cap protects it`() {
        assertEquals(30, RunCleanup.keepDays(8 * gb, 224 * gb))
        val s = tmp.newFolder("sessions")
        val month = run(s, 29, shot = 150 * mb)
        val week = run(s, 8, shot = 100 * mb)
        val r = RunCleanup.sweep(s, now, 8 * gb, 224 * gb)
        assertTrue(r.runsDeleted.isEmpty())
        assertEquals(listOf(month), r.shotsDeleted) // 250 MB: the oldest pictures go, both runs stay
        assertTrue(exists(s, month)); assertTrue(exists(s, week)); assertTrue(hasShots(s, week))
    }

    @Test
    fun `runs past the keep time go, whole`() {
        val s = tmp.newFolder("sessions")
        val old = run(s, 31, shot = 5_000)
        val month = run(s, 29)
        val r = RunCleanup.sweep(s, now, plenty, disk)
        assertEquals(listOf(old), r.runsDeleted)
        assertFalse(exists(s, old)); assertFalse(hasShots(s, old))
        assertTrue(exists(s, month))
    }

    @Test
    fun `low storage keeps a week, very low a day, never less`() {
        val s = tmp.newFolder("sessions")
        val week = run(s, 8)
        val days = run(s, 3)
        val today = run(s, 0, hoursAgo = 20)
        RunCleanup.sweep(s, now, gb * 3 / 2, 16 * gb)
        assertFalse(exists(s, week)); assertTrue(exists(s, days))
        RunCleanup.sweep(s, now, gb / 4, disk)
        assertFalse(exists(s, days)); assertTrue(exists(s, today))
        RunCleanup.sweep(s, now, 0, disk)
        assertTrue(exists(s, today))
    }

    @Test
    fun `over the cap, the oldest runs lose their screenshots before any text`() {
        val s = tmp.newFolder("sessions")
        val a = run(s, 5, shot = 90 * mb)
        val b = run(s, 4, shot = 90 * mb)
        val c = run(s, 3, shot = 90 * mb)
        val r = RunCleanup.sweep(s, now, plenty, disk)
        assertEquals(listOf(a), r.shotsDeleted)
        assertTrue(r.runsDeleted.isEmpty())
        assertTrue(exists(s, a)); assertFalse(hasShots(s, a))
        assertTrue(hasShots(s, b)); assertTrue(hasShots(s, c))
    }

    @Test
    fun `over the cap with no pictures left, the oldest text goes, but not today's`() {
        val s = tmp.newFolder("sessions")
        val a = run(s, 3, log = 120 * mb)
        val b = run(s, 0, hoursAgo = 2, log = 120 * mb)
        val r = RunCleanup.sweep(s, now, plenty, disk)
        assertEquals(listOf(a), r.runsDeleted)
        assertTrue(exists(s, b))
        // Only today's left and still over: kept (never less than a day).
        run(s, 0, hoursAgo = 1, log = 120 * mb)
        assertTrue(RunCleanup.sweep(s, now, plenty, disk).runsDeleted.isEmpty())
    }

    @Test
    fun `the run being written is never touched, nor other files`() {
        val s = tmp.newFolder("sessions")
        val busy = run(s, 40, shot = 1_000)
        File(s, "notes.txt").writeText("x")
        RunCleanup.sweep(s, now, plenty, disk, busy = busy)
        assertTrue(exists(s, busy)); assertTrue(hasShots(s, busy))
        assertTrue(File(s, "notes.txt").isFile)
    }

    @Test
    fun `a run whose name has no time uses its file's date`() {
        val s = tmp.newFolder("sessions")
        File(s, "imported.jsonl").writeText("{}")
        val r = RunCleanup.sweep(s, now, plenty, disk, modified = { now.minusDays(45) })
        assertEquals(listOf("imported"), r.runsDeleted)
    }
}
