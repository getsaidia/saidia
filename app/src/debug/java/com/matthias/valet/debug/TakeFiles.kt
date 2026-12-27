// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.debug

import java.io.File
import java.io.RandomAccessFile

/** A 16 kHz mono 16-bit WAV written as it comes; [sync] keeps the header right, so a cut-off take still opens. */
class WavFile(file: File) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0); write(header(0)) }
    var samples = 0L
        private set

    fun write(frame: ShortArray, n: Int = frame.size) {
        val b = ByteArray(n * 2)
        for (i in 0 until n) { b[i * 2] = frame[i].toByte(); b[i * 2 + 1] = (frame[i].toInt() shr 8).toByte() }
        out.write(b)
        samples += n
    }

    fun sync() {
        val end = out.filePointer
        out.seek(0); out.write(header(samples * 2)); out.seek(end)
        out.fd.sync()
    }

    override fun close() { try { sync() } finally { out.close() } }

    companion object {
        const val HEADER = 44
        fun header(data: Long): ByteArray {
            val b = java.nio.ByteBuffer.allocate(HEADER).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt((36 + data).toInt()).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
            b.put("data".toByteArray()).putInt(data.toInt())
            return b.array()
        }
    }
}

/** The runs of scores above [over]: each one's highest score, and when, in seconds into the audio. */
class ScorePeaks(val over: Float = 0.2f) {
    data class Peak(val at: Double, val score: Float, val from: Double, val to: Double)

    private val done = mutableListOf<Peak>()
    private var open: Peak? = null

    /** [at]: the end of the frame that gave [score]. */
    fun offer(at: Double, score: Float) {
        val o = open
        if (score > over) {
            open = when {
                o == null -> Peak(at, score, at, at)
                score > o.score -> o.copy(at = at, score = score, to = at)
                else -> o.copy(to = at)
            }
        } else if (o != null) { done += o; open = null }
    }

    fun all(): List<Peak> = done + listOfNotNull(open)
}

/** "Kitchen, with TV!" as a file name's part: "kitchen-with-tv"; "take" if nothing of it can be used. */
fun safeName(name: String): String = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
    .lowercase(java.util.Locale.ROOT).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-")
    .trim('-').take(40).trim('-').ifEmpty { "take" }
