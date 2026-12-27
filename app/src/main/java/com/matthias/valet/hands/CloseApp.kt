// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * "Close YouTube", done by Valet itself (the model failed at it).
 *
 * What Android lets an accessibility service know, with no further permission:
 * - The app in front: its window is in the windows list.
 * - The apps in Recents: none of Android's own lists say (getRecentTasks and
 *   getRunningAppProcesses only show Saidia's own; usage access is a special permission). But
 *   the Recents screen itself can be read: each card is labelled with its app's name (Pixel's
 *   launcher: a "task" view described "YouTube", checked on the Android 15 emulator).
 *
 * So "open" means in front or in Recents, and closing is what a person does: open Recents, find
 * the card, and remove it, by the card's own Close action where the launcher offers one (it does
 * for TalkBack), else by swiping it up, then sideways (launchers that remove cards that way).
 * Done is checked, not assumed: the card is gone from Recents. Android may still keep the app's
 * process for a while; nothing short of force-stop changes that, and Saidia doesn't force-stop.
 */
object CloseApp {

    /**
     * One node of the Recents screen, as much of it as finding a card needs. [big]: card-sized (a
     * fifth of the screen's height or more). Pixel's Recents is drawn by the launcher, home screen
     * and all, so the home screen's "YouTube" icon is in the same tree: an icon is never a card. On
     * the emulator it was taken for one and swiped once.
     */
    data class Node(val text: String?, val description: String?, val actions: List<String> = emptyList(), val big: Boolean = true)

    /** The card for [label]: a node named exactly the app, or "YouTube, …" as some launchers describe it. */
    fun <T> card(nodes: List<T>, label: String, of: (T) -> Node): T? {
        val want = label.trim()
        // Exactly the app, or "WhatsApp, locked": never "YouTube Music" for YouTube, another app.
        fun named(s: String?) = s?.trim()?.let { it.equals(want, true) || it.startsWith("$want,", true) } == true
        // A described node first (the card); a text node only when nothing is described (the app's name under a card).
        val cards = nodes.filter { of(it).big }
        return cards.firstOrNull { named(of(it).description) && of(it).actions.isNotEmpty() }
            ?: cards.firstOrNull { named(of(it).description) }
            ?: cards.firstOrNull { named(of(it).text) }
    }

    /** Whether Recents shows any card yet: a card-sized node with a name. */
    fun <T> showsCards(nodes: List<T>, of: (T) -> Node): Boolean = nodes.any { n ->
        of(n).let { it.big && (!it.description.isNullOrBlank() || !it.text.isNullOrBlank()) }
    }

    /** The label of the card's own way to be removed, if it has one ("Close", "Dismiss", "Remove"). */
    fun closeAction(labels: List<String>): String? = labels.firstOrNull { l ->
        CLOSE_WORDS.any { w -> l.trim().equals(w, true) || l.trim().startsWith("$w ", true) }
    }

    private val CLOSE_WORDS = listOf("close", "dismiss", "remove", "clear", "swipe away")

    /** The packages Recents is drawn by: the phone's launcher, or the system UI on some phones. */
    fun isRecentsPackage(pkg: String?, launcher: String?): Boolean =
        pkg != null && (pkg == launcher || pkg == "com.android.systemui" || "launcher" in pkg || pkg == "com.miui.home" ||
            pkg == "com.sec.android.app.launcher" || pkg == "com.android.quickstep")
}
