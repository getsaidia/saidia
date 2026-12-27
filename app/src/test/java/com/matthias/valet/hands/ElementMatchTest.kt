// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementMatchTest {

    private fun row(top: Int) = Box(0, top, 1080, top + 100)

    private fun element(number: Int, kind: String, label: String, box: Box, states: List<String> = emptyList()) =
        ScreenElement(number, kind, label, states, box, ScreenNode(className = "View", box = box))

    private fun screen(vararg labels: Pair<String, String>) = ScreenText(
        labels.joinToString("\n") { it.second },
        labels.mapIndexed { i, (kind, label) -> element(i + 1, kind, label, row(100 * i)) },
    )

    private val chats = screen("item" to "Matthias, 2 min ago", "item" to "Bola, 5 min ago", "item" to "Noor, 1 h ago")

    @Test
    fun `an unchanged screen keeps the number`() {
        val r = ElementMatch.resolve(Action.Tap(2), chats, chats) as ElementMatch.Outcome.Found
        assertEquals(Action.Tap(2), r.action)
        assertEquals(false, r.renumbered)
    }

    @Test
    fun `a chat that moved to the top is still the one tapped`() {
        // While the model thought, a new message moved Noor's chat to the top.
        val later = screen("item" to "Noor, now", "item" to "Matthias, 3 min ago", "item" to "Bola, 6 min ago")
        val r = ElementMatch.resolve(Action.Tap(2), chats, later) as ElementMatch.Outcome.Found
        assertEquals(Action.Tap(3), r.action) // Bola, not Matthias who is number 2 now
        assertTrue(r.renumbered)
    }

    @Test
    fun `a row reused for someone else is not a match`() {
        // Same place, same kind, different person: the list reused the row.
        val later = screen("item" to "Matthias, 2 min ago", "item" to "Nina, now", "item" to "Noor, 1 h ago")
        assertEquals(ElementMatch.Outcome.Gone(chats.element(2)!!), ElementMatch.resolve(Action.Tap(2), chats, later))
    }

    @Test
    fun `changing digits and on-off state don't matter`() {
        val before = ScreenText("", listOf(element(1, "switch", "Wi-Fi, 3 bars", row(0), listOf("on"))))
        val after = ScreenText("", listOf(element(4, "switch", "Wi-Fi, 2 bars", row(0), listOf("off"))))
        assertEquals(Action.Tap(4), (ElementMatch.resolve(Action.Tap(1), before, after) as ElementMatch.Outcome.Found).action)
    }

    @Test
    fun `look-alikes keep their order`() {
        // Every video has an "Action menu"; a banner pushed them all down.
        val before = screen("button" to "Action menu", "button" to "Action menu", "button" to "Action menu")
        val after = screen("text" to "New videos", "button" to "Action menu", "button" to "Action menu", "button" to "Action menu")
        assertEquals(Action.Tap(3), (ElementMatch.resolve(Action.Tap(2), before, after) as ElementMatch.Outcome.Found).action)
    }

    @Test
    fun `a number that wasn't on the model's screen fails`() {
        assertEquals(ElementMatch.Outcome.NotShown(9), ElementMatch.resolve(Action.Tap(9), chats, chats))
    }

    @Test
    fun `actions without an element pass through`() {
        assertEquals(ElementMatch.Outcome.NoElement, ElementMatch.resolve(Action.Back, chats, chats))
        assertEquals(ElementMatch.Outcome.NoElement, ElementMatch.resolve(Action.Scroll(Direction.Down), chats, chats))
    }

    @Test
    fun `typing and scrolling are moved too`() {
        val later = screen("text" to "Banner", "item" to "Matthias, 2 min ago", "item" to "Bola, 5 min ago", "item" to "Noor, 1 h ago")
        assertEquals(Action.Type(4, "hi"), (ElementMatch.resolve(Action.Type(3, "hi"), chats, later) as ElementMatch.Outcome.Found).action)
        assertEquals(Action.Scroll(Direction.Down, 2), (ElementMatch.resolve(Action.Scroll(Direction.Down, 1), chats, later) as ElementMatch.Outcome.Found).action)
    }

    @Test
    fun `elements are named for the log`() {
        assertEquals("item \"Matthias, 2 min ago\"", ElementMatch.name(chats.element(1)!!))
        assertEquals("list", ElementMatch.name(element(1, "list", "", row(0))))
        assertEquals("button \"a → b\"", ElementMatch.name(element(1, "button", "a -> b", row(0))))
    }
}
