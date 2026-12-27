// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/*
 * Plain Kotlin copies of what Android reports about the screen. Nothing here touches
 * Android classes, so the filter that works on them can be unit-tested on a laptop.
 */

/** A rectangle on screen, in pixels: left, top, right, bottom. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
    fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom

    val width get() = right - left
    val height get() = bottom - top
    val isEmpty get() = width <= 0 || height <= 0
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    override fun toString() = "[$left,$top][$right,$bottom]"
}

/** One element of the screen tree, with only what the filter needs. */
data class ScreenNode(
    val className: String,             // short name: "Button", "TextView", "Switch"
    val text: String? = null,
    val description: String? = null,  // contentDescription
    val hint: String? = null,
    val showingHint: Boolean = false,  // text is the placeholder hint, not something typed
    val viewId: String? = null,
    val box: Box,
    /** Tappable: marked clickable, or offers a click action. */
    val clickable: Boolean = false,
    /**
     * Marked clickable by the app itself. Some elements only offer a click action without
     * being marked, like the switch inside a Control Centre tile; those aren't a tap
     * target of their own.
     */
    val markedClickable: Boolean = clickable,
    val longClickable: Boolean = false,
    val scrollable: Boolean = false,
    val editable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val visible: Boolean = true,
    val password: Boolean = false,
    /** The app's own words for the state ("On", "Selected"): newer toggles may say it only here. */
    val stateDescription: String? = null,
    /** For a slider or progress bar: its value and range. */
    val range: Range? = null,
    /** Has input focus: for a text field, the one typing goes into. */
    val focused: Boolean = false,
    /** An error the app shows on it, like "Invalid email". */
    val error: String? = null,
    /** "collapsed" or "expanded" for something that opens and closes, else null. */
    val expansion: String? = null,
    /** A section heading. */
    val heading: Boolean = false,
    /** The scroll actions the node offers right now: forward, backward, up, down, left, right. */
    val scrollActions: Set<String> = emptySet(),
    /** For a list or grid: how many rows and columns it has in total, or -1 if it doesn't say. */
    val collectionRows: Int = -1,
    val collectionColumns: Int = -1,
    /** For an item in a list or grid: its row and column, counted from 0, or -1. */
    val itemRow: Int = -1,
    val itemColumn: Int = -1,
    val children: List<ScreenNode> = emptyList(),
    /** The Android node this was copied from, kept so actions can use it later. */
    val source: Any? = null,
) {
    /**
     * Something you can act on. "Checkable" alone doesn't count: a CheckedTextView
     * reports it without being tappable. Real switches and checkboxes are also clickable.
     */
    val actionable get() = clickable || longClickable || scrollable || editable || range != null
}

/** A slider's value: [current] between [min] and [max]; [percent] when the app gives it as a percentage. */
data class Range(val current: Float, val min: Float, val max: Float, val percent: Boolean = false) {
    /** How far along it is, 0–100. */
    val position: Int
        get() = when {
            percent -> current.toInt()
            max > min -> (((current - min) / (max - min)) * 100).toInt()
            else -> 0
        }.coerceIn(0, 100)
}

enum class WindowKind { App, Keyboard, System, AccessibilityOverlay, Other }

/** One window on screen: an app pane, a dialog, the keyboard, a system bar. */
data class CapturedWindow(
    val title: String?,
    val kind: WindowKind,
    val packageName: String?,
    val box: Box,
    val focused: Boolean,
    val root: ScreenNode?,
    /** Front-to-back order: a window with a higher layer is drawn over one with a lower layer. */
    val layer: Int = 0,
    /** A picture-in-picture video floating over everything. */
    val pip: Boolean = false,
    /** The window had more elements than Valet reads: the rest of it is missing. */
    val cutOff: Boolean = false,
    /** Android's id for the window: a new one means a new window came up, for the private check (PrivateScreens). */
    val windowId: Int = -1,
)

/** One numbered line the model can refer to: "[7] switch "Wi-Fi" (on)". */
data class ScreenElement(
    val number: Int,
    val kind: String,          // button, switch, text field, list, item, text …
    val label: String,
    val states: List<String>,  // on, off, disabled, scrollable, empty …
    val box: Box,
    val node: ScreenNode,
) {
    fun describe(): String = buildString {
        append('[').append(number).append("] ").append(kind)
        if (label.isNotEmpty()) append(' ').append(Clip.quoted(label))
        if (states.isNotEmpty()) append(" (").append(states.joinToString(", ")).append(')')
    }
}

/** The screen as the model sees it, plus the lookup from number to element. */
data class ScreenText(val text: String, val elements: List<ScreenElement>) {
    fun element(number: Int): ScreenElement? = elements.firstOrNull { it.number == number }

    /** A system panel is in front: the notification shade, Quick Settings or the lock screen. */
    val inSystemPanel: Boolean get() = text.startsWith(ScreenFilter.PANEL_LINE)
}
