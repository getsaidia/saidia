// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A gentle gain before the wake-word model, for a voice quieter than the model was trained on
 * (v0's positives sit near full scale, an arm's-length "Hey Felix" on a Xiaomi tablet was about 20 dB quieter and
 * scored 0.001). Only numbers pass through, frame by frame:
 *
 * - A noise floor follows the quietest frames (drops at once, rises [FLOOR_RISE_DB] a frame).
 * - A frame [minSnrDb] above the floor is speech. Its level sets the gain: [targetDbfs] minus the
 *   speech level, from 0 up to [maxGainDb]. Silence and steady noise (a fan) get no gain at all.
 * - The gain rises fast ([ATTACK_DB] a frame) and falls slowly ([RELEASE_DB] a frame), and holds
 *   for [HOLD_FRAMES] after the last speech frame, so a whole phrase gets one steady gain.
 * - No frame comes out more than [HEADROOM_DB] over the target: the gain drops at once for a loud sound.
 * - A soft limit above [KNEE] keeps a boosted loud voice from hard clipping.
 *
 * tools/wake_gain.py is the same, line for line, for scoring test sets in Python.
 */
class WakeGain(
    val targetDbfs: Float = -15f,
    val maxGainDb: Float = 20f,
    val minSnrDb: Float = 10f,
) {
    private var floorDb = Float.NaN
    private var levelDb = Float.NaN
    private var hold = 0
    /** The gain now, in dB (0 to [maxGainDb]). */
    var gainDb = 0f
        private set

    /** [frame] with the gain applied (a new array); the frame itself is left as it was. */
    fun apply(frame: ShortArray): ShortArray {
        var sum = 0.0
        for (v in frame) sum += v.toDouble() * v
        val rms = sqrt(sum / frame.size.coerceAtLeast(1))
        val db = (20 * log10(rms.coerceAtLeast(1.0) / FULL)).toFloat()
        floorDb = if (floorDb.isNaN() || db < floorDb) db else floorDb + FLOOR_RISE_DB
        if (db > floorDb + minSnrDb) {
            levelDb = if (levelDb.isNaN() || hold == 0) db else maxOf(db, levelDb - RELEASE_DB)
            hold = HOLD_FRAMES
        } else if (hold > 0) hold--
        val want = if (hold > 0) (targetDbfs - levelDb).coerceIn(0f, maxGainDb) else 0f
        gainDb = if (want > gainDb) minOf(want, gainDb + ATTACK_DB) else maxOf(want, gainDb - RELEASE_DB)
        // A sound louder than the phrase (Saidia's own start sound, a door) is never boosted past the
        // target: the gain drops at once for it (on the tablet one came 14.6 dB up and clipped).
        gainDb = minOf(gainDb, (targetDbfs + HEADROOM_DB - db).coerceAtLeast(0f))
        val k = 10.0.pow(gainDb / 20.0)
        return ShortArray(frame.size) { i -> limit(frame[i] * k) }
    }

    fun reset() { floorDb = Float.NaN; levelDb = Float.NaN; hold = 0; gainDb = 0f }

    companion object {
        const val FULL = 32768.0
        const val FLOOR_RISE_DB = 0.02f   // about 0.25 dB a second at 12.5 frames a second
        const val ATTACK_DB = 6f
        const val RELEASE_DB = 0.5f
        const val HOLD_FRAMES = 19        // about 1.5 s
        const val KNEE = 24_000.0
        const val HEADROOM_DB = 3f

        /** Linear up to [KNEE], then a quarter as steep, never past full scale. */
        fun limit(x: Double): Short {
            val a = abs(x)
            val y = if (a <= KNEE) a else KNEE + (a - KNEE) * 0.25
            return (Math.signum(x) * minOf(y, 32767.0)).toInt().toShort()
        }
    }
}
