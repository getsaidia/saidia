// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class MoveCheckTest {

    private val menuBox = Box(0, 170, 720, 2560)

    private fun element(number: Int, kind: String, label: String, box: Box, states: List<String> = emptyList(), scrollable: Boolean = false) =
        ScreenElement(number, kind, label, states, box, ScreenNode(className = "View", box = box, scrollable = scrollable))

    /** A two-pane screen: the menu list on the left, a Wi-Fi network on the right. */
    private fun screen(range: String, firstItem: String, wifi: String): ScreenText {
        val elements = listOf(
            element(1, "list", "", menuBox, listOf("scrollable: $range"), scrollable = true),
            element(2, "item", firstItem, Box(0, 200, 720, 300)),
            element(3, "button", wifi, Box(720, 400, 1600, 500)),
        )
        return ScreenText(elements.joinToString("\n") { it.describe() }, elements)
    }

    private val top = screen("down · items 1–18 of 29", "About tablet", "Lab, three bars")
    private val bottom = screen("up · items 10–29 of 29", "Lock screen", "Lab, three bars")
    private val bottomWifiChanged = screen("up · items 10–29 of 29", "Lock screen", "Lab, two bars")
    private val scroll = Action.Scroll(Direction.Down, 1)

    @Test
    fun `a scroll that moved keeps its result`() {
        assertEquals("ok", MoveCheck.result(scroll, "ok", top, bottom))
    }

    @Test
    fun `a scroll that moved nothing is the end of the list`() {
        assertEquals("no change (end of list)", MoveCheck.result(scroll, "ok (by gesture)", bottom, bottom))
    }

    @Test
    fun `scrolling up or left past the start says so`() {
        assertEquals("no change (top of list)", MoveCheck.result(Action.Scroll(Direction.Up, 1), "ok", top, top))
        assertEquals("no change (start of list)", MoveCheck.result(Action.Scroll(Direction.Left, 1), "ok", top, top))
    }

    @Test
    fun `changes outside the scrolled list don't count as moving`() {
        // Seen on the tablet: the Wi-Fi pane re-sorted while the menu sat at its end.
        assertEquals("no change (end of list)", MoveCheck.result(scroll, "ok (by gesture)", bottom, bottomWifiChanged))
    }

    @Test
    fun `a scroll with no element checks the biggest list`() {
        assertEquals("no change (end of list)", MoveCheck.result(Action.Scroll(Direction.Down), "ok", bottom, bottomWifiChanged))
    }

    @Test
    fun `a swipe compares the whole screen`() {
        val swipe = Action.Swipe(Direction.Left)
        assertEquals("no change", MoveCheck.result(swipe, "ok (by gesture)", top, top))
        assertEquals("ok (by gesture)", MoveCheck.result(swipe, "ok (by gesture)", bottom, bottomWifiChanged))
    }

    @Test
    fun `a list knows when it can't move a way`() {
        assertEquals(false, MoveCheck.canMove(setOf("backward"), Direction.Down))
        assertEquals(true, MoveCheck.canMove(setOf("backward"), Direction.Up))
        assertEquals(true, MoveCheck.canMove(setOf("forward", "down"), Direction.Down))
        assertEquals(true, MoveCheck.canMove(emptySet(), Direction.Down)) // says nothing: might move
    }

    @Test
    fun `failures and other actions are left alone`() {
        assertEquals("failed: [1] can't scroll", MoveCheck.result(scroll, "failed: [1] can't scroll", top, top))
        assertEquals("ok", MoveCheck.result(Action.Tap(2), "ok", top, top))
        assertEquals("ok", MoveCheck.result(scroll, "ok", null, top))
    }

    @Test
    fun `screens that differ only in numbers and digits look the same`() {
        val a = ScreenText("[1] button \"Play\"\n[2] text \"3 minutes 12 seconds\"", emptyList())
        val b = ScreenText("[4] button \"Play\"\n[5] text \"3 minutes 14 seconds\"", emptyList())
        val c = ScreenText("[1] button \"Pause\"\n[2] text \"3 minutes 14 seconds\"", emptyList())
        assertEquals(true, MoveCheck.looksSame(a, b))
        assertEquals(false, MoveCheck.looksSame(a, c))
        assertEquals(false, MoveCheck.looksSame(a, null))
    }

    @Test
    fun `a swipe across the screen ignores a ticking clock`() {
        val at1201 = ScreenText("[1] text \"12:01\"\n[2] button \"Play\"", emptyList())
        val at1202 = ScreenText("[1] text \"12:02\"\n[2] button \"Play\"", emptyList())
        val moved = ScreenText("[1] text \"12:02\"\n[2] button \"Next page\"", emptyList())
        val swipe = Action.Swipe(Direction.Left)
        assertEquals("no change", MoveCheck.result(swipe, "ok (by gesture)", at1201, at1202))
        assertEquals("ok (by gesture)", MoveCheck.result(swipe, "ok (by gesture)", at1201, moved))
    }

    @Test
    fun `a scroll given a row scrolls the row's list`() {
        assertEquals(1, MoveCheck.listAround(top, top.element(2)!!, Direction.Down)?.number)
        assertEquals(null, MoveCheck.listAround(top, top.element(1)!!, Direction.Down)) // the list itself
        assertEquals(null, MoveCheck.listAround(top, top.element(3)!!, Direction.Down)) // right pane: no list around it
    }

    @Test
    fun `a row in a sideways carousel scrolled down moves the page`() {
        val page = element(1, "list", "", Box(0, 0, 1600, 2560), scrollable = true)
        val carousel = ScreenElement(2, "list", "", emptyList(), Box(0, 400, 1600, 700),
            ScreenNode(className = "View", box = Box(0, 400, 1600, 700), scrollable = true, scrollActions = setOf("left", "right")))
        val card = element(3, "item", "Card", Box(100, 420, 500, 680))
        val s = ScreenText("", listOf(page, carousel, card))
        assertEquals(1, MoveCheck.listAround(s, card, Direction.Down)?.number)
        assertEquals(2, MoveCheck.listAround(s, card, Direction.Right)?.number)
    }
}
