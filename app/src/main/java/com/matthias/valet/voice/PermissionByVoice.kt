// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context

/**
 * Says why, out loud, just before Android's permission question opens mid-task, in a spoken task
 * ([AskAloud.permission]). The person still taps Allow or Don't allow: the question is Android's.
 * Called by the asker ([com.matthias.valet.hands.CallPermission]) once, as it opens.
 */
object PermissionByVoice {

    fun say(context: Context, reason: String) {
        val app = context.applicationContext
        if (reason.isBlank()) return
        if (!VoiceApproval.shouldAsk(VoiceTurns.spokenTask, Voice.quiet(app), Voice.talkBackOn(app))) return
        Voice.say(app, AskAloud.permission(reason, VoiceApproval.lock(VoiceTurns.startedUnlocked, Voice.isLocked(app))))
    }
}
