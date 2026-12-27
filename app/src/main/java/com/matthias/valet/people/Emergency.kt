// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import android.content.Context
import android.os.Build
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager

/**
 * Emergency numbers are never rung by Valet, even after the person's OK (PRD): the dialler opens with the number filled in and the person taps Call. A contact
 * saved with an emergency number counts too, since the check is on the number itself.
 */
object Emergency {

    /**
     * 112 and 911 reach emergency services on any GSM phone in any country, so they count even
     * where Android can't say (a tablet with no SIM, no telephony). Everything else is Android's
     * own list for the phone's country and SIM.
     */
    private val EVERYWHERE = setOf("112", "911")

    /** The digits a dialler would ring: spaces, dashes, dots and brackets dropped. */
    fun digits(number: String): String = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }

    /** True for 112 and 911 however they're written; the part that doesn't need Android. */
    fun everywhere(number: String): Boolean = digits(number) in EVERYWHERE

    /** A label that is only a phone number, as a dialler's digits field or a contact's number row shows it. */
    private val NUMBER_ONLY = Regex("^\\+?[0-9][0-9 ().\\-]{1,30}$")

    /**
     * The emergency number on [screen] that a tap on a Call button there would ring, or null:
     * any element whose label, or text typed in it, is only a number that [isEmergency] says is
     * one. The dialler's digits field is labelled "Phone Number" and holds the digits as its text
     * (Google's Phone app, Android 15). Strict on purpose: a false alarm only means the person
     * taps Call themselves.
     */
    fun onScreen(screen: com.matthias.valet.hands.ScreenText, isEmergency: (String) -> Boolean): String? =
        screen.elements.flatMap { e -> listOfNotNull(e.label, e.node.text.takeUnless { e.node.showingHint }) }
            .map { it.trim() }.firstOrNull { NUMBER_ONLY.matches(it) && isEmergency(it) }

    /**
     * Whether [action] would have Valet ring an emergency number from [screen]: a tap on a Call
     * or Dial button while an emergency number shows. The Call action is checked in ActionRunner.
     */
    fun wouldRing(action: com.matthias.valet.hands.Action, screen: com.matthias.valet.hands.ScreenText?,
                  isEmergency: (String) -> Boolean): String? {
        screen ?: return null
        val n = when (action) {
            is com.matthias.valet.hands.Action.Tap -> action.element
            is com.matthias.valet.hands.Action.LongPress -> action.element
            is com.matthias.valet.hands.Action.Type -> action.element // typing into a button taps it
            else -> return null
        }
        if (!com.matthias.valet.hands.RiskCheck.startsCall(screen.element(n))) return null
        return onScreen(screen, isEmergency)
    }

    
    fun refusal(number: String) =
        "failed: not done: $number is an emergency number, and Saidia never calls one; the person taps Call themselves"

    fun isEmergency(context: Context, number: String): Boolean {
        val n = digits(number)
        if (n.isEmpty()) return false
        if (everywhere(n)) return true
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                context.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(n) == true
            } else {
                @Suppress("DEPRECATION")
                PhoneNumberUtils.isEmergencyNumber(n)
            }
        } catch (e: RuntimeException) {
            false // no telephony on this device: only the numbers above
        }
    }
}
