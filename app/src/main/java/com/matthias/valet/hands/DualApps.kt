// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * A phone with two copies of an app (MIUI's Dual apps, Samsung's Dual Messenger, a work profile)
 * asks which one opens: a picker with the same app twice (Redmi: "Security Core Component", "Select app", "WhatsApp"
 * twice). Saidia picks the main one, the first, and the second
 * only when the person named it ("my second WhatsApp", "WhatsApp 2"). In one place, for every open: Saidia's own and
 * the model's.
 */
object DualApps {
    /** The person asked for the second copy of [app]: "my second WhatsApp", "the other WhatsApp", "WhatsApp 2". */
    fun wantsSecond(goal: String, app: String): Boolean {
        val a = Regex.escape(app.trim())
        if (a.isEmpty()) return false
        return Regex("(?i)\\b(?:second|2nd|other|dual|cloned?)\\s+$a\\b|\\b$a\\s+(?:2|two|dual|clone)\\b").containsMatchIn(goal)
    }

    /** The app's own name in "my second WhatsApp", "WhatsApp 2": "WhatsApp"; [name] itself otherwise. */
    fun baseName(name: String): String {
        val t = name.trim()
        val stripped = t.replace(Regex("(?i)^(?:my\\s+|the\\s+)?(?:second|2nd|other|dual|cloned?)\\s+"), "")
            .replace(Regex("(?i)\\s+(?:2|two|dual|clone)$"), "").trim()
        return stripped.ifEmpty { t }
    }

    /**
     * The element to tap on a picker for two copies of [app] in [screen]; null when it isn't one:
     * the screen is the app itself or the home screen (where a dual app shows two icons), or [app]
     * isn't there at least twice, clickable, as items or buttons.
     */
    fun choice(screen: ScreenText?, app: String, second: Boolean): Int? {
        screen ?: return null
        val shown = screen.text.lineSequence().firstOrNull { it.startsWith("App: ") }?.removePrefix("App: ")?.trim() ?: return null
        if (shown.equals(app, true) || shown.startsWith("Home screen", true) || screen.inSystemPanel) return null
        val copies = screen.elements.filter { it.kind in KINDS && it.label.trim().equals(app.trim(), true) }.sortedBy { it.number }
        if (copies.size < 2 || copies.size > MAX_COPIES) return null
        return (if (second) copies[1] else copies[0]).number
    }

    /** The result of an open that took the second copy, so its ending can say so ("Opened your second WhatsApp"). */
    const val SECOND_RESULT = "ok (the second copy)"

    private val KINDS = setOf("button", "item", "icon")
    /** A picker shows a copy or two (three with a work profile); more is a list of something else. */
    private const val MAX_COPIES = 3
}
