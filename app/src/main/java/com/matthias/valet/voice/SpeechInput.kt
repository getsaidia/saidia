// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Voice in (PRD stage 2): one spoken request, with the words shown live as they come.
 *
 * A small component with one job, so any place can use it: the Home screen's mic button now,
 * and agent A's floating bubble (press and hold to talk) later. Call from the main thread:
 * - [start] opens the mic; [Listener.onPartial] gets the words so far, each time replacing the last;
 * - the recogniser ends by itself when the person stops talking, or on [stop] (bubble released):
 *   [Listener.onFinal] gets the words and the timing;
 * - [cancel] drops it with no result; [destroy] when done with it.
 *
 * It uses Android's on-device recogniser when the phone has one. Otherwise it uses the
 * phone's default recogniser only if [start] is told the person allowed it, asking it to stay
 * offline ([SpeechChoice]). The caller needs the RECORD_AUDIO permission first.
 */
class SpeechInput(private val context: Context, private val listener: Listener) {

    interface Listener {
        /** The mic is open. */
        fun onListening() {}
        /** The person stopped talking; the words are being finished (the mic's "Thinking"). */
        fun onSpeechEnd() {}
        /** The person started talking. */
        fun onSpeechStart() {}
        /** The words so far (replaces the previous partial). */
        fun onPartial(text: String)
        /** The final words. */
        fun onFinal(heard: Heard)
        /** It ended without words; [message] is for the person. */
        fun onError(code: Int, message: String)
    }

    /**
     * What was heard and when. Times are [SystemClock.elapsedRealtime] milliseconds:
     * [speechEndedAt] when the recogniser heard the person stop (null if it didn't say, e.g.
     * after [stop]), [finalAt] when the final words arrived.
     */
    data class Heard(val text: String, val speechEndedAt: Long?, val finalAt: Long, val recogniser: SpeechChoice.Recogniser,
                     val language: String)

    private var recognizer: SpeechRecognizer? = null
    private var recogniser = SpeechChoice.Recogniser.NONE
    private var speechEndedAt: Long? = null
    private var lastPartial = ""
    /** Ask the recogniser to stay offline; dropped once for the phone's own recogniser when offline can't work ([SpeechChoice.retryOnline]). */
    private var offline = true
    private var bias: List<String> = emptyList()
    private var sound: SoundFeed? = null
    private var allowDefault = false
    private var wantedLanguage = ""
    private var language = Locale.getDefault().toLanguageTag()
    var listening = false
        private set

    /**
     * The person is holding the mic: an end of the recogniser's listen doesn't end Valet's, which
     * listens on silently, keeping the words, until [stop] (let go). Set by the press, after [start].
     */
    var held = false
    /** [stop] was asked: the next end is the last. */
    private var stopped = false
    /** The start sound was played for this listen (once, when the mic first opened). */
    private var cued = false
    /** When the mic first opened ([SystemClock.elapsedRealtime]); 0 until then. */
    private var openedAt = 0L
    /** How long after the mic opened an end with no words is listened past ([SpeechChoice.listenOn]). */
    private var keepOpenMs = SpeechChoice.EARLY_MS
    /** The words of a held listen's earlier parts. */
    private var kept = ""
    private var restarts = 0
    /** Unfinished sentences listened past in this listen ([SpeechChoice.soundsUnfinished]). */
    private var tailWaits = 0
    /** After an unfinished sentence: nothing more said in [SpeechChoice.TAIL_MS], so what was heard is the request. */
    private val tailEnd = Runnable {
        if (recognizer == null || lastPartial.isNotBlank()) return@Runnable
        com.matthias.valet.Logs.status(TAG, "nothing more after the pause: the words so far are the request")
        recognizer?.cancel()
        deliver(kept, SystemClock.elapsedRealtime())
    }

    /** Which recogniser this phone offers ([SpeechChoice.choose]). */
    fun choice(): SpeechChoice.Recogniser = choiceFor(context)

    /**
     * Opens the mic. [allowDefault]: the person agreed to the phone's default recogniser when
     * there's no on-device one. [bias]: words to favour (app names, later contact names; Android
     * 13+, and the recogniser may ignore them). [keepOpenMs]: an end with no words this soon after
     * the mic opened is listened past ([SpeechChoice.listenOn]). [sound]: the words said with "Hey Felix",
     * heard from it instead of the mic, with no start sound over them (on-device recogniser only).
     */
    fun start(allowDefault: Boolean = false, bias: List<String> = emptyList(), keepOpenMs: Long = SpeechChoice.EARLY_MS,
              sound: SoundFeed? = null) {
        cancel()
        this.sound = sound
        // Never during a phone call, ringing included: the person's call is theirs.
        if (inCall(context)) {
            com.matthias.valet.Logs.status(TAG, "not listening: a phone call is on")
            listener.onError(IN_CALL, CALL_LINE)
            return
        }
        // The start sound plays when the mic is really open ([callbacks]' onReadyForSpeech), never
        // before: cold, the Google recogniser opened the mic 1.7 s after a sound played first, and a
        // person who spoke at the sound lost their first words (seen on a Samsung). The recogniser may hear the 130
        // ms sound; an
        // early end it causes is listened past ([SpeechChoice.listenOn]).
        this.keepOpenMs = keepOpenMs
        held = false; stopped = false; cued = false; openedAt = 0L; kept = ""; restarts = 0; tailWaits = 0
        open(allowDefault, bias)
    }

    /** While the mic is open: a call that starts closes it at once. */
    private val callWatch = object : Runnable {
        override fun run() {
            if (recognizer == null) return
            if (inCall(context)) {
                com.matthias.valet.Logs.status(TAG, "a phone call started: the mic closes")
                recognizer?.cancel()
                finish()
                listener.onError(IN_CALL, CALL_LINE)
                return
            }
            watcher.postDelayed(this, CALL_CHECK_MS)
        }
    }
    private val watcher by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    private fun open(allowDefault: Boolean, bias: List<String>) {
        if (inCall(context)) { listener.onError(IN_CALL, CALL_LINE); return } // it rang during the start sound
        watcher.removeCallbacks(callWatch)
        watcher.postDelayed(callWatch, CALL_CHECK_MS)
        // Once the phone's own recogniser couldn't stay offline, ask it online from the start:
        // an offline try first cost each turn about 0.6 s and a second start (Samsung A10s).
        offline = !needsOnline(context)
        this.bias = bias
        this.allowDefault = allowDefault
        wantedLanguage = Locale.getDefault().toLanguageTag()
        recogniser = choice()
        // The check found the on-phone model still downloading, and the phone's speech service is allowed: use it meanwhile.
        if (recogniser == SpeechChoice.Recogniser.ON_DEVICE && allowDefault && serviceWhileFetching) {
            com.matthias.valet.Logs.status(TAG, "speech on the phone is still downloading: the phone's speech service meanwhile")
            recogniser = SpeechChoice.Recogniser.DEFAULT_ASK_FIRST
        }
        // createOnDeviceSpeechRecognizer is marked "Deprecated in API level 10000" (checked on developer.android.com). 10000 is Android's placeholder for a version still in
        // development, so every released Android keeps it. The suggested replacement,
        // createSpeechRecognizer with EXTRA_PREFER_OFFLINE, "may have no effect" and promises
        // nothing about audio staying on the phone, which the on-device listens (spoken yes,
        // follow-ups) rely on. Kept until that version ships with a real on-device route.
        val r = when (recogniser) {
            SpeechChoice.Recogniser.ON_DEVICE -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechChoice.Recogniser.DEFAULT_ASK_FIRST -> if (allowDefault) SpeechRecognizer.createSpeechRecognizer(context) else null
            SpeechChoice.Recogniser.NONE -> null
        }
        if (r == null) {
            listener.onError(NOT_ON_DEVICE, SpeechChoice.whyNotOnDevice(Build.VERSION.SDK_INT, recogniser))
            return
        }
        recognizer = r
        com.matthias.valet.Logs.status(TAG, "listening: recogniser $recogniser, phone language ${Locale.getDefault().toLanguageTag()}")
        r.setRecognitionListener(callbacks)
        speechEndedAt = null
        lastPartial = ""
        listening = true
        val wanted = Locale.getDefault().toLanguageTag()
        // The check before the tap already found the language to listen in: start in it. Asked
        // again at the tap, the recogniser has listed an installed en-US as only downloadable, so
        // an English (Nigeria) phone started in en-NG, failed and then fell back (Pixel 7).
        val known = checkedLanguage?.takeIf { it.first == wanted }?.second
        if (recogniser == SpeechChoice.Recogniser.ON_DEVICE && known != null) {
            language = known
            com.matthias.valet.Logs.status(TAG, "listening in $language, as the check before the tap found")
            r.startListening(intent(known, bias))
        } else if (recogniser == SpeechChoice.Recogniser.ON_DEVICE && Build.VERSION.SDK_INT >= 33) {
            // Android 13+: which languages are on the phone, so a missing one is downloaded
            // (or reported) instead of failing silently.
            r.checkRecognitionSupport(intent(wanted, bias), context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    lastSupport = describe(support)
                    if (recognizer !== r) return // cancelled meanwhile
                    language = SpeechChoice.language(wanted, support.installedOnDeviceLanguages)
                    com.matthias.valet.Logs.status(TAG, "listening in $language; ${describe(support)}")
                    val installed = support.installedOnDeviceLanguages.any { it.equals(language, ignoreCase = true) }
                    if (!installed && support.supportedOnDeviceLanguages.any { it.equals(language, ignoreCase = true) }) {
                        r.triggerModelDownload(intent(language, bias))
                        finish()
                        listener.onError(SpeechChoice.ERROR_LANGUAGE_UNAVAILABLE, "Android is downloading the speech model for $language. Try again in a few minutes.")
                        return
                    }
                    if (recognizer === r) begin(language)
                }
                override fun onError(error: Int) { if (recognizer === r) begin(wanted) }
                private fun begin(lang: String) {
                    // Erased before it could be heard (the screen went off): never the open mic instead, unannounced.
                    if (sound?.closed == true) { finish(); listener.onError(SpeechRecognizer.ERROR_NO_MATCH, SpeechChoice.message(SpeechRecognizer.ERROR_NO_MATCH)) }
                    else r.startListening(intent(lang, bias))
                }
            })
        } else {
            language = wanted
            r.startListening(intent(wanted, bias))
        }
    }

    /**
     * Whether voice can work, before the person taps ([SpeechChoice.check]): on Android 13+ the
     * on-device recogniser says which languages it has, and a missing one that it can download is
     * asked for now. [allowDefault]: the person agreed to the phone's own recogniser. Logged, so a
     * tester can see which path ran.
     */
    /** The last check found the on-phone model downloading, with the phone's speech service allowed ([SpeechChoice.Check.fetch]). */
    private var serviceWhileFetching = false

    fun check(allowDefault: Boolean, onResult: (SpeechChoice.Check) -> Unit) {
        val choice = choice()
        val wanted = Locale.getDefault().toLanguageTag()
        val available = SpeechRecognizer.isRecognitionAvailable(context)
        fun done(c: SpeechChoice.Check, support: String?) {
            if (support != null) lastSupport = support
            com.matthias.valet.Logs.status(TAG, "voice check: recogniser $choice, phone language $wanted, ${support ?: "languages unknown"} -> ${c.ready} in ${c.language}")
            onResult(c)
        }
        if (choice != SpeechChoice.Recogniser.ON_DEVICE || Build.VERSION.SDK_INT < 33) {
            done(SpeechChoice.check(choice, wanted, null, null, null, allowDefault, available), null)
            return
        }
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        r.checkRecognitionSupport(intent(wanted, emptyList()), context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) {
                val c = SpeechChoice.check(choice, wanted, support.installedOnDeviceLanguages, support.supportedOnDeviceLanguages,
                    support.pendingOnDeviceLanguages, allowDefault, available)
                checkedLanguage = SpeechChoice.startLanguage(c)?.let { wanted to it }
                serviceWhileFetching = c.fetch != null
                val fetch = c.fetch ?: c.language.takeIf { c.ready == SpeechChoice.Ready.DOWNLOADING }
                if (fetch != null && support.pendingOnDeviceLanguages.none { it.equals(fetch, ignoreCase = true) }) {
                    runCatching { r.triggerModelDownload(intent(fetch, emptyList())) }
                }
                r.destroy()
                done(c, describe(support))
            }
            override fun onError(error: Int) {
                r.destroy()
                done(SpeechChoice.check(choice, wanted, null, null, null, allowDefault, available), "support check failed ($error)")
            }
        })
    }

    /** Stops listening and recognises what was said so far (the bubble let go). */
    fun stop() { stopped = true; held = false; recognizer?.stopListening() }

    /** The recogniser gave no final result in time: the words so far are the request, or nothing was heard. */
    fun giveUp() {
        if (recognizer == null) return
        recognizer?.cancel()
        deliver(SpeechChoice.joinHeard(kept, lastPartial), SystemClock.elapsedRealtime())
    }

    /** Drops the session with no result. */
    fun cancel() {
        held = false
        recognizer?.cancel()
        finish()
    }

    fun destroy() = cancel()

    private fun finish() {
        watcher.removeCallbacks(callWatch)
        watcher.removeCallbacks(tailEnd)
        listening = false
        Mic.quiet()
        recognizer?.destroy()
        recognizer = null
    }

    private fun intent(lang: String, bias: List<String>) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        val from = sound?.takeIf { !it.ended && !it.closed } // ended: a listen for the rest of the sentence uses the mic
        if (from != null && Build.VERSION.SDK_INT >= 33 && recogniser == SpeechChoice.Recogniser.ON_DEVICE) {
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, from.source)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, WakeWord.RATE)
        }
        // The name the assistant answers to comes first, so "Felix" isn't written "Phelix" (Android 13+;
        // older phones skip biasing, and a recogniser that ignores it just hears as before).
        if (Build.VERSION.SDK_INT >= 33) {
            val words = (listOf(VoiceName.current(context)) + bias).distinct()
            putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words.take(MAX_BIAS)))
        }
    }

    /** Whether this end of the recogniser's listen is listened past ([SpeechChoice.listenOn]). */
    private fun listenOn(words: Boolean): Boolean {
        if (stopped || recognizer == null) return false
        if (sound != null && !words) return false // one breath, and nothing in it: the usual listen, with its start sound
        val since = if (openedAt == 0L) -1L else SystemClock.elapsedRealtime() - openedAt
        return SpeechChoice.listenOn(held, words, since, keepOpenMs, restarts)
    }

    /** Listens on, on the same recogniser and with no second start sound. */
    private fun listenAgain(why: String) {
        val r = recognizer ?: return
        restarts++
        lastPartial = ""
        speechEndedAt = null
        com.matthias.valet.Logs.status(TAG, "listening on after $why (held $held, part ${restarts + 1}), no second start sound")
        watcher.post {
            if (recognizer !== r) return@post
            runCatching { r.startListening(intent(language, bias)) }
                .onFailure { deliver(kept, SystemClock.elapsedRealtime()) }
        }
    }

    /** The listen is over: [text] is the request, or nothing was heard. */
    private fun deliver(text: String, at: Long) {
        val heard = Heard(text.trim(), speechEndedAt, at, recogniser, language)
        finish()
        if (heard.text.isEmpty()) listener.onError(SpeechRecognizer.ERROR_NO_MATCH, SpeechChoice.message(SpeechRecognizer.ERROR_NO_MATCH))
        else {
            // The short falling sound: heard, and on to thinking; the mic is closed by now.
            Earcons.play(context, Earcons.Kind.THINKING)
            listener.onFinal(heard)
        }
    }

    private val callbacks = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            // The mic is open: now the start sound, once per listen (not again when it listens on).
            if (!cued) {
                cued = true
                openedAt = SystemClock.elapsedRealtime()
                // How long after Saidia's last line the mic opened: an answer said sooner is lost.
                val after = openedAt - Voice.lastLineEndedAt
                com.matthias.valet.Logs.status(TAG, (if (sound == null) "mic open: the start sound" else "ready: the sound said with the name, no start sound") + if (Voice.lastLineEndedAt > 0 && after in 0..QUESTION_GAP_MS) " ($after ms after Saidia's last line)" else "")
                if (sound == null) Earcons.play(context, Earcons.Kind.LISTENING)
            }
            listener.onListening()
        }
        override fun onBeginningOfSpeech() { listener.onSpeechStart() }
        override fun onRmsChanged(rmsdB: Float) { Mic.heard(rmsdB) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { speechEndedAt = SystemClock.elapsedRealtime(); Mic.quiet(); listener.onSpeechEnd() }
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val text = first(partialResults) ?: return
            if (text.isBlank() || text == lastPartial) return
            lastPartial = text
            listener.onPartial(SpeechChoice.joinHeard(kept, text))
        }

        override fun onResults(results: Bundle?) {
            val at = SystemClock.elapsedRealtime()
            // Some recognisers end with an empty final result after good partials: keep the partial.
            val text = first(results)?.takeIf { it.isNotBlank() } ?: lastPartial
            watcher.removeCallbacks(tailEnd)
            if (listenOn(text.isNotBlank())) { kept = SpeechChoice.joinHeard(kept, text); listenAgain("results"); return }
            // A pause mid-sentence ("Can you play my"): listen on a moment for the rest, silently. The words aren't logged.
            val joined = SpeechChoice.joinHeard(kept, text)
            if (!stopped && text.isNotBlank() && tailWaits < SpeechChoice.MAX_TAIL_WAITS && restarts < SpeechChoice.MAX_RESTARTS &&
                    SpeechChoice.soundsUnfinished(joined)) {
                tailWaits++
                kept = joined
                listenAgain("an unfinished sentence")
                watcher.postDelayed(tailEnd, SpeechChoice.TAIL_MS)
                return
            }
            deliver(SpeechChoice.joinHeard(kept, text), at)
        }

        override fun onError(error: Int) {
            // Let go while it was between parts: what was said so far is the request.
            if (stopped && SpeechChoice.joinHeard(kept, lastPartial).isNotEmpty()) {
                deliver(SpeechChoice.joinHeard(kept, lastPartial), SystemClock.elapsedRealtime()); return
            }
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                if (listenOn(lastPartial.isNotBlank())) { kept = SpeechChoice.joinHeard(kept, lastPartial); listenAgain("error $error"); return }
                if (kept.isNotEmpty()) { deliver(SpeechChoice.joinHeard(kept, lastPartial), SystemClock.elapsedRealtime()); return }
            }
            if (SpeechChoice.retryOnline(recogniser, offline, error)) {
                offline = false
                defaultNeedsOnline = true
                context.getSharedPreferences("voice", Context.MODE_PRIVATE).edit()
                    .putString(KEY_NEEDS_ONLINE, "$wantedLanguage|${System.currentTimeMillis()}").apply()
                com.matthias.valet.Logs.status(TAG, "the phone's recogniser can't stay offline here (error $error): online from now on")
                recognizer?.let { it.startListening(intent(language, bias)); return }
            }
            val available = SpeechRecognizer.isRecognitionAvailable(context)
            when (SpeechChoice.fallback(recogniser, error, language, allowDefault, available)) {
                SpeechChoice.Fallback.TRY_EN_US -> {
                    com.matthias.valet.Logs.status(TAG, "$language not on the phone (error $error): trying en-US on the phone")
                    language = "en-US"
                    recognizer?.let { it.startListening(intent(language, bias)); return }
                }
                SpeechChoice.Fallback.PHONE_SERVICE -> {
                    com.matthias.valet.Logs.status(TAG, "$language not on the phone (error $error): the phone's speech service, as agreed")
                    recognizer?.destroy()
                    val r = SpeechRecognizer.createSpeechRecognizer(context)
                    recognizer = r
                    recogniser = SpeechChoice.Recogniser.DEFAULT_ASK_FIRST
                    language = wantedLanguage
                    offline = !needsOnline(context) // offline first, unless it already couldn't ([SpeechChoice.retryOnline])
                    r.setRecognitionListener(this)
                    r.startListening(intent(language, bias))
                    return
                }
                SpeechChoice.Fallback.ASK_FOR_PHONE_SERVICE -> {
                    com.matthias.valet.Logs.status(TAG, "$language not on the phone (error $error): asking about the phone's speech service")
                    finish()
                    listener.onError(NEEDS_PHONE_SERVICE, SpeechChoice.askPhoneService(wantedLanguage))
                    return
                }
                SpeechChoice.Fallback.NONE -> {}
            }
            finish()
            listener.onError(error, SpeechChoice.message(error))
        }
    }

    private fun first(b: Bundle?): String? = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    companion object {
        /**
         * Starts the phone's speech service ahead of the tap, where the mic is offered (first run's
         * voice screens, Home), so the first listen doesn't wait for it: cold, the Google recogniser
         * took 1.7 s from the tap to an open mic, warm 0.1-0.2 s (Samsung A10s). Only for the phone's own recogniser, and only once the person agreed to it
         * ([allowDefault]): it binds to the service SpeechRecognizer would use, as SpeechRecognizer
         * does, and no audio is taken. Let go after [WARM_MS]; each call keeps it that long again.
         * On Android 13+ the on-device recogniser is woken by [check] instead.
         */
        fun warm(context: Context, allowDefault: Boolean) {
            if (!allowDefault || choiceFor(context) != SpeechChoice.Recogniser.DEFAULT_ASK_FIRST) return
            val app = context.applicationContext
            warmHandler.removeCallbacks(letGo)
            warmHandler.postDelayed(letGo, WARM_MS)
            if (warmLink != null) return
            val service = android.provider.Settings.Secure.getString(app.contentResolver, "voice_recognition_service")
                ?.let { android.content.ComponentName.unflattenFromString(it) }
                ?: runCatching { app.packageManager.queryIntentServices(Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0) }
                    .getOrNull()?.firstOrNull()?.serviceInfo?.let { android.content.ComponentName(it.packageName, it.name) }
                ?: return
            val link = object : android.content.ServiceConnection {
                override fun onServiceConnected(name: android.content.ComponentName?, binder: android.os.IBinder?) {
                    com.matthias.valet.Logs.status(TAG, "speech service warm: ${name?.flattenToShortString()}")
                }
                override fun onServiceDisconnected(name: android.content.ComponentName?) {}
            }
            val bound = runCatching {
                app.bindService(Intent(android.speech.RecognitionService.SERVICE_INTERFACE).setComponent(service), link, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            com.matthias.valet.Logs.status(TAG, "warming the speech service ${service.flattenToShortString()}: ${if (bound) "bound" else "couldn't bind"}")
            if (bound) { warmLink = link; warmApp = app } else runCatching { app.unbindService(link) }
        }

        private var warmLink: android.content.ServiceConnection? = null
        private var warmApp: Context? = null
        private val warmHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
        /**
         * The on-device recogniser's warm-up, for a listen that follows a spoken question ([Voice.sayThen]):
         * a recogniser is created and asked which languages it has, so its service is running and the
         * listen starts in a known language with no second ask. No audio is taken; it's let go after
         * [WARM_ON_DEVICE_MS]. A Xiaomi tablet listens on the phone (its run log), so
         * [warm], which is for the phone's speech service, didn't help there.
         */
        fun warmOnDevice(context: Context) {
            if (Build.VERSION.SDK_INT < 33 || choiceFor(context) != SpeechChoice.Recogniser.ON_DEVICE) return
            val app = context.applicationContext
            warmHandler.post {
                warmHandler.removeCallbacks(dropOnDevice)
                warmHandler.postDelayed(dropOnDevice, WARM_ON_DEVICE_MS)
                if (warmRecogniser != null) return@post
                val r = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(app) }.getOrNull() ?: return@post
                warmRecogniser = r
                val wanted = Locale.getDefault().toLanguageTag()
                val asked = SystemClock.elapsedRealtime()
                runCatching {
                    r.checkRecognitionSupport(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, wanted), app.mainExecutor, object : RecognitionSupportCallback {
                        override fun onSupportResult(support: RecognitionSupport) {
                            val c = SpeechChoice.check(SpeechChoice.Recogniser.ON_DEVICE, wanted, support.installedOnDeviceLanguages,
                                support.supportedOnDeviceLanguages, support.pendingOnDeviceLanguages,
                                PhoneSpeech.allowed(app), SpeechRecognizer.isRecognitionAvailable(app))
                            SpeechChoice.startLanguage(c)?.let { checkedLanguage = wanted to it }
                            com.matthias.valet.Logs.status(TAG, "on-device speech warm in ${SystemClock.elapsedRealtime() - asked} ms -> ${c.ready} in ${c.language}")
                        }
                        override fun onError(error: Int) { com.matthias.valet.Logs.status(TAG, "on-device speech warm-up: support check failed ($error)") }
                    })
                }.onFailure { dropOnDevice.run() }
            }
        }
        private var warmRecogniser: SpeechRecognizer? = null
        private val dropOnDevice = Runnable { warmRecogniser?.let { runCatching { it.destroy() } }; warmRecogniser = null }
        /**
         * A listen this soon after Saidia's last line followed it (a question); later ones followed a
         * wake or a tap, and the time since the line means nothing for them (a Xiaomi tablet).
         */
        private const val QUESTION_GAP_MS = 4_000L
        /** Long enough for a question to be said and answered. */
        const val WARM_ON_DEVICE_MS = 20_000L

        private val letGo = Runnable {
            val link = warmLink ?: return@Runnable
            runCatching { warmApp?.unbindService(link) }
            warmLink = null
            com.matthias.valet.Logs.status(TAG, "speech service let go")
        }
        /** How long the speech service is kept warm after the screen that offers the mic asked. */
        const val WARM_MS = 2 * 60_000L

        /** The error code [Listener.onError] gets when there's no on-device recogniser (or none at all). */
        const val NOT_ON_DEVICE = -1
        private const val TAG = "ValetSpeech"

        /** The error code when the on-device recogniser can't do the phone's language and the phone's own one needs the person's OK. */
        const val NEEDS_PHONE_SERVICE = -2

        /** The error code when a phone call is on (or starts), so Valet won't listen. */
        const val IN_CALL = -3
        
        const val CALL_LINE = "Saidia doesn't listen during a phone call."
        private const val CALL_CHECK_MS = 400L

        /** A call is ringing or on, by the phone's audio mode (no permission needed). */
        fun inCall(context: Context): Boolean =
            inCallMode(context.getSystemService(android.media.AudioManager::class.java)?.mode ?: android.media.AudioManager.MODE_NORMAL)

        /** Ringing, in a call, a voice or video call app, or call screening. */
        fun inCallMode(mode: Int): Boolean = mode == android.media.AudioManager.MODE_IN_CALL ||
            mode == android.media.AudioManager.MODE_IN_COMMUNICATION || mode == android.media.AudioManager.MODE_RINGTONE ||
            mode == 4 /* MODE_CALL_SCREENING, Android 11 */ || mode == 5 /* MODE_CALL_REDIRECT, Android 14 */ ||
            mode == 6 /* MODE_COMMUNICATION_REDIRECT, Android 14 */
        private const val MAX_BIAS = 100

        /** Android 13+: what the on-device recogniser said about languages, for the device check ("installed: en-US"). */
        @Volatile var lastSupport: String? = null
        /** The phone's language and the one the last check found to listen in, on the phone ([SpeechChoice.startLanguage]). */
        @Volatile private var checkedLanguage: Pair<String, String>? = null
        /** The phone's own recogniser failed offline once in this run of Valet: ask it online from the start. */
        @Volatile private var defaultNeedsOnline = false
            private set

        /**
         * The phone's recogniser needs online: found in this run of Valet, or remembered from an
         * earlier one for this language, so the first turn after a restart doesn't try offline
         * first (about 0.6 s and a second start on the Samsung A10s).
         */
        private const val KEY_NEEDS_ONLINE = "default_needs_online"
        private fun needsOnline(context: Context): Boolean = defaultNeedsOnline || SpeechChoice.stillNeedsOnline(
            context.getSharedPreferences("voice", Context.MODE_PRIVATE).getString(KEY_NEEDS_ONLINE, null),
            Locale.getDefault().toLanguageTag(), System.currentTimeMillis()).also { if (it) defaultNeedsOnline = true }

        fun choiceFor(context: Context): SpeechChoice.Recogniser = SpeechChoice.choose(
            Build.VERSION.SDK_INT,
            Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context),
            SpeechRecognizer.isRecognitionAvailable(context),
        )

        private fun describe(s: RecognitionSupport): String =
            "on the phone: ${s.installedOnDeviceLanguages.joinToString().ifEmpty { "none" }}; " +
                "can download: ${s.supportedOnDeviceLanguages.joinToString().ifEmpty { "none" }}; " +
                "downloading: ${s.pendingOnDeviceLanguages.joinToString().ifEmpty { "none" }}; " +
                "online only: ${s.onlineLanguages.joinToString().ifEmpty { "none" }}"
    }
}
