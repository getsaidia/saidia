// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Samsung's Quick Settings tiles, modelled on the Samsung A10s (One UI 3.1) screens. */
class SamsungTilesTest {

    private val screen = Box(0, 0, 720, 1520)

    /** A tile: a long-pressable outer item (with [outer] as its words, or none) around the inner one Samsung names "…,Button". */
    private fun tile(outer: String?, inner: String, left: Int, top: Int) = ScreenNode(
        className = "LinearLayout", description = outer, box = Box(left, top, left + 160, top + 200),
        clickable = true, longClickable = true,
        children = listOf(
            ScreenNode(
                className = "LinearLayout", description = inner, box = Box(left + 20, top + 10, left + 140, top + 130),
                clickable = true, longClickable = true, selected = true,
            ),
        ),
    )

    private fun panel(vararg tiles: ScreenNode, pkg: String = SystemPanel.SYSTEM_UI) = CapturedWindow(
        null, WindowKind.System, pkg, screen, true,
        ScreenNode(className = "ViewPager", box = Box(0, 100, 720, 900), scrollable = true, children = tiles.toList()),
    )

    private fun lines(window: CapturedWindow) = ScreenFilter.build(listOf(window), screen).text.lines()

    private fun tileLines(window: CapturedWindow) = lines(window).filter { "list" !in it && "carousel" !in it && !it.startsWith("Panel") }

    @Test
    fun `a tile is one toggle with its state, and the "selected" every tile says is left out`() {
        assertEquals(
            listOf(
                "[2] toggle \"Auto rotate\" (on, long-press)",
                "[3] toggle \"Bluetooth\" (off, long-press)",
            ),
            tileLines(panel(tile("Auto rotate,On.", "Auto rotate,On.,Button", 0, 100), tile("Bluetooth,Off.", "Bluetooth,Off.,Button", 180, 100))),
        )
    }

    @Test
    fun `auto-rotate off keeps its name, not "Portrait"`() {
        assertEquals(
            listOf("[2] toggle \"Auto rotate\" (off, long-press)"),
            tileLines(panel(tile("Auto rotate,Off.", "Portrait,Button", 0, 100))),
        )
    }

    @Test
    fun `a tile with a wordless outer item takes the inner one's name, with its words put back together`() {
        assertEquals(
            listOf("[2] toggle \"Airplane mode\" (off, long-press)"),
            tileLines(panel(tile(null, "Airplane,mode,Off.,Button", 0, 100))),
        )
    }

    @Test
    fun `a tile's tap target is the inner item, the one that switches it`() {
        val text = ScreenFilter.build(listOf(panel(tile("Auto rotate,On.", "Auto rotate,On.,Button", 0, 100))), screen)
        assertEquals(Box(20, 110, 140, 230), text.element(2)!!.box)
    }

    @Test
    fun `the connected Wi-Fi network stays in the line`() {
        assertEquals(
            listOf("[2] toggle \"Wi-Fi, Home network\" (on, long-press)"),
            tileLines(panel(tile("Wi-Fi,On.,Home network", "Wi-Fi,On.,Home network,Button", 0, 100))),
        )
    }

    @Test
    fun `the tile stays the same element when tapped, so the switch check sees it change`() {
        val before = ScreenFilter.build(listOf(panel(tile("Auto rotate,On.", "Auto rotate,On.,Button", 0, 100))), screen)
        val after = ScreenFilter.build(listOf(panel(tile("Auto rotate,Off.", "Portrait,Button", 0, 100))), screen)
        val check = SwitchCheck.check(Action.Tap(2), before, after)
        assertEquals(SwitchCheck.Outcome.Changed, check.outcome)
        assertEquals("off", check.after)
    }

    @Test
    fun `an app's own window is left as it is`() {
        assertEquals(
            listOf("[2] item \"Auto rotate,On.\" (long-press)", "[3] item \"Auto rotate,On.,Button\" (selected, long-press)"),
            tileLines(panel(tile("Auto rotate,On.", "Auto rotate,On.,Button", 0, 100), pkg = "com.example.app")),
        )
    }

    @Test
    fun `Samsung's words are read into a name, a state and what follows`() {
        assertEquals(SamsungTiles.Tile("Eye comfort shield", true, null), SamsungTiles.parse("Eye comfort,shield,On.,Button"))
        assertEquals(SamsungTiles.Tile("Vibrate", true, null), SamsungTiles.parse("Vibrate On.,Button"))
        assertEquals(SamsungTiles.Tile("Portrait", null, null), SamsungTiles.parse("Portrait,Button"))
        assertNull(SamsungTiles.parse("Button"))
    }
}
