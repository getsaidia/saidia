// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.speech.SpeechRecognizer

/**
 * The decisions behind voice input, kept apart from Android so they can be tested: which
 * recogniser to use, which language, and what to tell the person when it goes wrong.
 *
 * The PRD's rule: start with Android's on-device recogniser (Android 12+), check the phone
 * has it, and say so if speech would go online instead. Valet never goes online on its own:
 * the person is asked first.
 */
object SpeechChoice {

    enum class Recogniser {
        /** Android's on-device recogniser: the audio stays on the phone. */
        ON_DEVICE,
        /**
         * No on-device recogniser, but the phone's default one (usually Google's) is there.
         * Valet asks it to stay offline (EXTRA_PREFER_OFFLINE), but Android says that "may have
         * no effect", so the person must agree first.
         */
        DEFAULT_ASK_FIRST,
        /** No speech recogniser at all. */
        NONE,
    }

    fun choose(sdk: Int, onDeviceAvailable: Boolean, anyAvailable: Boolean): Recogniser = when {
        sdk >= 31 && onDeviceAvailable -> Recogniser.ON_DEVICE
        anyAvailable -> Recogniser.DEFAULT_ASK_FIRST
        else -> Recogniser.NONE
    }

    /** What the person reads when there's no on-device recogniser. */
    fun whyNotOnDevice(sdk: Int, choice: Recogniser): String = when (choice) {
        Recogniser.ON_DEVICE -> ""
        Recogniser.DEFAULT_ASK_FIRST -> (if (sdk < 31) "On-device speech needs Android 12 or later. "
            else "This phone has no on-device speech recogniser. ") +
            "Saidia can use the phone's own recogniser (usually Google's) and ask it to stay offline, but it may send your voice to Google."
        Recogniser.NONE -> "This phone has no speech recogniser. Type your goal instead."
    }

    /**
     * The language to ask for: the phone's own if the recogniser has it on the phone, else
     * another variety of the same language that is installed ("en-GB" for "en-NG"), else the
     * phone's own (and the recogniser says if it can't). [installed] may be unknown (empty)
     * before Android 13.
     */
    fun language(wanted: String, installed: List<String>): String {
        if (installed.isEmpty() || installed.any { it.equals(wanted, ignoreCase = true) }) return wanted
        val base = wanted.substringBefore('-').lowercase()
        val same = installed.filter { it.substringBefore('-').lowercase() == base }
        return same.firstOrNull { it.equals("$base-GB", ignoreCase = true) } ?: same.firstOrNull() ?: wanted
    }

    /** Whether an error means "try again" rather than "this can't work". */
    fun isRetryable(error: Int): Boolean = error in setOf(
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
    )

    /** The recogniser itself wasn't ready (busy, too many requests, disconnected), so nobody was listened to. */
    fun notReady(error: Int): Boolean = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == 10 || error == 11 // the last two: Android 12+

    /** Whether voice can work, found before the person taps the mic ([check]). */
    enum class Ready {
        READY,             // the phone's language is on the phone
        OTHER_LANGUAGE,    // another variety of the same language is on the phone: Valet listens in that
        DOWNLOADING,       // the model is coming (asked for now, or already pending)
        ASK_PHONE_SERVICE, // only the phone's speech service can do it, and the person hasn't agreed to it yet
        PHONE_SERVICE,     // the phone's speech service, which the person agreed to
        NONE,              // no voice on this phone: type
    }

    /** [fetch]: the on-phone language to download in the background while the phone's speech service listens. */
    data class Check(val ready: Ready, val language: String, val fetch: String? = null)

    /**
     * A Pixel set to English (Nigeria) gave no voice and no clear reason, so find out before listening whether voice
     * can work; download the model if it can
     * be; else another installed or downloadable variety of the language; else the phone's own
     * recogniser, with the person's OK; else say so plainly, with typing as the way on. [installed],
     * [supported] and [pending] are the on-device recogniser's lists (Android 13+), null if unknown.
     */
    fun check(choice: Recogniser, wanted: String, installed: List<String>?, supported: List<String>?, pending: List<String>?,
              defaultOk: Boolean, defaultAvailable: Boolean): Check {
        fun has(list: List<String>?, lang: String) = list.orEmpty().any { it.equals(lang, ignoreCase = true) }
        val base = wanted.substringBefore('-').lowercase()
        fun variety(list: List<String>?): String? {
            val same = list.orEmpty().filter { it.substringBefore('-').lowercase() == base }
            return same.firstOrNull { it.equals("$base-GB", ignoreCase = true) } ?: same.firstOrNull { it.equals("$base-US", ignoreCase = true) }
                ?: same.firstOrNull()
        }
        val phoneService = when {
            !defaultAvailable -> Check(Ready.NONE, wanted)
            defaultOk -> Check(Ready.PHONE_SERVICE, wanted)
            else -> Check(Ready.ASK_PHONE_SERVICE, wanted)
        }
        // A model on its way: with the phone's speech service allowed (Saidia Cloud, or said once), it
        // listens at once while the model downloads; otherwise "a few minutes".
        fun downloading(lang: String) =
            if (defaultOk && defaultAvailable) Check(Ready.PHONE_SERVICE, wanted, fetch = lang) else Check(Ready.DOWNLOADING, lang)
        return when (choice) {
            Recogniser.NONE -> Check(Ready.NONE, wanted)
            Recogniser.DEFAULT_ASK_FIRST -> phoneService
            Recogniser.ON_DEVICE -> when {
                installed == null -> Check(Ready.READY, wanted) // can't tell before Android 13: try, and fall back if it fails
                has(installed, wanted) -> Check(Ready.READY, wanted)
                has(pending, wanted) || has(supported, wanted) -> downloading(wanted)
                variety(installed) != null -> Check(Ready.OTHER_LANGUAGE, variety(installed)!!)
                variety(pending) != null -> downloading(variety(pending)!!)
                variety(supported) != null -> downloading(variety(supported)!!)
                else -> phoneService
            }
        }
    }

    /** The language to start listening in, when the check found one on the phone; else null (ask at the tap). */
    fun startLanguage(check: Check): String? =
        check.language.takeIf { check.ready == Ready.READY || check.ready == Ready.OTHER_LANGUAGE }

    /** A language tag as people read it: "English (Nigeria)". */
    fun languageName(tag: String): String = java.util.Locale.forLanguageTag(tag).getDisplayName(java.util.Locale.ENGLISH).ifBlank { tag }

    /** The line the person reads before tapping the mic; null when voice just works. */
    fun checkLine(check: Check, wanted: String): String? = when (check.ready) {
        Ready.READY, Ready.PHONE_SERVICE -> null
        Ready.OTHER_LANGUAGE -> "Speech on this phone doesn't have ${languageName(wanted)}, so Saidia will listen in ${languageName(check.language)}."
        Ready.DOWNLOADING -> "Your phone is downloading speech for ${languageName(check.language)}. Voice will work in a few minutes. You can type meanwhile."
        Ready.ASK_PHONE_SERVICE -> askPhoneService(wanted)
        Ready.NONE -> "Voice isn't available on this phone. You can type instead."
    }

    /** What to do when a recogniser says it can't do the phone's language ([fallback]). */
    enum class Fallback {
        TRY_EN_US,             // on the phone still: US English, which every on-device model has
        PHONE_SERVICE,         // the phone's normal recogniser: the person already agreed it may send their voice to Google
        ASK_FOR_PHONE_SERVICE, // the same, but the person hasn't agreed yet: ask them, plainly
        NONE,
    }

    /**
     * The next try when the on-device recogniser can't do [language]. A Pixel 7 set to English
     * (Nigeria) got "doesn't support this phone's language" and no voice at all:
     * any English variant the offline model lacks would. Nothing leaves the phone unless
     * the person chose that ([defaultOk]).
     */
    fun fallback(choice: Recogniser, error: Int, language: String, defaultOk: Boolean, defaultAvailable: Boolean): Fallback = when {
        choice != Recogniser.ON_DEVICE || (error != ERROR_LANGUAGE_NOT_SUPPORTED && error != ERROR_LANGUAGE_UNAVAILABLE) -> Fallback.NONE
        language.substringBefore('-').equals("en", ignoreCase = true) && !language.equals("en-US", ignoreCase = true) -> Fallback.TRY_EN_US
        !defaultAvailable -> Fallback.NONE
        defaultOk -> Fallback.PHONE_SERVICE
        else -> Fallback.ASK_FOR_PHONE_SERVICE
    }

    /** What the person reads for [Fallback.ASK_FOR_PHONE_SERVICE]. */
    fun askPhoneService(language: String): String =
        "Speech on this phone doesn't have ${languageName(language)}. Saidia can use your phone's speech service " +
            "instead, which may send your voice to Google."

    /**
     * Whether to ask again without "stay offline": the person agreed to the phone's own recogniser
     * (which may send their voice to Google), and it has no offline model for this language. A
     * Samsung A10s (Android 11) failed every time with [ERROR_LANGUAGE_UNAVAILABLE].
     * The on-device recogniser never goes online.
     */
    fun retryOnline(choice: Recogniser, offline: Boolean, error: Int): Boolean =
        choice == Recogniser.DEFAULT_ASK_FIRST && offline && (error == ERROR_LANGUAGE_UNAVAILABLE || error == ERROR_LANGUAGE_NOT_SUPPORTED)

    /**
     * Whether a remembered "the phone's recogniser needs online for [language]" ([saved]:
     * "language|time it was found") still holds at [now]: for a week, so an offline pack the
     * phone downloads later is tried again.
     */
    fun stillNeedsOnline(saved: String?, language: String, now: Long): Boolean {
        val (lang, at) = saved?.split('|')?.takeIf { it.size == 2 } ?: return false
        val time = at.toLongOrNull() ?: return false
        return lang == language && now - time in 0 until NEEDS_ONLINE_FOR_MS
    }

    const val NEEDS_ONLINE_FOR_MS = 7L * 24 * 3600 * 1000

    /** A plain sentence for a recogniser error code. */
    fun message(error: Int): String = when (error) {
        // True after a tap or a hold (hold-to-talk).
        SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Tap or hold the mic to try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything. Tap or hold the mic to try again."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Saidia needs the microphone permission to hear you."
        SpeechRecognizer.ERROR_AUDIO -> "The microphone didn't work. Is another app using it?"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech recogniser is busy. Try again in a moment."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
            "The speech recogniser needed the internet and couldn't reach it."
        ERROR_LANGUAGE_NOT_SUPPORTED -> "The on-device recogniser doesn't support this phone's language."
        ERROR_LANGUAGE_UNAVAILABLE -> "The speech model for this language isn't downloaded yet. Android may be downloading it: try again in a few minutes."
        ERROR_SERVER_DISCONNECTED -> "The speech recogniser stopped. Try again."
        ERROR_TOO_MANY_REQUESTS -> "Too many tries in a row. Wait a moment and try again."
        else -> "Speech didn't work (error $error)."
    }

    // Added in Android 12 (API 31); the numbers, so this compiles and tests on any level.
    const val ERROR_SERVER_DISCONNECTED = 11
    const val ERROR_TOO_MANY_REQUESTS = 10
    const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    const val ERROR_LANGUAGE_UNAVAILABLE = 13

    /**
     * Whether an end of the recogniser's listen should be listened past, silently (no second start
     * sound), instead of ending Valet's listen:
     * - [held]: the person is holding the mic. It listens until they let go, with the words so far
     *   kept. The Google recogniser ended with empty results 0.9 s in, before they spoke.
     * - no [words] yet and within [keepOpenMs] of the mic opening ([sinceOpenMs]): an early end
     *   on silence, or the card's answer still awaited.
     * At most [MAX_RESTARTS] times in one listen, so a recogniser that keeps failing can't loop.
     */
    fun listenOn(held: Boolean, words: Boolean, sinceOpenMs: Long, keepOpenMs: Long, restarts: Int): Boolean = when {
        restarts >= MAX_RESTARTS -> false
        held -> true
        !words && sinceOpenMs in 0 until keepOpenMs -> true
        else -> false
    }

    /** The words heard so far across a held listen's parts, one space between. */
    fun joinHeard(kept: String, more: String): String =
        listOf(kept, more).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Whether what was heard stops mid-phrase: "Can you play my", "Can you call", "send a message to".
     * A person pauses there to think of the name, and the on-device recogniser took the pause for
     * the end (Xiaomi tablet, en-GB: "Can you play my" twice, "Can you call").
     * Then Saidia listens on a moment for the rest ([TAIL_MS]). A request that ends on one of these
     * by itself only waits that moment longer; words like "on" and "off" aren't here, since "turn
     * Wi-Fi on" is whole.
     */
    fun soundsUnfinished(text: String): Boolean {
        val words = text.lowercase().replace(Regex("[^a-z' ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.size >= 2 && words.last() in DANGLING
    }
    private val DANGLING = setOf("my", "the", "a", "an", "to", "for", "with", "and", "or", "of", "your", "his", "her", "their",
        "our", "some", "from", "about", "at", "by", "into", "than", "me", "you", "please",
        "play", "call", "ring", "open", "close", "text", "message", "send", "tell", "set", "search", "find", "show", "read", "put", "start")
    /** How long Saidia listens on after an unfinished sentence, for the rest of it. */
    const val TAIL_MS = 2_500L
    /** Unfinished sentences listened past in one listen, at most. */
    const val MAX_TAIL_WAITS = 2

    /** An end with no words this soon after the mic opened isn't the person's silence yet. */
    const val EARLY_MS = 2_000L
    /** The practice card's answer: listened for this long (the recogniser alone gave up after about 5.5 s). */
    const val ANSWER_MS = 10_000L
    const val MAX_RESTARTS = 30

    /**
     * After the recogniser caught nothing ([code]: no match, or nothing said) for the [misses]-th
     * time in a row: say [MISSED] and listen again by itself, with the start sound, once; after two,
     * say [MISSED_TWICE] and stop. Null: not a miss (another error), so
     * the usual line on screen.
     */
    fun afterMiss(code: Int, misses: Int): String? {
        if (code != SpeechRecognizer.ERROR_NO_MATCH && code != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return null
        return if (misses < 2) MISSED else MISSED_TWICE
    }

    /** Said, then the mic opens again by itself. Draft. */
    const val MISSED = "Sorry, I didn't catch that."
    /** Over another app (the bubble's talk): said after two misses; the bubble goes back as it was. Draft. */
    const val MISSED_TALK = "Sorry, I still didn't catch that. Double-tap the bubble to try again."
    /** Said after two misses in a row; the mic stays off. Draft. */
    const val MISSED_TWICE = "Sorry, I still didn't catch that, so I've stopped listening. Tap the mic to try again."
}
