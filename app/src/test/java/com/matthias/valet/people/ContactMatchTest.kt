// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.people.ContactMatch.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which contact a name means: exact names only, and two of anything means asking. */
class ContactMatchTest {

    private val mummy = Contact("Mummy", "+234 800 000 4567", "Mobile")

    @Test
    fun `one exact contact with one number is picked, even saved twice`() {
        val copies = listOf(mummy, Contact("Mummy", "0800 000 4567", "Mobile"), Contact("Mummy Lagos", "0800 001 0000"))
        assertEquals(Pick.One(mummy), ContactMatch.pick("mummy", copies))
        assertEquals(Pick.One(mummy), ContactMatch.pick("Mummy!", listOf(mummy)))
    }

    @Test
    fun `two exact contacts, or two numbers, mean asking`() {
        val home = Contact("Mummy", "01 234 5678", "Home")
        val pick = ContactMatch.pick("Mummy", listOf(mummy, home))
        assertEquals(Pick.Ask(listOf(mummy, home), exact = true), pick)
        val q = ContactMatch.question("Mummy", pick as Pick.Ask)
        assertTrue(q, q.contains("1. Mummy (Mobile, ending 4567); 2. Mummy (Home, ending 5678)"))
    }

    @Test
    fun `choices that end in the same four digits, or have fewer, show the whole number`() {
        val a = Contact("Matthias", "0800 002 4567", "Mobile")
        val b = Contact("Matthias", "0800 001 4567", "Work")
        val c = Contact("Matthias", "0800 002 9999")
        val options = listOf(a, b, c)
        assertEquals("Matthias (Mobile, 0800 002 4567)", ContactMatch.option(a, options))
        assertEquals("Matthias (Work, 0800 001 4567)", ContactMatch.option(b, options))
        assertEquals("Matthias (ending 9999)", ContactMatch.option(c, options))
        assertEquals("Matthias (112)", ContactMatch.option(Contact("Matthias", "112"), listOf(Contact("Matthias", "112"), c)))
    }

    @Test
    fun `a name that only starts the contact's name is never picked alone`() {
        val matthias = Contact("Matthias Testerson", "0800 000 1111")
        assertEquals(Pick.Ask(listOf(matthias), exact = false), ContactMatch.pick("Matthias", listOf(matthias)))
        // Never in the middle of a word or name.
        assertEquals(Pick.None, ContactMatch.pick("Sam", listOf(Contact("Samira", "0800 002 2222"), Contact("Kim Sam", "0800 3"))))
        assertEquals(Pick.None, ContactMatch.pick("", listOf(matthias)))
    }

    @Test
    fun `the person's choice, by number, order or exact name`() {
        val a = Contact("Mummy", "1111111", "Mobile")
        val b = Contact("Mummy UK", "2222222")
        val options = listOf(a, b)
        assertEquals(b, ContactMatch.chosen("2", options))
        assertEquals(b, ContactMatch.chosen("number 2.", options))
        assertEquals(a, ContactMatch.chosen("the first one", options))
        assertEquals(b, ContactMatch.chosen("mummy uk", options))
        assertNull(ContactMatch.chosen("3", options))
        assertNull(ContactMatch.chosen("no", options))
        assertNull(ContactMatch.chosen(null, options))
        assertNull(ContactMatch.chosen("Mummy", listOf(a, a.copy(number = "3333333")))) // a name two options share
    }

    @Test
    fun `the name in an answer to who is your mother`() {
        assertEquals("Mummy", ContactMatch.nameIn("Mummy"))
        assertEquals("Mummy", ContactMatch.nameIn("she's saved as Mummy."))
        assertEquals("Mama Lagos", ContactMatch.nameIn("It's \"Mama Lagos\""))
        assertNull(ContactMatch.nameIn("  "))
        assertNull(ContactMatch.nameIn(null))
    }

    @Test
    fun `numbers in two formats are the same line`() {
        assertTrue(ContactMatch.sameNumber("0800 000 4567", "+234 800 000 4567"))
        assertTrue(!ContactMatch.sameNumber("0800 000 4567", "0800 000 4568"))
        assertTrue(!ContactMatch.sameNumber("112", "+44 112"))
    }

    @Test
    fun `international digits for WhatsApp`() {
        val e164 = { n: String, iso: String -> if (iso == "NG" && n.startsWith("0")) "+234" + n.drop(1).filter { it.isDigit() } else null }
        assertEquals("2348000004567", Numbers.international("+234 800 000 4567", null, e164))
        assertEquals("2348000004567", Numbers.international("00234 800 000 4567", null, e164))
        assertEquals("2348000004567", Numbers.international("0800 000 4567", "NG", e164))
        assertNull(Numbers.international("0800 000 4567", null, e164))
        assertNull(Numbers.international("0800 000 4567", "GB", e164))
    }

    @Test
    fun `a trunk zero written after the country code is dropped for WhatsApp's link`() {
        // Made-up numbers. "(0)" is never dialled after the code; a bare 0 goes to Android's parser.
        val none = { _: String, _: String -> null as String? }
        assertEquals("447700900123", Numbers.international("+44 (0)7700 900123", null, none))
        assertEquals("447700900123", Numbers.international("0044 (0) 7700 900123", null, none))
        val parser = { n: String, _: String -> if (n.startsWith("+2340")) "+234" + n.drop(5) else n }
        assertEquals("2348000004567", Numbers.international("+234 0800 000 4567", null, parser))
        // The parser can't tell: the number as stored.
        assertEquals("2348000004567", Numbers.international("+234 800 000 4567", "NG", none))
    }

    @Test
    fun `the which-one answer is matched against the list only, by number, name, part of it, digits or label`() {
        val exemplo = Contact("Busoye Exemplo", "0800 000 1111", "Mobile")
        val beispielmann = Contact("Busoye Beispielmann", "0800 000 2222", "Work")
        val options = listOf(exemplo, beispielmann)
        fun picked(a: String) = (ContactMatch.answer(a, options) as? ContactMatch.Answer.Picked)?.contact
        assertEquals(beispielmann, picked("2"))
        assertEquals(beispielmann, picked("number two"))
        assertEquals(beispielmann, picked("the second one"))
        assertEquals(beispielmann, picked("the 2nd one, please"))
        assertEquals(beispielmann, picked("the second Busoye"))
        assertEquals(beispielmann, picked("last"))
        assertEquals(exemplo, picked("one"))
        assertEquals(beispielmann, picked("Busoye Beispielmann"))
        assertEquals(beispielmann, picked("Beispielmann"))
        assertEquals(exemplo, picked("it's Exemplo"))
        assertEquals(beispielmann, picked("the one ending 2222"))
        assertEquals(exemplo, picked("the mobile one"))
        assertEquals(beispielmann, picked("Busoye at work"))
    }

    @Test
    fun `an answer that fits none or several is unclear, and a no is a no`() {
        val options = listOf(Contact("Busoye Exemplo", "0800 000 1111"), Contact("Busoye Beispielmann", "0800 000 2222"))
        for (a in listOf("Busoye", "3", "the fifth one", "Mum", "whichever", "", null))
            assertEquals(a.toString(), ContactMatch.Answer.Unclear, ContactMatch.answer(a, options))
        for (a in listOf("no", "None of them.", "cancel", "never mind"))
            assertEquals(a, ContactMatch.Answer.Refused, ContactMatch.answer(a, options))
        assertTrue(ContactMatch.askAgain("Busoye", ContactMatch.pick("Busoye", options) as Pick.Ask)
            .startsWith("I didn't catch which one. 1. Busoye Exemplo"))
        assertEquals(listOf("Busoye Exemplo (ending 1111)", "Busoye Beispielmann (ending 2222)"),
            ContactMatch.choiceLines(ContactMatch.pick("Busoye", options) as Pick.Ask))
    }
}
