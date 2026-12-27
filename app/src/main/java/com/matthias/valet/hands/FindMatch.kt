// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Finds the element find_and_tap means by its words.
 *
 * Strict, unlike PokeClaw's "first node containing the text", where "Send" could hit
 * "Resend": it matches the labels the model sees, an exact label first (ignoring case,
 * spaces and punctuation), else a label that starts with the text as whole words ("Wi-Fi"
 * finds "Wi-Fi, Connected"). Never a match in the middle of a label or a word. Elements you
 * can act on win over plain text and headings with the same words. Several matches are
 * returned for the model to choose from, never guessed between.
 */
object FindMatch {

    sealed class Result {
        data class One(val element: ScreenElement) : Result()
        data class Several(val elements: List<ScreenElement>) : Result()
        object None : Result()
    }

    private val GENERIC = setOf("settings", "setting", "options", "option", "menu", "page", "button", "the")

    /** Kinds that are never the thing to tap: a whole list, or something only shown. */
    private val NEVER = setOf("list", "carousel", "progress bar")
    private val PASSIVE = setOf("text", "heading", "image")

    /** [text] on [screen]; with [within], only elements inside that list. */
    fun find(text: String, screen: ScreenText?, within: ScreenElement? = null): Result {
        val wanted = Hints.norm(text)
        if (wanted.isEmpty() || screen == null) return Result.None
        val candidates = screen.elements.filter { e ->
            e.kind !in NEVER && e.label.isNotBlank() && (within == null || inside(e.box, within.box))
        }
        val exact = candidates.filter { Hints.norm(it.label) == wanted }
        val matches = exact.ifEmpty {
            candidates.filter { Hints.norm(it.label).let { l -> l.startsWith("$wanted ") } }
        }
        val active = matches.filter { it.kind !in PASSIVE || it.node.actionable }
        val chosen = active.ifEmpty { matches }
        return when (chosen.size) {
            0 -> Result.None
            1 -> Result.One(chosen[0])
            else -> Result.Several(chosen)
        }
    }

    /** The labels find could match on [screen] (inside [within], if given): kept while a search scrolls, for [closest]. */
    fun labelsIn(screen: ScreenText?, within: ScreenElement? = null): List<String> =
        screen?.elements.orEmpty().filter { e ->
            e.kind !in NEVER && e.label.isNotBlank() && !e.label.startsWith("id: ") && (within == null || inside(e.box, within.box))
        }.map { it.label }

    /**
     * For a failed search: the labels seen that come closest to [text], as the end of the
     * result (`; closest: "Display, Dark theme, font size"`), or "" when none is close.
     * Models often ask for a name another phone uses ("Display & brightness").
     */
    fun closest(text: String, seen: Collection<String>): String {
        // "settings" in "Display settings" would make "Additional settings" look close.
        val words = Hints.norm(text).split(' ').filter { it !in GENERIC }
        val near = Hints.closestApps(words.joinToString(" ").ifEmpty { text }, seen)
        return if (near.isEmpty()) "" else "; closest: " + near.joinToString(", ") { Clip.quoted(Clip.headTail(it, 50, 0)) }
    }

    /** The result when several match: `failed: 2 match "Wi-Fi": [3] item "Wi-Fi, Connected", …. Tap one by number` */
    fun several(text: String, elements: List<ScreenElement>): String =
        "failed: ${elements.size} match ${Clip.quoted(text)}: " +
            elements.take(5).joinToString(", ") { Clip.headTail(it.describe(), 60, 0) } +
            (if (elements.size > 5) ", …" else "") + ". Tap one by number"

    private fun scrolls(e: ScreenElement) = e.node.scrollable &&
        (MoveCheck.canMove(e.node.scrollActions, Direction.Down) || MoveCheck.canMove(e.node.scrollActions, Direction.Up))

    private fun area(e: ScreenElement) = e.box.width.toLong() * e.box.height

    /** The largest list that can still scroll up or down: where to look next when nothing matched. */
    fun listToSearch(screen: ScreenText?): ScreenElement? =
        screen?.elements.orEmpty().filter(::scrolls).maxByOrNull(::area)

    /**
     * The lists that scroll around [inner] (their box holds its box), the nearest first. A
     * list nested in another may scroll only one way while the rest of its items come into
     * view by scrolling the outer one: the Pixel Tablet's Settings pane (valet_tab_36).
     */
    fun scrollingParents(screen: ScreenText, inner: ScreenElement): List<ScreenElement> =
        screen.elements.filter { e ->
            e.number != inner.number && scrolls(e) &&
                // Around it in the tree: its box may stick out past the outer list's (part of it
                // scrolled out of the pane), so boxes alone missed it (valet_tab_36).
                (holds(e.node, inner.node) || area(e) > area(inner) &&
                    e.box.left <= inner.box.left && e.box.top <= inner.box.top && e.box.right >= inner.box.right && e.box.bottom >= inner.box.bottom)
        }.sortedBy(::area)

    private fun holds(outer: ScreenNode, inner: ScreenNode): Boolean = outer.children.any { it === inner || holds(it, inner) }

    /**
     * Where find_and_tap starts, and what's next ([listsToSearch]'s order): a list that can't
     * scroll down, inside one that can, is searched through the outer one first: scrolling the
     * outer brings the rest of the inner one's items into view. Then the inner list again (up,
     * from where it is), then the rest. Named list [3] "(scrollable: up · items 2–11 of 26)" inside
     * list [2] "(scrollable: down)" failed at once while the same find without a list worked.
     */
    fun searchOrder(screen: ScreenText, first: ScreenElement, anyList: Boolean): List<ScreenElement> {
        val order = listsToSearch(screen, first, anyList)
        if (MoveCheck.canMove(first.node.scrollActions, Direction.Down)) return order
        val parent = scrollingParents(screen, first).firstOrNull { MoveCheck.canMove(it.node.scrollActions, Direction.Down) } ?: return order
        return listOf(parent, first) + order.filter { it.number != parent.number && it.number != first.number }
    }

    /**
     * Where find_and_tap looks, in order: [first], then the lists scrolling around it; with
     * [anyList], every other list too (largest first, each followed by its own outer lists). On
     * a two-pane screen the focused right pane was the only list searched, and the item was in
     * the left pane's list (valet_tab_36).
     */
    fun listsToSearch(screen: ScreenText, first: ScreenElement, anyList: Boolean): List<ScreenElement> {
        val order = mutableListOf(first)
        fun add(e: ScreenElement) { if (order.none { it.number == e.number }) order += e }
        scrollingParents(screen, first).forEach(::add)
        if (anyList) screen.elements.filter(::scrolls).sortedByDescending(::area).forEach { e ->
            add(e)
            scrollingParents(screen, e).forEach(::add)
        }
        return order
    }

    /**
     * Which way to scroll next while searching a list: down first; once the bottom is
     * reached, up to the top (a list can open scrolled down, as Xiaomi's Settings menu
     * reopens); null when there's nowhere left to look. [current] is the way the last scroll
     * went (null before the first); [stuck] means that scroll moved nothing.
     */
    fun nextDirection(current: Direction?, canDown: Boolean, canUp: Boolean, stuck: Boolean): Direction? = when (current) {
        null -> if (canDown) Direction.Down else if (canUp) Direction.Up else null
        Direction.Down -> if (canDown && !stuck) Direction.Down else if (canUp) Direction.Up else null
        Direction.Up -> if (canUp && !stuck) Direction.Up else null
        else -> null
    }

    /** " (after 3 scrolls down, 2 up)", or "" before any scroll. */
    fun scrolled(down: Int, up: Int): String {
        val parts = listOfNotNull(
            down.takeIf { it > 0 }?.let { "$it down" },
            up.takeIf { it > 0 }?.let { "$it up" },
        )
        if (parts.isEmpty()) return ""
        val total = down + up
        return " (after $total scroll${if (total == 1) "" else "s"}: ${parts.joinToString(", ")})"
    }

    private fun inside(e: Box, list: Box) = e.centerX in list.left until list.right && e.centerY in list.top until list.bottom
}
