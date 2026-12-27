// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Samsung's Quick Settings tiles, as one clear line each.
 *
 * On the Samsung A10s (One UI 3.1, Android 11) every tile came to Saidia as two items:
 *
 *   [22] item "Auto rotate,On." (long-press)
 *   [23] item "Auto rotate,On.,Button" (selected, long-press)
 *
 * Only the inner one switches the tile: a tap on the outer one changed nothing. Every inner one
 * says "selected" whatever its state, and when auto-rotate is off the inner one is named
 * "Portrait". A model turned auto-rotate off, then said it hadn't (battery run B3).
 * Some outer items have no words at all ("Airplane,mode,Off.,Button" inside a wordless box).
 *
 * Each tile becomes one line on the inner item, which a tap switches:
 *
 *   [22] toggle "Auto rotate" (on, long-press)
 *
 * The name stays the same when the state changes, so SwitchCheck can find the tile again and
 * tell the model "now off". Found by Samsung's own words (a name, "On." or "Off.", and "Button"
 * last), not by the phone's maker, and only in System UI's windows.
 */
object SamsungTiles {

    /** A tile's name, whether it's on (null: it doesn't say), and anything after the state, like the Wi-Fi network. */
    data class Tile(val name: String, val on: Boolean?, val detail: String?)

    private const val BUTTON = "Button"

    /** Samsung's tile words, or null if [label] isn't one. "Airplane,mode,Off.,Button" is "Airplane mode", off. */
    fun parse(label: String): Tile? {
        val parts = label.split(',').map { it.trim() }.filter { it.isNotEmpty() }.let { if (it.lastOrNull() == BUTTON) it.dropLast(1) else it }
        if (parts.isEmpty()) return null
        val at = parts.indexOfFirst { stateOf(it) != null }
        if (at < 0) return Tile(parts.joinToString(" "), on = null, detail = null)
        val state = parts[at]
        // "Vibrate On.": the sound tile puts its mode and state in one part.
        val joined = state.substringBeforeLast(' ', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
        val name = (parts.take(at) + listOfNotNull(joined)).joinToString(" ").ifEmpty { return null }
        val detail = parts.drop(at + 1).joinToString(", ").ifEmpty { null }
        return Tile(name, stateOf(state), detail)
    }

    private fun stateOf(part: String): Boolean? = when {
        part == "On." || part.endsWith(" On.") -> true
        part == "Off." || part.endsWith(" Off.") -> false
        else -> null
    }

    /**
     * [found] (one window's elements, in screen order, not yet numbered) with each Samsung tile
     * as one line: the inner item, renamed and given on/off, and its outer item dropped.
     */
    fun tidy(found: List<ScreenElement>): List<ScreenElement> {
        val out = mutableListOf<ScreenElement>()
        for (e in found) {
            val inner = e.label.takeIf { it.endsWith(",$BUTTON") }?.let(::parse)
            if (inner == null) { out += e; continue }
            val outer = out.lastOrNull()?.takeIf { isOuter(it, e) }
            val outerTile = outer?.label?.takeIf { it.isNotEmpty() }?.let(::parse)
            val on = inner.on ?: outerTile?.on
            if (outer == null && on == null) { out += e; continue }
            // The outer item's name first: it stays "Auto rotate" when the inner one says "Portrait".
            val name = outerTile?.name ?: inner.name
            val detail = if (outerTile != null) outerTile.detail else inner.detail
            if (outer != null) out.removeAt(out.size - 1)
            out += e.copy(
                kind = if (on != null) "toggle" else e.kind,
                label = listOfNotNull(name, detail).joinToString(", "),
                states = listOfNotNull(on?.let { if (it) "on" else "off" }) + e.states.filter { it != "selected" },
            )
        }
        return out
    }

    /** The tile's outer item: just before the inner one, around it, not a list, and not another tile's inner item. */
    private fun isOuter(outer: ScreenElement, inner: ScreenElement): Boolean {
        if (outer.label.endsWith(",$BUTTON") || outer.node.scrollable) return false
        if (outer.label.isNotEmpty() && parse(outer.label)?.on == null) return false
        val a = outer.box
        val b = inner.box
        return a.left <= b.left && a.top <= b.top && a.right >= b.right && a.bottom >= b.bottom
    }
}
