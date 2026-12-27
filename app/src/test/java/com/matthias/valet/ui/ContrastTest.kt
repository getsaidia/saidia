// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui

import androidx.compose.ui.graphics.Color
import com.matthias.valet.ui.theme.DarkValetColors
import com.matthias.valet.ui.theme.LightValetColors
import com.matthias.valet.ui.theme.ValetColors
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** WCAG contrast for the filled buttons, in both themes. */
class ContrastTest {

    private fun lum(c: Color): Double {
        fun ch(x: Float) = if (x <= 0.04045f) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun check(name: String, c: ValetColors) {
        val pairs = listOf(
            "text on a filled button" to ratio(c.onAccent, c.accent),
            "text on Stop" to ratio(c.onStop, c.stop),
            "text on the strong button" to ratio(c.onStrong, c.strong),
        )
        for ((what, r) in pairs) assertTrue("$name: $what is ${"%.2f".format(r)}:1", r >= 4.5)
        // The button against the page and a card: 3:1 for a control's shape.
        assertTrue("$name: button on the background", ratio(c.accent, c.background) >= 3.0)
        assertTrue("$name: button on a card", ratio(c.accent, c.surface) >= 3.0)
    }

    @Test
    fun `filled buttons pass in light mode`() = check("light", LightValetColors)

    @Test
    fun `filled buttons pass in dark mode`() = check("dark", DarkValetColors)
}
