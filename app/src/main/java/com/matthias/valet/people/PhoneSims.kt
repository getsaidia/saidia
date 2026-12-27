// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/**
 * The phone's side of [PhoneCalls]: whether it can call, its SIMs and default, and placing the
 * call. Permissions (developer.android.com, TelecomManager and SubscriptionManager):
 * - TelephonyManager.getSimState(slot) and the device checks need none;
 * - listing the SIMs (getCallCapablePhoneAccounts, getActiveSubscriptionInfoList) and the
 *   default (getUserSelectedOutgoingPhoneAccount) need READ_PHONE_STATE;
 * - placing the call (placeCall) needs CALL_PHONE. Both are in Android's "Phone" group, asked
 *   for together in one question.
 * A SIM is named as the phone's SIM settings name it (SubscriptionInfo.getDisplayName, which
 * the person can rename, "Work"), else by its slot ([PhoneCalls.named]).
 * Never by its number, so getPhoneAccount's label (READ_PHONE_NUMBERS on Android 12+) isn't needed.
 */
class PhoneSims(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PhonePeople.PREFS, Context.MODE_PRIVATE)
    private val telephony get() = app.getSystemService(TelephonyManager::class.java)
    private val telecom get() = app.getSystemService(TelecomManager::class.java)

    /**
     * Valet keeps no SIM pick per contact: two SIMs follow Android's default, and with none Valet
     * asks on every call. Picks an older Valet saved are dropped here.
     */
    init {
        if (prefs.contains(KEY_OLD_PICKS)) prefs.edit().remove(KEY_OLD_PICKS).apply()
    }

    val mayCall get() = granted(Manifest.permission.CALL_PHONE)
    private val mayReadSims get() = granted(Manifest.permission.READ_PHONE_STATE)

    /** The person said no when Valet asked, after an Allow: it doesn't ask again on every call. */
    var refusedCalls: Boolean
        get() = prefs.getBoolean(KEY_REFUSED, false)
        set(v) { prefs.edit().putBoolean(KEY_REFUSED, v).apply() }

    private fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Whether the device can make a phone call now: a phone, and a SIM that's ready. */
    fun line(): PhoneCalls.Line {
        val pm = app.packageManager
        val t = telephony ?: return PhoneCalls.Line.NoPhone
        @Suppress("DEPRECATION")
        val voice = PhoneCalls.canCall(
            callingFeature = Build.VERSION.SDK_INT >= 33 && pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CALLING),
            telephonyFeature = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
            phoneType = t.phoneType != TelephonyManager.PHONE_TYPE_NONE,
            voiceCapable = if (Build.VERSION.SDK_INT >= 35) t.isDeviceVoiceCapable else t.isVoiceCapable,
            dialer = Intent(Intent.ACTION_DIAL, Uri.parse("tel:")).resolveActivity(pm) != null,
        )
        @Suppress("DEPRECATION")
        val slots = if (Build.VERSION.SDK_INT >= 30) t.activeModemCount else t.phoneCount
        return PhoneCalls.line(voice, (0 until slots).map { state(t.getSimState(it)) })
    }

    private fun state(s: Int) = when (s) {
        TelephonyManager.SIM_STATE_READY -> PhoneCalls.SimState.Ready
        TelephonyManager.SIM_STATE_ABSENT -> PhoneCalls.SimState.Absent
        TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED,
        TelephonyManager.SIM_STATE_NETWORK_LOCKED, TelephonyManager.SIM_STATE_PERM_DISABLED -> PhoneCalls.SimState.Locked
        else -> PhoneCalls.SimState.Other
    }

    /** The SIMs that can call, or null when Valet may not read them (or Android won't say). */
    fun sims(): List<PhoneCalls.Sim>? {
        if (!mayReadSims) return null
        val tc = telecom ?: return null
        return try {
            val handles = tc.callCapablePhoneAccounts
            val subs = app.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            val t = telephony
            val rows = handles.map { h ->
                val subId = if (Build.VERSION.SDK_INT >= 30) runCatching { t?.getSubscriptionId(h) }.getOrNull() else h.id.toIntOrNull()
                // Before Android 10 a SIM's phone account id is often its ICCID, which Valet may still read then.
                @Suppress("DEPRECATION")
                h to (subs.firstOrNull { it.subscriptionId == subId } ?: subs.firstOrNull { Build.VERSION.SDK_INT < 29 && it.iccId == h.id })
            }
            // An account that isn't a SIM (a SIP line) has no subscription: left out when the others do have one.
            val simRows = if (rows.any { it.second != null }) rows.filter { it.second != null } else rows
            PhoneCalls.named(simRows.mapIndexed { i, (h, info) ->
                val slot = info?.simSlotIndex?.takeIf { it >= 0 } ?: i
                PhoneCalls.Sim(h.componentName.flattenToString(), h.id, slot, info?.displayName?.toString())
            })
        } catch (e: SecurityException) {
            null
        }
    }

    /** The key of the phone's own default calling SIM, or null for none ("Ask every time") or unknown. */
    fun phoneDefault(): String? {
        if (!mayReadSims) return null
        val tc = telecom ?: return null
        return try {
            val h = if (Build.VERSION.SDK_INT >= 29) tc.userSelectedOutgoingPhoneAccount else tc.getDefaultOutgoingPhoneAccount("tel")
            h?.let { "${it.componentName.flattenToString()}|${it.id}" }
        } catch (e: SecurityException) {
            null
        }
    }

    /**
     * Rings [number] (needs CALL_PHONE), from [sim] when there is one (the phone's default, or the
     * SIM the person picked on the card): through Android's telecom service with the SIM's phone
     * account (EXTRA_PHONE_ACCOUNT_HANDLE, [PhoneCalls.account]), so Android doesn't ask which SIM
     * again. No [sim]: the phone uses its default, or asks which SIM itself.
     */
    fun place(number: String, sim: PhoneCalls.Sim?) {
        val extras = Bundle()
        if (sim != null) {
            val (flat, id) = PhoneCalls.account(sim)
            val component = ComponentName.unflattenFromString(flat) ?: throw IllegalArgumentException("bad SIM account")
            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, PhoneAccountHandle(component, id))
        }
        val tc = telecom ?: throw UnsupportedOperationException("no telecom service")
        tc.placeCall(Uri.fromParts("tel", number, null), extras)
    }

    /**
     * Whether a call is going on now (Telecom: dialling, ringing or connected), or null when Valet
     * may not tell (no READ_PHONE_STATE). After Valet asks Android to ring, it may open the dialler
     * instead, as for an emergency number: then no call has started.
     */
    fun inCall(): Boolean? =
        if (!mayReadSims) null else try { telecom?.isInCall } catch (e: SecurityException) { null }

    /** Whether [sim] is still one of the phone's calling SIMs (true when Valet can't tell). */
    fun stillIn(sim: PhoneCalls.Sim): Boolean = sims()?.any { it.key == sim.key } ?: true

    private companion object {
        /** Where an older Valet kept its per-contact SIM picks. */
        const val KEY_OLD_PICKS = "sim_picks"
        const val KEY_REFUSED = "refused_calls"
    }
}
