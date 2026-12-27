// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link store's rules: one link per relation, under its key; only real relations and numbers. */
class ContactLinksTest {

    private class Memory : ContactLinks.Storage {
        var json: String? = null
        override fun read() = json
        override fun write(json: String) { this.json = json }
    }

    private val mummy = Contact("Mummy", "+234 800 000 4567", "Mobile")

    @Test
    fun `mum, mummy and my mother are one link`() {
        val links = ContactLinks(Memory())
        links.set("mum", mummy)
        assertEquals(mummy, links.get("mother")?.contact)
        assertEquals(mummy, links.get("Mummy")?.contact)
        assertEquals("mother", links.all().single().relation)
    }

    @Test
    fun `a new link replaces the old one, and delete forgets it`() {
        val links = ContactLinks(Memory())
        links.set("mother", mummy)
        links.set("mom", Contact("Mama Lagos", "0800 002 0000"))
        assertEquals("Mama Lagos", links.get("mother")?.name)
        assertEquals(1, links.all().size)
        assertTrue(links.delete("mother"))
        assertNull(links.get("mother"))
        assertFalse(links.delete("mother"))
    }

    @Test
    fun `links are kept across restarts, sorted by relation`() {
        val memory = Memory()
        ContactLinks(memory).apply {
            set("dad", Contact("Daddy", "+234 800 001 0000"))
            set("mother", mummy)
        }
        val again = ContactLinks(memory)
        assertEquals(listOf("mother", "father"), again.all().map { it.relation })
        assertEquals("Mobile", again.get("mother")?.label)
    }

    @Test
    fun `only known relations and real numbers can be linked`() {
        val links = ContactLinks(Memory())
        assertThrows { links.set("neighbour", mummy) }
        assertThrows { links.set("mother", Contact("Mummy", "n/a")) }
        assertThrows { links.set("mother", Contact(" ", "0800 000 4567")) }
        assertTrue(links.all().isEmpty())
    }

    @Test
    fun `a damaged store reads as empty`() {
        val memory = Memory().apply { json = "not json" }
        assertTrue(ContactLinks(memory).all().isEmpty())
    }

    private fun assertThrows(block: () -> Unit) {
        try { block() } catch (e: IllegalArgumentException) { return }
        throw AssertionError("expected IllegalArgumentException")
    }
}
