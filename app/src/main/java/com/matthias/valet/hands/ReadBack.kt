// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Exactly what the person is asked to approve (PRD "Safety": exact read-back): who, in which
 * app, and the full message, word for word. The ask card shows it now; the floating bubble's
 * "Needs me" state can show the same thing later.
 *
 * The approval is for this read-back only. Valet keeps the one the person said yes to, and
 * before it acts it builds the read-back again from the screen. If the person, the app or the
 * message is different in any way, it asks again. Only the person's tap on the card records
 * a yes, never the model.
 */
data class ReadBack(
    /** The button's word and the action: "Send", "Call". */
    val verb: String,
    /** The person as Valet will reach them: the chat's title, or the contact's name. */
    val person: String,
    /** The app it happens in ("WhatsApp", "Phone"), or null if Android won't say. */
    val app: String?,
    /** The full message, for a send; null for a call. */
    val message: String? = null,
    /** The number, when Valet dials it itself. */
    val number: String? = null,
    /** For a call in an app: a video call. */
    val video: Boolean = false,
    /**
     * For a phone call on a phone with two SIMs: the SIM it goes from, as the phone names it
     * ("Work", else "SIM 2"). Null with one SIM, or while the person still picks one ([sims]).
     * Never the SIM's number.
     */
    val from: String? = null,
    /**
     * For a phone call on a phone set to "Ask every time": the SIMs to pick from, as the phone
     * names them ("Work", "Personal"), one button each on the card.
     */
    val sims: List<String> = emptyList(),
    /**
     * [number] is an emergency number. Android lets only the phone's own dialler ring one, so
     * Valet opens the keypad with it and the person taps Call:
     * the card says so plainly, and its button is [EMERGENCY_VERB].
     */
    val emergency: Boolean = false,
) {
    /**
     * "Send this message?", "Call Mummy (555 0142)?", "Call Mum on WhatsApp (video)?",
     * "Call Mum (555 0142) from Work?". Plain words only, so it can be read aloud as it is.
     */
    val title: String get() = when {
        emergency -> emergencyLine(person, number) + " Open the keypad with it?"
        message != null -> "$verb this message?"
        number != null -> "$verb $person ($number)" + (from?.let { " from $it" } ?: "") + "?"
        app != null -> "$verb $person on $app" + (if (video) " (video)" else "") + "?"
        else -> "$verb $person?"
    }

    /** One line for the bubble's "Needs you" while the card shows the rest: "Send to Mummy in WhatsApp?" */
    val short: String get() = if (message != null) "$verb to $person" + (app?.let { " in $it" } ?: "") + "?" else title

    /** The card's rows, label then value, with the message in full. */
    fun rows(): List<Pair<String, String>> = listOfNotNull(
        "To" to (person + if (message != null && number != null) " ($number)" else ""),
        app?.let { "In" to it },
        from?.let { "From" to it },
        message?.let { "Message" to it },
    )

    companion object {
        
        const val EMERGENCY_VERB = "Open keypad"
        /** "112 is an emergency number." or "Rescue's number, 112, is an emergency number." */
        fun emergencyLine(person: String, number: String?): String =
            if (number == null || person == number) "${number ?: person} is an emergency number."
            else "$person's number, $number, is an emergency number."

        /** The app named on the screen's first line, "App: WhatsApp" → "WhatsApp". */
        fun appOf(screenText: String?): String? =
            screenText?.lineSequence()?.firstOrNull()?.takeIf { it.startsWith("App: ") }?.removePrefix("App: ")?.trim()?.ifEmpty { null }
    }
}
