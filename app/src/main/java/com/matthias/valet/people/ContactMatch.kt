// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.hands.Hints

/** One phone number of one contact, as the phone's contacts list has it. [label]: "Mobile", "Home". */
data class Contact(val name: String, val number: String, val label: String? = null) {
    /** "Mummy (Mobile, +234 800 000 4567)": the whole entry, as the People screen lists a link. */
    fun describe() = "$name (" + listOfNotNull(label?.takeIf { it.isNotBlank() }, number).joinToString(", ") + ")"
}

/**
 * Which contact a name means, never by guessing. The rules match send_message's chat rules
 * ([com.matthias.valet.hands.MessageFlow]):
 * - exact names (ignoring case, emoji, spaces and punctuation) win;
 * - else names that start with it in whole words ("Matthias" → "Matthias Testerson"), never in the middle;
 * - Valet only goes ahead on its own with one exact contact that has one number. Two contacts,
 *   two numbers, or a name that only starts with the words: the person is asked.
 * The same number saved twice (a Google and a WhatsApp copy of a contact) counts once.
 */
object ContactMatch {

    sealed class Pick {
        data class One(val contact: Contact) : Pick()
        /** [exact]: the names match exactly, and there are several (contacts or numbers); else they only start with it. */
        data class Ask(val options: List<Contact>, val exact: Boolean) : Pick() {
            /** Too many to list ([MAX_LISTED]): a narrowing question comes first, against all of them. */
            val narrow: Boolean get() = options.size > MAX_LISTED
        }
        object None : Pick()
    }

    /**
     * The most choices listed and numbered in a question (the list scrolls); past it, a narrowing
     * question first. Every match is kept either way: a list cut at 5 left out the person wanted.
     */
    const val MAX_LISTED = 20

    /** Lower case, punctuation as spaces, and accents folded: "Àldér" is "alder", as Android's own search treats it. */
    fun norm(s: String) = Hints.norm(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), ""))

    fun pick(query: String, candidates: List<Contact>): Pick {
        val q = norm(query)
        if (q.isEmpty()) return Pick.None
        val exact = distinct(candidates.filter { norm(it.name) == q })
        if (exact.size == 1) return Pick.One(exact[0])
        if (exact.size > 1) return Pick.Ask(exact, exact = true)
        // One word: the name's start ("Oreoluwa" for "Oreoluwa Orchard"; never "Sam" for "Kim Sam").
        // Several: every word is a whole word of the name, in any order ("Oreoluwa Kirkwold" for "Kirkwold Oreoluwa Lekki", Xiaomi tablet).
        val said = q.split(' ').toSet()
        val close = distinct(candidates.filter { c ->
            val name = norm(c.name)
            if (said.size == 1) name.startsWith("$q ") else name.split(' ').toSet().containsAll(said)
        })
        return if (close.isEmpty()) Pick.None else Pick.Ask(close, exact = false)
    }

    /** One entry per name and number: the same number in two formats ("0800…", "+234 800…") is one. */
    fun distinct(contacts: List<Contact>): List<Contact> {
        val out = mutableListOf<Contact>()
        for (c in contacts) if (out.none { norm(it.name) == norm(c.name) && sameNumber(it.number, c.number) }) out.add(c)
        return out
    }

    /**
     * Whether two numbers are the same line: the same digits, or the same last 10 digits when
     * both have that many ("0800 000 4567" and "+234 800 000 4567"), as phones compare them.
     */
    fun sameNumber(a: String, b: String): Boolean {
        val x = a.filter { it.isDigit() }
        val y = b.filter { it.isDigit() }
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.length >= 10 && y.length >= 10) return x.takeLast(10) == y.takeLast(10)
        return x == y
    }

    /** "ending 4567", or the whole number when it's shorter than that. */
    fun endingOf(number: String): String = lastFour(number).takeIf { it.length == 4 }?.let { "ending $it" } ?: number

    /** A number's last four digits, "4567" from "+234 800 000 4567". */
    fun lastFour(number: String) = number.filter { it.isDigit() }.takeLast(4)

    /**
     * One choice in the question: "Mummy (Mobile, ending 4567)". The last four digits tell
     * contacts with the same name apart without reading out whole numbers.
     * When two choices end the same, or a number has fewer than four digits, the whole number shows.
     */
    fun option(c: Contact, options: List<Contact>): String {
        val four = lastFour(c.number)
        val clash = four.length < 4 || options.count { it !== c && lastFour(it.number) == four } > 0
        val number = if (clash) c.number else "ending $four"
        return "${c.name} (" + listOfNotNull(c.label?.takeIf { it.isNotBlank() }, number).joinToString(", ") + ")"
    }

    /** The question for [Pick.Ask], with numbered choices. */
    fun question(query: String, pick: Pick.Ask): String {
        // Draft wording.
        if (pick.narrow) return "I found ${pick.options.size} people called \u201c$query\u201d. Say their surname or the last 4 digits of their number."
        val list = pick.options.mapIndexed { i, c -> "${i + 1}. ${option(c, pick.options)}" }.joinToString("; ")
        // A first name, or any whole words of the name ("Oreoluwa" for "Oreoluwa Orchard"), is a real
        // match, not a near one: said as one. Valet has no spelling-near matches.
        if (pick.options.size == 1) return "I found 1 for \u201c$query\u201d: $list. Is that the one? Answer yes or no."
        return "I found ${pick.options.size} for \u201c$query\u201d: $list. Which one? Answer with its number."
    }

    private val ORDINALS = mapOf("first" to 1, "one" to 1, "1st" to 1, "second" to 2, "two" to 2, "2nd" to 2,
        "third" to 3, "three" to 3, "3rd" to 3, "fourth" to 4, "four" to 4, "4th" to 4, "fifth" to 5, "five" to 5, "5th" to 5,
        "sixth" to 6, "six" to 6, "6th" to 6, "seventh" to 7, "seven" to 7, "7th" to 7, "eighth" to 8, "eight" to 8, "8th" to 8,
        "ninth" to 9, "nine" to 9, "9th" to 9, "tenth" to 10, "ten" to 10, "10th" to 10, "eleventh" to 11, "eleven" to 11,
        "twelfth" to 12, "twelve" to 12, "thirteenth" to 13, "fourteenth" to 14, "fifteenth" to 15, "sixteenth" to 16,
        "seventeenth" to 17, "eighteenth" to 18, "nineteenth" to 19, "twentieth" to 20, "twenty" to 20) +
        (11..20).associate { "${it}th" to it }

    /** Words around a choice that don't choose: "the second one, please", "number 2", "it's Matthias". */
    private val FILLER = setOf("the", "one", "please", "number", "no", "option", "choice", "it", "its", "it's", "is", "i",
        "mean", "meant", "want", "that", "this", "contact", "pick", "choose", "call", "ring", "phone", "text", "yes", "ok",
        "okay", "go", "with", "for", "to", "a", "on", "ending", "in", "ends", "s", "at")

    /** A yes to "Is that the one?", when one choice is offered. */
    private val YES = setOf("yes", "yeah", "yep", "yup", "ok", "okay", "sure", "correct", "right", "that", "s", "it", "its", "it's",
        "is", "that's", "one", "the", "him", "her", "them", "please")

    private val YES_WORDS = setOf("yes", "yeah", "yep", "yup", "ok", "okay", "sure", "correct", "right")

    /** Answers that pick none: the person said no ([Answer.Refused]). */
    private val REFUSALS = setOf("no", "none", "neither", "nobody", "no one", "cancel", "stop", "never mind", "nevermind",
        "none of them", "neither of them", "not any", "forget it", "don't")

    /** What the person's answer to the which-one question means, against those options only. */
    sealed class Answer {
        data class Picked(val contact: Contact) : Answer()
        /** "no", "none of them": nothing is done. */
        object Refused : Answer()
        /** No single option fits ("Busoye" when two are called Busoye): ask again, never pick. */
        object Unclear : Answer()
        /** Some of the options fit, not all ("Orchard" among 24 called Oreoluwa): ask again, about those only. */
        data class Several(val options: List<Contact>) : Answer()
    }

    private fun words(s: String) = norm(s).split(' ').filter { it.isNotEmpty() }

    /**
     * The person's [answer] to the which-one question, matched against [options] ONLY: never a
     * fresh contacts search. It takes a number ("2", "number 2", "the
     * second one", "2nd"), the last four digits ("ending 5678"), the whole name or part of it
     * ("Beispielmann" for "Busoye Beispielmann"), or the label ("the mobile one"). When more than one
     * option fits, or none, it's [Answer.Unclear]: asked again, never picked for the person.
     */
    fun answer(answer: String?, options: List<Contact>): Answer {
        val all = words(answer ?: return Answer.Unclear)
        if (all.isEmpty()) return Answer.Unclear
        if (all.joinToString(" ") in REFUSALS) return Answer.Refused
        // A list too long to show has no numbers to pick by: only names and digits narrow it.
        val listed = options.size <= MAX_LISTED
        fun some(fit: List<Contact>): Answer = when {
            fit.size == 1 -> Answer.Picked(fit[0])
            fit.size in 2 until options.size -> Answer.Several(fit)
            else -> Answer.Unclear
        }
        if (listed && all == listOf("one")) return options.firstOrNull()?.let { Answer.Picked(it) } ?: Answer.Unclear
        // One choice offered: a yes takes it ("Is that the one?").
        if (options.size == 1 && all.all { it in YES } && all.any { it in YES_WORDS }) return Answer.Picked(options[0])
        // A tap or a typed number: exactly the option's number (a 4-digit one is the number's end, below).
        all.singleOrNull()?.takeIf { listed && it.length <= 2 }?.toIntOrNull()?.let {
            return options.getOrNull(it - 1)?.let { c -> Answer.Picked(c) } ?: Answer.Unclear
        }
        val names = options.flatMap { words(it.name) }.toSet()
        // A filler word that is one of the names' words ("Go", "Ok") is a name here.
        val left = all.filter { it !in FILLER || it in names }
        // A number, by digit or word, with at most the asked-about name around it: "the second Busoye", "number 12".
        val positions = if (!listed) emptyList() else
            left.mapNotNull { w -> w.toIntOrNull()?.takeIf { w.length <= 2 } ?: ORDINALS[w] ?: if (w == "last") options.size else null }
        if (positions.size == 1 && left.size - 1 == left.count { it in names }) {
            return options.getOrNull(positions[0] - 1)?.let { Answer.Picked(it) } ?: Answer.Unclear
        }
        // The last four digits, as the question shows them.
        left.singleOrNull { it.length == 4 && it.all(Char::isDigit) }?.let { four ->
            return some(options.filter { lastFour(it.number) == four })
        }
        if (left.isEmpty()) return Answer.Unclear
        // The name, whole or in part, and the label if it's said: every word said is in the option.
        val fits = options.filter { c ->
            val own = words(c.name) + words(c.label.orEmpty())
            left.all { it in own }
        }
        return some(fits)
    }

    /** The choice in [answer], or null when it's unclear or a no ([answer]'s rules). */
    fun chosen(answer: String?, options: List<Contact>): Contact? = (answer(answer, options) as? Answer.Picked)?.contact

    /** The which-one question asked again, after an answer that didn't pick one: the same list (draft wording). */
    fun askAgain(query: String, pick: Pick.Ask): String {
        if (pick.narrow) return "I didn't catch that. Say their surname or the last 4 digits of their number, or no." // draft
        val list = pick.options.mapIndexed { i, c -> "${i + 1}. ${option(c, pick.options)}" }.joinToString("; ")
        return "I didn't catch which one. $list. Say its number or its name, or no."
    }

    /** The choices as the question lists them, one each, for reading out or tapping ([PersonResolver.Choice]). */
    fun choiceLines(pick: Pick.Ask): List<String> = if (pick.narrow) emptyList() else pick.options.map { option(it, pick.options) }

    /**
     * The name in the person's answer to "Who is your mother in your contacts?": "Mummy",
     * "she's saved as Mummy", "it's \"Mummy\"." → "Mummy".
     */
    fun nameIn(answer: String?): String? {
        var a = answer?.trim() ?: return null
        a = a.replace(Regex("^(?:(?:it'?s|it is|she'?s|she is|he'?s|he is|they'?re|they are|her name is|his name is|their name is)\\s+)?" +
            "(?:saved as|saved under|under|called)?\\s*", RegexOption.IGNORE_CASE), "")
        a = a.trim().trimEnd('.', '!').trim().removeSurrounding("\"").removeSurrounding("\u201c", "\u201d").removeSurrounding("'").trim()
        return a.ifEmpty { null }
    }
}
