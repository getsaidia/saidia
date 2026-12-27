// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/** Shortening long text for the model, which pays for every character on every step. */
object Clip {

    /**
     * [text] between straight double quotes, for a screen line. Quotes inside it become curly
     * ones (“see you”), so the label always ends at the next straight quote: a message preview
     * like He said "see you" used to break the line for the model and the tools reading it.
     */
    fun quoted(text: String): String {
        var open = true
        val inner = text.map { c -> if (c == '"') (if (open) '“' else '”').also { open = !open } else c }.joinToString("")
        return "\"$inner\""
    }

    /**
     * The first [head] and last [tail] characters with "…" between, or the whole text if it
     * fits. For text being written, the end is where the typing happens, so it's kept too.
     * Line breaks become spaces, so a line of the screen stays one line.
     */
    fun headTail(text: String, head: Int, tail: Int): String {
        val flat = text.replace('\n', ' ').trim()
        if (flat.length <= head + tail + 1) return flat
        return flat.take(head).trimEnd() + "…" + flat.takeLast(tail).trimStart()
    }
}
