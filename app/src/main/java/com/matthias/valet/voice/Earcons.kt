// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Valet's short sounds, so the person knows what it's doing without reading (the PRD's "Showing
 * that it's listening"): a short rising sound as listening starts, a short falling one as it
 * starts thinking, and a low one when a conversation ends. All on one stream, the one Valet's
 * voice uses ([Voice]'s assistant attributes), at its volume. In silent or vibrate mode, or with
 * that volume at zero, a short vibration instead.
 */
object Earcons {
    enum class Kind(val from: Double, val to: Double, val ms: Int, val buzzMs: Long) {
        LISTENING(660.0, 990.0, 130, 35),
        THINKING(880.0, 590.0, 130, 20),
        ENDED(520.0, 390.0, 160, 50),
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private const val RATE = 44_100

    /**
     * Plays [kind], then [then] once it has finished (on the main thread). The start sound is
     * played once the mic is open ([SpeechInput], replacing their earlier "sound first, mic after").
     */
    fun play(context: Context, kind: Kind, then: () -> Unit = {}) {
        val app = context.applicationContext
        val audio = app.getSystemService(AudioManager::class.java)
        val quiet = audio == null || audio.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        val ms = if (quiet) { buzz(app, kind.buzzMs); kind.buzzMs } else if (tone(kind)) kind.ms.toLong() else 0L
        main.postDelayed(then, ms + GAP_MS)
    }

    private fun buzz(context: Context, ms: Long) {
        runCatching {
            val v = context.getSystemService(Vibrator::class.java) ?: return
            if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }

    /** A soft sine sweep [Kind.from] to [Kind.to] Hz. False if the phone wouldn't play it. */
    private fun tone(kind: Kind): Boolean = runCatching {
        val pcm = sweep(kind.from, kind.to, kind.ms)
        val track = AudioTrack.Builder()
            .setAudioAttributes(Voice.ATTRIBUTES)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        main.postDelayed({ runCatching { track.release() } }, kind.ms + 300L)
        true
    }.getOrDefault(false)

    /** 16-bit samples of a sweep with short fades in and out (no click), at about half volume. */
    fun sweep(from: Double, to: Double, ms: Int): ShortArray {
        val n = RATE * ms / 1000
        val fade = RATE * 8 / 1000
        var phase = 0.0
        return ShortArray(n) { i ->
            val f = from + (to - from) * i / n
            phase += 2 * PI * f / RATE
            val env = minOf(1.0, i.toDouble() / fade, (n - 1 - i).toDouble() / fade).coerceAtLeast(0.0)
            (sin(phase) * env * 0.45 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** A little silence after the sound before the mic opens: the speaker's tail. */
    private const val GAP_MS = 60L
}
