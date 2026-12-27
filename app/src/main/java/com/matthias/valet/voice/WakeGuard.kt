// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.SharedPreferences

/**
 * A wake library that crashes the app must never lock the person out of it. On an emulator
 *  ONNX Runtime died as it loaded, the switch stayed on, and the app crashed at every start with
 * no way to reach the switch. A crash there can't be caught, so it's seen at the next start: [loading]
 * is on disk before the library is touched and gone once the model has really run. Still there in a new
 * process: the last try never came back, so "Hey Felix" goes off and says why ([couldntStart]).
 */
class WakeGuard(private val prefs: SharedPreferences) {

    /** Just before the library loads. Written at once: the crash may be the next thing that happens. */
    fun loading() { here = true; prefs.edit().putBoolean(LOADING, true).commit() }

    /** The model loaded and ran, or failed in a way the app lived through. */
    fun done() { here = false; prefs.edit().remove(LOADING).commit() }

    /** The last process died loading it. Clears the marker, turns the switch ([onKey]) off, and keeps why; true if so. */
    fun recover(onKey: String): Boolean {
        if (here || !prefs.getBoolean(LOADING, false)) return false
        prefs.edit().remove(LOADING).putBoolean(onKey, false).putBoolean(FAILED, true).putBoolean(TELL, true).commit()
        return true
    }

    /** "Hey Felix" went off by itself, for the switch's caption, until the person turns it on again. */
    val couldntStart: Boolean get() = prefs.getBoolean(FAILED, false)

    /** True once after that, for the line on screen. */
    fun tellOnce(): Boolean = prefs.getBoolean(TELL, false).also { if (it) prefs.edit().remove(TELL).apply() }

    /** The person turned it on again. */
    fun tryAgain() { prefs.edit().remove(FAILED).remove(TELL).apply() }

    companion object {
        private const val LOADING = "loading"
        private const val FAILED = "couldnt_start"
        private const val TELL = "couldnt_start_tell"
        /** This process is loading it now, so the marker isn't a dead one's. */
        @Volatile private var here = false

        /** The library waits until the app has been up this long, so the app itself always opens. */
        const val APP_FIRST_MS = 5_000L

        /** How long to wait, with the process up for [upMs]. */
        fun waitMs(upMs: Long): Long = (APP_FIRST_MS - upMs).coerceIn(0L, APP_FIRST_MS)

        /** For the tests: a new process. */
        internal fun newProcess() { here = false }
    }
}
