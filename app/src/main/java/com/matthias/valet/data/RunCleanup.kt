// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/**
 * Run auto-delete: - runs are kept 30 days; 7 days when the phone is low on storage (under 10% AND under 2 GB free);
 *   1 day when it's very low (under 5% AND under 1 GB). Never less than 1 day. Both must be true
 *   ("go with both"): a big phone with 8 GB free isn't low.
 * - screenshots go first: past the 200 MB cap on all runs together, the oldest runs lose their
 *   pictures before any run loses its text, and a run's text is kept at least a day.
 * - only this phone's copies (sessions/<id>.jsonl, sessions/<id>/, sessions/<id>.zip): a run sent
 *   to the team keeps the team's copy (its own 90 days, or the person's delete).
 * Run at app start and after each run ([sweep] is one directory listing and some deletes). The
 * run being written ([busy]) is never touched.
 */
object RunCleanup {

    /**
     * For Settings and the full list of runs: the first sentence approved;
     * the second a draft, pending review.
     */
    const val SETTINGS_LINE = "Runs stay on this phone unless you share or send one. They\u2019re kept for 30 days, or less when your phone is low on space."

    const val CAP_BYTES = 200L * 1024 * 1024
    private const val GB = 1024L * 1024 * 1024

    /** How many days runs are kept with [free] of [total] bytes free on the phone. */
    fun keepDays(free: Long, total: Long): Int = when {
        free < 1 * GB && free * 100 < total * 5 -> 1
        free < 2 * GB && free * 100 < total * 10 -> 7
        else -> 30
    }

    /** What a sweep removed: whole runs, and runs that lost only their screenshots. */
    data class Result(val runsDeleted: List<String>, val shotsDeleted: List<String>, val bytesFreed: Long)

    /**
     * Applies the rules to [sessions] at [now], with [free] / [total] bytes on the phone.
     * [busy]: the log of a run under way, untouched. [modified]: a run's start when its name has
     * no time (the log file's own date), for tests.
     */
    fun sweep(sessions: File, now: LocalDateTime, free: Long, total: Long, busy: String? = null,
              modified: (File) -> LocalDateTime = { f -> LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(f.lastModified()), java.time.ZoneId.systemDefault()) }): Result {
        val logs = sessions.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }.orEmpty()
        val runs = logs.map { it.name.removeSuffix(".jsonl") }.filter { it != busy }
            .map { id -> Entry(id, RunTimes.started(id) ?: modified(File(sessions, "$id.jsonl"))) }
            .sortedBy { it.started } // oldest first
        val keep = Duration.ofDays(keepDays(free, total).toLong())
        val day = Duration.ofDays(1)
        val deleted = mutableListOf<String>()
        val unshot = mutableListOf<String>()
        var freed = 0L

        // 1. Past the keep time: the whole run.
        for (r in runs) if (Duration.between(r.started, now) > keep) { freed += deleteRun(sessions, r.id); deleted += r.id }

        // 2. The cap: pictures first, oldest run first, then text older than a day, oldest first.
        val left = runs.filter { it.id !in deleted }
        var size = sessions.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        for (r in left) {
            if (size <= CAP_BYTES) break
            val shots = shotBytes(sessions, r.id)
            if (shots > 0) { deleteShots(sessions, r.id); size -= shots; freed += shots; unshot += r.id }
        }
        for (r in left) {
            if (size <= CAP_BYTES) break
            if (Duration.between(r.started, now) <= day) break // oldest first, so the rest are younger
            val bytes = deleteRun(sessions, r.id)
            size -= bytes; freed += bytes; deleted += r.id; unshot -= r.id
        }
        return Result(deleted, unshot, freed)
    }

    /**
     * [sweep] on this phone, off the main thread: at app start and after each run. [busy]: the run
     * being written now, if any. One sweep at a time; a failure is skipped (the next run tries again).
     */
    fun sweepSoon(context: android.content.Context, busy: String?) {
        val app = context.applicationContext
        kotlin.concurrent.thread(name = "run-cleanup", isDaemon = true) {
            synchronized(this) {
                runCatching {
                    val stat = android.os.StatFs(app.filesDir.path)
                    val r = sweep(File(app.filesDir, "sessions"), LocalDateTime.now(), stat.availableBytes, stat.totalBytes, busy)
                    if (r.runsDeleted.isNotEmpty() || r.shotsDeleted.isNotEmpty())
                        com.matthias.valet.Logs.status("ValetRuns", "auto-delete: ${r.runsDeleted.size} runs, screenshots of ${r.shotsDeleted.size}, ${r.bytesFreed / 1024} KB")
                }
            }
        }
    }

    private class Entry(val id: String, val started: LocalDateTime)

    private fun shotFiles(sessions: File, id: String): List<File> =
        listOf(File(sessions, id), File(sessions, "$id.zip")).filter { it.exists() }

    private fun shotBytes(sessions: File, id: String): Long =
        shotFiles(sessions, id).sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    private fun deleteShots(sessions: File, id: String) = shotFiles(sessions, id).forEach { it.deleteRecursively() }

    /** The run's log, pictures and zip; the bytes freed. */
    private fun deleteRun(sessions: File, id: String): Long {
        val log = File(sessions, "$id.jsonl")
        val bytes = log.length() + shotBytes(sessions, id)
        deleteShots(sessions, id)
        log.delete()
        return bytes
    }
}
