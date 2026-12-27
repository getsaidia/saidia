// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * What a failed action's result can offer instead:
 * the text fields, lists or apps that would have worked, in the screen's own words, so
 * the model's next step picks from them rather than trying the same thing again.
 * At most [MAX] options; results keep "failed:" as their first word.
 */
object Hints {

    const val MAX = 3

    const val NOTHING_SCROLLS_IN_PANEL = "nothing in this panel scrolls: all of it is already on screen"

    /** "text fields here: [1] "Search", [9] "Message"", or that there are none. */
    fun textFields(screen: ScreenText?): String {
        val fields = screen?.elements.orEmpty().filter { it.kind == "text field" }
        if (fields.isEmpty()) return "there's no text field on this screen"
        return "text fields here: " + fields.take(MAX).joinToString(", ") { short(it) }
    }

    /**
     * "lists here: [2] list (scrollable: down)", or that nothing scrolls. In a system panel
     * there's no "try swipe": a swipe there closes the panel (the notification shade on a
     * Pixel), and what it holds is already on screen.
     */
    fun lists(screen: ScreenText?): String {
        val lists = screen?.elements.orEmpty().filter { it.node.scrollable }
        if (lists.isEmpty()) return if (screen?.inSystemPanel == true) NOTHING_SCROLLS_IN_PANEL else "nothing on this screen scrolls: try swipe"
        return "lists here: " + lists.take(MAX).joinToString(", ") { e ->
            val scroll = e.states.firstOrNull { it.startsWith("scrollable") }
            "[${e.number}] ${e.kind}" + (scroll?.let { " ($it)" } ?: "")
        }
    }

    /** `[5] is a button, not a text field; text fields here: …` */
    private val SEARCH = Regex("(?i)\\bsearch")

    /**
     * Whether typing at [element], which isn't a text field, may tap it first: only a search bar,
     * which opens its box when tapped. Anything else is refused. The model aimed type at "Add
     * Cc/Bcc" and the "To" label in Gmail, and the tap landed the text in the wrong box or sent
     * nothing useful; aimed at Send it would have sent.
     */
    fun tapsToType(element: ScreenElement): Boolean =
        SEARCH.containsMatchIn(element.label) || SEARCH.containsMatchIn(element.node.viewId.orEmpty()) ||
            SEARCH.containsMatchIn(element.node.className) || SEARCH.containsMatchIn(element.node.description.orEmpty())

    fun notATextField(element: ScreenElement, screen: ScreenText?): String =
        "failed: [${element.number}] is ${article(element.kind)} ${element.kind}, not a text field; ${textFields(screen)}"

    /** `[1] "Search"`, or the kind when it has no label. */
    fun short(e: ScreenElement): String =
        "[${e.number}] " + if (e.label.isEmpty()) e.kind else Clip.quoted(Clip.headTail(e.label, 30, 0))

    /**
     * The installed apps whose names are closest to [wanted], best first: names sharing a
     * word with it (or a word's start), then names a few typing slips away. Empty when none
     * is close: a list of unrelated apps would only invite a wrong guess.
     */
    fun closestApps(wanted: String, names: Collection<String>): List<String> {
        val w = norm(wanted)
        if (w.isEmpty()) return emptyList()
        val wantedWords = w.split(' ').filter { it.length >= 3 }
        return names.distinct().mapNotNull { name ->
            val n = norm(name)
            if (n.isEmpty()) return@mapNotNull null
            val words = n.split(' ')
            val shared = wantedWords.count { ww -> words.any { it.startsWith(ww) || ww.startsWith(it) && it.length >= 3 } }
            val similarity = 1.0 - editDistance(w, n).toDouble() / maxOf(w.length, n.length)
            val score = shared * 1.0 + similarity
            if (shared == 0 && similarity < 0.6) null else name to score
        }.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first.length })
            .take(MAX).map { it.first }
    }

    /** Lower case, with anything that isn't a letter or digit turned into one space. */
    fun norm(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun article(word: String) = if (word.firstOrNull()?.lowercaseChar() in setOf('a', 'e', 'i', 'o', 'u')) "an" else "a"

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
