// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * After typing, reads the field back and says what it shows. Android's "set text" can
 * report success while the field ignores it (custom editors, some web views, chat
 * composers), and the model would go on to press Send on an empty box.
 */
object TypeCheck {

    /** Refused outright: Valet never types into a password field (the plan's rule). */
    const val PASSWORD = "failed: that's a password field: ask the person to type it themselves"

    /**
     * The result for typing [typed] into a field that now shows [shown]; [showingHint] is
     * true when what it shows is only its grey placeholder. [prefix] is "ok" or
     * "ok (tapped, then typed)".
     */
    fun result(typed: String, shown: String?, showingHint: Boolean, prefix: String = "ok"): String {
        val now = if (showingHint) "" else shown.orEmpty()
        return when {
            now == typed -> prefix
            typed.isNotEmpty() && now.isEmpty() -> "failed: the field still looks empty: it didn't take the text"
            typed.isNotEmpty() && now.trim() == typed.trim() -> prefix
            else -> "$prefix, but the field shows " + Clip.quoted(shorten(now))
        }
    }

    /** Only when it differs, and only its start and end: this goes into the model's history. */
    private fun shorten(text: String) = Clip.headTail(text.replace('"', '\''), SHOWN_HEAD, SHOWN_TAIL)

    private const val SHOWN_HEAD = 30
    private const val SHOWN_TAIL = 20
}
