// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.data.RunStatus

/**
 * What Valet's floating bubble says while a task runs (the PRD's "The bubble"), as plain
 * data: the task side sets a [State], and [face] turns it into the words and buttons the
 * overlay draws ([BubbleOverlay]). Kept free of Android so it can be tested.
 *
 * Waiting is what makes a slow agent feel broken. Past about 10 seconds people need to see
 * that something is still happening (Nielsen's response-time limits), so the bubble always
 * shows the step and the time so far, and says "Still thinking" once [SLOW_MS] pass with no
 * new step.
 */
object Bubble {

    /**
     * "You said: “Alarm set for 6:30”": the spoken request, over the card while Saidia asks the person
     * (a question, or the Allow / Don't card) and at the ending, so a mishearing shows at once (a Xiaomi tablet
     * heard another phone's "Alarm set for 6:30" and asked about an
     * alarm). Null for a typed request, a working pill, or an answer. Draft wording.
     */
    fun heardLine(state: State, heard: String?, card: String? = null): String? {
        val words = heard?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val asking = state is Asking || (state is Working && card != null) || (state is Ended && state.answer == null)
        return if (asking) "$YOU_SAID \u201c${words.take(HEARD_MAX)}${if (words.length > HEARD_MAX) "\u2026" else ""}\u201d" else null
    }
    const val YOU_SAID = "You said:"
    private const val HEARD_MAX = 80

    /** No new step for this long: "Still thinking". */
    const val SLOW_MS = 5_000L

    sealed interface State

    /**
     * The person is speaking: their words so far. [followUp]: conversation mode's listen after
     * Valet spoke ([com.matthias.valet.voice.Conversation]), with End conversation.
     */
    data class Listening(val words: String, val followUp: Boolean = false) : State

    /**
     * Step [step] under way: [doing] in plain words, or null while the brain picks the step.
     * [canSwitch]: a private run (the phone's own model), so "Still thinking" offers Switch to cloud.
     */
    data class Working(val step: Int, val doing: String?, val startedAt: Long, val stepAt: Long, val canSwitch: Boolean = false) : State

    /**
     * Valet asked the person something; the answer is typed in Valet (or the notification), or said
     * in a spoken task. [listening]: the mic is open for the answer now ([com.matthias.valet.voice.QuestionByVoice]).
     */
    data class Asking(val question: String, val startedAt: Long, val listening: Boolean = false) : State

    /** The person took over: Valet waits, and reads the screen again when they hand back. */
    data class Paused(val step: Int, val startedAt: Long) : State

    /**
     * The task ended. [answered]: the person already gave a thumb (or, before 25 Dec, said whether
     * it worked). [answer]: what they asked to be told, docked at the foot of the screen
     * ([docked]); [private] when it may hold message or notification text, which the lock screen
     * never shows. [explained]: Valet already said why nothing was done (a refusal, missing setup),
     * so there are no thumbs; [retryable]: of those, one where Try again can work (the brain was
     * out of reach).
     */
    data class Ended(val status: RunStatus, val what: String, val seconds: Long, val answered: Boolean = false,
                     val answer: String? = null, val private: Boolean = true, val offerRead: Boolean = false,
                     val explained: Boolean = false, val retryable: Boolean = false,
                     /** The cloud failed and the phone's model can try: "Try on the phone" (PRD "When the cloud fails"). */
                     val phoneOffer: Boolean = false,
                     /** "On the phone" with no model downloaded: a Download button ([Button.Download]). */
                     val modelMissing: Boolean = false,
                     /** Saidia Cloud with nobody signed in: a Sign in button ([Button.SignIn]). */
                     val signIn: Boolean = false,
                     /** A chat answer ([com.matthias.valet.brain.ChatAnswer]): nothing was done, so it isn't "Done". */
                     val chat: Boolean = false) : State

    enum class Button(val label: String) {
        Stop("Stop"), TakeOver("Pause"), HandBack("Carry on"), Cancel("Cancel"),
        /** Answer the model's question in Valet; also an answer's "Show all", which opens Valet where Home shows it in full. */
        Answer("Answer"),
        /** The optional thumbs at an ending (the labels are TalkBack's): what "Yes" and "No" to "Did that work?" did. */
        Worked("It worked"), DidNotWork("It didn't work"),
        Dismiss("Dismiss"), TryAgain("Try again"),
        /** Read the answer aloud: the person's tap is their OK to hear it (inside the answer block, not a chip). */
        ReadIt("Read it aloud"),
        /** A slow private run: stop it and run the same goal once with Gemini. */
        SwitchToCloud("Switch to cloud"),
        /** The cloud failed: run the same goal once on the phone's own model. */
        TryOnPhone("Try on the phone"),
        /** The phone's model isn't downloaded: open its download. */
        Download("Download"),
        /** Saidia Cloud needs an account: opens Saidia's sign-in screen. Draft wording. */
        SignIn("Sign in"),
        /** Conversation mode's off switch while Valet listens for a follow-up. */
        EndConversation("End conversation"),
        /** Talk to Valet over any app: what a double tap on the bubble does, as a button for TalkBack. */
        Talk("Speak to Saidia"),
    }

    /**
     * Valet's turn and the person's look different: "Working" while Valet acts, this while it waits
     * on them (a question, an OK), on the bubble and on Home. Draft; was "Needs you".
     */
    const val WAITING = "Waiting for you"

    /** A chat answer's title while Saidia says it, and after (draft wording). */
    const val ANSWERING = "Answering"
    const val ANSWERED = "Answered"

    enum class Tone { Busy, Waiting, NeedsYou, Good, Bad }

    /**
     * What the bubble shows. [title]: the main line. [detail]: a second line, or null.
     * [clock]: time so far ("0:12"), or null. [buttons]: the chips (on the working pill, Stop is
     * its red square). [opens]: the working pill has more behind a tap (Take over, Switch to
     * cloud). [thumbs]: an ending's optional thumbs up and down, which fade after [THUMBS_MS].
     */
    data class Face(
        val title: String,
        val detail: String?,
        val clock: String?,
        val buttons: List<Button>,
        val tone: Tone,
        val thumbs: Boolean = false,
        val answer: String? = null,
        val answerPrivate: Boolean = true,
        val offerRead: Boolean = false,
        val opens: Boolean = false,
    )

    /**
     * How long an ending's thumbs stay before they fade: a few seconds, and no answer is fine.
     * Optional thumbs that
     * fade replace the required "Did that work?", which asked a question on every ending.
     */
    const val THUMBS_MS = 8_000L

    /**
     * Whether [face]'s thumbs are still up [shownMs] after the ending appeared, or after Saidia
     * finished saying it: they wait while it's [speaking]. With a screen
     * reader on they stay as long as the ending does: finding them by swiping takes longer than
     * a glance (WCAG 2.2.1, timing adjustable).
     */
    fun thumbsShown(face: Face, shownMs: Long, screenReader: Boolean, speaking: Boolean = false): Boolean =
        face.thumbs && (screenReader || speaking || shownMs < THUMBS_MS)

    /**
     * How long an ending stays full size before it shrinks to the dot, which brings it back with
     * a tap: the answer card covered the foot of the screen for minutes, over the person's own
     * buttons (who chose the dot). [SHRINK_MIN_MS] for "Done" or a short
     * answer, more for a longer one, to read it, up to [SHRINK_MAX_MS]. [hasAction]: the card has a
     * button to act on (Try again, Try on the phone): it stays the longest, [SHRINK_MAX_MS], so a
     * person who looked away still finds it (Samsung: it shrank after about 5 s). Null
     * with a screen reader: nothing moves away by itself (WCAG 2.2.1).
     */
    fun shrinkAfterMs(answer: String?, screenReader: Boolean, hasAction: Boolean = false): Long? = when {
        screenReader -> null
        hasAction -> SHRINK_MAX_MS
        answer == null -> SHRINK_MIN_MS
        else -> (SHRINK_MIN_MS + (answer.length - SHORT_ANSWER_CHARS).coerceAtLeast(0) * READ_MS_PER_CHAR).coerceAtMost(SHRINK_MAX_MS)
    }

    /**
     * The longest an ending waits for Saidia's voice, before it shrinks or closes as usual: a speech
     * engine that never says it's done must not keep it up for ever.
     */
    const val VOICE_WAIT_MS = 120_000L

    /** Whether an ending still waits for the voice, [saidForMs] after it began. */
    fun waitsForVoice(speaking: Boolean, saidForMs: Long): Boolean = speaking && saidForMs < VOICE_WAIT_MS

    /** Returns once [speaking] is false, or after [VOICE_WAIT_MS] whatever it says. */
    suspend fun untilQuiet(speaking: () -> Boolean, pause: suspend (Long) -> Unit) {
        var waited = 0L
        while (waitsForVoice(speaking(), waited)) { pause(VOICE_LOOK_MS); waited += VOICE_LOOK_MS }
    }
    private const val VOICE_LOOK_MS = 500L

    const val SHRINK_MIN_MS = THUMBS_MS
    const val SHRINK_MAX_MS = 20_000L

    /** The buttons that do something, which keep an ending full size longer ([shrinkAfterMs]). */
    val ACTIONS = setOf(Button.TryAgain, Button.TryOnPhone, Button.Download, Button.SignIn)
    /** About 15 characters a second, an unhurried reading pace. */
    const val READ_MS_PER_CHAR = 65L

    /**
     * An ending with an answer docks at the foot of the screen, full width, rather than floating
     * mid-screen: on the Samsung A10s (720 x 1520, text size 110%) the floating answer bubble
     * measured 306 x 239 dp, 28% of the screen's height, over the rows the answer came from.
     */
    fun docked(state: State): Boolean = state is Ended && state.answer != null

    /**
     * A docked answer short enough for one row beside its thumbs and X; a longer one gets a
     * second row (Show all, Read it aloud, the thumbs). About two lines of the row on a 360 dp phone.
     */
    fun shortAnswer(answer: String, offerRead: Boolean): Boolean =
        !offerRead && '\n' !in answer && answer.length <= SHORT_ANSWER_CHARS

    /** The longest [shortAnswer]. */
    const val SHORT_ANSWER_CHARS = 60

    /** A docked answer shows at most this many lines, then Show all: the bubble stays under a quarter of the screen. */
    const val ANSWER_LINES = 3

    /** The follow-up's line before the person speaks. */
    const val FOLLOW_UP_HINT = "Say what's next, or “that's all”"

    /** How the ending of a run the person said no to begins (TaskLoop's "declined"). */
    const val SAID_NO = "You said no."

    /** Shown instead of a private [Face.answer] while the phone is locked. */
    const val LOCKED_ANSWER = "Unlock your phone to see the answer."

    /** The answer as the bubble shows it: in full, or [LOCKED_ANSWER] on a locked phone if it's private. */
    fun answerShown(face: Face, locked: Boolean): String? =
        face.answer?.let { if (locked && face.answerPrivate) LOCKED_ANSWER else it }

    /**
     * The face for [state] at [now]. [card]: the Allow / Don't card's question while it's up
     * ([AskCardOverlay]); the card has the buttons, so the bubble only points at it. [open]: the
     * person tapped the working pill open ([BubbleBoard.open]). [speaking]: Saidia is saying this answer now.
     */
    fun face(state: State, now: Long, card: String? = null, open: Boolean = false, speaking: Boolean = false): Face = when (state) {
        is Listening -> if (state.followUp) Face("Listening", state.words.ifBlank { FOLLOW_UP_HINT }, null, listOf(Button.EndConversation), Tone.Busy)
            else Face("Listening", state.words.ifBlank { "Say what you want done" }, null, listOf(Button.Cancel), Tone.Busy)
        is Working -> {
            val slow = now - state.stepAt >= SLOW_MS
            // Only Stop (and the X) on the pill while it works; Take over, and Switch to cloud when
            // offered, wait behind a tap. The pill stays one line, out of the way of the app being worked.
            val buttons = if (!open) listOf(Button.Stop)
                else listOf(Button.Stop, Button.TakeOver, Button.Talk) + listOfNotNull(Button.SwitchToCloud.takeIf { slow && state.canSwitch })
            when {
                card != null -> Face(WAITING, card, clock(now - state.startedAt), emptyList(), Tone.NeedsYou)
                slow -> Face("Still thinking", stepLine(state), clock(now - state.startedAt), buttons, Tone.Waiting, opens = true)
                else -> Face(stepLine(state), null, clock(now - state.startedAt), buttons, Tone.Busy, opens = true)
            }
        }
        // Listening for a spoken answer shows it, so a question doesn't look idle (Redmi).
        is Asking -> Face(if (state.listening) com.matthias.valet.voice.AskAloud.LISTENING_TITLE else WAITING, state.question,
            clock(now - state.startedAt), listOf(Button.Answer, Button.Stop), Tone.NeedsYou)
        is Paused -> Face("Paused: you have the phone", "Tap Carry on when you\u2019re ready",
            clock(now - state.startedAt), listOf(Button.HandBack, Button.Stop), Tone.Waiting)
        is Ended -> {
            val title = when (state.status) {
                RunStatus.Done -> if (!state.chat) "Done" else if (speaking) ANSWERING else ANSWERED
                RunStatus.Stopped -> "Stopped"
                RunStatus.Failed -> "Didn't finish"
            }
            // The X dismisses an ending, so there's no Dismiss chip: the thumbs and the X are icons,
            // not three text buttons, which took a row of the Samsung's answer bubble.
            val buttons = when {
                // No phone model: Download, which opens the Brain screen; trying again would fail the same way.
                state.modelMissing -> listOf(Button.Download)
                state.signIn -> listOf(Button.SignIn)
                state.explained -> listOfNotNull(Button.TryOnPhone.takeIf { state.phoneOffer }, Button.TryAgain.takeIf { state.retryable })
                state.status == RunStatus.Done -> emptyList()
                else -> listOf(Button.TryAgain)
            }
            // With an answer, no "Done in 4 steps." line: the answer says what happened.
            Face(title, state.what.takeIf { state.answer == null }, clock(state.seconds * 1000), buttons,
                if (state.status == RunStatus.Done) Tone.Good else Tone.Bad,
                thumbs = !state.answered && !state.explained,
                answer = state.answer, answerPrivate = state.private, offerRead = state.offerRead)
        }
    }

    /**
     * What the bubble's X does. While a task runs (or waits on the person) it only hides the
     * bubble to a small dot, because it can be in the way of the app being worked; the task goes
     * on, and Stop stays in the dot's bubble and the notification. An ending is dismissed, and
     * listening is cancelled, as their own buttons do.
     */
    enum class Close { Hide, Dismiss, Cancel }

    fun closeFor(state: State): Close = when (state) {
        is Listening -> Close.Cancel
        is Ended -> Close.Dismiss
        is Working, is Asking, is Paused -> Close.Hide
    }

    /** The X's words for TalkBack: what it does, and for Hide, that the task goes on. */
    fun closeLabel(close: Close): String = when (close) {
        Close.Hide -> "Hide the bubble. Saidia keeps working; tap the dot to bring it back"
        Close.Dismiss -> "Dismiss"
        Close.Cancel -> "Cancel listening"
    }

    /**
     * A hidden bubble comes back when [next] needs the person or tells them something new: a
     * question (a new one), the ending, listening, or a new task after an ending. Steps of the
     * same task leave it hidden, since being out of the way is why it was hidden.
     */
    fun bringsBack(prev: State?, next: State): Boolean = when (next) {
        is Asking -> prev !is Asking || prev.question != next.question
        is Ended -> prev !is Ended
        is Listening -> prev !is Listening
        is Working -> prev == null || prev is Ended || prev is Listening
        is Paused -> false
    }

    /**
     * The working pill stays open through the steps of one run (a step every few seconds would
     * otherwise snap it shut under the person's finger); anything else closes it again.
     */
    fun keepsOpen(prev: State?, next: State): Boolean =
        prev is Working && next is Working && prev.startedAt == next.startedAt

    /**
     * The hidden bubble's line, shown beside the dot for a moment after the X, so hiding never
     * looks like stopping. [notice]: the "Saidia is working" notification (with Stop) is up.
     */
    fun hiddenLine(state: State, face: Face, notice: Boolean): String = when {
        // The card's own title: a failed run's dot said "Done".
        state is Ended -> "${face.title} \u00b7 tap to see it again"
        face.tone == Tone.NeedsYou -> "Needs you \u00b7 tap to see"
        state is Paused -> "Paused \u00b7 tap to carry on"
        notice -> "Still working \u00b7 tap to see, or Stop in the notification"
        else -> "Still working \u00b7 tap to see or stop"
    }

    /** The dot's words for TalkBack: what Valet is doing, and how to get the bubble back. */
    fun dotLabel(state: State, face: Face): String = when {
        state is Ended -> "Saidia finished: ${face.title}. Tap to see it again"
        face.tone == Tone.NeedsYou -> "Saidia needs you: ${face.detail ?: face.title}. Tap to show the bubble"
        state is Paused -> "Saidia is paused while you have the phone. Tap to show the bubble, with Carry on"
        else -> "Saidia is still working: ${face.title}. Tap to show the bubble, with Stop"
    }

    /** "Step 2: tapping “Search”"; "Step 2: thinking" while the brain picks it; "Starting" before step 1. */
    fun stepLine(w: Working): String {
        val doing = w.doing ?: "thinking"
        return if (w.step < 1) doing.replaceFirstChar { it.uppercase() } else "Step ${w.step}: $doing"
    }

    /**
     * The ending's line: what it did when done; otherwise where it stopped ([step], [doing])
     * and why ([message], the loop's line: "Stopped: no progress in 5 steps").
     */
    fun endingText(status: RunStatus, message: String, step: Int, doing: String?): String {
        val where = when {
            step < 1 -> null
            doing != null -> "at step $step ($doing)"
            else -> "at step $step"
        }
        return when (status) {
            RunStatus.Done -> message
            // "Don't" on the Allow card: its own words ("You said no. No call was made.") say it best.
            // A private screen: Valet's line says why it stopped (PrivateScreens).
            RunStatus.Stopped -> if (message.startsWith(SAID_NO) || PrivateScreens.isEnding(message) || message == PaymentStep.LINE) message
                // The debug hook's stop: never "You stopped it".
                else if (message == com.matthias.valet.brain.TaskLoop.TEST_STOP_LINE)
                    listOfNotNull("A test stopped it", where).joinToString(" ") + ". Nothing more will run."
                else listOfNotNull("You stopped it", where).joinToString(" ") + ". Nothing more will run."
            RunStatus.Failed -> {
                val why = message.removePrefix("Stopped: ").replaceFirstChar { it.uppercase() }
                if (where == null) why else "Stopped $where. $why"
            }
        }
    }

    /** "0:07", "1:32". */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000)
        return "%d:%02d".format(s / 60, s % 60)
    }

    /** How a run that [endedBy] this ended, in the three ways the person sees ("done", "stopped" or "failed"). */
    fun statusOf(status: String): RunStatus = when (status) {
        "done" -> RunStatus.Done
        "stopped" -> RunStatus.Stopped
        else -> RunStatus.Failed
    }
}
