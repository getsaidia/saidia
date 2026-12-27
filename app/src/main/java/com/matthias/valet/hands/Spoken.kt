// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Numbers, durations and clock times as people say them, and as a speech recogniser writes
 * them down: "10 minutes", "ten minutes", "an hour and a half", "6:30", "6.30", "six thirty",
 * "half past six". For the router (PRD stage 2): a spoken command must route as surely as a
 * typed one, and recognisers write numbers either as digits or as words.
 *
 * Everything here is strict: text it doesn't fully understand gives null, never a guess, and
 * the request then goes to the model as before.
 */
object Spoken {

    private val ONES = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60,
        "seventy" to 70, "eighty" to 80, "ninety" to 90)

    /** Lower case, hyphens as spaces, single spaces: "Twenty-Five" -> "twenty five". */
    fun tidy(s: String): String = s.lowercase().replace('\u2019', '\'').replace('-', ' ').replace(Regex("\\s+"), " ").trim()

    /** Letters and digits only, lower case: an app's name as a recogniser may split it ("What's App" -> "whatsapp"). */
    fun squash(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Whether an app's [label] is the app the person said, as a recogniser may write it:
     * "What's App", "whats app", "You Tube". The router drops a last "app" ("open the camera
     * app"), so "What's App" arrives as "What's": the label may end with that "app".
     */
    fun sameApp(label: String, wanted: String): Boolean {
        val w = squash(wanted)
        if (w.length < 3) return false
        val l = squash(label)
        return l == w || l == w + "app"
    }

    /** A whole number 0-9999 in digits, or 0-99 in words ("forty five"); null otherwise. */
    fun number(s: String): Int? {
        val t = tidy(s)
        if (t.matches(Regex("\\d{1,4}"))) return t.toInt()
        val words = t.split(" ")
        return when (words.size) {
            1 -> ONES.indexOf(words[0]).takeIf { it >= 0 } ?: TENS[words[0]]
            2 -> {
                val tens = TENS[words[0]] ?: return null
                val ones = ONES.indexOf(words[1]).takeIf { it in 1..9 } ?: return null
                tens + ones
            }
            else -> null
        }
    }

    private val UNIT = Regex("^(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b\\s*")
    // Longest words first, and a word boundary after, so "seventeen" isn't read as "seven".
    private val NUMBER_WORD = "(?:\\d{1,4}(?:\\.\\d+)?|(?:" + TENS.keys.joinToString("|") + ")(?: (?:" +
        ONES.subList(1, 10).joinToString("|") + "))?|" + ONES.sortedByDescending { it.length }.joinToString("|") + "|an?)"
    private val PART = Regex("^($NUMBER_WORD)\\b(?: and a half)?\\s*")

    /**
     * A duration in seconds: "10 minutes", "ten minute", "1 hour and 30 minutes", "an hour
     * and a half", "one and a half hours", "half an hour", "90 seconds", "1.5 hours". Null if
     * any of the text isn't part of the duration.
     */
    fun duration(s: String): Int? {
        var t = tidy(s).removeSuffix(".")
        when (t) {
            "half an hour", "half a hour", "a half hour" -> return 1800
            "quarter of an hour", "a quarter of an hour", "quarter hour", "a quarter hour" -> return 900
        }
        var total = 0.0
        var parts = 0
        while (t.isNotEmpty()) {
            if (parts > 0) t = t.removePrefix(",").trim().removePrefix("and ").trim()
            val num = PART.find(t) ?: return null
            val word = num.groupValues[1]
            var n = when (word) {
                "a", "an" -> 1.0
                else -> word.toDoubleOrNull() ?: number(word)?.toDouble() ?: return null
            }
            if (num.value.contains("and a half")) n += 0.5
            t = t.substring(num.value.length)
            val unit = UNIT.find(t) ?: return null
            t = t.substring(unit.value.length)
            if (t.startsWith("and a half")) { n += 0.5; t = t.removePrefix("and a half").trim() }
            total += n * when (unit.groupValues[1][0]) { 'h' -> 3600; 'm' -> 60; else -> 1 }
            parts++
            if (parts > 3) return null
        }
        if (parts == 0 || total != Math.floor(total)) return null
        return total.toInt()
    }

    /** A clock time as said: [hour] as spoken (0-23), [minute], and "am"/"pm" if said or implied. */
    data class Clock(val hour: Int, val minute: Int, val hourOnly: Boolean, val half: String?)

    private val HALF = Regex("\\s*(a\\.?\\s?m\\.?|p\\.?\\s?m\\.?)$")
    private val MORNING = Regex("\\s+(in the morning|this morning|tomorrow morning)$")
    private val EVENING = Regex("\\s+(in the evening|this evening|tonight|at night|in the afternoon|this afternoon|tomorrow evening|tomorrow night)$")

    /**
     * A time of day: "6:30", "6.30", "6 30", "630", "6:30 am", "6:30 a.m.", "6", "6 o'clock",
     * "six thirty", "half past six", "half six" (6:30, as said in Britain and Nigeria),
     * "quarter to seven", "ten past six", "6:30 in the morning", "6:30 tomorrow". Null if it
     * isn't one time.
     */
    fun clock(s: String): Clock? {
        var t = tidy(s).removeSuffix(".").trim()
        t = t.removePrefix("tomorrow at ").removePrefix("tomorrow morning at ").removeSuffix(" tomorrow").trim()
        var half: String? = null
        MORNING.find(t)?.let { half = "am"; t = t.removeRange(it.range).trim() }
        EVENING.find(t)?.let { half = "pm"; t = t.removeRange(it.range).trim() }
        HALF.find(t)?.let { m ->
            val said = if (m.groupValues[1].startsWith("a")) "am" else "pm"
            if (half != null && half != said) return null // "6 pm in the morning"
            half = said
            t = t.removeRange(m.range).trim()
        }
        t = t.removeSuffix(" o'clock").removeSuffix(" oclock").removeSuffix(" o clock").trim()

        fun hourOf(w: String) = number(w)?.takeIf { it in 0..23 }

        // Digits: 6:30, 6.30, 6 30, 630, 0630, 6
        Regex("^(\\d{1,2})(?:[:.]|\\s)(\\d{2})$").matchEntire(t)?.let { m ->
            return Clock(m.groupValues[1].toInt(), m.groupValues[2].toInt(), false, half).takeIf { it.valid() }
        }
        Regex("^(\\d{1,2})(\\d{2})$").matchEntire(t)?.let { m ->
            return Clock(m.groupValues[1].toInt(), m.groupValues[2].toInt(), false, half).takeIf { it.valid() }
        }
        Regex("^(\\d{1,2})$").matchEntire(t)?.let { m ->
            return Clock(m.groupValues[1].toInt(), 0, true, half).takeIf { it.valid() }
        }
        // Words: "half past six", "quarter to seven", "ten past six", "twenty five to seven", "half six"
        Regex("^(half|quarter|[a-z]+(?: [a-z]+)?|\\d{1,2})(?: minutes?)? (past|to|after) ([a-z]+|\\d{1,2})$").matchEntire(t)?.let { m ->
            val mins = when (m.groupValues[1]) { "half" -> 30; "quarter", "a quarter" -> 15; else -> number(m.groupValues[1]) } ?: return null
            if (mins !in 1..59 || (m.groupValues[2] == "to" && mins == 30)) return null
            var hour = hourOf(m.groupValues[3]) ?: return null
            if (hour !in 1..12) return null
            return if (m.groupValues[2] == "to") {
                hour = if (hour == 1) 12 else hour - 1
                Clock(hour, 60 - mins, false, half)
            } else Clock(hour, mins, false, half)
        }
        Regex("^half ([a-z]+|\\d{1,2})$").matchEntire(t)?.let { m ->
            val hour = hourOf(m.groupValues[1])?.takeIf { it in 1..12 } ?: return null
            return Clock(hour, 30, false, half)
        }
        // "six thirty", "six oh five", "six"
        val words = t.split(" ")
        hourOf(words[0])?.let { hour ->
            val rest = words.drop(1).joinToString(" ")
            if (rest.isEmpty()) return Clock(hour, 0, true, half).takeIf { it.valid() }
            val minute = if (rest.startsWith("oh ") || rest.startsWith("o ")) number(rest.substringAfter(' '))?.takeIf { it in 1..9 }
                else number(rest)?.takeIf { it in 10..59 }
            if (minute != null) return Clock(hour, minute, false, half).takeIf { it.valid() }
        }
        return null
    }

    private fun Clock.valid() = hour in 0..23 && minute in 0..59 && (half == null || hour in 1..12)
}
