// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

/** What the task loop needs from the phone's contacts and Valet's links ([PhonePeople] on the phone). */
interface People {
    val links: ContactLinks

    /** Whether Valet may read the phone's contacts now (asked in place when a task needs it: [NeededAccess]). */
    val mayReadContacts: Boolean get() = true

    /** Contacts whose name contains [name] (the phone's own search), each number separately. Throws [NoContactsAccess]. */
    fun search(name: String): List<Contact>

    /** [number] in full international form, digits only ("2348000004567"), for WhatsApp; null if it can't tell the country. */
    fun international(number: String): String?

    /** Whether Valet tidies a message's wording ("i" → "I", "to call me" → "Please call me"): the People screen's "Tidy my messages". */
    val tidyMessages: Boolean get() = true

    /** Whether a WhatsApp call to [contact] can start, and WhatsApp's row to start it with ([WhatsAppCalls]). */
    fun whatsAppCall(contact: Contact, video: Boolean): WhatsAppCalls.Check = WhatsAppCalls.Check.NotInstalled

    /** WhatsApp's "Message" row for [contact]'s number ([WhatsAppCalls.CHAT_TYPE]), or null when there's none (or it can't be told). */
    fun whatsAppChatRow(contact: Contact): Long? = null

    /**
     * Whether WhatsApp is set up here: any contact of its account at all. False when it's installed
     * with none (never signed in, or no contacts synced), null when that can't be told.
     */
    fun whatsAppSetUp(): Boolean? = null

    /** Whether this device can make a phone call now ([PhoneCalls.line]): checked before anyone is looked up. */
    fun phoneLine(): PhoneCalls.Line = PhoneCalls.Line.Ready

    /** Which SIM a phone call goes from: the phone's default, the person's pick on the card, or the phone's own way ([PhoneCalls.plan]). */
    fun callingSims(): PhoneCalls.SimPlan = PhoneCalls.SimPlan.Phone
}

/** Valet may not read contacts: the person hasn't allowed it. */
class NoContactsAccess : Exception("Saidia may not access your contacts")

/**
 * Finds the contact a [PersonRequest] means (PRD "Who my mother is"):
 * 1. a relation already linked: that contact, with no question;
 * 2. a relation not linked yet: asks "Who is your mother in your contacts?", finds the answer
 *    among the contacts, and saves the link (the person can see, change and delete it);
 * 3. a name: the contact with exactly that name.
 * If two contacts (or two numbers) could match, it asks which, numbered; it never guesses. The
 * answer is matched against that list only ([ContactMatch.answer]); one that doesn't pick a
 * single choice is asked again, up to [MAX_ASKS] times. No answer, or a no, ends the task with
 * nothing done. A call still waits for the person's yes on its card after this.
 */
class PersonResolver(private val people: People, private val askChoice: ((Choice) -> String?)? = null,
                     private val ask: (String) -> String?) {

    /**
     * The which-one question: [question] as shown and said, [choices] one line each (for reading
     * them out and for tapping one, which answers with its number), [again] when it's asked again
     * after an unclear answer. [typeOnly]: the last ask, after two unclear answers: in a spoken task the voice side
     * says "You can type it instead." and leaves the mic off;
     * a typed task asks it as before. The voice side speaks and listens from this.
     */
    data class Choice(val question: String, val choices: List<String>, val again: Boolean, val typeOnly: Boolean = false)

    sealed class Result {
        /** [split]: the reading of the request that found [contact] (its message, if any). */
        data class Found(val contact: Contact, val split: PersonRequest.Split, val linkedNow: Boolean = false) : Result()
        data class Failed(val why: String, val endedBy: String) : Result()
    }

    fun resolve(request: PersonRequest): Result = try {
        val first = request.splits.first()
        if (first.relation != null) relation(first, first.relation) else name(request.splits)
    } catch (e: NoContactsAccess) {
        // Asked before this (TaskLoop): only taken away in the middle of the task gets here. Draft wording.
        Result.Failed("Saidia can't access your contacts, so nothing was done.", "no_contacts_access")
    }

    companion object {
        /** The most times the which-one question is asked: the first time and twice again. */
        const val MAX_ASKS = 3
        /** Answers that narrow the list ([ContactMatch.Answer.Several]) aren't misses, but there's an end to them. */
        const val MAX_NARROWINGS = 3

        /**
         * Whether finding the person reads the phone's contacts: a name, a relation not linked yet,
         * or a WhatsApp call (it looks up WhatsApp's row for the contact). A linked relation alone
         * doesn't. Checked before the relation question, so the order is permission, question, card.
         */
        fun needsContacts(request: PersonRequest, links: ContactLinks): Boolean {
            val first = request.splits.first()
            val linked = first.relation?.let { links.get(it) } != null
            val whatsAppCall = request.kind == PersonRequest.Kind.Call && request.app == PersonRequest.WHATSAPP
            return !linked || whatsAppCall
        }
    }

    private fun relation(split: PersonRequest.Split, key: String): Result {
        people.links.get(key)?.let { return Result.Found(it.contact, split) }
        val answer = ask(Relations.question(key))
        val name = ContactMatch.nameIn(answer) ?: return Result.Failed("No answer, so nothing was done.", "no_answer")
        return when (val found = choose(name)) {
            is Result.Found -> {
                people.links.set(key, found.contact)
                found.copy(split = split, linkedNow = true)
            }
            is Result.Failed -> found
        }
    }

    /** The longest reading whose name is exactly a contact's; else the shortest, with the usual questions. */
    private fun name(splits: List<PersonRequest.Split>): Result {
        for (split in splits.dropLast(1)) {
            if (people.search(split.who).any { ContactMatch.norm(it.name) == ContactMatch.norm(split.who) }) {
                return when (val r = choose(split.who)) { is Result.Found -> r.copy(split = split); else -> r }
            }
        }
        val last = splits.last()
        return when (val r = choose(last.who)) { is Result.Found -> r.copy(split = last); else -> r }
    }

    /** The one contact [name] means, asking when there are several. */
    private fun choose(name: String): Result {
        val blank = PersonRequest.Split(name, null, null)
        // A name of several words is searched word by word too: Android's own search may not find
        // them together, in another order ("Call Oreoluwa Kirkwold" found no one).
        val words = ContactMatch.norm(name).split(' ').filter { it.isNotEmpty() }
        val found = people.search(name) + if (words.size > 1) words.flatMap { people.search(it) } else emptyList()
        return when (val pick = ContactMatch.pick(name, found)) {
            is ContactMatch.Pick.One -> Result.Found(pick.contact, blank)
            is ContactMatch.Pick.Ask -> {
                var current: ContactMatch.Pick.Ask = pick
                var misses = 0
                var fresh = true // a new list (the first, or one an answer narrowed): asked in full, not "I didn't catch"
                var asks = 0
                while (misses < MAX_ASKS && asks < MAX_ASKS + MAX_NARROWINGS) {
                    asks++
                    val question = if (fresh) ContactMatch.question(name, current) else ContactMatch.askAgain(name, current)
                    val choice = Choice(question, ContactMatch.choiceLines(current), again = !fresh, typeOnly = misses == MAX_ASKS - 1)
                    val heard = (if (askChoice != null) askChoice.invoke(choice) else ask(question))
                        ?: return Result.Failed("No answer, so nothing was done.", "no_answer")
                    when (val a = ContactMatch.answer(heard, current.options)) {
                        is ContactMatch.Answer.Picked -> return Result.Found(a.contact, blank)
                        // "None of them", or no to "Is that the one?": the person's choice, so it ends
                        // as Stopped like Don't on the card, with no "at step 1".
                        ContactMatch.Answer.Refused -> return Result.Failed("${com.matthias.valet.hands.Bubble.SAID_NO} Nothing was done.", "declined")
                        // Fewer now ("Orchard" among 24): asked again about those only, which isn't a miss.
                        is ContactMatch.Answer.Several -> { current = ContactMatch.Pick.Ask(a.options, current.exact); fresh = true }
                        ContactMatch.Answer.Unclear -> { misses++; fresh = false }
                    }
                }
                // Draft wording.
                Result.Failed("I still couldn't tell which \u201c$name\u201d you mean, so nothing was done.", "person_unsure")
            }
            ContactMatch.Pick.None -> Result.Failed("No contact is called \u201c$name\u201d, so nothing was done.", "no_contact")
        }
    }
}
