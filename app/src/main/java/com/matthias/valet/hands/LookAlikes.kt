// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Tells apart screen lines that would read exactly the same. In recorded
 * sessions 35% of screens had some, such as a "More" button on every chat row, and the
 * model, seeing only text, had to guess which one belonged to which row.
 *
 * Only look-alikes get a hint, as their first state, so other lines don't change:
 * - `for "Matthias"`: the row it's part of (an item around it, or else a row's text beside it;
 *   never a neighbouring button or icon)
 * - `in bottom bar` / `in top bar`: along the screen's bottom or top edge (a dock, a tab bar)
 * - `2 of 3`: added when the hints above still leave lines the same
 */
object LookAlikes {

    private const val OWNER_CHARS = 30
    /** The strip along the top and bottom edges counted as a bar: 12% of the screen's height. */
    private const val BAR_SHARE = 0.12

    fun tag(elements: List<ScreenElement>, screen: Box): List<ScreenElement> {
        val groups = elements.groupBy { identity(it) }.filterValues { it.size > 1 }
        if (groups.isEmpty()) return elements
        val lookAlike = groups.values.flatten().toSet()
        val hints = HashMap<ScreenElement, String?>()
        for (e in lookAlike) {
            // Its row's item first; then a bar along the edge (a dock); then a row's text beside it.
            hints[e] = itemAround(e, elements, lookAlike)?.let { "for " + Clip.quoted(it) }
                ?: barOf(e, screen)
                ?: labelBeside(e, elements, lookAlike)?.let { "for " + Clip.quoted(it) }
        }
        // Still the same after the hints: number them in reading order.
        for (group in groups.values) {
            for (same in group.groupBy { hints[it] }.values.filter { it.size > 1 }) {
                same.forEachIndexed { i, e -> hints[e] = listOfNotNull(hints[e], "${i + 1} of ${same.size}").joinToString(", ") }
            }
        }
        return elements.map { e -> hints[e]?.let { e.copy(states = listOf(it) + e.states) } ?: e }
    }

    private fun identity(e: ScreenElement) = Triple(e.kind, e.label, e.states)

    /** Row names: an item, or a text or heading. Not buttons or icons: those are its neighbours, not its row. */
    private val ROW_KINDS = setOf("item", "text", "heading")

    private fun candidates(e: ScreenElement, all: List<ScreenElement>, lookAlike: Set<ScreenElement>) =
        all.filter { it !== e && it !in lookAlike && it.label.isNotBlank() && it.kind in ROW_KINDS }

    /** The smallest item around [e]'s centre: the row it's part of. */
    private fun itemAround(e: ScreenElement, all: List<ScreenElement>, lookAlike: Set<ScreenElement>): String? =
        candidates(e, all, lookAlike)
            .filter { it.kind == "item" && it.box.contains(e.box.centerX, e.box.centerY) }
            .minByOrNull { it.box.width.toLong() * it.box.height }
            ?.let { short(it.label) }

    /** The nearest row text or item beside [e] in the same row. */
    private fun labelBeside(e: ScreenElement, all: List<ScreenElement>, lookAlike: Set<ScreenElement>): String? =
        // An item beside it names it only if it's a row, much wider than it: one its own size is a
        // control of its own (Gmail's Reply beside Forward read "Reply (for "Forward")").
        candidates(e, all, lookAlike)
            .filter { sameRow(it.box, e.box) && !it.box.contains(e.box.centerX, e.box.centerY) }
            .filter { it.kind != "item" || it.box.width >= 2 * e.box.width }
            .minByOrNull { gap(it.box, e.box) }
            ?.let { short(it.label) }

    /** Only the first part of a label ("Matthias" of "Matthias, See you at 5"), past a state or time ("Unread, Matthias, …"). */
    private fun short(label: String) = Clip.headTail(RowParts.first(label), OWNER_CHARS, 0).takeIf { it.isNotBlank() }

    private fun barOf(e: ScreenElement, screen: Box): String? {
        val strip = (screen.height * BAR_SHARE).toInt()
        return when {
            e.box.centerY >= screen.bottom - strip -> "in bottom bar"
            e.box.centerY < screen.top + strip -> "in top bar"
            else -> null
        }
    }

    /** Overlapping vertically by at least half the shorter one's height. */
    private fun sameRow(a: Box, b: Box): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap * 2 >= minOf(a.height, b.height)
    }

    private fun gap(a: Box, b: Box): Int = maxOf(0, maxOf(a.left, b.left) - minOf(a.right, b.right))
}
