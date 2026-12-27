// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

/**
 * After a text by SMS opens the messages app ([TaskLoop]'s textBySms): whether a text field on the
 * screen shows the text Saidia filled in, read only. Messages apps differ, and a Redmi
 * showed no such field in Saidia's look, so the run says when it can't see it.
 */
object SmsCheck {

    /** Whether a text field on [screen] contains the start of [text] (as the screen shows it: "contains …"). */
    fun filledIn(screen: String?, text: String): Boolean {
        if (screen.isNullOrBlank() || text.isBlank()) return false
        val head = text.trim().take(HEAD).lowercase()
        return screen.lineSequence().any { line ->
            val l = line.lowercase()
            FIELD.containsMatchIn(l) && "contains " in l && head in l
        }
    }

    /** What the screen showed, for the run log: each element's kind and label, every digit as #, clipped. */
    fun elements(screen: String?): List<String> = screen.orEmpty().lineSequence()
        .mapNotNull { ELEMENT.matchEntire(it.trim())?.groupValues?.get(1) }
        .map { DIGITS.replace(it, "#").take(MAX_CHARS) }
        .take(MAX_ELEMENTS).toList()

    private const val HEAD = 20
    private const val MAX_CHARS = 60
    private const val MAX_ELEMENTS = 40
    private val FIELD = Regex("\\btext field\\b|\\bfield\\b")
    private val ELEMENT = Regex("^\\[\\d+]\\s*(.+)$")
    private val DIGITS = Regex("\\d")
}
