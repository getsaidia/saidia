// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * After a scroll or swipe, checks whether anything actually moved, by comparing the
 * screen the model saw before with the one after.
 *
 * Many apps never say a list has ended, endless feeds always offer more, and custom
 * screens report nothing. Comparing before and after works in all of them, and stops
 * the model scrolling over and over at the end of a list.
 *
 * For a scroll, only what's inside the scrolled list is compared: other parts of the
 * screen change on their own (a Wi-Fi list re-sorting in the other pane, a clock), and
 * would hide that the list itself stopped moving. A swipe inside an element compares
 * that element; a swipe across the screen compares the whole screen.
 */
object MoveCheck {

    /** Only scrolls and swipes are checked. */
    fun applies(action: Action) = action is Action.Scroll || action is Action.Swipe

    /**
     * The result to record for the action: unchanged if the screen moved, or for a
     * scroll "no change (end of list)", "(top of list)" or "(start of list)" depending
     * on the direction, and "no change" for a swipe.
     */
    fun result(action: Action, result: String, before: ScreenText?, after: ScreenText?): String {
        if (!applies(action) || !result.startsWith("ok") || before == null || after == null) return result
        val region = when (action) {
            is Action.Scroll -> scrolledArea(action, before)
            is Action.Swipe -> action.element?.let { before.element(it)?.box }
            else -> null
        }
        if (snapshot(before, region) != snapshot(after, region)) return result
        if (action !is Action.Scroll) return "no change"
        return endOfList(action.direction)
    }

    /**
     * Whether two screens look the same, ignoring element numbers and digits (a clock, a
     * video's elapsed time, an unread count). Used to decide whether to look once more
     * after an action that seemed to change nothing; false if either screen is missing.
     */
    fun looksSame(before: ScreenText?, after: ScreenText?): Boolean {
        if (before == null || after == null) return false
        return withoutDigits(before) == withoutDigits(after)
    }

    private fun withoutDigits(screen: ScreenText) =
        screen.text.lines().map { it.replace(Regex("^\\[\\d+\\] "), "").replace(Regex("\\d+"), "#") }

    fun endOfList(direction: Direction) = when (direction) {
        Direction.Down, Direction.Right -> "no change (end of list)"
        Direction.Up -> "no change (top of list)"
        Direction.Left -> "no change (start of list)"
    }

    /**
     * Whether a list says it can move this way right now. A list that reports no
     * directions at all might still move, so it counts as yes.
     */
    /**
     * The list a scroll given an item's number should move: the smallest scrollable element
     * around the item's centre, preferring one that can go [direction] (a row inside a
     * sideways carousel, scrolled down, moves the page, not the carousel). Models often give
     * a row's number instead of its list's. Null if [item] scrolls itself or isn't in a list.
     */
    fun listAround(screen: ScreenText, item: ScreenElement, direction: Direction): ScreenElement? {
        if (item.node.scrollable) return null
        val around = screen.elements.filter {
            it !== item && it.node.scrollable && it.box.contains(item.box.centerX, item.box.centerY)
        }.sortedBy { it.box.width.toLong() * it.box.height }
        return around.firstOrNull { canMove(it.node.scrollActions, direction) } ?: around.firstOrNull()
    }

    fun canMove(offered: Set<String>, direction: Direction): Boolean {
        if (offered.isEmpty()) return true
        return when (direction) {
            Direction.Up -> "up" in offered || "backward" in offered
            Direction.Down -> "down" in offered || "forward" in offered
            Direction.Left -> "left" in offered || "backward" in offered
            Direction.Right -> "right" in offered || "forward" in offered
        }
    }

    /** The list that was scrolled: the one named, or else the biggest, as ActionRunner picks it. */
    private fun scrolledArea(scroll: Action.Scroll, screen: ScreenText): Box? {
        val target = scroll.element?.let { screen.element(it) }
            ?: screen.elements.filter { it.node.scrollable }.maxByOrNull { it.box.width.toLong() * it.box.height }
        return target?.box
    }

    /**
     * What's showing in [region] (the whole screen if null). Numbers are left out, since they
     * shift when anything else on screen changes; kind, label, state and position are kept.
     */
    private fun snapshot(screen: ScreenText, region: Box?): List<String> {
        // The whole screen (a swipe across it): digits are ignored too, or a clock or a video's
        // timer would make a swipe that moved nothing count as moving. Not inside a list, where
        // "items 1–18 of 29" changing is real evidence that it moved.
        if (region == null) return withoutDigits(screen)
        return screen.elements
            .filter { it.box.inside(region) }
            .map { "${it.kind}|${it.label}|${it.states}|${it.box}" }
    }

    private fun Box.inside(outer: Box) =
        left >= outer.left && top >= outer.top && right <= outer.right && bottom <= outer.bottom
}
