// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.content.Context
import android.media.AudioManager

/**
 * Whether a call was under way at some point during a task, for its "call" check
 * ([GoalChecks]). A call that was placed and then ended by the person is a call made: "Call
 * Mum" was checked as failed because the person hung up at once and the dialler was no longer in
 * front (Xiaomi tablet).
 *
 * Seen two ways: Telecom saying a call is under way (needs READ_PHONE_STATE, which Saidia asks
 * for its SIMs), and Android's audio mode (no permission): in a phone call, or in a call in an app
 * such as WhatsApp. Only ever a yes: not seeing one never says no call was made.
 */
object CallWatch {

    @Volatile private var seenAt = 0L

    /** A call is under way now (as Telecom or the audio mode says): remembered for the task's check. */
    fun saw(now: Long = android.os.SystemClock.elapsedRealtime()) { seenAt = now }

    /** Whether a call was seen at or after [since] (the task's start, on the same clock as [saw]). */
    fun seenSince(since: Long): Boolean = seenAt != 0L && seenAt >= since

    /** Forgets any call seen: for tests. */
    fun reset() { seenAt = 0L }

    /** Whether Android's audio mode says a call is under way: a phone call, or a call in an app. */
    fun audioInCall(context: Context): Boolean = inCallMode(
        runCatching { context.getSystemService(AudioManager::class.java)?.mode }.getOrNull())

    /** The audio modes of a call: [AudioManager.MODE_IN_CALL] (phone) and [AudioManager.MODE_IN_COMMUNICATION] (an app's). */
    fun inCallMode(mode: Int?): Boolean = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
}
