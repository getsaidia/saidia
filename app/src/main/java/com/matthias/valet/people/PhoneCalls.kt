// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import org.json.JSONObject

/**
 * Phone calls that actually ring (before, only the number showed on the keypad: Valet fell back
 * to the dialler because it had never been allowed to place calls). The decisions, apart from
 * Android, so they can be tested: whether this device can call at all, which SIM, whether to
 * ask for the Phone permission now, and the plain lines for each ending. [PhoneSims] reads
 * the phone; ActionRunner places the call.
 *
 * SIMs (research: developer.android.com TelecomManager and SubscriptionManager). Two SIMs
 * follow Android's default calling SIM, and Valet asks only when Android itself would ask:
 * - the phone's own default calling SIM is used whenever one is set
 *   (TelecomManager.getUserSelectedOutgoingPhoneAccount, null for "Ask every time"), and the
 *   card names it ("From Work"), so the person sees where the call goes from;
 * - no default ("Ask every time"): Valet asks instead of Android, on its card and out loud, with
 *   one button per SIM ([SimPlan.Ask]). The person's tap, or the SIM's name said aloud, picks
 *   it, and the call goes through that SIM directly, so Android's picker doesn't come up too.
 *   Nothing is remembered: the next call asks again;
 * - one SIM, or SIMs Valet can't read yet (no Phone permission): the phone decides as it
 *   always does, and the card names no SIM.
 * A SIM is named as the phone names it ([named]: the name in the phone's SIM settings, which
 * the person can change, "Work"), else by its slot ("SIM 1"). Never by its number.
  */
object PhoneCalls {

    /**
     * One SIM that can make calls: its phone account ([component], [id]), its slot (0 = SIM 1),
     * and the phone's own name for it ([name], from [named]), if it has one Valet can use.
     */
    data class Sim(val component: String, val id: String, val slot: Int, val name: String? = null) {
        /**
         * "SIM 1 (MTN)", or "SIM 1" when the phone has no name for it: the number leads, so the
         * person can just say "1" (Redmi: "saying the sim name was bad").
         * Aloud it's only "SIM 1" (VoiceApproval).
         */
        val label: String get() = "SIM ${slot + 1}" + (name?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
        /** The phone account, which stays the same while the SIM stays in: how the phone's default is matched. */
        val key: String get() = "$component|$id"

        fun toJson(): JSONObject = JSONObject().put("component", component).put("id", id).put("slot", slot)
            .apply { name?.let { put("name", it) } }

        companion object {
            fun fromJson(o: JSONObject): Sim? {
                val component = o.optString("component").ifBlank { return null }
                val id = o.optString("id").ifBlank { return null }
                val name = if (o.isNull("name")) null else o.optString("name").trim().ifEmpty { null }
                return Sim(component, id, o.optInt("slot", 0).coerceAtLeast(0), name)
            }
        }
    }

    /**
     * [sims] with each one's [Sim.name] as the phone shows it (SubscriptionInfo.getDisplayName,
     * which the person can rename, "Work"), shown after the slot: "SIM 1 (Work)". None where it
     * adds nothing: a blank name, one another SIM has too (two SIMs both called "Vodafone"), or a
     * slot's own name ("SIM 1"). Those read "SIM 1".
     */
    fun named(sims: List<Sim>): List<Sim> {
        val trimmed = sims.map { it.copy(name = it.name?.trim()?.ifEmpty { null }) }
        val names = trimmed.mapNotNull { it.name?.lowercase() }
        return trimmed.map { s ->
            val n = s.name?.lowercase()
            if (n != null && (names.count { it == n } > 1 || SLOT_NAME.matches(n))) s.copy(name = null) else s
        }
    }

    private val SLOT_NAME = Regex("^sim ?\\d+$")

    /** What the phone's SIM slots say, without any permission (TelephonyManager.getSimState). */
    enum class SimState { Ready, Absent, Locked, Other }

    /** Whether this device can make a phone call now. */
    enum class Line { Ready, NoPhone, NoSim, SimLocked }

    /**
     * [voiceCapable]: the device has a phone (tablets and data-only devices don't). [slots]: each
     * SIM slot's state. Any slot ready is enough; a slot still starting up isn't held against it.
     */
    /**
     * Whether the device is a phone, from any of Android's signals. FEATURE_TELEPHONY_CALLING is
     * required only of devices that launched on Android 13 or later: a phone upgraded to 13 often
     * doesn't declare it (Redmi, HyperOS on Android 13, was refused). Only a
     * device with none of them, such as a Wi-Fi-only tablet, is refused.
     */
    fun canCall(callingFeature: Boolean, telephonyFeature: Boolean, phoneType: Boolean, voiceCapable: Boolean, dialer: Boolean) =
        callingFeature || telephonyFeature || phoneType || voiceCapable || dialer

    fun line(voiceCapable: Boolean, slots: List<SimState>): Line = when {
        !voiceCapable -> Line.NoPhone
        slots.any { it == SimState.Ready } -> Line.Ready
        slots.any { it == SimState.Locked } -> Line.SimLocked
        slots.isEmpty() || slots.all { it == SimState.Absent } -> Line.NoSim
        else -> Line.Ready
    }

    /** Why there's no call, before anything is shown or rung; null when the device can call. [who]: as the person said it. */
    fun cantCall(line: Line, who: String): String? = when (line) {
        Line.Ready -> null
        Line.NoPhone -> "This device can't make phone calls. No call was made. You can say \u201ccall $who on WhatsApp\u201d instead."
        Line.NoSim -> "There's no SIM card in this phone, so it can't make phone calls. No call was made."
        Line.SimLocked -> "The SIM card is locked. Unlock it with its PIN, then try again. No call was made."
    }

    fun endedBy(line: Line): String = when (line) {
        Line.Ready -> "ready"
        Line.NoPhone -> "no_phone"
        Line.NoSim -> "no_sim"
        Line.SimLocked -> "sim_locked"
    }

    /** Which SIM a call goes from. */
    sealed class SimPlan {
        /** One SIM, or SIMs Valet can't read: the phone decides, and the card names none. */
        data object Phone : SimPlan()
        /** The phone's own default: named on the card when there are two or more SIMs. */
        data class Use(val sim: Sim) : SimPlan()
        /** No default ("Ask every time"): the person picks one of [options] on the card or out loud, never the model. */
        data class Ask(val options: List<Sim>) : SimPlan()
    }

    /**
     * [sims]: the SIMs that can call, or null if Valet may not read them. [phoneDefault]: the key
     * of the phone's default calling SIM, if one is set; a default for a SIM that's no longer in
     * counts as none. [mayCall]: Valet may place calls itself. Without that the dialler opens
     * and the person picks the SIM there, so Valet doesn't ask which first.
     */
    fun plan(sims: List<Sim>?, phoneDefault: String?, mayCall: Boolean = true): SimPlan {
        if (sims == null || sims.size < 2) return SimPlan.Phone
        sims.firstOrNull { it.key == phoneDefault }?.let { return SimPlan.Use(it) }
        return if (mayCall) SimPlan.Ask(sims.sortedBy { it.slot }) else SimPlan.Phone
    }

    /**
     * The phone account a call from [sim] goes through: its component (flattened) and id, as
     * PhoneSims.place puts them in EXTRA_PHONE_ACCOUNT_HANDLE.
     */
    fun account(sim: Sim): Pair<String, String> = sim.component to sim.id

    /** What happens after the person's Allow, by whether Valet may place calls. */
    enum class Step {
        /** Ring now. */
        Call,
        /** Ask for the Phone permission now, with one line why, then ring (or open the dialler on a no). */
        AskFirst,
    }

    /**
     * [granted]: Valet may place calls. Without it Android's own question comes up in place, every
     * time a call needs it: after a "Don't ask again" Android answers no at
     * once, and the dialler opens with the number.
     */
    fun step(granted: Boolean): Step = if (granted) Step.Call else Step.AskFirst

    /** The line on the permission screen, above Android's own question. */
    fun permissionReason(name: String) = "To ring $name now, Saidia needs to make phone calls. You still OK every call."

    // ----- ActionRunner's results (first word "ok" or "failed", as every result) -----

    fun calling(name: String, sim: Sim?) = "ok: calling $name" + (sim?.let { " from ${it.label}" } ?: "")
    fun callingPhonePicks(name: String) = "ok: calling $name; $PHONE_PICKS"
    fun dialler(name: String) = "ok: the dialler is open with $name's number; $TAP_CALL"
    /** An emergency number: Valet never rings one, even after the OK (Emergency.kt). */
    fun emergencyDialler(name: String) = "ok: the dialler is open with $name's number; $EMERGENCY, so Saidia doesn't ring it; $TAP_CALL"
    /**
     * The result once Valet asked Android to ring: "calling" only when a call has started ([inCall]
     * true) or Valet can't tell (null, as before). False: Android didn't ring it (it opened the
     * dialler instead, as for a number only the dialler may ring), so the person taps Call.
     */
    fun afterPlace(inCall: Boolean?, name: String, sim: Sim?, phonePicks: Boolean): String = when {
        phonePicks -> callingPhonePicks(name) // the phone's own SIM picker is up: no call until they pick
        inCall == false -> notStarted(name)
        else -> calling(name, sim)
    }
    /** Android didn't ring it: the dialler may be open with the number. */
    fun notStarted(name: String) = "ok: the phone didn't start the call; the dialler may be open with $name's number; $NOT_STARTED; $TAP_CALL"
    fun simGone(sim: Sim) = "failed: ${sim.label} isn't in the phone any more"
    const val CANT_CALL = "failed: this device can't make phone calls"

    private const val TAP_CALL = "tap the green Call button"
    private const val EMERGENCY = "it's an emergency number"
    private const val PHONE_PICKS = "the phone asks which SIM"
    private const val NOT_STARTED = "no call started"

    /** The line the person sees and hears after a call that worked: from [result], ActionRunner's. */
    fun doneLine(result: String, name: String, number: String): String = when {
        EMERGENCY in result -> "The dialler is open with $name's number ($number). " +
            "It's an emergency number, so Saidia doesn't ring it: tap the green Call button."
        NOT_STARTED in result -> "Your phone didn't start the call to $name ($number). " +
            "If the keypad is open with the number, tap the green Call button."
        // Draft wording: the settings pointer is gone (never send the person to settings).
        TAP_CALL in result -> "The dialler is open with $name's number ($number). Tap the green Call button."
        PHONE_PICKS in result -> "Calling $name ($number). Your phone asks which SIM: pick one on the screen."
        else -> "Calling $name ($number)" + (from(result, name)?.let { " from $it" } ?: "") + "."
    }

    /** The SIM a call went from, as [calling] named it ("Work", "SIM 2"); null when none was named. */
    fun from(result: String, name: String): String? =
        result.removePrefix("ok: calling $name").takeIf { it != result && it.startsWith(" from ") }?.removePrefix(" from ")?.ifEmpty { null }

    /** Whether [result] only opened the dialler, so nothing is ringing yet. */
    fun onlyDialler(result: String) = TAP_CALL in result
}
