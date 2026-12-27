// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeGainTest {
    private fun noise(rms: Double, seed: Long) = java.util.Random(seed).let { r -> ShortArray(1280) { (r.nextGaussian() * rms).toInt().toShort() } }
    private fun rmsDb(f: ShortArray) = 20 * kotlin.math.log10(kotlin.math.sqrt(f.sumOf { it.toDouble() * it } / f.size).coerceAtLeast(1.0) / 32768)

    @Test
    fun `silence and a steady fan get no gain`() {
        val g = WakeGain()
        repeat(200) { g.apply(noise(160.0, it.toLong())) } // about -46 dBFS, the tablet's fan
        assertEquals(0f, g.gainDb, 0f)
    }

    @Test
    fun `a quiet voice over the fan is brought up toward the target`() {
        val g = WakeGain()
        repeat(60) { g.apply(noise(160.0, it.toLong())) }
        // "Hey Felix" at about -30 dBFS, 16 dB over the fan, as real tries were.
        var out = ShortArray(0)
        repeat(12) { out = g.apply(noise(1040.0, 100L + it)) }
        assertEquals(15f, g.gainDb, 0.6f)
        assertEquals(-15.0, rmsDb(out), 1.0)
        // Between words and just after, the gain holds steady (one gain for a whole phrase).
        repeat(10) { g.apply(noise(160.0, 200L + it)) }
        assertTrue(g.gainDb > 14f)
    }

    @Test
    fun `a loud voice gets no gain, and a boosted one never hard-clips`() {
        val g = WakeGain()
        repeat(60) { g.apply(noise(160.0, it.toLong())) }
        repeat(10) { g.apply(noise(8000.0, 300L + it)) } // about -12 dBFS
        assertEquals(0f, g.gainDb, 0f)
        assertEquals(24_000 + 2_000, WakeGain.limit(32_000.0).toInt())
        assertEquals(32_767, WakeGain.limit(200_000.0).toInt())
        assertEquals(-24_000 - 2_000, WakeGain.limit(-32_000.0).toInt())
    }

    @Test
    fun `the gain is capped`() {
        val g = WakeGain(maxGainDb = 20f)
        repeat(60) { g.apply(noise(5.0, it.toLong())) }
        repeat(12) { g.apply(noise(60.0, 400L + it)) } // a whisper at about -55 dBFS
        assertEquals(20f, g.gainDb, 0f)
    }

    @Test
    fun `format json switches it on, off by default`() {
        assertTrue(!WakePipeline.Format().gain)
        val f = WakePipeline.Format.parse("""{"gain": true, "gain_target_dbfs": -18, "gain_max_db": 15}""")
        assertTrue(f.gain); assertEquals(-18f, f.gainTargetDbfs, 0f); assertEquals(15f, f.gainMaxDb, 0f)
    }

    @Test
    fun `a loud sound after a quiet phrase is not boosted past the target`() {
        val g = WakeGain()
        repeat(60) { g.apply(noise(160.0, it.toLong())) }
        repeat(12) { g.apply(noise(1040.0, 500L + it)) } // the quiet phrase: about +15 dB
        val out = g.apply(noise(20000.0, 600L))            // then about -4 dBFS, like Saidia's start sound
        assertTrue(rmsDb(out) <= -15.0 + 3.0 + 0.5 || g.gainDb == 0f)
        assertEquals(0f, g.gainDb, 0f)
    }
}
