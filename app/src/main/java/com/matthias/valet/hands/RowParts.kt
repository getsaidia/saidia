// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The parts of a list row's label ("Unread, Matthias, Lunch?, 2:47 AM"), split at ", ", and which of
 * them are the row's state or time rather than what it's about. Gmail starts each inbox row with
 * "Unread", so its "Add star" buttons were all named "for "Unread"" (Play emulator).
 */
object RowParts {
    /** Words a row gives for its state, not its sender or name. */
    val STATES = setOf("unread", "read", "starred", "not starred", "important", "selected", "pinned", "muted",
        "attachment", "has attachment", "draft", "sent", "delivered", "seen", "new")

    val TIME = Regex("""(?i)^(\d{1,2}[:.]\d{2}(\s?[ap]\.?m\.?)?|yesterday|today|now|\d+\s?(min|mins|h|hr|d)( ago)?|""" +
        """(mon|tue|wed|thu|fri|sat|sun)[a-z]*|\d{1,2}[/.-]\d{1,2}([/.-]\d{2,4})?|""" +
        """(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.? \d{1,2}|\d{1,2} (jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?)$""")

    fun isStateOrTime(part: String) = part.trim().lowercase() in STATES || TIME.matches(part.trim())

    /** The label's first part that isn't a state or a time; its first part if all are. */
    fun first(label: String): String {
        val parts = label.split(", ")
        return parts.firstOrNull { it.isNotBlank() && !isStateOrTime(it) } ?: parts.first()
    }
}
