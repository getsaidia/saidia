// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.matthias.valet.hands.AskBoxBoard
import com.matthias.valet.hands.BubbleBoard

/**
 * Says a task's question aloud, then opens the mic by itself (the start sound plays as it opens,
 * [SpeechInput]), while the answer box ([AskBoxBoard]) shows the question with its field ready.
 * [AskAloud] decides what's said and heard.
 *
 * - Silence: the question once more, then the mic goes off and the box says "Waiting for you";
 *   the box stays until the person answers or cancels.
 * - The words show in the box's field as they're heard, and stay [FIX_MS] before they're sent, so
 *   a tap on them can fix a wrong one. A yes, a no or a pick from a list goes at once.
 * - "Read them": a which-one question's list, read by number, then Valet listens again.
 * - A tap on the field stops the voice and the mic at once ([typing]); the mic button listens
 *   now ([listenNow]), in a typed task too.
 * - Asked again after two answers Valet couldn't use ([offer]'s typeOnly): "You can type it
 *   instead", and the box stays open.
 *
 * In a typed task, or with TalkBack, nothing is said: the box alone asks. Spoken updates off
 * doesn't mute a spoken task's question ([Voice.quiet]). Main thread inside.
 */
object QuestionByVoice {

    private val main = Handler(Looper.getMainLooper())

    private class Asking(val q: String, val choices: List<String>, val onAnswer: (String) -> Unit) {
        var line: AskAloud.Line? = null
        var listReads = 0
    }

    /** The question being asked, so a late answer to an old one is dropped. */
    @Volatile private var current: Asking? = null

    /** A spoken answer about to be sent, shown for [FIX_MS] first. Main thread. */
    private var sending: Runnable? = null
    private fun dontSend() {
        sending?.let { main.removeCallbacks(it) }
        sending = null
    }

    /** Asks [q] ([choices]: a which-one question's list); [onAnswer] gets what was said ([AskAloud.answer]: blank for "cancel"). */
    fun offer(context: Context, q: String, choices: List<String> = emptyList(), typeOnly: Boolean = false,
              onAnswer: (String) -> Unit) {
        val app = context.applicationContext
        val asking = Asking(q, choices, onAnswer)
        current = asking
        VoiceApproval.notAloud(VoiceTurns.spokenTask, Voice.quiet(app), Voice.talkBackOn(app))?.let { why ->
            com.matthias.valet.Logs.status(TAG, "question: the box alone asks ($why)")
            AskBoxBoard.mic = AskBoxBoard.Mic.Waiting
            return
        }
        main.post {
            if (current !== asking) return@post
            if (typeOnly) {
                AskBoxBoard.mic = AskBoxBoard.Mic.Waiting
                Voice.say(app, AskAloud.TYPE_INSTEAD)
                return@post
            }
            val line = AskAloud.question(q, VoiceApproval.lock(VoiceTurns.startedUnlocked, Voice.isLocked(app)), choices)
            asking.line = line
            AskBoxBoard.mic = AskBoxBoard.Mic.Speaking
            // askThen: the listen comes even if the question's speech fails or is cut off (only Stop or typing drops it).
            val said = Voice.askThen(app, line.say) {
                main.post { if (current === asking) { if (line.listen) listen(app, asking, 0) else AskBoxBoard.mic = AskBoxBoard.Mic.Waiting } }
            }
            com.matthias.valet.Logs.status(TAG, "question: " + (if (said) "said" else "not said (speech not ready)") +
                (if (line.listen) ", then the mic" else ", no mic (the lock)"))
            if (!said) { if (line.listen) listen(app, asking, 0) else AskBoxBoard.mic = AskBoxBoard.Mic.Waiting }
        }
    }

    private fun listen(app: Context, asking: Asking, tries: Int) {
        if (current !== asking) return
        if (!VoiceTurns.micReady(app, BubbleBoard.valetInFront)) {
            com.matthias.valet.Logs.status(TAG, "question: no mic (Saidia in front: ${BubbleBoard.valetInFront}, voice session: ${VoiceSession.running})")
            AskBoxBoard.mic = AskBoxBoard.Mic.Waiting
            return
        }
        AskBoxBoard.heard = ""
        AskBoxBoard.mic = AskBoxBoard.Mic.Listening
        VoiceTurns.listen(app, Conversation.FOLLOW_UP_MS, onPartial = { if (current === asking) AskBoxBoard.heard = it }) { heard ->
            if (current !== asking) return@listen
            val text = heard?.text
            AskBoxBoard.heard = text.orEmpty()
            if (asking.choices.isNotEmpty() && AskAloud.wantsList(text) && asking.listReads < MAX_LIST_READS) {
                asking.listReads++
                AskBoxBoard.heard = "" // "read them" isn't an answer to fix
                AskBoxBoard.mic = AskBoxBoard.Mic.Speaking
                if (!Voice.askThen(app, AskAloud.listLine(asking.choices)) { main.post { listen(app, asking, tries) } }) listen(app, asking, tries)
                return@listen
            }
            val answer = AskAloud.answer(text)
            when {
                answer != null -> {
                    val send = Runnable {
                        sending = null
                        if (current !== asking) return@Runnable
                        current = null
                        AskBoxBoard.mic = AskBoxBoard.Mic.Off
                        asking.onAnswer(answer)
                    }
                    if (AskAloud.sendAtOnce(answer, asking.choices)) { send.run(); return@listen }
                    AskBoxBoard.mic = AskBoxBoard.Mic.Heard
                    sending = send
                    main.postDelayed(send, FIX_MS)
                }
                // Silence: asked once more, then the mic goes off and the box waits.
                tries == 0 && asking.line != null -> {
                    AskBoxBoard.mic = AskBoxBoard.Mic.Speaking
                    if (!Voice.askThen(app, AskAloud.again(asking.line!!)) { main.post { listen(app, asking, 1) } }) listen(app, asking, 1)
                }
                else -> AskBoxBoard.mic = AskBoxBoard.Mic.Waiting
            }
        }
    }

    /** The mic button (or the bubble's Answer): stop any speech and listen now, with "Listening…" at once. */
    fun listenNow(context: Context) {
        val asking = current ?: return
        val app = context.applicationContext
        main.post {
            if (current !== asking) return@post
            dontSend()
            Voice.stop()
            VoiceTurns.cancel()
            if (!VoiceTurns.micReady(app, BubbleBoard.valetInFront)) {
                AskBoxBoard.mic = AskBoxBoard.Mic.Waiting
                Voice.say(app, AskAloud.TYPE_INSTEAD)
                return@post
            }
            listen(app, asking, 1) // one go: the person asked for it
        }
    }

    /** The person tapped the field: speech and the mic stop at once; the question stays. */
    fun typing() {
        if (current == null) return
        dontSend() // now, not posted: the words may be about to go
        main.post {
            dontSend() // a last word may have come between the tap and here
            VoiceTurns.cancel()
            Voice.stop()
            AskBoxBoard.mic = AskBoxBoard.Mic.Off
        }
    }

    /** The question was answered (typed, tapped or said) or went: stop asking and listening. */
    fun cancel() {
        if (current == null) return
        current = null
        main.post { dontSend(); VoiceTurns.cancel(); Voice.stop() }
    }

    private const val TAG = "ValetSpeech"

    /** How long the words heard stay on screen before they're sent. */
    private const val FIX_MS = 1_200L

    /** Valet asks for the list at most this often per question. */
    private const val MAX_LIST_READS = 2
}
