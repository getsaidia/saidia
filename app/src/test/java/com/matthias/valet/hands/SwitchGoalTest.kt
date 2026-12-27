// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.Phase2Fixtures.el
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchGoalTest {

    private val darkOn = el(30, "switch", "Dark mode", states = listOf("on", "long-press"))
    private val darkOff = el(30, "switch", "Dark mode", states = listOf("off", "long-press"))

    @Test
    fun `the goal's thing and state, in the ways people word it`() {
        assertEquals("dark mode" to "on", SwitchGoal.wanted("Turn on dark mode"))
        assertEquals("dark mode" to "on", SwitchGoal.wanted("turn dark mode on"))
        assertEquals("torch" to "off", SwitchGoal.wanted("Switch off the torch, please"))
        assertEquals("wi fi" to "on", SwitchGoal.wanted("Enable Wi-Fi and open YouTube"))
        assertEquals("bluetooth" to "off", SwitchGoal.wanted("disable bluetooth"))
        assertNull(SwitchGoal.wanted("Open WhatsApp and message Gift"))
        assertNull(SwitchGoal.wanted("make the screen dark"))
    }

    @Test
    fun `a tap that would undo the goal is held (Gemma's dark mode runs)`() {
        val held = SwitchGoal.hold("Turn on dark mode", darkOn)!!
        assertTrue(held, held.startsWith("failed: not tapped: [30] switch \"Dark mode\" (on, long-press) is already on, as the goal asks"))
        assertTrue(held, held.endsWith("If that was the whole goal, it's done"))
        assertTrue(SwitchGoal.hold("turn off dark mode", darkOff)!!.contains("is already off"))
    }

    @Test
    fun `anything else is tapped as asked`() {
        assertNull(SwitchGoal.hold("Turn on dark mode", darkOff)) // the tap the goal needs
        assertNull(SwitchGoal.hold("Turn on dark mode", el(29, "switch", "Torch", states = listOf("on"))))
        assertNull(SwitchGoal.hold("Turn on dark mode", el(31, "button", "Dark mode"))) // no on/off state
        assertNull(SwitchGoal.hold("Open Settings", darkOn))
        assertNull(SwitchGoal.hold(null, darkOn)) // a task without its goal (the laptop tools, for now)
        assertNull(SwitchGoal.hold("Turn on dark mode", null))
    }

    @Test
    fun `stock Android's tiles put the state first, and a switch can go by another name (emulator)`() {
        assertTrue(SwitchGoal.hold("turn bluetooth on", el(3, "switch", "On, Bluetooth.", states = listOf("on"))) != null)
        assertTrue(SwitchGoal.hold("Turn on dark mode", el(11, "switch", "Dark theme, Will never turn on automatically", states = listOf("on"))) != null)
        assertTrue(SwitchGoal.hold("turn off flight mode", el(4, "switch", "Off, Airplane mode", states = listOf("off"))) != null)
        assertNull(SwitchGoal.hold("turn bluetooth on", el(3, "switch", "On, Auto-rotate screen", states = listOf("on"))))
    }

    @Test
    fun `a checkbox counts, and a label's extra words after a comma don't`() {
        assertTrue(SwitchGoal.hold("enable auto rotate", el(5, "checkbox", "Auto rotate", states = listOf("checked"))) != null)
        assertTrue(SwitchGoal.hold("turn on wi-fi", el(4, "switch", "Wi-Fi, Connected", states = listOf("on"))) != null)
    }
}
