// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * "Latest" means the real top of the list: asked for their latest email
 * with the inbox scrolled down, Valet scrolled up a bit, stopped early and read the wrong one.
 *
 * Valet scrolls back until the list no longer offers to scroll back AND its first row has
 * stopped changing (the same on two looks in a row), within [maxLooks]. When the person touches
 * the screen it waits, then looks again from the start. If it can't confirm the top, it says so
 * ([NOT_CONFIRMED]): nothing is read from a guess. Pure: [ActionRunner] looks and acts.
 */
class ScrollTop(private val maxLooks: Int = MAX_LOOKS) {

    sealed class Next {
        /** The list's own scroll back. */
        object Scroll : Next()
        /** A finger drag down the list: the list said yes to scrolling back but didn't move. */
        object Drag : Next()
        /** Look again after [ms], doing nothing. */
        data class Look(val ms: Long) : Next()
        data class Done(val result: String) : Next()
    }

    private var looks = 0
    private var lastRow: String? = null
    private var unmoved = 0

    /**
     * [canGoBack]: the list offers to scroll back now. [firstRow]: the text of its first row on
     * screen (null if it can't be read). [personTouched]: the person touched the screen since
     * the last look.
     */
    fun next(canGoBack: Boolean, firstRow: String?, personTouched: Boolean): Next {
        if (++looks > maxLooks) return Next.Done(NOT_CONFIRMED)
        if (personTouched) {
            lastRow = null
            unmoved = 0
            return Next.Look(PAUSE_MS)
        }
        val same = firstRow != null && firstRow == lastRow
        lastRow = firstRow
        if (!canGoBack) {
            if (firstRow == null) return Next.Done(NOT_CONFIRMED) // no row to see it settle
            return if (same) Next.Done(OK) else Next.Look(SETTLE_MS)
        }
        unmoved = if (same) unmoved + 1 else 0
        return when {
            unmoved >= STUCK_AFTER -> Next.Done(NOT_CONFIRMED) // it offers to go back but won't move
            unmoved >= 1 -> Next.Drag
            else -> Next.Scroll
        }
    }

    companion object {
        const val MAX_LOOKS = 60
        const val SETTLE_MS = 400L
        const val PAUSE_MS = 1_500L
        const val STUCK_AFTER = 3
        const val OK = "ok"
        /** Read by TaskLoop, which ends the task with Valet's own line: never shown to the model. */
        const val NOT_CONFIRMED = "failed: not at the top: Saidia couldn't confirm the list reached its top"

        /** Goals where the top of a list is what's asked for: the latest, newest, most recent one. */
        private val TOP_WANTED = Regex("(?i)\\b(latest|newest|most recent|last (?:email|e-mail|mail|message|text|sms|notification|post|photo|call))\\b")

        fun wantsTop(goal: String) = TOP_WANTED.containsMatchIn(goal)
    }
}
