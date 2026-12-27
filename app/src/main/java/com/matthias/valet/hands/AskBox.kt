// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Valet's question during a task, answered without leaving the app the person is in:
 * a small box over the current app with the question itself in large type, its
 * choices to tap (which "Busoye"), a text field and the mic. The task side
 * ([com.matthias.valet.brain.Tasks]) sets [ask]; Valet's accessibility service draws it
 * ([AskBoxOverlay]) while it's set; the voice side ([com.matthias.valet.voice.QuestionByVoice])
 * sets [mic]. While the box is up the bubble steps aside: the box says everything it would.
 */
object AskBoxBoard {

    /** One question: [choices] one line each, tapped by number; [again]: asked again after an unclear answer. */
    data class Ask(val question: String, val choices: List<String> = emptyList(), val again: Boolean = false,
                   val startedAt: Long = System.currentTimeMillis())

    /** What the mic is doing, for the box's line ([micLine]). */
    enum class Mic { Off, Speaking, Listening, Heard, Waiting }

    var ask by mutableStateOf<Ask?>(null)
        private set

    private var micNow by mutableStateOf(Mic.Off)
    var mic: Mic
        get() = micNow
        set(value) { if (value != micNow) { micNow = value; onWords?.invoke() } }

    private var heardNow by mutableStateOf("")
    /**
     * The words heard so far, shown in the text field as they come: a touch
     * on the field stops the mic and leaves them there to fix.
     */
    var heard: String
        get() = heardNow
        set(value) { if (value != heardNow) { heardNow = value; onWords?.invoke() } }

    /** [mic] or [heard] changed, for the notification ([com.matthias.valet.brain.QuestionNotice]). */
    @Volatile var onWords: (() -> Unit)? = null

    /** The person tapped the field: speech and mic stop at once, and the keyboard opens (the box's own doing). */
    @Volatile var onTyping: () -> Unit = {}
    /** The mic button: listen now. */
    @Volatile var onMic: () -> Unit = {}
    /** An answer: typed and sent, or a choice tapped (its number, "2"). */
    @Volatile var onAnswer: (String) -> Unit = {}
    /** Cancel: the task stops, nothing more is done. */
    @Volatile var onCancel: () -> Unit = {}

    /** The service, to add or remove the window (posted to its main thread). */
    @Volatile var onChange: (() -> Unit)? = null

    @Volatile private var gone: CountDownLatch? = null

    fun show(a: Ask) {
        ask = a
        heard = ""
        mic = Mic.Off
        gone = CountDownLatch(1)
        onChange?.invoke()
    }

    /**
     * Takes the box away and waits (up to [waitMs]) until its window is gone, so whatever reads the
     * screen next sees the app again with its own focus.
     */
    fun clearAndWait(waitMs: Long = 1_000) {
        val g = gone
        ask = null
        heard = ""
        mic = Mic.Off
        val change = onChange
        if (change == null) { gone = null; return } // no service to draw it: nothing on screen
        change()
        g?.await(waitMs, TimeUnit.MILLISECONDS)
        gone = null
    }

    /** From the service, once the window is removed (or was never added). */
    fun removed() {
        gone?.countDown()
    }

    /** The question as the box shows it: a which-one question without its list, which is shown below it. */
    fun shown(a: Ask): String = com.matthias.valet.voice.AskAloud.shortQuestion(a.question, a.choices)

    /** The box's line under the question. */
    fun micLine(mic: Mic): String? = when (mic) {
        Mic.Off -> null
        Mic.Speaking -> null
        Mic.Listening -> LISTENING
        Mic.Heard -> FIX
        Mic.Waiting -> WAITING
    }

    const val TITLE = "Saidia asks"
    const val LISTENING = "Listening\u2026"
    const val FIX = "Tap the words to fix them"
    const val WAITING = "Waiting for you"
    const val FIELD_HINT = "Type your answer"
    const val SEND = "Send"
    const val CANCEL = "Cancel"
    const val MIC = "Answer by voice"
}
