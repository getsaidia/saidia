// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.debug

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.matthias.valet.BuildConfig
import com.matthias.valet.hands.ValetAccessibilityService
import com.matthias.valet.voice.WakePipeline
import com.matthias.valet.voice.WakeWord
import com.matthias.valet.voice.WakeWordSetting
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * One test take for "Hey Felix" (for one test build only): a copy of what the wake
 * listener itself hears ([WakeWord.TestTake]), in its own mic service and with its own mic settings,
 * for up to 30 minutes, with its scores and the conditions beside it. For testing only: never training,
 * never uploaded; files/test-recordings, copied off over USB. The audio is from before the model's
 * gain, so the gain (noted in the .json) can be put on again exactly. A phone call ends the take.
 *
 * The listener's thread only hands frames over; files are written on this take's own thread, so
 * writing can't make the listener miss sound.
 */
class TestTake private constructor(private val app: Context, name: String, private val note: String) : WakeWord.TestTake {

    /** The answer to [ASK], asked once a take is over. */
    enum class Said(val text: String, val key: String) {
        Yes("Yes", "yes"), No("No", "no"), Some("Yes, but I didn't count", "yes_not_counted");
        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
    }

    data class Now(
        val recording: Boolean = false, val seconds: Double = 0.0, val level: Float = 0f, val catches: Int = 0,
        val listenerWasOn: Boolean = true, val title: String = "", val message: String? = null,
    )

    private class Heard(val pcm: ShortArray, val score: Float, val hit: Boolean)

    private val queue = LinkedBlockingQueue<Heard>()
    @Volatile private var why: String? = null
    @Volatile private var frames = 0L
    @Volatile private var silent = false

    private val dir = dir(app).apply { mkdirs() }
    private val started = LocalDateTime.now()
    private val name = name.ifBlank { "Take ${list(app).size + 1}" }
    private val base = "${started.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}_take_${safeName(this.name)}"
    private val listenerWasOn = WakeWord.enabled(app)
    private val stateBefore = WakeWord.state.value.toString()
    private val mics = JSONArray()
    private val conditions = JSONArray()
    private var lastCondition = ""
    private val lock = Any()

    private fun at() = frames * WakeWord.FRAME / WakeWord.RATE.toDouble()

    // ----- on the listener's thread -----

    override fun mic(record: AudioRecord) {
        val o = JSONObject().put("t", round(at())).put("source", when (record.audioSource) {
            MediaRecorder.AudioSource.MIC -> "mic"
            MediaRecorder.AudioSource.UNPROCESSED -> "unprocessed"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "voice_recognition"
            else -> "source ${record.audioSource}"
        }).put("rate", record.sampleRate).put("channels", record.channelCount).put("buffer_frames", record.bufferSizeInFrames)
        synchronized(lock) { mics.put(o) }
    }

    override fun check(record: AudioRecord?, wouldPause: WakeWord.Pause?): Boolean {
        val mode = app.getSystemService(AudioManager::class.java).mode
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) { end("call"); return false }
        val silenced = Build.VERSION.SDK_INT >= 29 && record?.activeRecordingConfiguration?.isClientSilenced == true
        if (silenced) silent = true
        // Effects the phone itself put on (gain control, noise suppression); the listener asks for none.
        // Android knows them only a moment after the mic opens.
        if (Build.VERSION.SDK_INT >= 29 && record != null) runCatching {
            val c = record.activeRecordingConfiguration
            synchronized(lock) {
                val m = mics.optJSONObject(mics.length() - 1)
                if (c != null && m != null && !m.has("effects")) m.put("effects", JSONArray(c.effects.map { it.name }))
                    .put("device_rate", c.format.sampleRate).put("mic_type", c.audioDevice?.type ?: JSONObject.NULL)
            }
        }
        val o = JSONObject()
            .put("screen_on", app.getSystemService(PowerManager::class.java).isInteractive)
            .put("locked", app.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            // Known only while Saidia's screen access is on.
            .put("front_app", runCatching { ValetAccessibilityService.instance?.frontPackage() }.getOrNull() ?: JSONObject.NULL)
            .put("listener_would_pause", wouldPause?.name ?: JSONObject.NULL)
            .put("mic_silenced", silenced)
        val s = o.toString()
        if (s != lastCondition) { lastCondition = s; synchronized(lock) { conditions.put(o.put("t", round(at()))) } }
        return why == null
    }

    override fun frame(frame: ShortArray, score: Float, hit: Boolean) {
        if (why != null) return
        frames++
        queue.offer(Heard(frame.copyOf(), score, hit))
    }

    override fun ended(why: String) = end(why)
    override fun stop() = end("stopped")

    /** What was heard before it is still written; the empty frame wakes the writer at once. */
    private fun end(reason: String) = synchronized(lock) {
        if (why == null) { why = reason; queue.offer(Heard(ShortArray(0), 0f, false)) }
    }

    /** The next frame, or null at the end; [wait]: the longest quiet before giving up. */
    private fun next(wait: Long): Heard? = queue.poll(wait, TimeUnit.SECONDS)?.takeIf { it.pcm.isNotEmpty() }

    // ----- the take's own thread: files and the screen -----

    @SuppressLint("WakelockTimeout")
    private fun run() {
        val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "saidia:test-take")
        awake.acquire((MAX_S + 120) * 1_000L)
        val message = try { write() } catch (e: Exception) {
            Log.i(TAG, "test take failed: ${e.javaClass.simpleName}")
            "Recording failed: ${e.javaClass.simpleName}"
        }
        end("failed")
        Handler(Looper.getMainLooper()).post {
            WakeWord.endTake(app, this)
            now.value = Now(message = message)
        }
        if (awake.isHeld) awake.release()
    }

    private fun write(): String {
        // The first frame can take a few seconds: the service starts, the model loads, the mic opens.
        var heard = next(START_S)
        if (heard == null) return when {
            why == "call" -> "A take can't start during a call."
            WakeWord.state.value == WakeWord.State.NoModel -> "The Hey Felix model isn't on this device."
            else -> "Nothing came from the microphone, so there is no take."
        }
        // The model the listener is running, not just what's on the disk now.
        val model = Model.now(app) ?: return "The Hey Felix model isn't on this device."
        val format = model.format
        val decision = format.decision()
        val peaks = ScorePeaks(minOf(0.2f, decision.threshold / 2))
        val catches = JSONArray()
        var loudest = 0
        var ended: String? = null
        val clock = SystemClock.elapsedRealtime()
        val wav = WavFile(File(dir, "$base.wav"))
        fun seconds() = wav.samples / WakeWord.RATE.toDouble()
        fun save() {
            val o = JSONObject()
                .put("test_only", true).put("name", name).put("note", note).put("file", "$base.wav")
                .put("started", started.toString()).put("audio_s", round(seconds()))
                // Well above audio_s: some sound was missed.
                .put("clock_s", (SystemClock.elapsedRealtime() - clock) / 1000.0).put("ended", ended ?: JSONObject.NULL)
                .put("audio", "the wake listener's own frames, 16 kHz mono 16-bit, before the model's gain")
                .put("listener_was_on", listenerWasOn).put("listener_state_before", stateBefore)
                .put("loudest", loudest)
                .put("gain", JSONObject().put("on", format.gain).put("target_dbfs", format.gainTargetDbfs.toDouble())
                    .put("max_db", format.gainMaxDb.toDouble()).put("min_snr_db", format.gainMinSnrDb.toDouble()))
                .put("threshold", round(decision.threshold.toDouble())).put("model", model.json())
                .put("catches_s", catches).put("peaks_over", round(peaks.over.toDouble()))
                .put("peaks", JSONArray(peaks.all().map {
                    JSONObject().put("t", round(it.at)).put("score", round(it.score.toDouble())).put("from", round(it.from)).put("to", round(it.to))
                }))
                .put("phone", JSONObject().put("maker", Build.MANUFACTURER).put("model", Build.MODEL)
                    .put("android", Build.VERSION.RELEASE).put("build", Build.DISPLAY))
                .put("app", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            synchronized(lock) { o.put("mic", JSONArray(mics.toString())).put("conditions", JSONArray(conditions.toString())) }
            saveJson(File(dir, "$base.json"), o)
        }
        try {
            var n = 0
            while (heard != null) {
                wav.write(heard.pcm)
                var top = 0
                for (v in heard.pcm) top = maxOf(top, kotlin.math.abs(v.toInt()))
                heard.pcm.fill(0)
                loudest = maxOf(loudest, top)
                peaks.offer(seconds(), heard.score)
                if (heard.hit) catches.put(round(seconds()))
                if (n % 2 == 0) now.value = Now(true, seconds(), level(top), catches.length(), listenerWasOn, title())
                if (n % 125 == 0) { // every 10 s, so a crash or a flat battery loses little
                    wav.sync(); save()
                    if (dir.usableSpace < MIN_FREE / 4) end("storage full")
                }
                n++
                if (seconds() >= MAX_S) end("30 minutes")
                heard = next(QUIET_S)
                if (heard == null && why == null) end("no more sound from the microphone")
            }
        } finally {
            wav.close()
            ended = why ?: "failed"
            save()
        }
        Log.i(TAG, "test take saved: ${wav.samples / WakeWord.RATE} s, ${catches.length()} catches")
        return when (why) {
            "stopped" -> "Saved."
            "30 minutes" -> "Saved. A take stops at 30 minutes."
            "call" -> "Saved up to the call. Calls aren't recorded."
            else -> "Saved, but it ended early: $why."
        } + if (silent) " Another app used the microphone for part of it, so that part is silent." else ""
    }

    private fun title() = name

    companion object {
        private const val TAG = "ValetWake"
        const val MAX_S = 30 * 60
        private const val START_S = 15L
        private const val QUIET_S = 6L
        /** A 30-minute take is 58 MB. */
        private const val MIN_FREE = 200L * 1024 * 1024

        val now = MutableStateFlow(Now())

        fun dir(context: Context) = File(context.filesDir, "test-recordings")

        fun list(context: Context): List<File> =
            dir(context).listFiles { f -> f.name.endsWith(".wav") }.orEmpty().sortedByDescending { it.name }

        /** From Saidia's own screen, with the mic allowed. */
        fun start(context: Context, name: String, note: String) {
            val app = context.applicationContext
            val refuse = when {
                now.value.recording -> return
                !WakeWordSetting.indicatorAllowed(app) -> "Turn on Saidia's notifications first: a recording always shows one."
                app.filesDir.usableSpace < MIN_FREE -> "There isn't enough free space for a take."
                else -> null
            }
            if (refuse != null) { now.value = Now(message = refuse); return }
            val t = TestTake(app, name.trim(), note.trim())
            now.value = Now(true, listenerWasOn = t.listenerWasOn, title = t.title())
            if (!WakeWord.startTake(app, t)) { now.value = Now(message = "Another take is still ending. Try again."); return }
            Thread({ t.run() }, "test-take").start()
        }

        fun stop() { WakeWord.take?.stop() }

        const val ASK = "Did you say \u201cHey Felix\u201d in this take?"
        const val ASK_COUNT = "How many times?"

        /** The answer on a take's row. */
        fun saidLine(said: Said?, count: Int?): String = when (said) {
            null -> "Not answered yet: did you say \u201cHey Felix\u201d?"
            Said.No -> "You didn't say \u201cHey Felix\u201d"
            Said.Some -> "You said \u201cHey Felix\u201d, not counted"
            Said.Yes -> "You said \u201cHey Felix\u201d " + if (count == 1) "once" else "$count times"
        }

        /** "Yes" needs its count; the other answers stand alone. */
        fun answered(said: Said?, count: Int?): Boolean = said != null && (said != Said.Yes || (count ?: 0) > 0)

        /** A new name, note and answer, in the .json and (the name) in both files' names. The date stays. */
        fun edit(wav: File, name: String, note: String, said: Said?, count: Int?) {
            val json = jsonOf(wav)
            val o = runCatching { JSONObject(json.readText()) }.getOrDefault(JSONObject())
            val named = name.trim().ifEmpty { o.optString("name").ifEmpty { "take" } }
            val to = File(wav.parentFile, wav.name.split("_").take(2).joinToString("_") + "_${safeName(named)}.wav")
            if (to != wav && !wav.renameTo(to)) return
            saveJson(jsonOf(to), o.put("name", named).put("note", note.trim()).put("file", to.name)
                .put("said_hey_felix", said?.key ?: JSONObject.NULL).put("said_count", count.takeIf { said == Said.Yes } ?: JSONObject.NULL))
            if (to != wav) json.delete()
        }

        fun jsonOf(wav: File) = File(wav.path.removeSuffix(".wav") + ".json")

        private fun saveJson(file: File, o: JSONObject) {
            val tmp = File(file.path + ".part")
            tmp.writeText(o.toString(1))
            tmp.renameTo(file)
        }

        /** The loudest sample on a -60 to 0 dB scale, 0 to 1. */
        fun level(top: Int): Float =
            if (top <= 0) 0f else ((20 * kotlin.math.log10(top / 32768.0) + 60) / 60).toFloat().coerceIn(0f, 1f)

        private fun round(v: Double) = Math.round(v * 1000) / 1000.0
    }
}

/** The wake model in use: the one the listener has loaded, or, while it's off, the one it would load. */
class Model(val format: WakePipeline.Format, val sha256: String?, private val running: Boolean) {
    private val known = KNOWN[sha256]

    /** "v6b2, wakes at 0.058": the version by the file's checksum, as every version may have the same file name. */
    val line = "${known ?: "${format.classifierModel} (${sha256?.take(8) ?: "unreadable"})"}, wakes at ${format.decision().threshold}"

    fun json(): JSONObject = JSONObject().put("version", known ?: JSONObject.NULL).put("file", format.classifierModel)
        .put("sha256", sha256 ?: JSONObject.NULL).put("read_from_listener", running)
        .put("trigger_frames", format.triggerFrames ?: JSONObject.NULL).put("holdoff_ms", format.holdoffMs ?: JSONObject.NULL)
        .put("runtime", format.runtime).put("gate", format.gate).put("embedding_streaming", format.embeddingStreaming)

    companion object {
        private val KNOWN = mapOf(
            "4622617424c2c8d17fe215e7bbb48a3843535d69ab2d77a37c1b2cc5b76ab023" to "v5",
            "f8b473ab2d3058f03fdc9357d5831258f9230b17ab50b09101f019bc0c819568" to "v6b2",
        )

        fun now(context: Context): Model? {
            (WakeWord.loaded as? com.matthias.valet.voice.WakeOnnx)?.let { return Model(it.format, it.sha256, true) }
            val dir = WakeWord.modelDir(context)
            val format = WakePipeline.Format.parse(File(dir, "format.json").takeIf { it.isFile }?.readText())
            val file = File(dir, format.classifierModel).takeIf { it.isFile } ?: return null
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            return Model(format, sha, false)
        }
    }
}
