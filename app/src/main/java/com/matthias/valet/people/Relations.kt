// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

/**
 * The words people use for family and close contacts ("my mother", "mum", "my dad"), each
 * mapped to one key, so "mum", "mummy" and "my mother" all find the same saved link
 * ([ContactLinks]). Only these words are relations; anything else is a contact's name.
 */
object Relations {

    /** Every word Valet knows, to its key. A key maps to itself. */
    private val WORDS: Map<String, String> = buildMap {
        fun key(k: String, vararg words: String) { put(k, k); words.forEach { put(it, k) } }
        key("mother", "mum", "mom", "mummy", "mommy", "mumsy", "mama", "mam", "ma")
        key("father", "dad", "daddy", "papa", "pa", "pops")
        key("wife")
        key("husband", "hubby")
        key("partner")
        key("girlfriend")
        key("boyfriend")
        key("fiancee", "fiancée", "fiance", "fiancé")
        key("brother", "bro")
        key("sister", "sis")
        key("son")
        key("daughter")
        key("grandmother", "grandma", "granny", "nana", "grandmum", "grandmom")
        key("grandfather", "grandpa", "grandad", "granddad")
        key("aunt", "auntie", "aunty")
        key("uncle")
        key("cousin")
        key("boss")
        key("best friend", "bestie")
        key("doctor")
    }

    /** Words that name a relation without "my" in front ("call mum"): only ones nobody is named. */
    private val BARE = setOf("mum", "mom", "mummy", "mommy", "mama", "dad", "daddy", "papa", "grandma", "granny", "grandpa",
        "grandad", "granddad", "nana")

    /** The keys, for the People screen's list of relations to link. */
    val KEYS: List<String> = listOf("mother", "father", "wife", "husband", "partner", "brother", "sister", "son", "daughter",
        "grandmother", "grandfather", "aunt", "uncle", "cousin", "girlfriend", "boyfriend", "fiancee", "best friend", "boss", "doctor")

    /** The key for one relation word ("Mum" → "mother"), or null if it isn't one. */
    fun key(word: String): String? = WORDS[word.trim().lowercase()]

    /**
     * The relation at the start of [text], and how many characters it took: "my mother I'm late"
     * → ("mother", 9); "mum I'm late" → ("mother", 3). "my" must come first except for [BARE]
     * words. The longest word wins ("my best friend", not "my best").
     */
    fun atStart(text: String): Pair<String, Int>? {
        val lower = text.lowercase()
        val my = Regex("^my\\s+").find(lower)
        val from = my?.range?.last?.plus(1) ?: 0
        val words = WORDS.keys.filter { my != null || it in BARE }.sortedByDescending { it.length }
        for (w in words) {
            if (!lower.startsWith(w, from)) continue
            val end = from + w.length
            if (end < lower.length && (lower[end].isLetterOrDigit() || lower[end] == '\'')) continue // "mummy" isn't "mum", "mum's" isn't "mum"
            return WORDS.getValue(w) to end
        }
        return null
    }

    /** What Valet asks the first time: "Who is your mother in your contacts?" */
    fun question(key: String) = "Who is your $key in your contacts?"
}
