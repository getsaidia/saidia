// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchCheckTest {

    private val switchBox = Box(0, 300, 1080, 420)

    private fun element(number: Int, kind: String, label: String, box: Box, states: List<String> = emptyList(), node: ScreenNode? = null) =
        ScreenElement(number, kind, label, states, box, node ?: ScreenNode(className = "View", box = box))

    private fun screen(vararg elements: ScreenElement) = ScreenText(elements.joinToString("\n") { it.describe() }, elements.toList())

    /** The Pixel's Quick Settings Bluetooth dialog, with the main switch on or off. */
    private fun bluetoothDialog(state: String, label: String = "Use Bluetooth") = screen(
        element(1, "text", "Bluetooth", Box(0, 100, 1080, 200)),
        element(2, "switch", label, switchBox, listOf(state)),
        element(3, "button", "Done", Box(800, 900, 1000, 1000)),
    )

    private val tap = Action.Tap(2)

    @Test
    fun `only taps on on-off elements are checked`() {
        val dialog = bluetoothDialog("on")
        assertTrue(SwitchCheck.applies(tap, dialog))
        assertFalse(SwitchCheck.applies(Action.Tap(3), dialog))
        assertFalse(SwitchCheck.applies(Action.LongPress(2), dialog))
        val radio = screen(element(1, "radio", "2 minutes", switchBox, listOf("selected")))
        assertFalse(SwitchCheck.applies(Action.Tap(1), radio))
    }

    @Test
    fun `a switch that flipped says its new state`() {
        val check = SwitchCheck.check(tap, bluetoothDialog("on"), bluetoothDialog("off"))
        assertEquals(SwitchCheck.Outcome.Changed, check.outcome)
        assertEquals("ok, now off", SwitchCheck.result("ok", check))
        assertEquals("ok (by gesture), now off", SwitchCheck.result("ok (by gesture)", check))
    }

    @Test
    fun `a switch that ignored the tap fails`() {
        // Seen on a Pixel 7: the click was accepted three times and Bluetooth stayed on.
        val check = SwitchCheck.check(tap, bluetoothDialog("on"), bluetoothDialog("on"))
        assertEquals(SwitchCheck.Outcome.Unchanged, check.outcome)
        assertEquals("failed: it's still on: the tap didn't switch it", SwitchCheck.result("ok", check))
    }

    @Test
    fun `a label that changes with the state is still the same switch`() {
        val before = bluetoothDialog("off", "Bluetooth is off, Use Bluetooth")
        val after = bluetoothDialog("on", "Bluetooth is on, Use Bluetooth")
        assertEquals("ok, now on", SwitchCheck.result("ok", SwitchCheck.check(tap, before, after)))
    }

    @Test
    fun `a switch that moved is found by its label`() {
        val after = screen(
            element(1, "text", "Bluetooth", Box(0, 100, 1080, 200)),
            element(2, "text", "Pair new device", Box(0, 300, 1080, 420)),
            element(3, "switch", "Use Bluetooth", Box(0, 450, 1080, 570), listOf("off")),
        )
        assertEquals(SwitchCheck.Outcome.Changed, SwitchCheck.check(tap, bluetoothDialog("on"), after).outcome)
    }

    @Test
    fun `a switch row that opened a page says so`() {
        // The Pixel's Display page: the "Dark theme" row shows a switch but opens a page.
        val display = screen(
            element(1, "text", "Display and touch", Box(0, 100, 1080, 200)),
            element(2, "switch", "Dark theme", switchBox, listOf("off")),
            element(3, "item", "Adaptive brightness", Box(0, 450, 1080, 570)),
            element(4, "item", "Screen timeout", Box(0, 600, 1080, 720)),
        )
        val darkThemePage = screen(
            element(1, "text", "Dark theme", Box(0, 100, 1080, 200)),
            element(2, "item", "Use Dark theme", Box(0, 300, 1080, 420)),
            element(3, "item", "Schedule", Box(0, 450, 1080, 570)),
        )
        val check = SwitchCheck.check(tap, display, darkThemePage)
        assertEquals(SwitchCheck.Outcome.OpenedElsewhere, check.outcome)
        assertEquals("ok, but it opened another screen instead of switching on", SwitchCheck.result("ok", check))
    }

    @Test
    fun `a switch that vanished from the same screen leaves the result alone`() {
        val after = screen(
            element(1, "text", "Bluetooth", Box(0, 100, 1080, 200)),
            element(3, "button", "Done", Box(800, 900, 1000, 1000)),
        )
        assertEquals("ok", SwitchCheck.result("ok", SwitchCheck.check(tap, bluetoothDialog("on"), after)))
    }

    @Test
    fun `a failed tap keeps its own result`() {
        val check = SwitchCheck.check(tap, bluetoothDialog("on"), bluetoothDialog("on"))
        assertEquals("failed: the gesture was interrupted", SwitchCheck.result("failed: the gesture was interrupted", check))
    }

    @Test
    fun `a row holding a switch is touched on the switch`() {
        val toggle = ScreenNode(className = "Switch", box = Box(900, 330, 1040, 390), checkable = true, checked = true)
        val row = ScreenNode(className = "LinearLayout", box = switchBox, clickable = true, children = listOf(toggle))
        assertEquals(970 to 360, SwitchCheck.touchPoint(element(2, "switch", "Use Bluetooth", switchBox, listOf("on"), row)))
        val plain = element(2, "switch", "Wi-Fi", switchBox, listOf("on"))
        assertEquals(switchBox.centerX to switchBox.centerY, SwitchCheck.touchPoint(plain))
    }
}
