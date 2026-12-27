// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * After a skill's last step, whether to read the screen again before calling its check failed.
 *
 * The settle wait after typing ends once the screen has been still for a second, or at its
 * 3 s cap. A search that is still running can look still: Samsung's Settings search shows a
 * spinner, which turns without telling Valet anything changed, and on a 2 GB Galaxy A10s
 * (Android 11) the check read the spinner about 35 ms after the wait ended, failed every
 * name, and the run took 27 s. The tablet failed its first pass the
 * same way. So a failed check is read again every [POLL_MS] for up to [MAX_MS], while a
 * spinner shows or the screen is still changing. A check that holds at once costs nothing.
 */
object ResultsWait {

    const val POLL_MS = 300L
    /** The longest the results are waited for, from the first failed check. */
    const val MAX_MS = 11_000L
    /**
     * Read again at least this long, even on a still screen: results can arrive all at once.
     * Samsung's (A10s) showed its one hit 3 s after typing, with no spinner Valet could see;
     * 0.9 s failed every name.
     */
    const val MIN_MS = 2500L
    /**
     * While nothing shows under the search box yet (no result rows, no "No results"): the
     * A10s's first search after opening Settings showed nothing at 3.8 and 4.9 s and its hit
     * at 6.3 s; the 4 s cap failed it every time, and after a cold start 8 s still wasn't
     * enough. A box with results, or "No results", ends it sooner.
     */
    const val BLANK_MS = 10_000L

    /** A result row: an item, or text that isn't the search box. */
    private val ROW = Regex("(?m)^\\[\\d+\\] (?:item|text(?! field))\\b")

    /** After a skill step, how long a screen that doesn't fit the next step is read again. */
    const val STEP_MS = 3000L

    /** Whether to read again for the skill's next step, [waitedMs] since the first read that didn't fit. */
    fun stepKeepWaiting(waitedMs: Long) = waitedMs < STEP_MS

    /** A page that says it found nothing: done searching, no need to wait out [MIN_MS]. */
    private val NO_RESULTS = Regex("(?i)\\bno (?:search )?(?:results|matches)\\b|\\bnothing found\\b")

    /**
     * Whether to wait and read again: [waitedMs] since the first failed check, [changed]
     * whether the screen's text changed since the last read (true for the first), [busy]
     * whether a spinner shows, [text] the screen as read.
     */
    fun keepWaiting(waitedMs: Long, changed: Boolean, busy: Boolean, text: String): Boolean = when {
        waitedMs >= MAX_MS -> false
        busy -> true
        NO_RESULTS.containsMatchIn(text) -> false
        waitedMs < MIN_MS -> true
        waitedMs < BLANK_MS && !ROW.containsMatchIn(text) -> true
        else -> changed
    }

    /**
     * Whether an app's window shows a spinner: a progress bar with no value (an indeterminate
     * one; a bar with a value, like a download, isn't "still loading" in this sense).
     */
    fun busy(windows: List<CapturedWindow>): Boolean =
        windows.any { w -> w.kind == WindowKind.App && w.root?.let(::spinning) == true }

    private fun spinning(n: ScreenNode): Boolean =
        n.visible && (n.className.contains("ProgressBar") && n.range == null && !n.box.isEmpty ||
            n.children.any(::spinning))
}
