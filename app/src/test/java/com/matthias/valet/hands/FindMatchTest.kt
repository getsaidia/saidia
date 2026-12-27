// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.Phase2Fixtures.el
import com.matthias.valet.hands.Phase2Fixtures.screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FindMatchTest {

    private val list = el(1, "list", "", box = Box(0, 0, 1080, 2000), scrollable = true, scrollActions = setOf("down"),
        states = listOf("scrollable: down"))
    private val settings = screen(
        list,
        el(2, "heading", "Display"),
        el(3, "item", "Display & brightness"),
        el(4, "item", "Wi-Fi, Connected"),
        el(5, "switch", "Wi-Fi calling", states = listOf("off")),
        el(6, "item", "Developer options"),
        el(7, "button", "Resend code"),
    )

    private fun one(text: String) = (FindMatch.find(text, settings) as FindMatch.Result.One).element.number

    @Test
    fun `an exact label wins, ignoring case, spaces and punctuation`() {
        assertEquals(6, one("developer options"))
        assertEquals(6, one("  Developer-Options "))
    }

    @Test
    fun `a label starting with the text as whole words matches`() {
        assertEquals(7, one("Resend"))
        assertEquals(6, one("Developer"))
    }

    @Test
    fun `an element you can act on beats a heading with the same words`() {
        assertEquals(FindMatch.Result.One(settings.element(3)!!), FindMatch.find("Display & brightness", settings))
        // The heading "Display" is the only exact match, so it's the one, even though it's plain text:
        // a plain text match taps its row, as tap already does.
        assertEquals(2, one("Display"))
    }

    @Test
    fun `several matches are listed, not guessed`() {
        val r = FindMatch.find("Wi-Fi", settings) as FindMatch.Result.Several
        assertEquals(listOf(4, 5), r.elements.map { it.number })
        val text = FindMatch.several("Wi-Fi", r.elements)
        assertTrue(text, text.startsWith("failed: 2 match \"Wi-Fi\": [4] item \"Wi-Fi, Connected\", [5] switch \"Wi-Fi calling\" (off)"))
        assertTrue(text.endsWith("Tap one by number"))
    }

    @Test
    fun `never in the middle of a label or a word`() {
        assertEquals(FindMatch.Result.None, FindMatch.find("Send", settings)) // not "Resend code"
        assertEquals(FindMatch.Result.None, FindMatch.find("brightness", settings))
        assertEquals(FindMatch.Result.None, FindMatch.find("Dev", settings)) // only whole words
        assertEquals(FindMatch.Result.None, FindMatch.find("", settings))
    }

    @Test
    fun `a whole list is never the match, and the list to search is the one that scrolls down`() {
        assertEquals(FindMatch.Result.None, FindMatch.find("", screen(list)))
        assertEquals(1, FindMatch.listToSearch(settings)?.number)
        // A list at its bottom can still be searched upwards.
        val atEnd = screen(el(1, "list", "", scrollable = true, scrollActions = setOf("up")))
        assertEquals(1, FindMatch.listToSearch(atEnd)?.number)
        val fixed = screen(el(1, "list", "", scrollable = true, scrollActions = setOf("left", "right")))
        assertEquals(null, FindMatch.listToSearch(fixed))
    }

    @Test
    fun `within a list, only its elements count`() {
        val left = el(1, "list", "", box = Box(0, 0, 800, 1600), scrollable = true)
        val two = screen(left, el(2, "item", "Display", box = Box(0, 200, 800, 300)),
            el(3, "heading", "Display", box = Box(900, 100, 2500, 200)))
        assertEquals(FindMatch.Result.One(two.element(2)!!), FindMatch.find("Display", two, within = left))
    }

    @Test
    fun `search goes down first, turns up at the bottom, and stops at the top`() {
        val down = Direction.Down
        val up = Direction.Up
        assertEquals(down, FindMatch.nextDirection(null, canDown = true, canUp = true, stuck = false))
        // Opened scrolled to the bottom (Xiaomi's Settings menu): straight up.
        assertEquals(up, FindMatch.nextDirection(null, canDown = false, canUp = true, stuck = false))
        assertEquals(down, FindMatch.nextDirection(down, canDown = true, canUp = true, stuck = false))
        // The bottom: the list says so, or a scroll moved nothing. Turn round.
        assertEquals(up, FindMatch.nextDirection(down, canDown = false, canUp = true, stuck = false))
        assertEquals(up, FindMatch.nextDirection(down, canDown = true, canUp = true, stuck = true))
        assertEquals(up, FindMatch.nextDirection(up, canDown = true, canUp = true, stuck = false))
        // The top after turning: nowhere left. Never back down again.
        assertEquals(null, FindMatch.nextDirection(up, canDown = true, canUp = false, stuck = false))
        assertEquals(null, FindMatch.nextDirection(up, canDown = true, canUp = true, stuck = true))
        assertEquals(null, FindMatch.nextDirection(null, canDown = false, canUp = false, stuck = false))
    }

    @Test
    fun `the result says which way it scrolled`() {
        assertEquals("", FindMatch.scrolled(0, 0))
        assertEquals(" (after 1 scroll: 1 down)", FindMatch.scrolled(1, 0))
        assertEquals(" (after 3 scrolls: 3 up)", FindMatch.scrolled(0, 3))
        assertEquals(" (after 5 scrolls: 2 down, 3 up)", FindMatch.scrolled(2, 3))
    }

    @Test
    fun `a failed search names the closest labels it saw`() {
        // Seen on an emulator: the model asked for names other phones use.
        val seen = listOf("Network & internet, Mobile, Wi‑Fi, hotspot", "Connected devices, Bluetooth, pairing",
            "Battery, 100%", "Display, Dark theme, font size, brightness", "Sound & vibration, Volume, haptics, Do Not Disturb")
        assertEquals("; closest: \"Display, Dark theme, font size, brightness\"", FindMatch.closest("Display & brightness", seen))
        assertTrue(FindMatch.closest("Dark theme", seen).contains("Display, Dark theme"))
        assertEquals("", FindMatch.closest("Stopwatch", seen))
        // Found on the tablet: a generic word made "Additional settings" come first.
        val xiaomi = listOf("Additional settings", "Display & brightness", "Lock screen")
        assertEquals("; closest: \"Display & brightness\"", FindMatch.closest("Display settings", xiaomi))
    }

    // The Pixel Tablet's Settings after open_app (valet_tab_36): a left pane whose list [3] sits in
    // an outer list [2], and the focused right pane's list [12].
    private val outer = el(2, "list", "", box = Box(0, 100, 700, 1600), scrollable = true, scrollActions = setOf("down"))
    private val inner = el(3, "list", "", box = Box(0, 200, 700, 1600), scrollable = true, scrollActions = setOf("up"))
    private val right = el(12, "list", "", box = Box(700, 100, 2560, 1600), scrollable = true, scrollActions = setOf("down"))
    private val twoPane = screen(outer, inner, el(4, "item", "Network & internet", box = Box(0, 220, 700, 300)), right,
        el(13, "item", "Internet", box = Box(700, 120, 2560, 200)))

    @Test
    fun `a nested list is searched through the list around it`() {
        assertEquals(listOf(2), FindMatch.scrollingParents(twoPane, inner).map { it.number })
        assertEquals(listOf(3, 2), FindMatch.listsToSearch(twoPane, inner, anyList = false).map { it.number })
    }

    @Test
    fun `with no list named, every list on a two-pane screen is searched`() {
        assertEquals(12, FindMatch.listToSearch(twoPane)?.number)
        assertEquals(listOf(12, 2, 3), FindMatch.listsToSearch(twoPane, right, anyList = true).map { it.number })
    }

    // valet_tab_36 again: find_and_tap named list [3] "(scrollable: up · items 2–11
    // of 26)" and failed at once. Here list [3]'s box sticks out above the outer list's (part of it is
    // scrolled out of the pane), so only the tree says [2] is around it.
    private val innerNode = ScreenNode(className = "RecyclerView", box = Box(0, 40, 700, 1600), scrollable = true, scrollActions = setOf("up"))
    private val outerNode = ScreenNode(className = "NestedScrollView", box = Box(0, 100, 700, 1600), scrollable = true,
        scrollActions = setOf("down"), children = listOf(innerNode))
    private val outerList = ScreenElement(2, "list", "", listOf("scrollable: down"), outerNode.box, outerNode)
    private val innerList = ScreenElement(3, "list", "", listOf("scrollable: up \u00b7 items 2\u201311 of 26"), innerNode.box, innerNode)
    private val nested = ScreenText("App: Settings", listOf(outerList, innerList,
        el(4, "item", "Network & internet", box = Box(0, 220, 700, 300))))

    @Test
    fun `the list around a named one is found by the tree, even when its box doesn't hold it`() {
        assertEquals(listOf(2), FindMatch.scrollingParents(nested, innerList).map { it.number })
    }

    @Test
    fun `a named list that can't go down is searched through the list around it first, then up`() {
        assertEquals(listOf(2, 3), FindMatch.searchOrder(nested, innerList, anyList = false).map { it.number })
        assertEquals(listOf(2, 3), FindMatch.searchOrder(twoPane, inner, anyList = false).map { it.number })
        // One that can still go down starts with itself, as before.
        assertEquals(listOf(12, 2, 3), FindMatch.searchOrder(twoPane, right, anyList = true).map { it.number })
    }
}
