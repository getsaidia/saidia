// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

/**
 * Whether Valet reads a model's answer aloud (Siri, Gemini, Android
 * Auto and Alexa all speak private content only when the person asked, the phone is unlocked
 * or the sound is private, and they opted in; none lets the model decide).
 *
 * So the decision never comes from the answer's text or the model: only from what Valet's own
 * code saw (which apps the run read, the lock, TalkBack, where the sound goes, how the person
 * asked) and the person's setting. A text check may only block speech ([vetoed]), never allow it,
 * because a message on screen can steer what the model writes.
 *
 * Kept free of Android so it can be tested; [Voice] and the task side gather the [Situation].
 */
object ReadAloud {

    /** The setting "Read private answers aloud". */
    enum class Choice(val key: String, val label: String) {
        NEVER("never", "Never"),
        ASK("ask", "Ask first"),
        HEADPHONES("headphones", "Without asking on headphones or Bluetooth");

        companion object {
            val DEFAULT = ASK
            fun of(key: String?): Choice = entries.firstOrNull { it.key == key } ?: DEFAULT
        }
    }

    /**
     * How answers are read ("do both"). [ASK_FIRST], the default:
     * any answer from a run where the model saw a screen, even only the home screen, is read only
     * after "It's from X. Want me to read it?"; Valet's own answers (battery, time: PhoneQuestions)
     * are said straight away. [NATURAL], a developer option in Advanced: chat and answers from
     * safe apps are read in full, as conversational assistants do.
     */
    enum class Style(val key: String, val label: String) {
        ASK_FIRST("ask_first", "Ask first"),
        NATURAL("natural", "Natural");

        companion object {
            fun of(key: String?): Style = entries.firstOrNull { it.key == key } ?: ASK_FIRST
        }
    }

    /** What to call the home screen when it's where the answer came from. */
    const val HOME_SCREEN = "your home screen"

    /**
     * The name said before "Want me to read it?": the app the answer came from, by what Valet's
     * code saw ([seen], in order), never the model's words. [ASK_FIRST]: the last screen the run
     * read, the home screen when it read nothing else. [NATURAL]: the last private app, as only
     * private answers are asked about there. [label]: the app's name for a package, null if unknown.
     */
    fun sourceName(seen: List<String>, style: Style, quickSettings: Boolean, label: (String) -> String?): String? = when (style) {
        Style.NATURAL -> seen.lastOrNull { it !in SAFE_PACKAGES && it !in SYSTEM_UI }?.let(label)
        Style.ASK_FIRST -> when (val pkg = seen.lastOrNull { it != VALET }) {
            null -> HOME_SCREEN
            in SYSTEM_UI -> if (quickSettings) "Quick Settings" else "your notifications"
            else -> label(pkg)
        }
    }

    private val VALET = com.matthias.valet.BuildConfig.APPLICATION_ID // app.saidia; the code's package differs

    /**
     * What Valet's code knows when the answer is ready. [safeSource]: every app the run read is
     * on [SAFE_PACKAGES] and the notification shade wasn't read. [byVoice]: the request was spoken.
     * [privateRoute]: Valet's voice would play in headphones, a hearing aid or Bluetooth audio.
     */
    data class Situation(
        val silent: Boolean,
        val locked: Boolean,
        val talkBack: Boolean,
        val safeSource: Boolean,
        val byVoice: Boolean,
        val privateRoute: Boolean,
        val choice: Choice,
        /**
         * Who the answer is from, said before asking: the sender Valet's code matched on the screen
         * ("TechCabal", [com.matthias.valet.brain.AnswerSource]), or a place ("your home screen",
         * [sourceName]); never an app's name.
         */
        val source: String? = null,
        val style: Style = Style.ASK_FIRST,
        /** The answer is one row of a list, its sender and subject, not an opened message or a chat: read straight out. */
        val listRow: Boolean = false,
        /** Chat: the model answered in its first reply, nothing opened ([com.matthias.valet.brain.ChatAnswer]). */
        val chat: Boolean = false,
    )

    sealed interface Plan {
        /** Voice is off: the answer is only shown. */
        data object Quiet : Plan
        /** Locked: "unlock to see it", nothing more. */
        data object Locked : Plan
        /** TalkBack is on: it reads the answer from the screen, in the person's own settings. */
        data object ToTalkBack : Plan
        /** Read it now: [text] is the answer, clipped to [MAX_WORDS]. */
        data class Speak(val text: String) : Plan
        /** Say where it's from and ask "Want me to read it?"; read only on a yes or a tap on Read it. */
        data class Ask(val source: String? = null) : Plan
        /** The person chose Never for private answers: say where it's from, nothing more. [offerRead]: a tap still reads it. */
        data class Point(val offerRead: Boolean, val source: String? = null) : Plan
        /** A login code: never read aloud, not even on a yes. */
        data object Withheld : Plan
    }

    /**
     * Apps whose screens hold no one's messages: the person's own settings, clock, calculator
     * and Valet itself. Short on purpose: an app missing from the list is treated as private,
     * so a mail app no one thought of can't slip through. The launcher isn't here: its widgets
     * and "At a glance" can show calendar entries and messages.
     */
    val SAFE_PACKAGES = setOf(
        com.matthias.valet.BuildConfig.APPLICATION_ID,
        "com.android.settings",
        "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
        "com.google.android.calculator", "com.android.calculator2", "com.miui.calculator", "com.sec.android.app.popupcalculator",
    )

    /**
     * System UI's packages: Quick Settings and the notification shade share them, so a screen
     * from here is safe only when the model opened Quick Settings and never the notifications.
     */
    val SYSTEM_UI = setOf("com.android.systemui", "miui.systemui.plugin")

    /** Longest answer said in full; past it, the first [MAX_WORDS] words and "The rest is on screen". */
    const val MAX_WORDS = 40

    /**
     * Every app the run read is safe. [shadeRead]: the notifications were read (the model opened
     * them, or it's the notification summary): never safe. [quickSettings]: the model opened
     * Quick Settings, so a System UI screen is that panel. The launcher's first read, Valet's own
     * step to Home before step 1, is left out of [seen] by the task side.
     */
    fun safeSource(seen: Collection<String>, shadeRead: Boolean, quickSettings: Boolean = false): Boolean =
        !shadeRead && seen.all { it in SAFE_PACKAGES || (quickSettings && it in SYSTEM_UI) }

    /**
     * The rule, in order: chat and
     * ordinary answers are said aloud; a private one is said only after Valet says where it's from
     * and the person says yes (or taps Read it); a login code never; nothing private on a locked
     * phone. This replaced "The answer is on screen". A run that read nothing but Valet's own step
     * to Home (seen is empty) is chat: the model answered without opening anything.
     */
    fun plan(answer: String, s: Situation): Plan = when {
        s.silent -> Plan.Quiet
        loginCode(answer) -> Plan.Withheld
        s.talkBack -> Plan.ToTalkBack
        // Chat (ChatAnswer): the model's own answer, said in full in every style, locked or not. Never one with a code in it.
        s.chat && !vetoed(answer) -> Plan.Speak(clip(answer))
        // Natural only: chat and safe apps' answers in full. Ask first treats every screen as private.
        s.style == Style.NATURAL && s.safeSource && !vetoed(answer) -> Plan.Speak(clip(answer))
        s.locked -> Plan.Locked
        s.choice == Choice.NEVER -> Plan.Point(offerRead = false, source = s.source)
        // A subject line from an inbox is read straight out, with who it's from;
        // an opened email, a chat, or anything Valet can't place still asks first.
        s.listRow && !vetoed(answer) -> Plan.Speak(clip(fromLine(s.source, answer)))
        s.byVoice && s.privateRoute && s.choice == Choice.HEADPHONES -> Plan.Speak(clip(answer))
        else -> Plan.Ask(s.source)
    }

    /** "It's from TechCabal: Your weekly digest"; just the subject when the sender isn't known. Draft. */
    fun fromLine(sender: String?, subject: String): String =
        sender?.takeIf { it.isNotBlank() && !subject.trim().startsWith(it) }?.let { "It's from $it: ${subject.trim()}" } ?: subject.trim()

    /**
     * A login or verification code: a code word with 4 to 8 digits ("Your code is 4821"), or an
     * answer that is little more than a 6 to 8 digit number. Never read aloud, whoever asks.
     */
    fun loginCode(answer: String): Boolean =
        CODE_WORDS.containsMatchIn(answer) && CODE_DIGITS.containsMatchIn(answer) ||
            Regex("^\\D{0,24}\\b\\d{6,8}\\b\\D{0,12}$").containsMatchIn(answer.trim())

    private val CODE_WORDS = Regex("(?i)\\b(code|otp|passcode|pin|verification|verify|one[- ]time|2fa|login|log-in|sign[- ]in)\\b")
    private val CODE_DIGITS = Regex("\\b\\d{4,8}\\b|\\b\\d{3}[ -]\\d{3}\\b")

    /**
     * Text that looks private whatever screen it came from: an email address, a phone number, a
     * web link, or a code or card number (4+ digits in a row). It can only stop speech: answers
     * it misses ("Jordan says he's quitting") are why the source decides first.
     */
    fun vetoed(answer: String): Boolean = VETO.any { it.containsMatchIn(answer) }

    private val VETO = listOf(
        Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"),
        Regex("(?:\\+|\\b)\\d[\\d ()-]{6,}\\d\\b"),
        Regex("(?i)\\b(?:https?://|www\\.)\\S+"),
        Regex("\\d{4,}"),
    )

    /** The first [MAX_WORDS] words, and "The rest is on screen." when there were more. */
    fun clip(answer: String): String {
        val words = answer.trim().split(Regex("\\s+"))
        if (words.size <= MAX_WORDS) return answer.trim()
        return words.take(MAX_WORDS).joinToString(" ").trimEnd(',', ';', ':') + "… The rest is on screen."
    }

    /** "yes", "yeah, read it", "go ahead": true; "no", "not now": false; anything else: null. */
    fun yesOrNo(heard: String): Boolean? {
        val h = heard.lowercase()
        return when {
            NO.containsMatchIn(h) -> false
            YES.containsMatchIn(h) -> true
            else -> null
        }
    }

    private val YES = Regex("\\b(yes|yeah|yep|yup|sure|ok|okay|please|go ahead|read it|do it)\\b")
    private val NO = Regex("\\b(no|nope|don'?t|do not|not now|stop|never mind|cancel)\\b")
}
