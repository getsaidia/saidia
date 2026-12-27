// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Spots app windows still moving, such as an app growing out of its icon as it opens.
 * That animation sends no content events, so the quiet wait ran out in the middle of it:
 * Settings was read with its two panes at half size, labelled "dialog", and the left one
 * hidden "behind the dialog" (seen on the tablet; the raw screen had them at
 * [267,167,944,1433] and [944,167,2293,1433] on a 2560x1600 screen).
 *
 * A window that touches no edge of the screen may be one of those, or a real dialog or a
 * floating video. Those stay put, so a screen with such a window counts as ready only once
 * the window's box is the same as at the previous read: one extra read for real dialogs,
 * and a wait until the end of the animation for an opening app.
 */
object WindowMotion {

    /** The boxes of app windows that touch no edge of [screen] (within 2% of its size), sorted; floating videos left out. */
    fun floating(windows: List<CapturedWindow>, screen: Box): List<Box> {
        val dx = screen.width / 50
        val dy = screen.height / 50
        return windows
            .filter { it.kind == WindowKind.App && it.root != null && !it.pip } // a floating video stays floating
            .map { it.box }
            .filter { b ->
                b.left > screen.left + dx && b.top > screen.top + dy &&
                    b.right < screen.right - dx && b.bottom < screen.bottom - dy
            }
            .sortedWith(compareBy({ it.left }, { it.top }, { it.right }, { it.bottom }))
    }

    /**
     * Whether the floating app windows together are a shrunken copy of the whole screen: an
     * app still growing out of its icon. Seen on the tablet: Settings' two panes held
     * [267,167,944,1433] and [944,167,2293,1433] for over 300 ms without moving (the
     * animation pauses there), so "not moving" alone let it through. Together they're
     * 2026x1266, the screen's 1.6 shape exactly; a real dialog almost never is.
     */
    fun shrunkenScreen(floating: List<Box>, screen: Box): Boolean {
        if (floating.isEmpty()) return false
        val left = floating.minOf { it.left }
        val top = floating.minOf { it.top }
        val right = floating.maxOf { it.right }
        val bottom = floating.maxOf { it.bottom }
        val w = (right - left).toDouble()
        val h = (bottom - top).toDouble()
        if (w <= 0 || h <= 0) return false
        val shape = w / h
        val screenShape = screen.width.toDouble() / screen.height
        return kotlin.math.abs(shape - screenShape) <= screenShape * SHAPE_TOLERANCE
    }

    /** How close to the screen's shape counts as the same: 2%. */
    private const val SHAPE_TOLERANCE = 0.02

    /** Whether a floating window is still moving: there is one, and the boxes differ from the last read. */
    fun moving(now: List<Box>, before: List<Box>?): Boolean = now.isNotEmpty() && now != before
}
