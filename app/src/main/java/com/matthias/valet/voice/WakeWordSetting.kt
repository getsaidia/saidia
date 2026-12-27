// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context

/**
 * "Hey Felix": Saidia listening for its name with the app closed:
 * with the screen on only, on the phone only, nothing written or sent before the name, a silent
 * low notification while it's on. [WakeWord] listens and keeps the setting; this is
 * Settings' wording, the notification's wording and the hand-off into a voice turn ([heard]).
 * The phrase is always "Hey Felix": the model is trained on it, whatever the voice name.
 * Wording is draft, except the consent line, which is agreed.
 */
object WakeWordSetting {

    /** The wake model's name, whatever the voice name. */
    const val NAME = "Felix"
    const val PHRASE = "Hey $NAME"

    const val TITLE = "Listen for \u201c$PHRASE\u201d"

    /** Beside the title until a model passes a live test. */
    const val IN_TESTING = "In testing"

    /**
     * Whether a wake model exists for voice [name]: Felix's only. With another name the switch is
     * off and can't be turned on, so Saidia never answers to a name the person changed.
     * A new model's name goes here.
     */
    fun hasModel(name: String): Boolean = name.trim().equals(VoiceName.DEFAULT, ignoreCase = true)

    /** The switch's caption with a [name] that has no model. Draft. */
    /** The switch's title for the name chosen: [TITLE] for Felix, the person's own name otherwise. */
    fun title(name: String) = "Listen for \u201cHey $name\u201d"
    fun noModelFor(name: String) = "\u201cHey $name\u201d can\u2019t wake Saidia yet. Tap the mic, or double-tap the bubble."

    /** The person picked voice [name]: with no model for it, the listener goes off, and stays off until they turn it on again. */
    fun nameChanged(context: Context, name: String) {
        if (!hasModel(name) && WakeWord.enabled(context)) WakeWord.setEnabled(context, false)
    }

    /** The switch's caption: what it does now. */
    fun caption(state: WakeWord.State): String = when (state) {
        WakeWord.State.Off -> "Off: tap the mic, or double-tap the bubble"
        WakeWord.State.Starting -> STARTING
        WakeWord.State.Listening -> "On: say \u201c$PHRASE\u201d while the screen is on, even with Saidia closed"
        WakeWord.State.NoModel -> NOT_INSTALLED
        WakeWord.State.NoMic -> NEEDS_MIC
        is WakeWord.State.Paused -> paused(state.why)
    }

    fun paused(why: WakeWord.Pause): String = when (why) {
        WakeWord.Pause.ScreenOff -> "Paused while the screen is off"
        WakeWord.Pause.Call -> "Paused during a call"
        WakeWord.Pause.OtherApp -> "Paused: another app is using the microphone"
        WakeWord.Pause.Turn -> "Paused while Saidia listens or works"
        WakeWord.Pause.LowBattery -> "Paused: battery saver is on, or the battery is low"
    }

    /**
     * "Hey Felix, what's my battery?" in one breath ([OneBreath]). False turns it off for everyone, with
     * nothing held: "Hey Felix", the start sound, then the request.
     *
     * Off in the public build: on a Xiaomi tablet it engaged but gave 0 of 3
     * right answers. The tablet's test app keeps it on.
     */
    const val ONE_BREATH = false

    const val CONSENT_TITLE = "Listen for \u201c$PHRASE\u201d?"

    /**
     * CONSENT: approved exactly as written; don't change it without asking. True while the detector runs on the
     * phone, holds at most
     * [OneBreath.HOLD_FRAMES] in memory and has no file, log or network path before the name. If the
     * battery measurement changes what's true, ask again. A change to what it says needs a new
     * [CONSENT_VERSION].
     */
    const val CONSENT = "While your screen is on, Saidia listens on this phone for \u201c$PHRASE\u201d, even when the Saidia app is closed. " +
        "It holds only the last few seconds of sound, in memory, and keeps erasing them. " +
        "Nothing is saved or sent anywhere until you say \u201c$PHRASE\u201d; then what you say with it is used for your request, " +
        "as when you tap the mic. A quiet notification shows while this is on, and it uses some battery."

    /**
     * CONSENT: the line approved before one breath, exactly as written; don't change it
     * without asking. Shown where nothing is held ([ONE_BREATH] off): true while the detector keeps no
     * audio and has no network path before the name.
     */
    const val CONSENT_NOTHING_HELD = "While your screen is on, Saidia listens on this phone for \u201c$PHRASE\u201d, even when it\u2019s closed. " +
        "Nothing is recorded or sent until you say it. A quiet notification shows while this is on, and it uses some battery."

    /** The line the person is asked to agree to: the one that is true of this build. */
    fun consentShown(oneBreath: Boolean = ONE_BREATH) = if (oneBreath) CONSENT else CONSENT_NOTHING_HELD

    /** What a Turn on agrees to: [CONSENT_VERSION] with one breath, else 1, so holding sound is asked about when it comes. */
    fun versionAgreed(oneBreath: Boolean = ONE_BREATH) = if (oneBreath) CONSENT_VERSION else 1

    /** 1: "Nothing is recorded or sent until you say it". 2: the last few seconds are held in memory. */
    private const val CONSENT_VERSION = 2
    private const val KEY_AGREED = "consent"

    /** The person tapped Turn on under [consentShown]. */
    fun agreed(context: Context) {
        WakeWord.guard(context).tryAgain()
        prefs(context).edit().putInt(KEY_AGREED, versionAgreed()).apply()
    }

    /**
     * Whether sound may be held: only for someone who agreed to the line that says so. Turned on under
     * the old line, "Hey Felix" goes on as it was, holding nothing, until it's turned on again.
     */
    fun holdAgreed(context: Context) = holdAgreed(prefs(context).getInt(KEY_AGREED, 1))
    fun holdAgreed(version: Int) = version >= CONSENT_VERSION

    private fun prefs(context: Context) = context.getSharedPreferences("wake_word", Context.MODE_PRIVATE)

    const val TURN_ON = "Turn on"
    const val NOT_NOW = "Not now"
    const val NEEDS_MIC = "Allow the microphone first, then turn this on"

    /**
     * CONSENT/PRIVACY wording. The always-on mic never runs without its visible
     * indicator, the notification the person accepted: no notifications,
     * no "Hey Felix". Shown when they're refused, or were turned off in Android's settings.
     */
    const val NEEDS_NOTICE = "Saidia shows a notification while it listens for \u201c$PHRASE\u201d. Allow notifications to turn this on."

    /** "Hey Felix" went off because notifications were turned off, for the switch's caption. */
    var offForNotice = false

    /** Whether the voice session's notification can show: the app's notifications on, and its channel not blocked. */
    fun indicatorAllowed(context: Context): Boolean {
        if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val channel = context.getSystemService(android.app.NotificationManager::class.java).getNotificationChannel(VoiceSession.CHANNEL)
            if (channel != null && channel.importance == android.app.NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    /** When Saidia opens: notifications were turned off in Android's settings, so "Hey Felix" goes off too. */
    fun checkIndicator(context: Context) {
        if (WakeWord.enabled(context) && !canHear(context)) {
            com.matthias.valet.Logs.status("Valet", "wake word off: no speech on the phone to hear the request with")
            WakeWord.setEnabled(context, false)
        }
        WakeWord.recover(context)
        if (WakeWord.guard(context).tellOnce()) android.widget.Toast.makeText(context, COULDNT_START, android.widget.Toast.LENGTH_LONG).show()
        if (WakeWord.enabled(context) && !indicatorAllowed(context)) {
            com.matthias.valet.Logs.status("Valet", "wake word off: notifications are off, so there'd be no indicator")
            WakeWord.setEnabled(context, false)
            offForNotice = true
        }
    }

    /** The voice session's notification while the switch is on. */
    const val NOTICE_TITLE = "Listening for \u201c$PHRASE\u201d"
    const val NOTICE_TURN_OFF = "Turn off"
    /** The notification's text: why it waits; null while it listens. */
    fun noticeText(state: WakeWord.State): String? = when (state) {
        is WakeWord.State.Paused -> paused(state.why)
        WakeWord.State.Starting -> STARTING
        WakeWord.State.NoModel -> NOT_INSTALLED
        WakeWord.State.NoMic -> "Saidia needs the microphone for this"
        else -> null
    }

    /**
     * After the name Saidia listens with speech on the phone, which Android has from version 12 and
     * not every phone has. Without it a wake could only end in "I can't listen from here" (Samsung A10s, Android 11), so there the switch can't be turned on and nothing listens.
     */
    fun canHear(sdk: Int, speechOnPhone: Boolean) = sdk >= 31 && speechOnPhone
    fun canHear(context: Context) = canHear(android.os.Build.VERSION.SDK_INT,
        SpeechInput.choiceFor(context) == SpeechChoice.Recogniser.ON_DEVICE)

    /** The switch's caption where [canHear] is false. Draft. */
    fun needsSpeech(sdk: Int) = if (sdk < 31) "\u201c$PHRASE\u201d needs Android 12 or later"
        else "\u201c$PHRASE\u201d needs speech recognition on this phone, which it doesn\u2019t have"

    const val STARTING = "Starting\u2026"

    /** The wake library killed the app at its last start ([WakeGuard]). Draft. */
    const val COULDNT_START = "\u201c$PHRASE\u201d turned itself off because it couldn\u2019t start on this phone."

    const val NOT_INSTALLED = "The wake word isn\u2019t installed yet"

    /**
     * The detector heard the name (it has stopped its own recording): the same voice turn as the
     * bubble's double tap ([com.matthias.valet.brain.Tasks.talk]), which also pauses a running task
     * to listen. [WakeWord] resumes once the turn is over. [sound]: they were still talking, so
     * their words after the name come from it. [wake]: how sure the wake was.
     */
    fun heard(context: Context, sound: SoundFeed? = null, wake: WakeSureness? = null) {
        val app = context.applicationContext
        if (SpeechInput.inCall(app)) { sound?.close(); WakeWord.resume(); return } // the person's call is theirs
        com.matthias.valet.brain.Tasks.talk(app, byName = true, sound = sound, wake = wake)
    }

    /** Whether to start the listener again: switched on, allowed to run and show itself, and not running. */
    fun shouldRestart(enabled: Boolean, alive: Boolean, micAllowed: Boolean, indicatorAllowed: Boolean) =
        enabled && !alive && micAllowed && indicatorAllowed

    /**
     * Saidia's process came back (an update, a phone restart) or its screen opened: "Hey Felix" listens
     * again if its switch is on. From the screen, and from the accessibility service as Android
     * connects it, which after an update or a restart happens with no tap.
     */
    fun ensureListening(context: Context, inFront: Boolean) {
        if (!canHear(context)) return
        if (WakeWord.recover(context)) return
        if (!shouldRestart(WakeWord.enabled(context), WakeWord.alive,
                context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                indicatorAllowed(context))) return
        install(context) // no screen may have opened yet to hook it up: heard with nothing to do
        WakeWord.restart(context, inFront)
    }

    /** Hooks the hand-off up once, at app start. */
    fun install(context: Context) {
        val app = context.applicationContext
        WakeWord.onHeard = { sound, wake -> heard(app, sound, wake) }
    }
}
