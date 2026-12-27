// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/**
 * How loud the mic hears the person right now, 0 to 1, for the wave that follows their voice: if
 * it stays flat while they talk, they know the mic isn't hearing them (the PRD). From the
 * recogniser's onRmsChanged, on the main thread.
 */
object Mic {
    var level by mutableFloatStateOf(0f)
        private set

    fun heard(rmsdB: Float) { level = levelOf(rmsdB) }

    fun quiet() { level = 0f }

    /**
     * The recogniser's level in dB (about -2 in silence to 10 for loud speech; it varies by
     * phone) as 0 to 1.
     */
    fun levelOf(rmsdB: Float): Float = ((rmsdB - QUIET_DB) / (LOUD_DB - QUIET_DB)).coerceIn(0f, 1f)

    private const val QUIET_DB = 0f
    private const val LOUD_DB = 9f
}
