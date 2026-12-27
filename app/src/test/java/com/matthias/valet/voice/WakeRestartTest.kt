// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** After an update or a restart, "Hey Felix" listens again if its switch is on. */
class WakeRestartTest {
    private fun restart(enabled: Boolean = true, alive: Boolean = false, mic: Boolean = true, notice: Boolean = true) =
        WakeWordSetting.shouldRestart(enabled, alive, mic, notice)

    @Test fun `on in Settings and not running, it starts again`() = assertTrue(restart())

    @Test fun `off in Settings, it stays off`() = assertFalse(restart(enabled = false))

    @Test fun `already running, a second one never starts`() = assertFalse(restart(alive = true))

    @Test fun `never without the mic, or without its notification`() {
        assertFalse(restart(mic = false))
        assertFalse(restart(notice = false))
    }

    @Test fun `no speech on the phone, no Hey Felix`() {
        assertFalse(WakeWordSetting.canHear(30, speechOnPhone = true)) // Android 11
        assertFalse(WakeWordSetting.canHear(34, speechOnPhone = false))
        assertTrue(WakeWordSetting.canHear(31, speechOnPhone = true))
        assertTrue(WakeWordSetting.needsSpeech(30).endsWith("needs Android 12 or later"))
        assertFalse(WakeWordSetting.needsSpeech(34).contains("Android 12"))
    }

    /** The listener can't run here, so its code is checked: it never starts where the request couldn't be heard. */
    @Test fun `the listener checks for speech before it starts`() {
        val attach = java.io.File("src/main/java/com/matthias/valet/voice/WakeWord.kt").readText()
            .substringAfter("fun attach(context: Context)").substringBefore("private val loadLock")
        assertTrue(attach.indexOf("WakeWordSetting.canHear(app)") in 0 until attach.indexOf("Thread("))
    }
}
