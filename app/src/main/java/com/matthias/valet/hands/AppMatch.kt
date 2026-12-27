// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Which installed app a name means, by the names on the home screen's icons. Ordinary
 * open_app ([pick] with strict false): the package itself, the exact name, a name starting with
 * it, a name containing it, as a recogniser writes it ("What's App"), then a close spelling. Strict
 * (an app named inside a longer request: "order food on chow deck", a food order): only the name itself, give or
 * take spaces, case and a letter or two, never one it's
 * just part of, so "turn on wifi" or "on Tuesday" doesn't open some app.
 */
object AppMatch {
    /** The index in [labels] of the app [wanted] means, or null. [packages] go with [labels]. */
    fun pick(labels: List<String>, packages: List<String>, wanted: String, strict: Boolean = false): Int? {
        val w = wanted.trim()
        if (w.isEmpty()) return null
        fun first(p: (String) -> Boolean) = labels.indices.firstOrNull { p(labels[it]) }
        fun shortest(p: (String) -> Boolean) = labels.indices.filter { p(labels[it]) }.minByOrNull { labels[it].length }
        if (!strict) {
            packages.indices.firstOrNull { packages[it].equals(w, ignoreCase = true) }?.let { return it }
            first { it.equals(w, ignoreCase = true) }?.let { return it }
            shortest { it.startsWith(w, ignoreCase = true) }?.let { return it }
            shortest { it.contains(w, ignoreCase = true) }?.let { return it }
        }
        first { Spoken.sameApp(it, w) }?.let { return it }
        return close(labels, w)
    }

    /** The one name within a letter or two of [wanted], spaces and case aside ("Chowdek" for Chowdeck); null if none or two. */
    private fun close(labels: List<String>, wanted: String): Int? {
        val w = Spoken.squash(wanted)
        val allowed = when { w.length >= 9 -> 2; w.length >= 5 -> 1; else -> return null }
        val near = labels.indices.filter { i ->
            val l = Spoken.squash(labels[i])
            kotlin.math.abs(l.length - w.length) <= allowed && distance(l, w) <= allowed
        }
        return near.singleOrNull()
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
