// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/** Screens for the phase-2 tests, built like the filter builds them. */
object Phase2Fixtures {
    fun el(n: Int, kind: String, label: String, top: Int = 100 * n, states: List<String> = emptyList(),
           clickable: Boolean = kind !in setOf("text", "heading"), scrollable: Boolean = false,
           scrollActions: Set<String> = emptySet(), box: Box = Box(0, top, 1080, top + 100)) =
        ScreenElement(n, kind, label, states, box,
            ScreenNode(className = "View", box = box, clickable = clickable, scrollable = scrollable, scrollActions = scrollActions))

    fun screen(vararg elements: ScreenElement) = ScreenText(elements.joinToString("\n") { it.describe() }, elements.toList())
}
