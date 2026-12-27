// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class LookAlikesTest {

    private val screen = Box(0, 0, 1600, 2560)

    private fun el(n: Int, kind: String, label: String, box: Box, states: List<String> = emptyList()) =
        ScreenElement(n, kind, label, states, box, ScreenNode(className = "View", box = box))

    private fun lines(vararg e: ScreenElement) = LookAlikes.tag(e.toList(), screen).map { it.describe() }

    @Test
    fun `a More button on each chat row is named after its row`() {
        assertEquals(
            listOf(
                "[1] item \"Matthias, See you at 5\"",
                "[2] button \"More\" (for \"Matthias\")",
                "[3] item \"Bola, Thanks!\"",
                "[4] button \"More\" (for \"Bola\")",
            ),
            lines(
                el(1, "item", "Matthias, See you at 5", Box(0, 400, 1400, 560)),
                el(2, "button", "More", Box(1450, 430, 1550, 530)),
                el(3, "item", "Bola, Thanks!", Box(0, 560, 1400, 720)),
                el(4, "button", "More", Box(1450, 590, 1550, 690)),
            ),
        )
    }

    @Test
    fun `a button inside its row item takes the item's name`() {
        val out = lines(
            el(1, "item", "Lab network", Box(0, 400, 1600, 560)),
            el(2, "button", "Details", Box(1450, 430, 1550, 530)),
            el(3, "item", "Home network", Box(0, 560, 1600, 720)),
            el(4, "button", "Details", Box(1450, 590, 1550, 690)),
        )
        assertEquals("[2] button \"Details\" (for \"Lab network\")", out[1])
        assertEquals("[4] button \"Details\" (for \"Home network\")", out[3])
    }

    @Test
    fun `along the bottom edge it's the bottom bar`() {
        val out = lines(
            el(1, "button", "Home", Box(0, 100, 200, 200)),
            el(2, "button", "Home", Box(100, 2420, 300, 2540)),
        )
        assertEquals("[1] button \"Home\" (in top bar)", out[0])
        assertEquals("[2] button \"Home\" (in bottom bar)", out[1])
    }

    @Test
    fun `when nothing tells them apart they are counted`() {
        val out = lines(
            el(1, "image", "Photo", Box(100, 800, 500, 1200)),
            el(2, "image", "Photo", Box(100, 1300, 500, 1700)),
        )
        assertEquals(listOf("[1] image \"Photo\" (1 of 2)", "[2] image \"Photo\" (2 of 2)"), out)
    }

    @Test
    fun `lines that already differ are left alone`() {
        val out = lines(
            el(1, "switch", "Wi-Fi", Box(0, 800, 1600, 900), listOf("on")),
            el(2, "button", "More", Box(0, 1000, 200, 1100)),
            el(3, "switch", "Bluetooth", Box(0, 1200, 1600, 1300), listOf("off")),
        )
        assertEquals(listOf("[1] switch \"Wi-Fi\" (on)", "[2] button \"More\"", "[3] switch \"Bluetooth\" (off)"), out)
    }

    @Test
    fun `the hint goes before other states`() {
        val out = lines(
            el(1, "item", "Matthias", Box(0, 400, 1400, 560)),
            el(2, "button", "Mute", Box(1450, 430, 1550, 530), listOf("disabled")),
            el(3, "item", "Bola", Box(0, 560, 1400, 720)),
            el(4, "button", "Mute", Box(1450, 590, 1550, 690), listOf("disabled")),
        )
        assertEquals("[2] button \"Mute\" (for \"Matthias\", disabled)", out[1])
    }

    @Test
    fun `an app icon on the home screen and in the dock isn't named after its neighbour`() {
        // Seen on the tablet: both Settings icons were called after the icon beside them.
        val out = lines(
            el(1, "button", "Cleaner", Box(200, 600, 400, 800)),
            el(2, "button", "Settings", Box(450, 600, 650, 800)),
            el(3, "button", "Phone", Box(200, 2400, 400, 2540)),
            el(4, "button", "Settings", Box(450, 2400, 650, 2540)),
        )
        assertEquals("[2] button \"Settings\"", out[1])
        assertEquals("[4] button \"Settings\" (in bottom bar)", out[3])
    }

    @Test
    fun `icons in the middle with nothing to tell them apart are counted`() {
        val out = lines(
            el(1, "button", "Cleaner", Box(200, 600, 400, 800)),
            el(2, "button", "Settings", Box(450, 600, 650, 800)),
            el(3, "button", "Settings", Box(450, 1200, 650, 1400)),
        )
        assertEquals(listOf("[2] button \"Settings\" (1 of 2)", "[3] button \"Settings\" (2 of 2)"), out.drop(1))
    }

    @Test
    fun `a row that starts with its state is named by what follows it`() {
        // Gmail's inbox on the Play emulator: every row starts "Unread, <sender>, …".
        assertEquals(
            listOf(
                "[1] item \"Unread, Find Hub, Your device will soon join\"",
                "[2] item \"Add star\" (for \"Find Hub\")",
                "[3] item \"Unread, Mail, 5 messages, Address not found\"",
                "[4] item \"Add star\" (for \"Mail\")",
            ),
            lines(
                el(1, "item", "Unread, Find Hub, Your device will soon join", Box(0, 300, 1080, 500)),
                el(2, "item", "Add star", Box(960, 380, 1060, 460)),
                el(3, "item", "Unread, Mail, 5 messages, Address not found", Box(0, 500, 1080, 700)),
                el(4, "item", "Add star", Box(960, 580, 1060, 660)),
            ),
        )
        assertEquals("Matthias", RowParts.first("Unread, 2:47 AM, Matthias, Lunch?"))
        assertEquals("Unread", RowParts.first("Unread"))
    }

    @Test
    fun `a labelled control beside another isn't named after it`() {
        // An opened mail in Gmail on the Play emulator: Reply under the sender's line,
        // and Reply, Forward and a reaction along the bottom. It read "Reply" (for "Forward").
        assertEquals(
            listOf(
                "[1] item \"Kai Brook, 3:11 AM\"",
                "[2] item \"Reply\" (for \"Kai Brook\")",
                "[3] text \"Test message for the inbox subject-search task. Please ignore.\"",
                "[4] item \"Reply\"",
                "[5] item \"Forward\"",
            ),
            lines(
                el(1, "item", "Kai Brook, 3:11 AM", Box(0, 400, 1080, 560)),
                el(2, "item", "Reply", Box(860, 430, 960, 530)),
                el(3, "text", "Test message for the inbox subject-search task. Please ignore.", Box(40, 600, 1040, 700)),
                el(4, "item", "Reply", Box(40, 1500, 400, 1600)),
                el(5, "item", "Forward", Box(440, 1500, 800, 1600)),
            ),
        )
    }
}
