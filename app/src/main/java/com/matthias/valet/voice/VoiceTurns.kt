// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Valet's short listens between its own lines: the follow-up in conversation mode
 * ([Conversation]), the yes after "Want me to read it?" and the voice approval
 * ([VoiceApproval]). One at a time, each a single recogniser session of a few seconds (Android's
 * recogniser is "not intended for continuous recognition"), opened only after Valet has finished
 * speaking so it never hears itself, with a short tone when the mic opens (research: earcons, as
 * brief as possible).
 *
 * Only Android's on-device recogniser is used here, so nothing leaves the phone, and with
 * another app in front only while [VoiceSession] is up (Android's rule for the mic in the
 * background). All calls on the main thread.
 */
object VoiceTurns {

    /** Track G's test: the follow-up window a test build uses ([Conversation.followUpMs]); release builds always 8 s. */
    private const val KEY_TEST_WINDOW = "follow_up_ms_test"
    fun followUpMs(context: Context): Long = Conversation.followUpMs(com.matthias.valet.BuildConfig.DEBUG,
        context.getSharedPreferences("voice", Context.MODE_PRIVATE).getLong(KEY_TEST_WINDOW, -1).takeIf { it > 0 })
    fun setTestWindow(context: Context, ms: Long) =
        context.getSharedPreferences("voice", Context.MODE_PRIVATE).edit().putLong(KEY_TEST_WINDOW, ms).apply()


    /** A conversation is on: the person spoke a goal with conversation mode on, and hasn't ended it. */
    var active by mutableStateOf(false)
        private set

    /** Listening right now (for the bubble and Home). */
    var listening by mutableStateOf(false)
        private set

    /** The mic is open for this turn (after the start sound): the bubble's wave shows only then. */
    var micOpen by mutableStateOf(false)
        private set

    /** The task running now was spoken, or came in a conversation: its approvals are asked aloud too. */
    @Volatile var spokenTask = false

    /** What the person was heard to ask for in the task running now; null when it was typed. For [VoiceApproval.ask]. */
    @Volatile var heardRequest: String? = null

    /**
     * The phone was unlocked when the task running now started ([Voice.isLocked], noted by
     * Tasks.start). Only then may a spoken reply OK its cards ([VoiceApproval.lock]). False until a
     * task sets it: a task Valet didn't see start is asked by tap only.
     */
    @Volatile var startedUnlocked = false

    /** What ending the conversation also does on the task side (the bubble goes back to the ending). */
    @Volatile var onEnded: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var input: SpeechInput? = null
    private var window: Runnable? = null
    private var cap: Runnable? = null
    private var stuck: Runnable? = null

    /** The person tapped Valet's mic (Valet in front): the session that lets later turns hear them. */
    fun begin(context: Context) {
        active = Voice.conversationOn(context) // first: the session's notification says which it is
        VoiceSession.start(context.applicationContext)
        VoiceSession.refresh(context.applicationContext) // already up for a task
    }

    /** Valet may open the mic for a turn now: allowed, on-device, and either Valet is in front or the session is up. */
    fun micReady(context: Context, valetInFront: Boolean): Boolean =
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            SpeechInput.choiceFor(context) == SpeechChoice.Recogniser.ON_DEVICE &&
            (valetInFront || VoiceSession.running)

    /**
     * Opens the mic once. [onHeard] gets what was heard, or null when nothing was said within
     * [windowMs] of the mic opening, or the recogniser failed. Once the person starts talking
     * the window no longer applies; [MAX_TURN_MS] caps the whole turn. [onPartial]: the words so far.
     * [sound]: heard from it instead of the mic ([SpeechInput.start]); closed when the listen ends.
     */
    fun listen(context: Context, windowMs: Long, onPartial: (String) -> Unit = {}, sound: SoundFeed? = null,
               onHeard: (SpeechInput.Heard?) -> Unit) {
        cancel("a new listen")
        feed = sound?.also { it.used = true }
        val app = context.applicationContext
        var done = false
        var wordsAt = android.os.SystemClock.elapsedRealtime() // one breath: when words last came, or the start
        lastEnd = "a final result"
        fun finish(heard: SpeechInput.Heard?) {
            if (done) return
            done = true
            clearTimers()
            input?.destroy()
            input = null
            endFeed()
            listening = false
            micOpen = false
            onHeard(heard)
        }
        var soFar = ""
        var lackingSince = 0L // one breath, after a weak wake: since when the words have had no name in them
        var retried = false
        var again: () -> Unit = {}
        val s = SpeechInput(app, object : SpeechInput.Listener {
            override fun onListening() {
                // The start sound played before the mic opened ([SpeechInput.start]).
                micOpen = true
                window = Runnable { input?.cancel(); lastEnd = "nothing said"; finish(null) }.also { main.postDelayed(it, windowMs) }
            }
            override fun onSpeechStart() { window?.let { main.removeCallbacks(it) }; window = null }
            override fun onPartial(text: String) {
                window?.let { main.removeCallbacks(it) }; window = null
                wordsAt = android.os.SystemClock.elapsedRealtime()
                if (sound != null && OneBreathWords.lacksName(text, WakeWordSetting.NAME, sound.wake)) {
                    if (lackingSince == 0L) lackingSince = wordsAt
                } else lackingSince = 0L
                soFar = text
                onPartial(text)
            }
            override fun onFinal(heard: SpeechInput.Heard) = finish(heard)
            override fun onError(code: Int, message: String) {
                // The recogniser hadn't let go of the listen just before this one, so the mic never opened: that
                // isn't the person being missed. Once more, a moment later (one breath's second listen).
                if (sound == null && !retried && !micOpen && SpeechChoice.notReady(code)) {
                    retried = true
                    com.matthias.valet.Logs.status("ValetSpeech", "the recogniser wasn't ready (error $code): once more")
                    main.postDelayed({ again() }, RETRY_MS)
                    return
                }
                if (lastEnd == "a final result") lastEnd = "error $code"
                finish(null)
            }
        })
        input = s
        again = { if (!done && input === s) runCatching { s.start(allowDefault = false) }.onFailure { lastEnd = "couldn't start"; finish(null) } }
        listening = true
        cap = Runnable { input?.cancel(); lastEnd = "the ${MAX_TURN_MS / 1000} s limit"; finish(null) }.also { main.postDelayed(it, MAX_TURN_MS) }
        if (sound != null) stuck = object : Runnable {
            private var said = false
            override fun run() {
                if (done || feed !== sound) return
                val now = android.os.SystemClock.elapsedRealtime()
                val next = OneBreathWait.next(now, wordsAt, sound.endedAt)
                val quiet = sound.ended
                if (next == OneBreathWait.Do.END_SOUND) sound.end()
                if (sound.ended && !said) {
                    said = true
                    com.matthias.valet.Logs.status("ValetSpeech", "one breath: the sound ended, " + (if (quiet) "the person went quiet" else "no new words for ${now - wordsAt} ms") +
                        " (${sound.heldMs} ms from before, ${sound.saidMs} ms said after the wake)")
                }
                if (lackingSince != 0L && OneBreathWords.giveUpEarly(soFar, WakeWordSetting.NAME, sound.wake, now - lackingSince)) {
                    lastEnd = NO_NAME
                    input?.cancel()
                    finish(null)
                    return
                }
                if (next == OneBreathWait.Do.GIVE_UP) { lastEnd = "no final result in time"; input?.giveUp(); return }
                main.postDelayed(this, 100)
            }
        }.also { main.postDelayed(it, 100) }
        runCatching { s.start(allowDefault = false, sound = sound) }.onFailure { lastEnd = "couldn't start"; finish(null) }
    }

    /** How the last listen ended, for the log only: never what was heard. */
    var lastEnd = ""
        private set

    /** Stops a listen with no result (Stop, the card answered by a tap, a new task). [why]: for the log. */
    fun cancel(why: String = "a tap or a new task") {
        if (listening) com.matthias.valet.Logs.status("ValetSpeech", "listen cancelled before an answer: $why")
        clearTimers()
        input?.destroy()
        input = null
        endFeed()
        listening = false
        micOpen = false
    }

    /** The words said with "Hey Felix", while a listen hears them. */
    private var feed: SoundFeed? = null
    private fun endFeed() {
        feed?.let {
            it.close()
            if (it.ignored) com.matthias.valet.Logs.status("ValetSpeech", "the recogniser didn't take the sound with the name")
            WakeWord.support.ended(taken = it.taken, ignored = it.ignored)
        }
        feed = null
    }

    /**
     * Ends the conversation: End on the bubble, Home or the notification, "that's all", or
     * silence. [say]: Valet says "Okay" first (not after silence or a tap: the tone and the
     * bubble say it's over).
     */
    fun endConversation(context: Context, say: Boolean) {
        main.post {
            val wasOn = active || listening
            active = false
            cancel()
            if (say) Voice.say(context.applicationContext, "Okay")
            else if (wasOn) Earcons.play(context, Earcons.Kind.ENDED)
            VoiceSession.stop(context.applicationContext)
            onEnded?.invoke()
        }
    }

    /** A spoken task's turns are over and no conversation is on: the mic session goes. */
    fun idle(context: Context) {
        main.post { if (!active && !listening) VoiceSession.stop(context.applicationContext) }
    }

    private fun clearTimers() {
        window?.let { main.removeCallbacks(it) }
        cap?.let { main.removeCallbacks(it) }
        stuck?.let { main.removeCallbacks(it) }
        stuck = null
        window = null
        cap = null
    }

    private const val RETRY_MS = 400L
    /** [lastEnd]: one breath stopped early, words coming with no name in them after a weak wake. */
    const val NO_NAME = "no name in the words so far"

    /** The longest one turn may run once the person is talking. */
    const val MAX_TURN_MS = 30_000L
}
