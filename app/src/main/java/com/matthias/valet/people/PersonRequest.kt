// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.hands.Router

/**
 * "Call my mother" and "tell my mother I'm running late" (PRD tasks 6 and 7), read by code:
 * who, and for a message, the exact words to send. Nothing here touches the phone.
 *
 * Who is a relation ("my mother", "mum": looked up in [ContactLinks]) or a contact's name.
 * After a name, where the name ends isn't known ("text Matthias Testerson see you at 5"), so every
 * split is kept, longest name first, and the contacts decide ([PersonResolver]).
 *
 * The message is the person's words after "tell X" (and "that", "saying", ":" ), as they said
 * them. With tidying on (the People screen's "Tidy my messages", on unless the person turns it
 * off) only the first letter is made a capital, "i" becomes "I", and "tell X to call me" becomes
 * "Please call me". With it off, the words go exactly as said ("call me"). Either way the person
 * sees the exact text before anything is sent.
 *
 * A call names the app it goes through, or none for a phone call: "call mum on WhatsApp",
 * "WhatsApp call mum", "video call mum on WhatsApp". [app] is the app as named, so an app Valet
 * can't call with ("on Telegram") is told apart from a phone call and ends plainly, never as a
 * phone call instead ([callable]).
 */
data class PersonRequest(val kind: Kind, val splits: List<Split>,
                         /** For a call: the app named ("WhatsApp", "Telegram"), or null for a phone call. */
                         val app: String? = null,
                         /** For a call: a video call ("video call mum on WhatsApp"). */
                         val video: Boolean = false,
                         /**
                          * For a message: by SMS ("text Matthias by SMS: running late", "SMS Matthias …", "send Matthias
                          * an SMS …"). The text opens filled in in the messages app; the person taps Send.
                          */
                         val sms: Boolean = false) {

    /** Whether Valet can make this call: by phone (a voice call), or on WhatsApp. */
    val callable: Boolean get() = kind == Kind.Call && (app == WHATSAPP || (app == null && !video))

    enum class Kind { Call, Message }

    /** One reading of who and what: [relation] is a [Relations] key, else [who] is a contact's name. */
    data class Split(val who: String, val relation: String?, val text: String?)

    /** A request read from a misheard utterance ([fromSpeech]). */
    sealed class Heard {
        /** [text]: the request as read, without the misheard words in front. */
        data class Clear(val request: PersonRequest, val text: String) : Heard()
        /** Only a relation was clear: [text] is what Valet asks about ("call Mum"). */
        data class Guess(val text: String) : Heard()
    }

    companion object {

        private val LEAD = Regex("^${com.matthias.valet.voice.SpokenName.LEAD}?(?:(?:please|pls|kindly)\\s+)?(?:(?:can|could|would|will) you\\s+)?(?:please\\s+)?",
            RegexOption.IGNORE_CASE)

        const val WHATSAPP = "WhatsApp"

        /** Apps people name for a call, by what they say, to the app's own name. Only [WHATSAPP] can be called with. */
        private val CALL_APPS: Map<String, String> = linkedMapOf(
            "whatsapp" to WHATSAPP, "whats app" to WHATSAPP, "telegram" to "Telegram", "signal" to "Signal", "zoom" to "Zoom",
            "microsoft teams" to "Microsoft Teams", "teams" to "Microsoft Teams", "skype" to "Skype",
            "facebook messenger" to "Messenger", "messenger" to "Messenger", "viber" to "Viber", "google meet" to "Google Meet",
            "meet" to "Google Meet", "google duo" to "Google Duo", "duo" to "Google Duo", "facetime" to "FaceTime",
            "discord" to "Discord", "slack" to "Slack", "wechat" to "WeChat", "instagram" to "Instagram",
            "snapchat" to "Snapchat", "imo" to "imo", "botim" to "BOTIM")
        private val APP_WORDS = CALL_APPS.keys.sortedByDescending { it.length }.joinToString("|") { it.replace(" ", "\\s+") }

        /** "call", "ring", "video call", "make a video call to": then who. Group 1 or 2: video, voice or audio. */
        private val CALL = Regex("^(?:(?:(video|voice|audio)\\s+)?call|ring|phone|dial|" +
            "(?:make|start|place)\\s+an?\\s+(?:(video|voice|audio)\\s+)?call\\s+(?:to|with))\\s+(?:up\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        /** "WhatsApp call mum", "Telegram video call Matthias". */
        private val APP_CALL = Regex("^($APP_WORDS)\\s+(?:(video|voice|audio)\\s+)?call\\s+(.+)$", RegexOption.IGNORE_CASE)
        /** "… on her phone": a phone call, said outright. */
        private val PHONE_END = Regex("\\s+(?:on|using|with)\\s+(?:the\\s+|my\\s+|her\\s+|his\\s+|their\\s+)?(?:phone|mobile|cell|number)$",
            RegexOption.IGNORE_CASE)
        /** "… on WhatsApp", "… via the Telegram app", "… on WhatsApp video". */
        private val APP_END = Regex("\\s+(?:on|via|over|using|with|through|in)\\s+(?:the\\s+|my\\s+)?($APP_WORDS)(?:\\s+app)?" +
            "(?:\\s+(video|voice|audio))?(?:\\s+call)?$", RegexOption.IGNORE_CASE)
        /** An app Valet doesn't know by name: "… via Jitsi", "… using Wire", "… on the Jitsi app". */
        private val OTHER_APP_END = Regex("\\s+(?:(?:via|using)\\s+(?:the\\s+)?([a-z][\\w.-]*(?:\\s+[a-z][\\w.-]*)?)(?:\\s+app)?|" +
            "on\\s+(?:the\\s+)?([a-z][\\w.-]*(?:\\s+[a-z][\\w.-]*)?)\\s+app)$", RegexOption.IGNORE_CASE)
        /** Words after "via"/"using" that aren't an app. */
        private val NOT_APPS = setOf("speaker", "speakerphone", "loudspeaker", "headphones", "earphones", "bluetooth", "sim", "sim 1", "sim 2")
        /** "WhatsApp mum" with nothing after: a WhatsApp call ("WhatsApp mum I'm late" is a message). */
        private val WHATSAPP_ONLY = Regex("^whats\\s?app\\s+(.+)$", RegexOption.IGNORE_CASE)

        /** "tell", "text", "send a message to", "WhatsApp": then who, then the message. */
        private val MESSAGE = Regex("^(?:tell|text|message|msg|whatsapp|sms|send\\s+(?:an?\\s+)?(?:whatsapp\\s+)?(?:message|text|msg|whatsapp|sms|text message)\\s+to)\\s+(.+)$",
            RegexOption.IGNORE_CASE)
        /** "send my mother a message saying …" */
        private val SEND_WHO_A = Regex("^send\\s+(.+?)\\s+an?\\s+(?:whatsapp\\s+)?(?:text message|message|text|msg|whatsapp|sms)\\b\\s*(.*)$",
            RegexOption.IGNORE_CASE)

        private val CHANNEL = Regex("^\\s*(?:on|via|in|through|using)\\s+whatsapp\\b", RegexOption.IGNORE_CASE)
        /** "by SMS", "as a text message", "in Messages": right after who, or at the end. */
        private val SMS_CHANNEL = Regex("^\\s*(?:by|via|as an?|over|through|using|in)\\s+(?:sms|text message|(?:the\\s+)?messages(?:\\s+app)?)\\b",
            RegexOption.IGNORE_CASE)
        private val SMS_CHANNEL_END = Regex("\\s+(?:by|via|as an?|over|through|using|in)\\s+(?:sms|text message|(?:the\\s+)?messages(?:\\s+app)?)[.!]?$",
            RegexOption.IGNORE_CASE)
        /** By SMS from its verb: "SMS Matthias …", "send an SMS to Matthias …", "send Matthias a text message …". */
        private val SMS_VERB = Regex("^(?:sms\\b|send\\s+(?:.+?\\s+)?an?\\s+(?:sms|text message)\\b)", RegexOption.IGNORE_CASE)
        private val CHANNEL_END = Regex("\\s+(?:on|via|in|through|using)\\s+whatsapp[.!]?$", RegexOption.IGNORE_CASE)
        /** Between who and the message. "to" is its own case: an instruction, sent as "Please …". */
        private val SEPARATOR = Regex("^(?:\\s*(?:[,:\u2014-]|(?:that|saying|and say|to say)(?=\\s)))+", RegexOption.IGNORE_CASE)
        private val TO = Regex("^\\s*to\\s+", RegexOption.IGNORE_CASE)

        /**
         * Words that aren't anyone's name: "call it", "call back", "call log". And "call", "video",
         * "voice": "WhatsApp call mum on Telegram" is no message to someone called "call mum".
         */
        private val NOT_NAMES = setOf("it", "him", "her", "them", "me", "us", "back", "log", "logs", "history", "voicemail",
            "my", "someone", "somebody", "everyone", "everybody", "anyone", "all", "this", "that", "the", "a", "an",
            "call", "video", "voice", "audio")

        /** Words inside the name part that show it has run into the message. */
        private val NOT_IN_NAMES = setOf("that", "saying", "say", "to", "and", "then", "i", "i'm", "im", "i'll", "we", "you",
            "is", "am", "are", "will", "on", "via", "app", "settings", "into", "onto", "mode", "by", "sms", "over", "as")
        private val ENDS_NAME = charArrayOf(',', ':', '\u2014')

        private const val MAX_NAME_WORDS = 3

        /**
         * The request, or null when it isn't a call or message to a person (a number, an app,
         * anything else). [tidy]: tidy the message's wording (the People screen's setting).
         */
        fun parse(request: String, tidy: Boolean = true): PersonRequest? {
            val t = request.trim()
            if (t.isEmpty()) return null
            call(t)?.let { return it }
            message(LEAD.replace(t, "").trim(), tidy)?.let { return it }
            return whatsAppOnly(t)
        }

        /**
         * A call or message heard with one or two misheard words in front: the recogniser turns
         * "Valet, call Mum" into "Fias call Mum" or "I share call Mum" (Xiaomi tablet). [Heard.Clear]: the rest is a clear request that starts with its verb, so it's
         * read as that (its card still asks before anything happens). [Heard.Guess]: only a
         * relation is left ("Oracle mum"): Valet asks "Did you say “call Mum”?" and never calls
         * on a guess. Null when the words in front could change the meaning ("Don't call Mum",
         * "Remind me to call Mum", "Tell Matthias call Mum"), or there's no person in it.
         */
        fun fromSpeech(utterance: String, tidy: Boolean = true): Heard? {
            if (parse(utterance, tidy) != null) return null
            val words = utterance.trim().trimEnd('.', '!').split(Regex("\\s+")).filter { it.isNotEmpty() }
            for (lead in 1..MAX_MISHEARD) {
                if (words.size <= lead) break
                if (words.take(lead).any { w -> w.lowercase().trim(',', '.', '!', '?').let { it in CHANGES_MEANING || it in COMMANDS } }) break
                val rest = words.drop(lead).joinToString(" ")
                val verb = words[lead].lowercase().trim(',')
                // "my phone", "the phone": a thing, not "phone someone". "Turn my phone into light
                // mode" called a contact named "into light mode" (Xiaomi tablet).
                if (words[lead - 1].lowercase().trim(',') in DETERMINERS) break
                if (verb in VERBS) parse(rest, tidy)?.let { return Heard.Clear(it, rest) }
                val relation = Relations.atStart(rest)
                if (relation != null && relation.second == rest.trimEnd(',', '.', '!').length) {
                    val who = rest.trimEnd(',', '.', '!')
                    return Heard.Guess("call " + if (who.lowercase().startsWith("my ")) who.lowercase() else who.replaceFirstChar { it.uppercase() })
                }
            }
            return null
        }

        /** The person's yes to "Did you say …?": a plain yes, never with a no or not in it. */
        fun isYes(answer: String?): Boolean {
            val w = answer?.lowercase()?.replace(Regex("[^\\p{L}\\p{N}' ]"), " ")?.split(' ')?.filter { it.isNotEmpty() } ?: return false
            return w.firstOrNull() in YES && w.none { it in setOf("no", "not", "don't", "dont", "nope") }
        }

        /** At most this many misheard words in front of a request. */
        private const val MAX_MISHEARD = 2
        /** Words a request may start with after misheard ones. */
        private val VERBS = setOf("call", "ring", "phone", "dial", "video", "voice", "audio", "text", "message", "tell",
            "whatsapp", "send", "sms")
        /** Words in front that may change what's meant: never dropped. */
        private val CHANGES_MEANING = setOf("don't", "dont", "do", "not", "never", "no", "stop", "cancel", "can't", "cannot",
            "won't", "wont", "didn't", "didnt", "shouldn't", "remind", "reminder", "ask", "tell", "to", "me", "if", "when",
            "before", "after", "later", "tomorrow", "tonight", "i'll", "ill", "i'm", "im", "i'd", "will", "would", "should",
            "could", "must", "want", "wanted", "need", "going", "gonna", "wanna", "let", "let's", "lets", "help", "how", "why",
            "what", "who", "shall", "forgot", "forget", "maybe", "and", "or", "then", "call", "ring", "phone", "text", "message",
            "whatsapp", "send", "dial", "say", "said")
        private val YES = setOf("yes", "yeah", "yep", "yup", "yea", "sure", "correct", "right", "ok", "okay", "please", "exactly")
        /** Words before a noun: a call verb after one of these is the thing ("my phone"), not the verb. */
        private val DETERMINERS = setOf("my", "the", "your", "this", "that", "a", "an", "our", "his", "her", "their")
        /**
         * Commands of their own in front: never misheard words. "Turn my phone into light mode" is a
         * settings request, whatever follows (Xiaomi tablet).
         */
        private val COMMANDS = setOf("turn", "switch", "set", "make", "change", "put", "open", "close", "show", "start",
            "stop", "go", "take", "check", "find", "search", "play", "lock", "unlock", "mute", "unmute", "silence", "charge",
            "restart", "reboot", "update", "connect", "disconnect", "enable", "disable", "increase", "decrease", "raise", "lower")

        private fun call(t: String): PersonRequest? {
            val core = Router.core(t) ?: return null
            var app: String? = null
            var kind: String
            var who: String
            val named = APP_CALL.matchEntire(core)
            if (named != null) {
                app = CALL_APPS[named.groupValues[1].lowercase().replace(Regex("\\s+"), " ")]
                kind = named.groupValues[2]
                who = named.groupValues[3].trim()
            } else {
                val m = CALL.matchEntire(core) ?: return null
                kind = m.groupValues[1].ifEmpty { m.groupValues[2] }
                who = m.groupValues[3].trim()
            }
            val phone = PHONE_END.find(who)
            val inApp = if (phone == null) APP_END.find(who) else null
            val other = if (phone == null && inApp == null) OTHER_APP_END.find(who) else null
            when {
                phone != null -> { if (app != null) return null; who = who.substring(0, phone.range.first) }
                inApp != null -> {
                    val said = CALL_APPS[inApp.groupValues[1].lowercase().replace(Regex("\\s+"), " ")]
                    if (app != null && app != said) return null // two apps: not one plain request
                    app = said
                    if (inApp.groupValues[2].isNotEmpty()) kind = inApp.groupValues[2]
                    who = who.substring(0, inApp.range.first)
                }
                other != null && app == null -> {
                    val name = other.groupValues[1].ifEmpty { other.groupValues[2] }
                    if (name.lowercase() in NOT_APPS) return null
                    app = name.split(Regex("\\s+")).joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
                    who = who.substring(0, other.range.first)
                }
            }
            who = who.trim()
            val video = kind.equals("video", ignoreCase = true)
            if (Regex("(?i)^(?:video|voice|audio)\\b").containsMatchIn(who)) return null
            return person(who)?.let { PersonRequest(Kind.Call, listOf(it), app, video) }
        }

        /** "WhatsApp mum", "WhatsApp Matthias Testerson": nothing to send, so a WhatsApp call. */
        private fun whatsAppOnly(t: String): PersonRequest? {
            val who = WHATSAPP_ONLY.matchEntire(Router.core(t) ?: return null)?.groupValues?.get(1)?.trim() ?: return null
            return person(who)?.let { PersonRequest(Kind.Call, listOf(it), WHATSAPP) }
        }

        /** Who a call is to: a relation with nothing after it, or a contact's name. */
        private fun person(who: String): Split? {
            Relations.atStart(who)?.let { (key, end) ->
                return if (who.substring(end).isBlank()) Split(who.substring(0, end), key, null) else null
            }
            if (!isName(who) || who.lowercase().startsWith("my ")) return null
            return Split(who, null, null)
        }

        private fun message(t: String, tidy: Boolean): PersonRequest? = messageAnyChannel(t, tidy)?.let { r ->
            // By SMS: its verb, or "by SMS" right after who or at the end (taken off the text in [text]).
            val sms = SMS_VERB.containsMatchIn(t) || SMS_CHANNEL_END.containsMatchIn(t) ||
                r.splits.any { s -> SMS_CHANNEL_SEEN.containsMatchIn(t.substringAfter(s.who, "")) }
            if (sms) r.copy(sms = true) else r
        }

        /** "Matthias by SMS: …": the channel is the first words after who. */
        private val SMS_CHANNEL_SEEN = Regex("^\\s*,?\\s*(?:by|via|as an?|over|through|using|in)\\s+(?:sms|text message|(?:the\\s+)?messages(?:\\s+app)?)\\b",
            RegexOption.IGNORE_CASE)

        private fun messageAnyChannel(t: String, tidy: Boolean): PersonRequest? {
            val rest = MESSAGE.matchEntire(t)?.groupValues?.get(1)
            if (rest != null) return whoThenText(rest.trim(), tidy)
            val m = SEND_WHO_A.matchEntire(t) ?: return null
            val who = m.groupValues[1].trim()
            return whoThenText(who + " : " + m.groupValues[2].trim(), tidy)
        }

        /** "my mother I'm running late", "mum that I'll be home at 8", "Matthias Testerson: see you at 5". */
        private fun whoThenText(rest: String, tidy: Boolean): PersonRequest? {
            Relations.atStart(rest)?.let { (key, end) ->
                val text = text(rest.substring(end), tidy) ?: return null
                return PersonRequest(Kind.Message, listOf(Split(rest.substring(0, end), key, text)))
            }
            if (Regex("^[+\\d]").containsMatchIn(rest)) return null // a number: send_message by the model
            // Where the name ends isn't known: try each length, longest first. A comma or colon
            // ends it ("Gift, I'm late"); a name never runs past one.
            val words = rest.split(Regex("\\s+"))
            val splits = (minOf(MAX_NAME_WORDS, words.size - 1) downTo 1).mapNotNull { n ->
                if (words.take(n - 1).any { it.last() in ENDS_NAME }) return@mapNotNull null
                val who = words.take(n).joinToString(" ").trimEnd(*ENDS_NAME)
                if (!isName(who)) return@mapNotNull null
                text(words.drop(n).joinToString(" "), tidy)?.let { Split(who, null, it) }
            }
            return if (splits.isEmpty()) null else PersonRequest(Kind.Message, splits)
        }

        /**
         * The message from what follows who: channel words and separators ("that", "saying",
         * ":", the "to" of "tell X to …") taken off. Null if nothing is left. [tidy]: also the
         * capital, "I", and "Please" for an instruction; else the words exactly as said.
         */
        private fun text(after: String, tidy: Boolean): String? {
            var t = after.replace(CHANNEL, "").replace(SMS_CHANNEL, "")
            t = t.replace(CHANNEL_END, "").replace(SMS_CHANNEL_END, "")
            val please = TO.containsMatchIn(t) && !SEPARATOR.containsMatchIn(t)
            t = if (please) t.replace(TO, "") else t.replace(SEPARATOR, "")
            t = t.trim().removeSurrounding("\"").removeSurrounding("\u201c", "\u201d").trim()
            if (t.isEmpty() || t.all { !it.isLetterOrDigit() }) return null
            if (!tidy) return t
            t = t.replace(Regex("\\bi\\b"), "I")
            return if (please) "Please $t" else t.replaceFirstChar { it.uppercaseChar() }
        }

        private fun isName(who: String): Boolean {
            val w = who.trim()
            if (w.isEmpty() || Regex("^[+\\d]").containsMatchIn(w)) return false
            val words = w.lowercase().split(Regex("\\s+"))
            if (words.size > MAX_NAME_WORDS) return false
            return words.first() !in NOT_NAMES && words.none { it in NOT_IN_NAMES }
        }
    }
}
