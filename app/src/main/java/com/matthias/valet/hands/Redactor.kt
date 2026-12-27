// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject

/**
 * Strips private text from screens before they leave the phone: the
 * Kotlin copy of tools/redact.py, giving the same result on the same input
 * (RedactorTest checks it against redact.py's own output).
 *
 * Two kinds of rule:
 * - patterns, always: email addresses, web links, phone numbers, long numbers (codes,
 *   account numbers);
 * - words the person names ("Matthias", "Garden Plans Follow-Up"), replaced wherever they appear,
 *   in any case.
 *
 * Each distinct private value gets one stand-in for the whole redactor's life (<EMAIL_1>,
 * <PRIVATE_2>), the same in the raw screen and in the text the model saw, so the two still
 * match. The person still looks over the result: these rules don't catch everything.
 */
class Redactor(privateWords: Collection<String> = emptyList()) {

    private val standIns = HashMap<String, String>() // private value -> stand-in
    private val counts = HashMap<String, Int>()
    /** Longest first, so "Matthias Testerson" goes before "Matthias"; a stand-in already there matches first and is kept. */
    private val words = privateWords.filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }
        .map { Regex("(${STAND_IN.pattern})|${Regex.escape(it)}", RegexOption.IGNORE_CASE) }

    private fun standIn(kind: String, value: String): String = standIns.getOrPut(value) {
        val n = (counts[kind] ?: 0) + 1
        counts[kind] = n
        "<${kind}_$n>"
    }

    /** [s] with every private value replaced; null stays null. */
    fun text(s: String?): String? {
        if (s == null) return null
        var out: String = s
        // The patterns first, then the words, as redact.py: with "Matthias" a private word, "matthias@example.com"
        // is one <EMAIL_1>, not "<PRIVATE_1>@example.com" with the domain sent.
        for ((kind, pattern) in PATTERNS) {
            out = pattern.replace(out) { if (it.value.startsWith("<")) it.value else standIn(kind, it.value) }
        }
        for (word in words) out = word.replace(out) { if (it.groupValues[1].isNotEmpty()) it.value else standIn("PRIVATE", it.value) }
        return out
    }

    /**
     * [s] with this redactor's stand-ins put back: a cloud brain saw `<PRIVATE_1>` and answered
     * "send_message to <PRIVATE_1>", so Valet acts on the real name, which never left the phone.
     */
    fun restore(s: String): String {
        if (standIns.isEmpty()) return s
        val back = standIns.entries.associate { (value, standIn) -> standIn to value }
        return STAND_IN.replace(s) { back[it.value] ?: it.value }
    }

    /** A copy of a raw screen ([RawScreen.toJson]) with private text replaced; the original is untouched. */
    fun raw(raw: JSONObject): JSONObject {
        val out = JSONObject(raw.toString())
        val windows = raw.optJSONArray("windows") ?: JSONArray()
        val redacted = JSONArray()
        for (i in 0 until windows.length()) {
            val w = JSONObject(windows.getJSONObject(i).toString())
            w.put("title", text(w.stringOrNull("title")) ?: JSONObject.NULL)
            w.optJSONObject("root")?.let { node(it) }
            redacted.put(w)
        }
        out.put("windows", redacted)
        return out
    }

    /** Redacts [n] and its children in place ([raw] works on a copy). */
    private fun node(n: JSONObject) {
        for (field in TEXT_FIELDS) {
            if (n.has(field)) n.put(field, text(n.stringOrNull(field)) ?: JSONObject.NULL)
        }
        val children = n.optJSONArray("children") ?: return
        for (i in 0 until children.length()) children.optJSONObject(i)?.let { node(it) }
    }

    companion object {
        /*
         * Python's `\w`, `\d` and `\s` (redact.py) mean any language's letters, digits and spaces.
         * Spelled out as Unicode classes, which mean the same on Android (ICU) and on the JVM the
         * unit tests run on. Never `(?U)`: the JVM takes it, Android's ICU throws on it (that crashed every cloud task on a Xiaomi tablet).
         */
        private const val W = "\\p{L}\\p{N}_"          // inside [...]: Python's \w
        private const val D = "\\p{Nd}"                 // Python's \d
        private const val S = "\\s\\p{Z}\\u0085"         // inside [...]: Python's \s

        /** The patterns, in redact.py's order. */
        val PATTERNS = listOf(
            "EMAIL" to Regex("[$W.+-]+@[$W-]+\\.[$W.-]+"),
            "URL" to Regex("https?://[^$S]+|www\\.[^$S]+"),
            // 7+ digits, allowing spaces, dashes and a leading +: phone numbers
            "PHONE" to Regex("\\+?$D[$D$S-]{6,}$D"),
            // 4+ digits on their own: codes, account numbers (years like 2026 too: harmless to hide)
            "NUMBER" to Regex("(?<![$W:.])$D{4,}(?![$W:.])"),
        )

        private val STAND_IN = Regex("<(?:EMAIL|URL|PHONE|NUMBER|PRIVATE)_\\d+>")

        /** Fields of a raw screen node that can hold someone's words. */
        val TEXT_FIELDS = listOf("text", "desc", "hint", "state", "error")

        /** Every piece of text in a raw screen, once each, for the person to look over. */
        fun textsIn(raw: JSONObject): List<String> {
            val seen = LinkedHashSet<String>()
            fun walk(n: JSONObject) {
                for (field in TEXT_FIELDS) n.stringOrNull(field)?.takeIf { it.isNotEmpty() }?.let { seen.add(it) }
                val children = n.optJSONArray("children") ?: return
                for (i in 0 until children.length()) children.optJSONObject(i)?.let { walk(it) }
            }
            val windows = raw.optJSONArray("windows") ?: return emptyList()
            for (i in 0 until windows.length()) {
                val w = windows.getJSONObject(i)
                w.stringOrNull("title")?.takeIf { it.isNotEmpty() }?.let { seen.add(it) }
                w.optJSONObject("root")?.let { walk(it) }
            }
            return seen.toList()
        }

        private fun JSONObject.stringOrNull(key: String): String? = if (!has(key) || isNull(key)) null else optString(key)
    }
}
