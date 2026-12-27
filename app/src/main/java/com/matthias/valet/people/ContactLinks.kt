// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import org.json.JSONArray
import org.json.JSONObject

/**
 * Valet's list linking what the person says to a real contact: "mother" → Mummy, +234 800 …
 * (PRD "Who my mother is"). It stays on the phone, in Valet's own storage; nothing is sent.
 *
 * Rules:
 * - one link per relation, under its key: "mum", "mummy" and "mother" are one link;
 * - only known relations ([Relations]) and a usable number can be linked;
 * - the person sees, changes and deletes links on the People screen; a new link for the same
 *   relation replaces the old one.
 */
class ContactLinks(private val storage: Storage) {

    /** Where the list is kept: Valet's private preferences on the phone, or memory in tests. */
    interface Storage {
        fun read(): String?
        fun write(json: String)
    }

    data class Link(val relation: String, val name: String, val number: String, val label: String? = null) {
        val contact get() = Contact(name, number, label)
    }

    fun all(): List<Link> = load().values.sortedBy { Relations.KEYS.indexOf(it.relation).let { i -> if (i < 0) Int.MAX_VALUE else i } }

    /** The link for [relation] ("mum" finds "mother"'s), or null. */
    fun get(relation: String): Link? = Relations.key(relation)?.let { load()[it] }

    /** Links [relation] to [contact], replacing any link it had. Throws for an unknown relation or a number with no digits. */
    fun set(relation: String, contact: Contact): Link {
        val key = Relations.key(relation) ?: throw IllegalArgumentException("\u201c$relation\u201d isn't a relation Saidia knows")
        if (contact.name.isBlank()) throw IllegalArgumentException("the contact has no name")
        if (contact.number.count { it.isDigit() } < 3) throw IllegalArgumentException("\u201c${contact.number}\u201d isn't a phone number")
        val link = Link(key, contact.name.trim(), contact.number.trim(), contact.label?.trim()?.ifEmpty { null })
        save(load() + (key to link))
        return link
    }

    /** Forgets [relation]'s link; true if there was one. */
    fun delete(relation: String): Boolean {
        val key = Relations.key(relation) ?: return false
        val links = load()
        if (key !in links) return false
        save(links - key)
        return true
    }

    private fun load(): Map<String, Link> {
        val text = storage.read() ?: return emptyMap()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyMap()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val key = Relations.key(o.optString("relation")) ?: return@mapNotNull null
            key to Link(key, o.optString("name"), o.optString("number"), o.optString("label").ifEmpty { null })
        }.toMap()
    }

    private fun save(links: Map<String, Link>) {
        val array = JSONArray()
        for (l in links.values) array.put(JSONObject().put("relation", l.relation).put("name", l.name).put("number", l.number)
            .apply { l.label?.let { put("label", it) } })
        storage.write(array.toString())
    }
}
