// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.matthias.valet.hands.AskPerson

/**
 * Asks the Allow card's question out loud and listens for the answer ([VoiceApproval] decides
 * what's said and what counts). The card stays up the whole time and a tap on it always wins:
 * the service calls [cancel] when the card is answered or goes.
 *
 * Silence or an unclear reply gets one "Sorry, I didn't catch that" (research: Google's
 * conversation design reprompts once after no input or no match). After a second, Valet says it
 * hasn't done it and the card closes with nothing done (before, the card stayed up for a tap). Main thread.
 */
object ApprovalByVoice {

    private val main = Handler(Looper.getMainLooper())
    /** The question being asked, so a late reply to an old card is dropped. */
    private var current: Any? = null

    /**
     * Asks [q] aloud if the task is a spoken one ([VoiceTurns.spokenTask]) and [VoiceApproval.shouldAsk]
     * allows it, as the lock allows ([VoiceApproval.lock]: the lock when the task started,
     * [VoiceTurns.startedUnlocked], and now). [choices]: the card's choices, if any (which SIM,
     * named as the phone names them). [onReply] gets a [VoiceApproval.Reply.Yes] or
     * [VoiceApproval.Reply.No], or [VoiceApproval.Reply.Unclear] after two misses, already said
     * aloud: the card closes, and nobody said no. False if nothing was said.
     */
    fun offer(context: Context, q: AskPerson.Question, valetInFront: Boolean, choices: List<String> = emptyList(),
              onReply: (VoiceApproval.Reply) -> Unit): Boolean {
        val app = context.applicationContext
        saidEnding = false // an earlier card's
        if (!VoiceApproval.shouldAsk(VoiceTurns.spokenTask, Voice.quiet(app), Voice.talkBackOn(app))) return false
        val lock = VoiceApproval.lock(VoiceTurns.startedUnlocked, Voice.isLocked(app))
        val ask = VoiceApproval.ask(q, choices, lock, VoiceTurns.heardRequest)
        val token = Any()
        current = token
        val then = { main.post { if (current === token && ask.voiceYes) listen(app, token, q, valetInFront, choices, 0, onReply) } }
        // Only the open phone hears the message itself; the locked lines hold none of it.
        val said = if (lock == VoiceApproval.Lock.Open) Voice.readBackThen(app, ask.line) { then() }
            else Voice.sayThen(app, ask.line) { then() }
        if (!said) current = null
        return said
    }

    private fun listen(app: Context, token: Any, q: AskPerson.Question, valetInFront: Boolean, choices: List<String>,
                       tries: Int, onReply: (VoiceApproval.Reply) -> Unit) {
        if (!VoiceTurns.micReady(app, valetInFront)) { current = null; return }
        VoiceTurns.listen(app, Conversation.FOLLOW_UP_MS) { heard ->
            if (current !== token) return@listen
            when (val r = VoiceApproval.reply(heard?.text, choices, VoiceApproval.labels(q))) {
                // The retry holds no private words, so it's said on a phone that locked since too
                // (the task was started unlocked, or Valet wouldn't be listening).
                VoiceApproval.Reply.Unclear ->
                    if (tries == 0 && Voice.sayThen(app, VoiceApproval.again(q, choices)) {
                            main.post { if (current === token) listen(app, token, q, valetInFront, choices, 1, onReply) }
                        }) Unit
                    else {
                        current = null
                        saidEnding = true
                        // Which SIM, still not a number: stop plainly, nothing called.
                        Voice.say(app, if (choices.size > 1) VoiceApproval.NO_SIM_HEARD else VoiceApproval.NOT_HEARD)
                        onReply(VoiceApproval.Reply.Unclear)
                    }
                else -> {
                    current = null
                    onReply(r)
                }
            }
        }
    }

    /** The ending was said here ([VoiceApproval.NOT_HEARD], [VoiceApproval.NO_SIM_HEARD]), so the task's own line isn't said too. */
    @Volatile var saidEnding = false

    /** True once after [saidEnding] was set. */
    fun takeSaidEnding(): Boolean = saidEnding.also { saidEnding = false }

    /** The card was answered by a tap, or went: stop asking and listening. */
    fun cancel() {
        if (current == null) return
        current = null
        VoiceTurns.cancel()
        Voice.stop()
    }

    /** Valet is asking or listening for a card's answer now. */
    val asking: Boolean get() = current != null
}
