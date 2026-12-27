// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * The words after "Hey Felix" on their way to the phone's own recogniser (Android 13+,
 * RecognizerIntent.EXTRA_AUDIO_SOURCE): what [OneBreath] held, then the wake listener's live frames,
 * through a pipe in memory. Never a file. Each frame is erased once written, the rest on [close].
 *
 * A recogniser may not support it, and then opens the mic itself: the pipe is never read
 * ([ignored]); after a few of those in a row this phone gets the usual listen ([OneBreathSupport]).
 */
class SoundFeed(first: List<ShortArray>, floorDb: Double, val wake: WakeSureness, soFar: Pair<Int, Int> = 0 to 0) {
    /** How much held sound it began with, for the log. */
    val heldMs = first.size * 80
    private val pipe = ParcelFileDescriptor.createPipe()
    /** The recogniser's end. */
    val source: ParcelFileDescriptor get() = pipe[0]
    private val queue = LinkedBlockingDeque<ShortArray>().apply { addAll(first) }
    private val madeAt = SystemClock.elapsedRealtime()

    @Volatile var closed = false
        private set
    /** No more sound is coming: what's queued is still written, then the pipe closes, so the recogniser can finish. */
    @Volatile var endedAt: Long? = null
        private set
    val ended: Boolean get() = endedAt != null
    private val speechEnd = SpeechEnd(floorDb, soFar.first, soFar.second)
    /** How much was said after the wake, for the log. */
    val saidMs: Int get() = speechEnd.saidMs
    /** A listen took it. Until then it closes by itself after [UNUSED_MS]. */
    @Volatile var used = false
    /** The recogniser never read past the first pipeful for [STUCK_MS]: it isn't taking the sound. */
    @Volatile var ignored = false
        private set
    /** It read past the first pipeful, so it does take sound. */
    @Volatile var taken = false
        private set

    init {
        Os.fcntlInt(pipe[1].fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK) // a full pipe must not hold the thread
        Thread(::write, "wake-feed").apply { isDaemon = true; start() }
    }

    /** One live frame, copied. */
    fun offer(frame: ShortArray) {
        if (!used && SystemClock.elapsedRealtime() - madeAt > UNUSED_MS) { close(); return }
        if (closed || ended) return
        queue.add(frame.copyOf())
        if (used && speechEnd.frame(frame)) end()
    }

    /** The person has finished, or no words are coming. Any thread. */
    @Synchronized
    fun end() { if (endedAt == null) endedAt = SystemClock.elapsedRealtime() }

    /** The listen is over, whatever came of it: what's left is erased. Any thread. */
    fun close() { closed = true }

    private fun write() {
        val bytes = ByteArray(WakeWord.FRAME * 2)
        var sent = 0L
        try {
            while (!closed) {
                val f = queue.poll(100, TimeUnit.MILLISECONDS) ?: if (ended) return else continue
                for (i in f.indices) { bytes[2 * i] = f[i].toByte(); bytes[2 * i + 1] = (f[i].toInt() shr 8).toByte() }
                f.fill(0)
                var at = 0
                var stuckSince = 0L
                while (at < f.size * 2 && !closed) {
                    try {
                        val n = Os.write(pipe[1].fileDescriptor, bytes, at, f.size * 2 - at)
                        at += n
                        sent += n
                        if (sent > PIPE_BYTES) taken = true
                        stuckSince = 0L
                    } catch (e: ErrnoException) {
                        if (e.errno != OsConstants.EAGAIN) return // the recogniser closed its end
                        val now = SystemClock.elapsedRealtime()
                        if (stuckSince == 0L) stuckSince = now
                        // Later than that it has read some, and is only finishing the words.
                        if (now - stuckSince > STUCK_MS && sent <= PIPE_BYTES) { ignored = true; return }
                        Thread.sleep(10)
                    }
                }
            }
        } catch (_: java.io.InterruptedIOException) {
        } finally {
            closed = true
            bytes.fill(0)
            while (true) (queue.poll() ?: break).fill(0)
            pipe.forEach { runCatching { it.close() } }
        }
    }

    companion object {
        const val UNUSED_MS = 5_000L
        /** Longer than a recogniser's cold start: 1.7 s was seen, and it was taken for one that can't. */
        const val STUCK_MS = 3_000L
        /** Linux's pipe size: about 2 s of sound. */
        const val PIPE_BYTES = 65_536L
    }
}
