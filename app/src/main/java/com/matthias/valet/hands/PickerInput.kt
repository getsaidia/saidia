// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The text box inside a number picker (a clock's hour, minute, a timer's minutes). Setting its
 * text isn't enough: the picker keeps its old value unless the box is committed, and on a
 * Samsung A10s (One UI 3.1) the box's own text is stale besides: it read "00, Minute" while the
 * wheel showed 05, between "04" and "06". So the wheel's value is read
 * from the numbers shown above and below it, and if typing doesn't take, the wheel is stepped.
 */
object PickerInput {

    /** Whether a text box is a number picker's: by its parent's class, or Android's id for it. */
    fun isPickerInput(parentClass: String?, viewId: String?): Boolean =
        parentClass?.substringAfterLast('.')?.contains("NumberPicker") == true ||
            viewId?.substringAfterLast('/') == "numberpicker_input"

    /** The number in a label ("04", "05, Minute"), or null if it has none. */
    fun number(label: String?): Int? = label?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }

    /** What a box counts, its label without the number: "Minute" for "05, Minute"; "" if none. */
    fun unit(label: String?): String = label?.replace(Regex("\\d+"), "")?.trim(' ', ',')?.trim() ?: ""

    /**
     * The wheel's value from the numbers either side of it ([prev] above, [next] below), else the
     * box's own text ([box]), which may be stale. A wheel that wraps (59, then 00) is allowed for.
     */
    fun value(prev: Int?, next: Int?, box: Int?): Int? = when {
        prev != null && next != null -> if (next - prev == 2) prev + 1 else if (next > 0) next - 1 else prev + 1
        prev != null -> prev + 1
        next != null -> next - 1
        else -> box
    }

    /** The most steps Valet takes on a wheel: a minute wheel's whole way round. */
    const val MAX_STEPS = 60

    
    const val DIDNT_TAKE = "failed: the picker didn't take it; scroll it or tap the buttons beside it"
}
