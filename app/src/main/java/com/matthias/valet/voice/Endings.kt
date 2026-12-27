// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * How a task's ending is said, by what the person asked for (Google
 * Assistant, Alexa and Siri answer an action with a short confirmation of their own, "Playing
 * Burna Boy on Spotify", "OK", and only an information request gets its answer read out).
 *
 * - An action ("play", "open", "turn on", "call", "send") ends with a short status built here,
 *   from the person's own request and Valet's code, never from the screen or the model's text.
 *   So nothing private can be in it, and it needs no "Want me to read it?".
 * - A question ("what…", "is…", "tell me…", "read…") keeps [ReadAloud]'s rule.
 * - Anything else is treated as a question, so the read-aloud rule still guards it.
 *
 * The kind comes from the request's words only, never from the model.
 * Kept free of Android so it can be tested.
 */
object Endings {

    enum class Kind { ACTION, QUESTION }

    /** What the person asked for: an action, or a question (also when it isn't clear). */
    fun kindOf(goal: String): Kind {
        val t = core(goal)
        if (goal.trim().endsWith("?") || QUESTION.containsMatchIn(t)) return Kind.QUESTION
        // "Open Settings and find which Android version this is": the opening is only the way
        // there; the person wants the answer (Samsung A10s).
        if (ASKS_AFTER.containsMatchIn(t)) return Kind.QUESTION
        return if (ACTION.containsMatchIn(t)) Kind.ACTION else Kind.QUESTION
    }

    /**
     * The status for an action that ended done. [byVoice]: the request was spoken, so the thing
     * asked for ("Burna Boy") may be said back: the person has just said it aloud themselves. A
     * typed request never has its words spoken, only the app's name ("Playing on Spotify").
     */
    fun actionLine(goal: String, byVoice: Boolean): String {
        val t = core(goal)
        PLAY.matchEntire(t)?.let { m ->
            val (what, app) = splitApp(m.groupValues[1])
            val said = what?.let { thing(it) }?.takeIf { byVoice }
            return listOfNotNull("Playing", said, app?.let { "on $it" }).joinToString(" ")
        }
        PAUSE.matchEntire(t)?.let { return "Paused" }
        SKIP.matchEntire(t)?.let { return "Skipped" }
        OPEN.matchEntire(t)?.let { m -> appName(m.groupValues[1])?.let { return "Opened $it" } }
        SWITCH.matchEntire(t)?.let { m ->
            val state = m.groupValues[1].ifEmpty { m.groupValues[3] }.lowercase()
            val what = thing(m.groupValues[2])
            // "turn the volume up": no on or off, so no claim about it.
            if (state.isNotEmpty() && what != null && what.split(' ').size <= 3) return "Turned $what $state"
            return "Done"
        }
        ENABLE.matchEntire(t)?.let { m ->
            val what = thing(m.groupValues[2])
            if (what != null && what.split(' ').size <= 3) return "Turned $what ${if (m.groupValues[1].equals("enable", ignoreCase = true)) "on" else "off"}"
            return "Done"
        }
        SEARCH.matchEntire(t)?.let { m ->
            val (_, app) = splitApp(m.groupValues[1])
            return "Here are the results" + (app?.let { " on $it" } ?: "")
        }
        // Never "Sent to Mum": the model's run may have reached someone else; the card showed who.
        if (SEND.containsMatchIn(t)) return "Message sent"
        return "Done"
    }

    /**
     * The words for the thing asked for, said back: "my liked songs" -> "your liked songs".
     * Null when there's nothing to say, it's long (past [MAX_THING_WORDS]), or it holds what
     * [ReadAloud.vetoed] blocks (a number, an address).
     */
    fun thing(words: String): String? {
        val w = words.trim().trimEnd('.', ',', '!').trim()
            .replace(Regex("^(?:me|us)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\bmy\\b", RegexOption.IGNORE_CASE), "your")
            .replace(Regex("\\bmine\\b", RegexOption.IGNORE_CASE), "yours")
        if (w.isEmpty() || w.split(Regex("\\s+")).size > MAX_THING_WORDS || ReadAloud.vetoed(w)) return null
        return w
    }

    /** The longest request phrase said back: past it, the line leaves it out. */
    const val MAX_THING_WORDS = 6

    /** "Last Last on Spotify" -> ("Last Last", "Spotify"); "Love on the Brain" -> ("Love on the Brain", null). */
    fun splitApp(words: String): Pair<String?, String?> {
        val m = Regex("^(.*?)\\s+(?:on|in|using|with|from)\\s+(\\S+(?:\\s+\\S+){0,2})$", RegexOption.IGNORE_CASE).matchEntire(words.trim())
        val app = m?.groupValues?.get(2)?.let { appName(it) }
        if (m == null || app == null) return words.trim().ifEmpty { null } to null
        return m.groupValues[1].trim().ifEmpty { null } to app
    }

    /** An app's name as the person said it, capitalised ("spotify" -> "Spotify"); null if it can't be one ("the brain"). */
    fun appName(words: String): String? {
        val w = words.trim().removeSuffix(" app").trim()
        if (w.isEmpty() || NOT_APP.containsMatchIn(w) || w.split(' ').size > 3 || ReadAloud.vetoed(w)) return null
        return w.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    /** The request without polite filler: "Hey Valet, can you please play X for me" -> "play X". */
    fun core(goal: String): String {
        var t = goal.trim().trimEnd('.', '!', '?').trim()
        t = LEAD.replace(t, "")
        t = TAIL.replace(t, "")
        return t.trim().trimEnd(',', '.').trim()
    }

    private val LEAD = Regex("^${SpokenName.LEAD}?(?:(?:please|pls|kindly)\\s+)?" +
        "(?:(?:can|could|would|will) you\\s+)?(?:(?:please|just)\\s+)?(?:i (?:want|need) you to\\s+|i'?d like you to\\s+)?",
        RegexOption.IGNORE_CASE)
    private val TAIL = Regex("(?:,?\\s+(?:please|for me|thanks|thank you|now|right now))+$", RegexOption.IGNORE_CASE)

    private val QUESTION = Regex("^(?:what|what's|whats|when|where|who|whose|which|why|how|is|are|am|was|were|do|does|did|have|has|" +
        "tell me|read|check|show me|find out|list|any|summari[sz]e|look up)\\b", RegexOption.IGNORE_CASE)
    private val ASKS_AFTER = Regex("^(?:open|launch|go to|check)\\b.*\\b(?:and|then)\\s+(?:find(?: out)?|tell me|list|check|see|look up|read)\\b",
        RegexOption.IGNORE_CASE)
    private val ACTION = Regex("^(?:play|pause|resume|stop|skip|next|open|launch|start|close|turn|switch|toggle|enable|disable|" +
        "set|put|call|ring|phone|dial|text|message|send|tell|reply|email|mute|unmute|increase|decrease|raise|lower|" +
        "take|go|navigate|search|shuffle|like|save|add|remove|delete|clear|share|book|order|wake)\\b", RegexOption.IGNORE_CASE)

    private val PLAY = Regex("^(?:play|put on|shuffle)\\s+(.+)$", RegexOption.IGNORE_CASE)

    /** "play", "put on", "shuffle", "resume", anywhere: never "Play Store", "Google Play" or "playlist". */
    private val PLAY_WORD = Regex("\\b(?:play|put on|shuffle|resume)\\b(?!\\s+store)", RegexOption.IGNORE_CASE)
    private val NOT_PLAY = Regex("\\b(?:google play|don'?t|do not|never|stop|pause)\\b", RegexOption.IGNORE_CASE)
    private val ASKS_ABOUT = Regex("^(?:what|who|which|when|where|why|how|is|are|was|were|did|does|do)\\b", RegexOption.IGNORE_CASE)

    /**
     * Whether [goal] asks for something to play: then it's done only once it's playing (goal-met rules), and nothing is said over it. "Can you open YouTube and play
     * the last video", "Play the current video"; not "How do I play chess", "Open the Play Store".
     */
    fun wantsPlayback(goal: String): Boolean {
        val t = core(goal)
        return PLAY_WORD.containsMatchIn(t) && !NOT_PLAY.containsMatchIn(t) && !ASKS_ABOUT.containsMatchIn(t)
    }
    private val PAUSE = Regex("^(?:pause|stop)(?:\\s+(?:the\\s+)?(?:music|song|video|it|playing|playback))?$", RegexOption.IGNORE_CASE)
    private val SKIP = Regex("^(?:skip|next)(?:\\s+(?:this|the)?\\s*(?:song|track|one|video))?$", RegexOption.IGNORE_CASE)
    private val OPEN = Regex("^(?:open(?:\\s+up)?|launch|start)\\s+(?:the\\s+|my\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    // "turn on Wi-Fi", "turn Wi-Fi on", "switch off bluetooth".
    private val SWITCH = Regex("^(?:turn|switch)\\s+(?:(on|off)\\s+)?(?:the\\s+|my\\s+)?(.+?)(?:\\s+(on|off))?$", RegexOption.IGNORE_CASE)
    private val ENABLE = Regex("^(enable|disable)\\s+(?:the\\s+|my\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val SEARCH = Regex("^search\\s+(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val SEND = Regex("^(?:text|message|send|tell|reply|email)\\b", RegexOption.IGNORE_CASE)
    private val NOT_APP = Regex("^(?:the|a|an|my|your|his|her|our|their|me|it|this|that|repeat|loop|shuffle|full|high|low|max)\\b",
        RegexOption.IGNORE_CASE)
}
