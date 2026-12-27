// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.accessibility.AccessibilityManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Valet's voice (PRD "Voice out"): short spoken updates through Android's own TextToSpeech,
 * and a Silent setting that turns all speech off (the screen still shows everything).
 *
 * Two ways in:
 * - [say]: Valet's own short lines ([VoiceLines]). Never message text.
 * - [readBack]: the approval read-back of a message (agent C's approval card): private text,
 *   so it is spoken only when the phone is unlocked, and never in Silent.
 * - [readAnswer]: a model's answer, once [ReadAloud] allows it or the person asked for it.
 *
 * The engine is started once ([warmUp], when the app opens), so the first "Done" isn't late
 * by the engine's start-up.
 */
object Voice {

    /**
     * Valet's voice is sounding now (for the mic and the bubble's "Speaking" movement). Set from
     * the speech engine's own start and end, on the main thread.
     */
    var speakingNow by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** An answer is being said ([readAnswer]), not one of Saidia's other lines: the answer card's "Answering". */
    var answering by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** The line Valet is saying, shown under the mic while it speaks (only what it says aloud anyway). */
    var saying by androidx.compose.runtime.mutableStateOf("")
        private set
    private val mainThread = android.os.Handler(android.os.Looper.getMainLooper())
    private fun speakingIs(on: Boolean) {
        mainThread.post {
            val id = speaking
            speakingNow = on && id != null
            answering = speakingNow && Utterance.isAnswer(id)
        }
    }

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    /** A line asked for before the engine was ready: said as soon as it is. */
    @Volatile private var waiting: String? = null

    private const val PREFS = "voice"
    private const val KEY_SILENT = "silent"
    private const val KEY_READ = "read_answers"
    private const val KEY_STYLE = "answers_style"
    private const val KEY_CONVERSATION = "conversation"
    private val AFTER = ConcurrentHashMap<String, () -> Unit>()
    /** [askThen]'s follow-ups: run when said, on an engine error, or after the line that cut them off. */
    private val ANYWAY = ConcurrentHashMap<String, () -> Unit>()

    /** The setting "Read private answers aloud" ([ReadAloud.Choice]); Ask first unless changed. */
    fun readChoice(context: Context): ReadAloud.Choice =
        ReadAloud.Choice.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_READ, null))

    /** How answers are read ([ReadAloud.Style]): Ask first unless a developer chose Natural in Advanced. */
    fun answerStyle(context: Context): ReadAloud.Style =
        ReadAloud.Style.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STYLE, null))

    fun setAnswerStyle(context: Context, style: ReadAloud.Style) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STYLE, style.key).apply()
    }

    fun setReadChoice(context: Context, choice: ReadAloud.Choice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_READ, choice.key).apply()
    }

    /** Conversation mode ([Conversation]): after a spoken task, listen again for a follow-up. Off unless turned on. */
    fun conversationOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CONVERSATION, false)

    fun setConversationOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CONVERSATION, on).apply()
    }

    fun isSilent(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SILENT, false)

    /**
     * Valet doesn't speak now: spoken updates off, unless the request was spoken
     * ([VoiceApproval.muted]: "when you speak it should speak back").
     */
    fun quiet(context: Context): Boolean = VoiceApproval.muted(isSilent(context), VoiceTurns.spokenTask)

    fun setSilent(context: Context, silent: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SILENT, silent).apply()
        if (silent) stop()
    }

    /** Starts the speech engine if it isn't started (no sound). */
    @Synchronized
    fun warmUp(context: Context) {
        if (tts != null) return
        val app = context.applicationContext
        tts = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.setAudioAttributes(ATTRIBUTES)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { speakingIs(true) }
                    override fun onDone(id: String?) {
                        lastLineEndedAt = android.os.SystemClock.elapsedRealtime()
                        id?.let { AFTER.remove(it)?.invoke(); ANYWAY.remove(it)?.invoke() }; ended(id, said = true)
                    }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) {
                        val anyway = id?.let { AFTER.remove(it); ANYWAY.remove(it) }
                        ended(id, said = true)
                        anyway?.invoke()
                    }
                    override fun onStop(id: String?, interrupted: Boolean) {
                        val anyway = id?.let { AFTER.remove(it); ANYWAY.remove(it) }
                        ended(id, said = false)
                        // Cut off by another of Valet's lines, not by [stop]: after that line instead.
                        anyway?.let { whenQuiet(it) }
                    }
                })
                waiting?.let { speak(it) }
            }
            waiting = null
        }
    }

    /** One of Valet's own short updates ("Opened WhatsApp", "Done"); nothing in Silent. */
    fun say(context: Context, line: String) {
        if (quiet(context) || line.isBlank()) return
        warmUp(context)
        val said = com.matthias.valet.data.ClockWords.spoken(line) // "6:27 pm", whatever the screen shows
        if (ready) speak(said) else waiting = said
    }

    /**
     * Reads a message back for the person's approval (agent C). Private text: false, and
     * nothing said, when Silent is on or the phone is locked; the card on screen still shows it.
     */
    fun readBack(context: Context, text: String): Boolean {
        if (quiet(context) || isLocked(context) || text.isBlank()) return false
        warmUp(context)
        if (!ready) return false // never queued: by the time the engine is up the card may have changed
        speak(text)
        return true
    }

    /**
     * One of Valet's own lines, then [then] once it has been said (on the speech engine's thread),
     * e.g. to open the mic for a yes without hearing Valet's own voice. Nothing, and no [then],
     * in Silent or before the engine is ready.
     */
    /** When Saidia last finished saying a line ([android.os.SystemClock.elapsedRealtime]): for the mic's opening time in the log. */
    @Volatile var lastLineEndedAt = 0L
        private set

    /**
     * A listen follows this line: the phone's speech service starts while the line is said, so the
     * mic opens as it ends. Cold, it took 1.7 s, and an answer given at once ("2", after "SIM 1 or
     * SIM 2?") was lost every time (Redmi). The warm-up on Home has long
     * run out by a question in the middle of a task. Both recognisers: the phone's speech service and
     * the on-device one. No audio is taken by either.
     */
    private fun warmEars(context: Context) = runCatching {
        SpeechInput.warm(context, PhoneSpeech.allowed(context))
        SpeechInput.warmOnDevice(context) // the on-device recogniser, as a Xiaomi tablet uses
    }

    fun sayThen(context: Context, line: String, then: () -> Unit): Boolean =
        speakThen(context, com.matthias.valet.data.ClockWords.spoken(line), then)

    private fun speakThen(context: Context, line: String, then: () -> Unit): Boolean {
        if (quiet(context) || line.isBlank()) return false
        warmUp(context)
        warmEars(context)
        if (!ready) return false // never queued: [then] would come after the moment it was for
        mainThread.post { saying = line }
        val id = "valet-then-${System.nanoTime()}"
        AFTER[id] = then
        speaking = id
        tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, id)
        return true
    }

    /**
     * A question, then [then] (its listen) once it has been said, as [sayThen], but [then] also
     * comes if the speech engine fails on it, or after another of Valet's lines cuts it off: the
     * question is on screen either way. Only [stop] (Stop, a tap on the answer field, Silent)
     * drops it. False, and no [then], in Silent or before the engine is ready (Xiaomi tablet: a cut-off question
     * left the mic closed with nothing in the log).
     */
    fun askThen(context: Context, line: String, then: () -> Unit): Boolean {
        if (quiet(context) || line.isBlank()) return false
        warmUp(context)
        warmEars(context)
        if (!ready) return false
        mainThread.post { saying = line }
        val id = "valet-ask-${System.nanoTime()}"
        ANYWAY[id] = then
        speaking = id
        tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, id)
        return true
    }

    /**
     * Private text said only while the person approves it ([readBack]'s rules), then [then]:
     * the voice approval's question, and the listen for yes after it. False, and no [then], in
     * Silent, on a locked phone, or before the engine is ready.
     */
    fun readBackThen(context: Context, text: String, then: () -> Unit): Boolean {
        if (isLocked(context)) return false
        return speakThen(context, text, then) // word for word: it may be the person's message
    }

    /** The utterance being said, for [whenQuiet]. */
    @Volatile private var speaking: String? = null
    private val QUIET = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /**
     * [then] once Valet has finished speaking (at once if it isn't), on the speech engine's
     * thread or the caller's. Dropped if the speech is cut off by [stop]: Stop means no more turns.
     */
    fun whenQuiet(then: () -> Unit) {
        if (speaking == null || !ready) { then(); return }
        QUIET.add(then)
        if (speaking == null) QUIET.remove(then).let { if (it) then() } // it ended meanwhile
    }

    private fun ended(id: String?, said: Boolean) {
        if (id == null || id != speaking) return
        speaking = null
        speakingIs(false)
        val all = QUIET.toList()
        QUIET.clear()
        if (said) all.forEach { it() }
    }

    /**
     * A model's answer, which may hold someone's message: false, and nothing said, in Silent or
     * on a locked phone. Called only when [ReadAloud] allows it or the person said yes or tapped Read it.
     */
    fun readAnswer(context: Context, text: String): Boolean {
        if (quiet(context) || isLocked(context) || text.isBlank()) return false
        warmUp(context)
        if (!ready) return false
        speak(text, Utterance.ANSWER)
        return true
    }

    /** Stops whatever is being said (Stop, or Silent switched on). */
    fun stop() {
        waiting = null
        AFTER.clear()
        ANYWAY.clear()
        QUIET.clear()
        speaking = null
        speakingIs(false)
        tts?.stop()
    }

    private fun speak(line: String, kind: String = "valet-") {
        mainThread.post { saying = line }
        val id = "$kind${System.nanoTime()}"
        speaking = id
        tts?.speak(line, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    internal val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /**
     * True while nothing private may be said or shown: the lock screen is up, the device is locked,
     * or the screen is off. [KeyguardManager.isDeviceLocked] alone isn't enough: a Smart Lock
     * trusted place keeps it false with nobody holding the phone.
     */
    fun isLocked(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return true
        val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive ?: false
        return keyguard.isKeyguardLocked || keyguard.isDeviceLocked || !screenOn
    }

    /** A screen reader that speaks (TalkBack, or another) is on, other than Valet itself. */
    fun talkBackOn(context: Context): Boolean {
        val a11y = context.getSystemService(AccessibilityManager::class.java) ?: return false
        return a11y.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN)
            .any { it.resolveInfo?.serviceInfo?.packageName != context.packageName }
    }

    /**
     * Valet's voice would play somewhere only the person hears: wired or USB headphones, a
     * hearing aid, or Bluetooth audio. Car Bluetooth counts too (Android can't tell it from
     * earbuds), which is why the setting says "headphones or Bluetooth".
     */
    fun privateRoute(context: Context): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val types = if (Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(ATTRIBUTES).map { it.type }
            else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        return types.any { it in PRIVATE_TYPES }
    }

    private val PRIVATE_TYPES: Set<Int> = buildSet {
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_USB_HEADSET)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
}

/** The speech engine's ids for Saidia's lines: which one is an answer. Plain Kotlin, for the tests. */
internal object Utterance {
    const val ANSWER = "valet-answer-"
    fun isAnswer(id: String?) = id?.startsWith(ANSWER) == true
}
