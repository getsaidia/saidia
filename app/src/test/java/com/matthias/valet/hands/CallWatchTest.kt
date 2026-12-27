// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.media.AudioManager
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallWatchTest {

    @After fun forget() = CallWatch.reset()

    @Test
    fun `a call counts only for the task it was seen in`() {
        CallWatch.reset()
        assertFalse(CallWatch.seenSince(0))
        CallWatch.saw(now = 5_000)
        assertTrue(CallWatch.seenSince(4_000)) // this task started before the call
        assertFalse(CallWatch.seenSince(6_000)) // a later task: an old call isn't its call
    }

    @Test
    fun `a phone call and an app's call are calls, ringing and normal are not`() {
        assertTrue(CallWatch.inCallMode(AudioManager.MODE_IN_CALL))
        assertTrue(CallWatch.inCallMode(AudioManager.MODE_IN_COMMUNICATION))
        assertFalse(CallWatch.inCallMode(AudioManager.MODE_NORMAL))
        assertFalse(CallWatch.inCallMode(AudioManager.MODE_RINGTONE))
        assertFalse(CallWatch.inCallMode(null))
    }
}
