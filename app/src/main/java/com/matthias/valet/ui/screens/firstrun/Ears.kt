// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.matthias.valet.voice.SpeechChoice
import com.matthias.valet.voice.SpeechInput
import com.matthias.valet.voice.Voice

/**
 * The first run's own listening, for its practice lines ("Hello Felix", "Turn on the flashlight",
 * "Stop", "Send Hi to myself"). Uses the same recogniser as Home's mic ([SpeechInput]), and the
 * same OK for a recogniser that isn't on the phone.
 */
class Ears(private val context: Context) : SpeechInput.Listener {
    var listening by mutableStateOf(false); private set
    var words by mutableStateOf(""); private set
    var note by mutableStateOf(""); private set
    /** Tapped, and the mic isn't open yet: "Getting ready…", not "Listening". */
    var starting by mutableStateOf(false); private set
    /** The person stopped talking and the words are being finished: the mic's slow pulse. */
    var thinking by mutableStateOf(false); private set
    /** Whether voice can work here, found before the first tap ([precheck]); null while finding out. */
    var check by mutableStateOf<SpeechChoice.Check?>(null); private set

    /** Finds out whether voice can work, and starts a model download if one can help ([SpeechInput.check]). */
    fun precheck() {
        SpeechInput.warm(context, okGiven()) // the first tap shouldn't wait for the speech service
        val ok = okGiven()
        input.check(ok) { c ->
            // Only the phone's speech service can hear this person: use it, and say so once; never ask.
            if (c.ready == SpeechChoice.Ready.ASK_PHONE_SERVICE && !ok) {
                com.matthias.valet.voice.PhoneSpeech.needed(context)?.let { told = it }
                precheck()
            } else check = c
        }
    }

    /** The once-only line that the phone's speech service sends the voice to Google ([com.matthias.valet.voice.PhoneSpeech.GOOGLE_LINE]). */
    var told by mutableStateOf<String?>(null); private set

    /** The mic can be offered: voice works, perhaps in another variety of the language. */
    val canListen: Boolean
        get() = check?.ready.let { it == SpeechChoice.Ready.READY || it == SpeechChoice.Ready.OTHER_LANGUAGE || it == SpeechChoice.Ready.PHONE_SERVICE }

    /** The plain line about voice before tapping, or null when it just works. */
    fun line(): String? = check?.let { SpeechChoice.checkLine(it, java.util.Locale.getDefault().toLanguageTag()) }
    private var onHeard: ((SpeechInput.Heard) -> Unit)? = null
    private val input = SpeechInput(context, this)

    private fun okGiven() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DEFAULT_OK, false)

    /**
     * Listens once; [then] gets what was heard. Tapping again while listening stops and uses what
     * was said. [keepOpenMs]: how long an answer is waited for before the recogniser's own end
     * counts ([SpeechChoice.listenOn]).
     */
    fun listen(keepOpenMs: Long = SpeechChoice.EARLY_MS, then: (SpeechInput.Heard) -> Unit) {
        if (listening) { input.stop(); return }
        onHeard = then
        words = ""; note = ""
        starting = true
        Voice.stop() // never hear Valet's own voice as the person's
        input.start(okGiven(), BIAS, keepOpenMs)
    }

    /** Press-and-hold let go: use what was said so far. */
    fun stop() = input.stop()

    /** The mic is being held down ([on]) or was let go: while held, it listens until let go. */
    fun holding(on: Boolean) { input.held = on }

    fun cancel() { input.cancel(); listening = false; starting = false; thinking = false }

    override fun onListening() { listening = true; starting = false }

    override fun onSpeechEnd() { listening = false; thinking = true }
    override fun onPartial(text: String) { words = text }
    override fun onFinal(heard: SpeechInput.Heard) {
        listening = false; starting = false; thinking = false
        words = heard.text
        onHeard?.invoke(heard)
    }
    override fun onError(code: Int, message: String) {
        listening = false; starting = false; thinking = false; note = message
        if (code == SpeechInput.NEEDS_PHONE_SERVICE && !okGiven()) {
            // Speech on the phone found it can't do the language: the phone's service, told once, and listen again.
            com.matthias.valet.voice.PhoneSpeech.needed(context)?.let { told = it }
            note = ""
            onHeard?.let { then -> listen(then = then) }
        }
    }

    companion object {
        /** Shared with Home's mic (MainActivity), which asks the same question. */
        const val PREFS = "voice"
        const val KEY_DEFAULT_OK = "default_recogniser_ok"
        private val BIAS = listOf("Hello", "flashlight", "torch", "stop", "send", "yes", "cancel")
    }
}

/** [Ears] for one screen: stops listening when Valet leaves the screen, and is let go with it. */
@Composable
fun rememberEars(): Ears {
    val context = LocalContext.current
    val ears = remember { Ears(context) }
    LaunchedEffect(ears) { ears.precheck() } // before the first tap: can voice work here?
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) ears.cancel() }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch); ears.cancel() }
    }
    return ears
}
