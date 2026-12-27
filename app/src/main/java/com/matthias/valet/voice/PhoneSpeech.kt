// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context

/**
 * When Saidia may use the phone's own speech service (usually Google's), which may send the
 * person's voice to Google. Asking at mic time was confusing: - Saidia Cloud: the phone's speech service by default,
 * said once in setup.
 * - This phone only: speech on the phone, its language pack downloaded in setup; where the phone
 *   has none, the phone's speech service, said once.
 * - Never a question at mic time.
 */
object PhoneSpeech {

    private const val KEY_TOLD = "phone_speech_told"

    /** Setup's microphone row, for Saidia Cloud. Draft. */
    const val CLOUD_LINE = "Your phone\u2019s speech service turns your voice into text."

    /** Setup's microphone row, this phone only, with speech on the phone. Draft. */
    const val ON_PHONE_LINE = "Your voice is turned into text on this phone."

    /** Said once, the first time only the phone's speech service can hear the person. Draft. */
    const val GOOGLE_LINE = "This phone can\u2019t turn your voice into text by itself, so your phone\u2019s speech service does it, " +
        "which sends your voice to Google."

    fun allowed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DEFAULT_OK, false)

    /** Lets Saidia use the phone's speech service from now on: no question, at mic time or later. */
    fun allow(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DEFAULT_OK, true).apply()
    }

    /**
     * Only the phone's speech service can hear the person: allows it, and returns [GOOGLE_LINE]
     * the first time (to show, and say where speaking is on), null after that.
     */
    fun needed(context: Context): String? {
        allow(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_TOLD, false)) return null
        prefs.edit().putBoolean(KEY_TOLD, true).apply()
        return GOOGLE_LINE
    }

    /** Saidia Cloud was agreed: the phone's speech service is the default, told in setup's row ([CLOUD_LINE]). */
    fun cloudAgreed(context: Context) {
        allow(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TOLD, true).apply()
    }

    // Shared with Home's mic and the first run's ([com.matthias.valet.ui.screens.firstrun.Ears]).
    private const val PREFS = "voice"
    private const val KEY_DEFAULT_OK = "default_recogniser_ok"
}
