// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.people.PersonResolver.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding who "my mother" is: ask once, save, never guess. */
class PersonResolverTest {

    private class FakePeople(val contacts: List<Contact>, val access: Boolean = true) : People {
        val store = object : ContactLinks.Storage {
            var json: String? = null
            override fun read() = json
            override fun write(json: String) { this.json = json }
        }
        override val links = ContactLinks(store)
        override fun search(name: String): List<Contact> {
            if (!access) throw NoContactsAccess()
            val words = ContactMatch.norm(name)
            return contacts.filter { ContactMatch.norm(it.name).contains(words) }
        }
        override fun international(number: String) = number.filter { it.isDigit() }
    }

    private val mummy = Contact("Mummy", "+234 800 000 4567", "Mobile")
    private fun request(s: String) = PersonRequest.parse(s)!!

    @Test
    fun `the first time it asks, saves the link, and doesn't ask again`() {
        val people = FakePeople(listOf(mummy, Contact("Matthias Testerson", "0800 1")))
        val asked = mutableListOf<String>()
        val first = PersonResolver(people) { asked.add(it); "she's saved as Mummy" }.resolve(request("tell my mother I'm running late"))
        assertEquals(listOf("Who is your mother in your contacts?"), asked)
        first as Result.Found
        assertEquals(mummy, first.contact)
        assertEquals("I'm running late", first.split.text)
        assertTrue(first.linkedNow)
        assertEquals("Mummy", people.links.get("mother")?.name)

        val again = PersonResolver(people) { throw AssertionError("asked again: $it") }.resolve(request("call mum"))
        assertEquals(mummy, (again as Result.Found).contact)
    }

    @Test
    fun `two possible contacts, it asks which, and saves only the one chosen`() {
        val uk = Contact("Mummy", "+44 7700 900000", "Mobile")
        val people = FakePeople(listOf(mummy, uk))
        val answers = mutableListOf("Mummy", "2")
        val asked = mutableListOf<String>()
        val r = PersonResolver(people) { asked.add(it); answers.removeAt(0) }.resolve(request("call my mother"))
        assertEquals(uk, (r as Result.Found).contact)
        assertTrue(asked[1], asked[1].startsWith("I found 2 for \u201cMummy\u201d"))
        assertEquals("+44 7700 900000", people.links.get("mother")?.number)
    }

    @Test
    fun `no clear choice, no answer, or no contact, nothing is saved and nothing done`() {
        val two = FakePeople(listOf(mummy, mummy.copy(number = "0101010101", label = "Home")))
        val answers = mutableListOf("Mummy", "whichever", "whichever", "whichever")
        val unsure = PersonResolver(two) { answers.removeAt(0) }.resolve(request("call my mother"))
        assertTrue(answers.isEmpty()) // asked, then asked twice again
        assertEquals("person_unsure", (unsure as Result.Failed).endedBy)
        assertTrue(two.links.all().isEmpty())

        val none = PersonResolver(FakePeople(listOf(mummy))) { null }.resolve(request("call my mother"))
        assertEquals("no_answer", (none as Result.Failed).endedBy)

        val missing = PersonResolver(FakePeople(listOf(mummy))) { "Mother Dearest" }.resolve(request("call my mother"))
        assertEquals("no_contact", (missing as Result.Failed).endedBy)
    }

    @Test
    fun `a name that only starts a contact's name is asked about, never picked`() {
        val matthias = Contact("Matthias Testerson", "0800 000 1111")
        val asked = mutableListOf<String>()
        val r = PersonResolver(FakePeople(listOf(matthias))) { asked.add(it); "no" }.resolve(request("call Matthias"))
        assertEquals("declined", (r as Result.Failed).endedBy) // the person said no: Stopped, not Didn't finish
        assertEquals("I found 1 for \u201cMatthias\u201d: 1. Matthias Testerson (ending 1111). Is that the one? Answer yes or no.", asked.single())
    }

    @Test
    fun `the longest name that is exactly a contact wins`() {
        val people = FakePeople(listOf(Contact("Matthias", "0800 0001111"), Contact("Matthias Testerson", "0800 0022222")))
        val r = PersonResolver(people) { throw AssertionError("asked: $it") }.resolve(request("text Matthias Testerson see you at 5"))
        r as Result.Found
        assertEquals("Matthias Testerson", r.contact.name)
        assertEquals("See you at 5", r.split.text)
    }

    @Test
    fun `without access to contacts it says how to allow it`() {
        val r = PersonResolver(FakePeople(listOf(mummy), access = false)) { "Mummy" }.resolve(request("call my mother"))
        assertEquals("no_contacts_access", (r as Result.Failed).endedBy)
    }

    @Test
    fun `Call Busoye asks which, asks again on an unclear answer, and never searches again`() {
        val exemplo = Contact("Busoye Exemplo", "0800 000 1111")
        val beispielmann = Contact("Busoye Beispielmann", "0800 000 2222")
        var searches = 0
        val people = object : People by FakePeople(listOf(exemplo, beispielmann)) {
            override fun search(name: String): List<Contact> { searches++; return listOf(exemplo, beispielmann).filter { ContactMatch.norm(it.name).contains(ContactMatch.norm(name)) } }
        }
        val asked = mutableListOf<PersonResolver.Choice>()
        val answers = mutableListOf("Busoye", "Beispielmann")
        val r = PersonResolver(people, askChoice = { asked.add(it); answers.removeAt(0) }) { throw AssertionError("plain ask: $it") }
            .resolve(request("Call busoye"))
        assertEquals(beispielmann, (r as Result.Found).contact)
        assertEquals(listOf(false, true), asked.map { it.again })
        assertEquals(listOf(false, false), asked.map { it.typeOnly })
        assertEquals(listOf("Busoye Exemplo (ending 1111)", "Busoye Beispielmann (ending 2222)"), asked[0].choices)
        assertTrue(asked[1].question, asked[1].question.startsWith("I didn't catch which one."))
        assertEquals(1, searches) // the answers were matched against the list, never searched
    }

    @Test
    fun `a no to which one ends with nothing done, and no answer too`() {
        val two = FakePeople(listOf(Contact("Busoye Exemplo", "1"), Contact("Busoye Beispielmann", "2")))
        val no = PersonResolver(two) { "none of them" }.resolve(request("Call busoye")) as Result.Failed
        assertEquals("declined" to "You said no. Nothing was done.", no.endedBy to no.why)
        val silent = PersonResolver(two) { null }.resolve(request("Call busoye")) as Result.Failed
        assertEquals("no_answer", silent.endedBy)
    }

    @Test
    fun `misheard twice, the third ask is the type-only one, and it's the last`() {
        val two = FakePeople(listOf(Contact("Busoye Exemplo", "1"), Contact("Busoye Beispielmann", "2")))
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(two, askChoice = { asked.add(it); "Busoye" }) { throw AssertionError(it) }.resolve(request("Call busoye"))
        assertEquals(listOf(false, false, true), asked.map { it.typeOnly })
        assertEquals("person_unsure", (r as Result.Failed).endedBy)
    }

    /** Made-up people sharing a first name: surnames from a made-up list, numbers ending 1001, 1002, … */
    private fun oreoluwas(n: Int): List<Contact> {
        val surnames = listOf("Alder", "Brook", "Cobble", "Dune", "Ember", "Fennel", "Gravel", "Heath", "Ivory", "Juniper", "Kestrel",
            "Larch", "Marsh", "Nettle", "Orchard", "Pebble", "Quarry", "Reed", "Sorrel", "Thistle", "Umber", "Vale", "Willow",
            "Yarrow", "Zephyr")
        return (1..n).map { Contact("Oreoluwa ${surnames[it - 1]}", "0800 100 ${1000 + it}") }
    }

    @Test
    fun `nine matches are all listed and numbered, and the ninth can be picked`() {
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(oreoluwas(9)), askChoice = { asked.add(it); "9" }) { throw AssertionError(it) }
            .resolve(request("Call Oreoluwa"))
        assertEquals(9, asked[0].choices.size)
        // Each is "Oreoluwa <surname>": a first-name match is a real one, never "Close:".
        assertTrue(asked[0].question.startsWith("I found 9 for \u201cOreoluwa\u201d: 1. Oreoluwa Alder (ending 1001); "))
        assertTrue(asked[0].question.endsWith("Which one? Answer with its number."))
        assertTrue("9. Oreoluwa Ivory (ending 1009)" in asked[0].question)
        assertEquals("Oreoluwa Ivory", (r as Result.Found).contact.name)
    }

    @Test
    fun `any of nine by surname, last four digits or a spoken number`() {
        for ((said, who) in listOf("Orchard" to null, "Heath" to "Oreoluwa Heath", "ending 1007" to "Oreoluwa Gravel",
                "the eighth one" to "Oreoluwa Heath", "1003" to "Oreoluwa Cobble")) {
            val r = PersonResolver(FakePeople(oreoluwas(9)), askChoice = { said }) { throw AssertionError(it) }.resolve(request("Call Oreoluwa"))
            if (who == null) assertEquals(said, "person_unsure", (r as Result.Failed).endedBy) // not one of the nine
            else assertEquals(said, who, (r as Result.Found).contact.name)
        }
    }

    @Test
    fun `twenty-five matches get a narrowing question first, then the person by surname`() {
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(oreoluwas(25)), askChoice = { asked.add(it); "Zephyr" }) { throw AssertionError(it) }
            .resolve(request("Call Oreoluwa"))
        assertEquals("I found 25 people called \u201cOreoluwa\u201d. Say their surname or the last 4 digits of their number.", asked[0].question)
        assertTrue(asked[0].choices.isEmpty())
        assertEquals("Oreoluwa Zephyr", (r as Result.Found).contact.name)
    }

    @Test
    fun `with twenty-five matches a number alone means nothing, the last four digits do`() {
        val said = mutableListOf("3", "1024")
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(oreoluwas(25)), askChoice = { asked.add(it); said.removeAt(0) }) { throw AssertionError(it) }
            .resolve(request("Call Oreoluwa"))
        assertEquals("Oreoluwa Yarrow", (r as Result.Found).contact.name)
        assertEquals(listOf(false, true), asked.map { it.again })
    }

    @Test
    fun `an answer that fits some is asked again about those only, listed`() {
        val two = oreoluwas(25) + Contact("Oreoluwa Orchard", "0800 001 2222")
        val said = mutableListOf("Orchard", "2222")
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(two), askChoice = { asked.add(it); said.removeAt(0) }) { throw AssertionError(it) }
            .resolve(request("Call Oreoluwa"))
        assertEquals(2, asked[1].choices.size)
        assertTrue(asked[1].question.startsWith("I found 2 for \u201cOreoluwa\u201d: 1. Oreoluwa Orchard (ending 1015); 2. Oreoluwa Orchard (ending 2222)"))
        assertEquals("0800 001 2222", (r as Result.Found).contact.number)
    }

    @Test
    fun `one first-name match is offered as a real one, and a yes takes it`() {
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(oreoluwas(1)), askChoice = { asked.add(it); "yes" }) { throw AssertionError(it) }
            .resolve(request("Call Oreoluwa"))
        assertEquals("I found 1 for \u201cOreoluwa\u201d: 1. Oreoluwa Alder (ending 1001). Is that the one? Answer yes or no.", asked[0].question)
        assertEquals("Oreoluwa Alder", (r as Result.Found).contact.name)
        val no = PersonResolver(FakePeople(oreoluwas(1)), askChoice = { "no" }) { throw AssertionError(it) }.resolve(request("Call Oreoluwa"))
        assertEquals("declined", (no as Result.Failed).endedBy)
    }

    // A Xiaomi tablet: 26 contacts with the same first name, two of them with a
    // second word in common. Made-up names here.
    private fun manyLucas(): List<Contact> = (1..24).map { Contact("Luca Surname$it", "07700 900${100 + it}") } +
        listOf(Contact("Luca Àpẹẹrẹ Kirkwold", "07700 900201"), Contact("Luca Kirkwold Ìnès", "07700 900202"))

    @Test
    fun `a narrowing word matches any whole word of the names, accents folded`() {
        val asked = mutableListOf<PersonResolver.Choice>()
        val answers = ArrayDeque(listOf("kirkwold", "2"))
        val r = PersonResolver(FakePeople(manyLucas()), askChoice = { asked.add(it); answers.removeFirst() }) { throw AssertionError(it) }
            .resolve(request("Call Luca"))
        assertTrue(asked[0].question, asked[0].question.startsWith("I found 26 people called"))
        // "kirkwold" is a whole word of two names, in either place: the list of two, then the pick.
        assertTrue(asked[1].question, asked[1].question.startsWith("I found 2 for \u201cLuca\u201d: 1. Luca \u00c0p\u1eb9\u1eb9r\u1eb9 Kirkwold"))
        assertEquals("Luca Kirkwold \u00ccn\u00e8s", (r as Result.Found).contact.name)
        // Typed without the accents, it's the same word.
        assertEquals(ContactMatch.Answer.Picked(manyLucas()[24]), ContactMatch.answer("Apeere", manyLucas()))
    }

    @Test
    fun `a name of several words finds contacts with all of them, in any order`() {
        val asked = mutableListOf<PersonResolver.Choice>()
        val r = PersonResolver(FakePeople(manyLucas()), askChoice = { asked.add(it); "Apeere" }) { throw AssertionError(it) }
            .resolve(request("Call Luca Kirkwold on WhatsApp"))
        assertTrue(asked.single().question, asked.single().question.startsWith("I found 2 for \u201cLuca Kirkwold\u201d"))
        assertEquals("Luca \u00c0p\u1eb9\u1eb9r\u1eb9 Kirkwold", (r as Result.Found).contact.name)
        // One with both words: picked by asking once, "Is that the one?".
        assertEquals(ContactMatch.Pick.Ask(listOf(manyLucas()[25]), exact = false),
            ContactMatch.pick("Ines Kirkwold", manyLucas()))
    }

    @Test
    fun `a name word that looks like a filler word still narrows`() {
        val two = listOf(Contact("Kai Go", "07700 900301"), Contact("Kai Brook", "07700 900302"))
        assertEquals(ContactMatch.Answer.Picked(two[0]), ContactMatch.answer("go", two))
    }
}
