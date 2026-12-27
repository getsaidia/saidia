// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * "Hey Felix": Saidia listens for its name, on this phone only (with the screen on only, an always-on low
 * notification while on).
 *
 * The mic is read in 80 ms frames (16 kHz mono), each scored by the on-device model ([Scorer])
 * and dropped: no audio is written or logged, and nothing here touches the network. With the
 * person's yes to the line that says so, the last 3 s stay in memory ([OneBreath]). Only
 * once the wake word is heard does the mic go to the normal voice turn ([onHeard]), under its
 * own rules. It runs inside [VoiceSession], the mic service, which Android lets start only while
 * Saidia is in front: the switch ([setEnabled]) is turned on there. Off by default.
 *
 * It pauses with the screen off, in a call, while another app uses the mic, during Saidia's own
 * turn or task, and on battery saver or a low battery ([Pause]).
 */
object WakeWord {

    sealed class State {
        data object Off : State()
        /** Its model is loading ([WakeGuard]): a few seconds after the app opens, a moment otherwise. */
        data object Starting : State()
        data object Listening : State()
        data class Paused(val why: Pause) : State()
        /** The model files aren't on the phone (they stay out of the repository until their licence is signed off). */
        data object NoModel : State()
        /** RECORD_AUDIO isn't granted. */
        data object NoMic : State()
    }

    enum class Pause { ScreenOff, Call, OtherApp, Turn, LowBattery }

    /** Scores one frame of [FRAME] samples: how much it sounds like the end of "Hey Felix", 0 to 1. */
    interface Scorer : AutoCloseable {
        fun score(frame: ShortArray): Float
        /** After a pause: forget the frames before it. */
        fun reset() {}
        /** The model's own threshold (its format note), or null for [WakeDecision]'s default. */
        val threshold: Float? get() = null
        /** The mic source the model's note asks for (WakePipeline.Format.audioSource). */
        val audioSource: String get() = "voice_recognition"
        /** The trigger rule: the model's note, else [WakeDecision]'s defaults. */
        fun decision(): WakeDecision = threshold?.let { WakeDecision(threshold = it) } ?: WakeDecision()
    }

    /** Debug builds: set by the test hook (WAKE_RECORD) for a few seconds; never in release use. */
    @Volatile var debugCapture: ((ShortArray) -> Unit)? = null

    /** Test build only: a saved take is playing, so nothing may wake Saidia. */
    @Volatile var testHold = false

    /**
     * Test build only (debug.TestTake): copies what this listener hears, frame by frame, while it runs
     * exactly as it does for "Hey Felix". Meanwhile it goes on where it would pause (screen off, another
     * app's mic, low battery) and a hit wakes nothing. All called on the listener's thread, so be quick.
     */
    interface TestTake {
        /** The mic as the listener opened it. */
        fun mic(record: AudioRecord)
        /** About once a second, with why the listener would have paused; false to stop hearing (a call). */
        fun check(record: AudioRecord?, wouldPause: Pause?): Boolean
        /** One frame, before the model's gain; [hit]: Saidia would have woken here. */
        fun frame(frame: ShortArray, score: Float, hit: Boolean)
        /** The listener itself stopped. Any thread. */
        fun ended(why: String)
        /** The notification's Stop. */
        fun stop()
    }

    /** Test build only: the model the listener has loaded now, which a file pushed since doesn't change. */
    @Volatile var loaded: Scorer? = null
        private set

    @Volatile var take: TestTake? = null
        private set

    /** From Saidia's own screen, as [setEnabled]. With the switch off, the listener runs for the take only. */
    fun startTake(context: Context, t: TestTake): Boolean {
        val app = context.applicationContext
        if (take != null) return false
        take = t
        if (VoiceSession.running) { attach(app); VoiceSession.refresh(app) } else VoiceSession.start(app)
        return true
    }

    /** On the main thread. The listener goes back to what the switch says. */
    fun endTake(context: Context, t: TestTake) {
        val app = context.applicationContext
        if (take !== t) return
        take = null
        if (enabled(app)) { VoiceSession.refresh(app); return }
        detach()
        if (!VoiceTurns.active && !VoiceTurns.listening && !com.matthias.valet.brain.Tasks.running) VoiceSession.stop(app)
        else VoiceSession.refresh(app)
    }

    const val RATE = 16_000
    const val FRAME = 1_280 // 80 ms
    private const val TAG = "ValetWake"
    private const val PREFS = "wake_word"
    private const val KEY_ON = "on"
    /** Below this, not charging, it pauses. */
    private const val LOW_BATTERY = 15
    private const val CHECK_MS = 1_000L

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> get() = _state

    /** What the wake word does once heard; on the main thread. */
    @Volatile var onHeard: ((SoundFeed?, WakeSureness) -> Unit)? = null

    /** Makes the [Scorer] from the model files in [modelDir] ([WakeOnnx]), or null if they aren't there. */
    @Volatile var scorerFactory: (modelDir: File) -> Scorer? = { WakeOnnx.from(it) }

    /** Where the model files go: the app's own folder (adb pushes them for tests). */
    fun modelDir(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "wake")

    fun guard(context: Context) = WakeGuard(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    /** The last try to load the wake library killed the app: "Hey Felix" goes off. True if so. */
    fun recover(context: Context): Boolean {
        val off = guard(context).recover(KEY_ON)
        if (off) { com.matthias.valet.Logs.status(TAG, "wake word off: the app died loading its library last time"); _state.value = State.Off }
        return off
    }

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    /** The switch: only while Saidia's screen is in front, when Android lets the mic service start. */
    fun setEnabled(context: Context, on: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        if (on) {
            if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                _state.value = State.NoMic
                return
            }
            if (VoiceSession.running) attach(app) else VoiceSession.start(app) // its onStartCommand attaches
        } else {
            detach()
            _state.value = State.Off
            if (!VoiceTurns.active && !VoiceTurns.listening) VoiceSession.stop(app) else VoiceSession.refresh(app)
        }
    }

    /** After the turn [onHeard] started: listen again (it also does once Saidia is idle). */
    fun resume() { handedOff = false }

    /** When the wake word last handed off; it listens again by itself once Saidia has been idle a while after. */
    @Volatile private var handedOffAt = 0L
    private const val SETTLE_MS = 5_000L

    // ----- the listener, run by VoiceSession -----

    @Volatile private var thread: Thread? = null
    @Volatile private var handedOff = false
    private val main = Handler(Looper.getMainLooper())

    /** Whether the listener runs, paused or not. One that died by itself doesn't count, so it can start again. */
    val alive get() = thread?.isAlive == true

    /**
     * Its switch is on but nothing listens: an update, a restart or the phone ended Saidia's process, and
     * the listener with it (on in Settings, not listening after an update).
     * [inFront] false: with Saidia not on screen, where Android may refuse the mic; then it stays off
     * until Saidia is next opened.
     */
    fun restart(context: Context, inFront: Boolean) {
        val app = context.applicationContext
        com.matthias.valet.Logs.status(TAG, "wake word on but not running: starting it (${if (inFront) "Saidia opened" else "in the background"})")
        if (VoiceSession.running) attach(app) else VoiceSession.start(app, inFront)
    }

    /** Called by [VoiceSession] once it's up as the mic service, and by [setEnabled]. */
    fun attach(context: Context) {
        val app = context.applicationContext
        // A test take runs whatever the switch and the name are: it records what Felix's model hears.
        if (recover(app)) { take?.ended("the wake library couldn't start"); VoiceSession.stop(app); return }
        if (take == null && !WakeWordSetting.canHear(app)) return
        if (alive || (take == null && (!enabled(app) || !WakeWordSetting.hasModel(VoiceName.current(app))))) return
        if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.value = State.NoMic
            return
        }
        _state.value = State.Starting
        thread = Thread({ load(app)?.let { loop(app, it) } }, "wake-word").apply { isDaemon = true; start() }
    }

    private val loadLock = Any()

    /**
     * On the listener's own thread, never the app's: copies the model if needed, loads the library and
     * runs one silent frame, all under [WakeGuard]'s marker. Null: no model here, or turned off meanwhile.
     */
    private fun load(app: Context): Scorer? {
        try {
            Thread.sleep(WakeGuard.waitMs(SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()))
        } catch (e: InterruptedException) { return null }
        val me = Thread.currentThread()
        synchronized(loadLock) {
            if (thread !== me) return null
            val guard = guard(app)
            guard.loading()
            val scorer = runCatching {
                scorerFactory(WakeAssets.dir(app, modelDir(app)))?.also { it.score(ShortArray(FRAME)); it.reset() }
            }.getOrNull()
            guard.done()
            if (thread !== me) { scorer?.let { runCatching { it.close() } }; return null }
            if (scorer == null) { thread = null; _state.value = State.NoModel; main.post { VoiceSession.refresh(app) }; take?.ended("no wake model"); return null }
            loaded = scorer
            return scorer
        }
    }

    /** Called by [VoiceSession] as it ends, and when the switch goes off. */
    fun detach() {
        thread?.interrupt()
        thread = null
        take?.ended("the listener was turned off")
        if (_state.value !is State.Off) _state.value = State.Off
    }

    /** Whether Saidia is itself listening, speaking or working: the wake word waits. */
    private fun busy(): Boolean {
        if (testHold) return true
        val saidia = VoiceTurns.active || VoiceTurns.listening || Voice.speakingNow || com.matthias.valet.brain.Tasks.running
        // The turn it started is over (or never began): listen again without waiting for resume().
        if (handedOff && !saidia && SystemClock.elapsedRealtime() - handedOffAt > SETTLE_MS) handedOff = false
        return handedOff || saidia
    }

    private fun loop(app: Context, scorer: Scorer) {
        val decision = scorer.decision()
        // Debug builds: the top score and the mic's loudest sample in each 2 s, for tuning on a real phone.
        // Numbers only, never the sound (logs are numbers only).
        val tuning = com.matthias.valet.BuildConfig.DEBUG
        var peak = 0f
        var peakSince = SystemClock.elapsedRealtime()
        var loudest = 0
        var peakTold = 0L
        var record: AudioRecord? = null
        var heardCount = 0
        val frame = ShortArray(FRAME)
        // The last 3 s in memory, only where they can be used and the person agreed to it.
        // Looked at again each time the mic opens, so a yes, or a recogniser that works after all, counts at once.
        val ring = OneBreath()
        var holds = false
        var toldWhy: String? = null
        val fresh = WakeFresh(scorer, decision, ring)
        var feed: SoundFeed? = null
        var waiting = false // the name was heard; whether they're still talking isn't known yet
        // The held sound goes the moment the screen does, not at the next check.
        val screenOff = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { screenWentOff = true; ring.drop(); feed?.close() }
        }
        screenWentOff = false
        app.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        fun handOff(sound: SoundFeed?, score: Float) {
            handedOff = true
            handedOffAt = SystemClock.elapsedRealtime()
            heardCount++
            _state.value = State.Paused(Pause.Turn)
            com.matthias.valet.Logs.status(TAG, "heard: $heardCount this session at %.3f%s".format(java.util.Locale.ROOT, score, if (sound != null) ", with the sound" else "")) // a count and a score only, never audio
            val wake = WakeSureness(score, decision.threshold)
            main.post { onHeard?.invoke(sound, wake) ?: run { sound?.close(); resume() } }
        }
        var hitScore = 0f
        try {
            var nextCheck = 0L
            var pause: Pause? = Pause.Turn
            var told: TestTake? = null // the take that knows the open mic
            while (!Thread.currentThread().isInterrupted) {
                val now = SystemClock.elapsedRealtime()
                if (now >= nextCheck || screenWentOff) {
                    screenWentOff = false
                    nextCheck = now + CHECK_MS
                    // Never listening unseen: notifications blocked with Saidia closed turns it off now,
                    // not at the next open (WakeWordSetting.checkIndicator catches that one).
                    if (!WakeWordSetting.indicatorAllowed(app)) {
                        com.matthias.valet.Logs.status(TAG, "wake word off: notifications are off")
                        main.post { WakeWordSetting.offForNotice = true; setEnabled(app, false) } // the switch says why
                        return
                    }
                    pause = pauseNow(app, record)
                    // A test take hears on where the listener would pause, except in a call.
                    take?.let { t -> pause = if (t.check(record, pause)) null else Pause.Call }
                    // While the recogniser gets this mic's sound, its turn isn't a reason to stop; a call or the screen is.
                    if (feed != null && pause != Pause.Call && pause != Pause.ScreenOff) pause = null
                    val next = pause?.let { State.Paused(it) } ?: State.Listening
                    if (next != _state.value && feed == null) { _state.value = next; main.post { VoiceSession.refresh(app) } }
                    if (pause != null) { ring.drop(); feed?.close(); feed = null; waiting = false }
                    if (pause != null && record != null) {
                        record.stop(); record.release(); record = null; fresh.closed(); told = null
                        // The tuning log starts afresh after a pause: else its first line after a turn
                        // reports the score and level from before the wake, seconds late (a Xiaomi tablet).
                        peak = 0f; loudest = 0; peakSince = now
                    }
                }
                if (pause != null) { Thread.sleep(250); continue }
                if (record == null) {
                    record = open(app, scorer.audioSource) ?: run { Thread.sleep(CHECK_MS); null } ?: continue
                    fresh.opened(SystemClock.elapsedRealtime()) // nothing from before, whatever closed the mic
                    val why = oneBreathOff(app)
                    holds = why == null
                    if ((why ?: "on") != toldWhy) { toldWhy = why ?: "on"; com.matthias.valet.Logs.status(TAG, "one breath: " + (why?.let { "off, $it" } ?: "on")) }
                }
                val t = take
                if (t !== told) { // a take began or ended: nothing held crosses it, and its end is checked at once (the screen may be off)
                    told = t; ring.drop(); waiting = false
                    if (t == null) { nextCheck = 0L; continue }
                    t.mic(record)
                }
                var got = 0
                while (got < FRAME) {
                    val n = record.read(frame, got, FRAME - got)
                    if (n <= 0) break
                    got += n
                }
                if (got < FRAME) continue
                // Debug builds only, and only when a tester's hook asks (with the person's yes): a copy
                // of exactly what the scorer gets, for checking the audio chain against the trainer's.
                if (tuning) debugCapture?.invoke(frame)
                if (tuning) for (v in frame) { val a = kotlin.math.abs(v.toInt()); if (a > loudest) loudest = a }
                feed?.let { f ->
                    f.offer(frame)
                    frame.fill(0)
                    if (f.closed || f.ended) { // the turn has its words, or the person has finished: this mic closes, and the wake word waits as after any hit
                        feed = null
                        record?.stop(); record?.release(); record = null
                        fresh.closed()
                        handedOffAt = SystemClock.elapsedRealtime()
                        nextCheck = 0L
                    }
                }
                if (feed != null || record == null) continue
                val score = scorer.score(frame)
                val heard = !waiting && decision.offer(score, now)
                t?.frame(frame, score, heard)
                // During a take, or while one plays, nothing wakes Saidia and nothing is held.
                val hit = heard && t == null && !testHold
                val breath = ring.takeIf { holds }
                val step = if (t == null) breath?.frame(frame, hit) else null
                frame.fill(0) // nothing of the sound stays
                if (tuning) {
                    if (score > peak) peak = score
                    if (now - peakSince >= 2_000L) {
                        // The loudest sample (0 to 32767) says whether the mic hears anything at all.
                        // Near misses, and once a minute otherwise: every 2 s of a quiet room pushed the lines
                        // that mattered out of the phone's log.
                        if (peak >= decision.threshold / 2 || now - peakTold >= 60_000L) {
                            peakTold = now
                            com.matthias.valet.Logs.status(TAG, "wake peak %.3f level %d".format(java.util.Locale.ROOT, peak, loudest))
                        }
                        peak = 0f; loudest = 0; peakSince = now
                    }
                }
                if (hit) hitScore = score
                if (hit && breath != null) waiting = true
                if (breath != null && step == OneBreath.Step.FEED) {
                    waiting = false
                    val floor = breath.floor
                    val soFar = breath.soFar
                    val spokenMs = breath.spokenFrames * 80
                    val held = breath.take()
                    val f = runCatching { SoundFeed(held, floor, WakeSureness(hitScore, decision.threshold), soFar) }.getOrNull()
                    com.matthias.valet.Logs.status(TAG, "one breath: $spokenMs ms of speech up to here, quiet for ${soFar.second * 80} ms, ${held.size * 80} ms passed on") // lengths only
                    if (f != null) { feed = f; handOff(f, hitScore); continue }
                    held.forEach { it.fill(0) }
                }
                if ((hit && breath == null) || step == OneBreath.Step.PLAIN || step == OneBreath.Step.FEED) {
                    waiting = false
                    if (step == OneBreath.Step.PLAIN) com.matthias.valet.Logs.status(TAG, "one breath: quiet after the name (${ring.spokenFrames * 80} ms of speech up to here), the usual listen") // lengths only
                    record?.stop(); record?.release(); record = null
                    fresh.closed()
                    handOff(null, hitScore)
                    nextCheck = 0L // its turn starts: don't open the mic again before looking
                    peak = 0f; loudest = 0; peakSince = SystemClock.elapsedRealtime()
                }
            }
        } catch (e: InterruptedException) {
            // detached
        } catch (e: Exception) {
            com.matthias.valet.Logs.status(TAG, "wake word stopped: ${e.javaClass.simpleName}")
        } finally {
            ring.drop()
            feed?.close()
            frame.fill(0)
            runCatching { app.unregisterReceiver(screenOff) }
            record?.let { runCatching { it.stop() }; it.release() }
            runCatching { scorer.close() }
            if (loaded === scorer) loaded = null
            // Turned off mid-check, this thread may have said Listening after detach said Off, and the
            // switch in Settings shows the state (seen on an emulator).
            if (thread == null) _state.value = State.Off
            // Ended by itself, not by detach: a take must not wait for a listener that's gone.
            else if (thread === Thread.currentThread()) { thread = null; take?.ended("the listener stopped") }
        }
    }

    /** The screen went off since the last check. */
    @Volatile private var screenWentOff = false

    /** Whether this phone's recogniser takes the sound it's given. */
    val support = OneBreathSupport()

    /** Why words said in one breath can't be heard here (for the log), or null: the person's yes, Android 13+, and speech on the phone. */
    private fun oneBreathOff(app: Context): String? = when {
        !WakeWordSetting.ONE_BREATH -> "switched off in this build"
        Build.VERSION.SDK_INT < 33 -> "Android before 13"
        !WakeWordSetting.holdAgreed(app) -> "not agreed to"
        SpeechInput.choiceFor(app) != SpeechChoice.Recogniser.ON_DEVICE -> "no recogniser on the phone"
        support.off -> "the recogniser doesn't take the sound"
        else -> null
    }

    @SuppressLint("MissingPermission") // checked in attach
    private fun open(app: Context, source: String): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val id = sourceId(app, source)
        val r = AudioRecord(id, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 2 * 4))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        r.startRecording()
        // The one actually used: "unprocessed" falls back to the plain mic where the phone lacks it.
        val used = when (id) {
            MediaRecorder.AudioSource.UNPROCESSED -> "unprocessed"
            MediaRecorder.AudioSource.MIC -> "mic"
            else -> "voice_recognition"
        }
        com.matthias.valet.Logs.status(TAG, "wake mic source: $used" + if (used != source) " (asked for $source)" else "")
        return r
    }

    /** "unprocessed" only where the phone says it supports it; anything unknown is the default. */
    fun sourceId(app: Context, source: String): Int = when (source) {
        "mic" -> MediaRecorder.AudioSource.MIC
        "unprocessed" -> if (app.getSystemService(AudioManager::class.java)
                ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
            MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        else -> MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    /** Why it should wait now, or null to listen. [ours]: the recorder open now, not another app's. */
    private fun pauseNow(app: Context, ours: AudioRecord?): Pause? {
        val power = app.getSystemService(PowerManager::class.java)
        if (power?.isInteractive == false) return Pause.ScreenOff
        val audio = app.getSystemService(AudioManager::class.java)
        if (audio?.mode == AudioManager.MODE_IN_CALL || audio?.mode == AudioManager.MODE_IN_COMMUNICATION) return Pause.Call
        if (busy()) return Pause.Turn
        if (Build.VERSION.SDK_INT >= 24) {
            val others = audio?.activeRecordingConfigurations.orEmpty().filter { it.clientAudioSessionId != ours?.audioSessionId }
            if (others.isNotEmpty()) return Pause.OtherApp
            if (Build.VERSION.SDK_INT >= 29 && ours != null &&
                audio?.activeRecordingConfigurations.orEmpty().any { it.clientAudioSessionId == ours.audioSessionId && it.isClientSilenced }) return Pause.OtherApp
        }
        if (power?.isPowerSaveMode == true) return Pause.LowBattery
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        if (level >= 0 && scale > 0 && level * 100 / scale < LOW_BATTERY && !plugged) return Pause.LowBattery
        return null
    }
}
