// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.provider.Settings

/**
 * Trusted shortcuts: set a timer, set an alarm,
 * open a settings page, open the dialler with a number, through Android's own intents
 * instead of a dozen taps.
 *
 * They come only from Valet's own code or the person's tools, never from the model: the
 * tools' model parser (valet_brain.clean) doesn't know them, and Valet refuses one in a
 * step the tools mark as the model's. Opening the dialler still waits for the person's
 * OK ([RiskCheck]), even though it only fills in the number.
 */
object Shortcuts {

    /** Settings pages by a plain name, to Android's intent action for each. */
    val PAGES: Map<String, String> = linkedMapOf(
        "settings" to Settings.ACTION_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "network" to Settings.ACTION_WIRELESS_SETTINGS,
        "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "battery" to "android.intent.action.POWER_USAGE_SUMMARY",
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "security" to Settings.ACTION_SECURITY_SETTINGS,
        "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        "date" to Settings.ACTION_DATE_SETTINGS,
        "language" to Settings.ACTION_LOCALE_SETTINGS,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
    )

    /** A phone number as people write it: digits, with +, spaces, brackets, dashes, * and #. */
    private val NUMBER = Regex("^\\+?[0-9*#][0-9*#() -]{1,30}$")

    fun validNumber(number: String) = NUMBER.matches(number.trim()) && number.count { it.isDigit() } >= 2

    /** The longest timer accepted: 24 hours. */
    const val MAX_TIMER_SECONDS = 24 * 60 * 60
}
