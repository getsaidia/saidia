// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.json.JSONObject

/**
 * What Valet says aloud when a task ends (PRD "Voice out"): one short line, such as "Opened
 * WhatsApp", "Timer set for 10 minutes" or "Done". It is built only from Valet's own words and
 * the routed command, never from the model's text or anything read off the screen, so no
 * message text is ever spoken here. (The approval read-back is [Voice.readBack], separately.)
 */
object VoiceLines {

    /** A reason as spoken: no closing full stop, like the other lines here. */
    private fun said(reason: String?) = reason?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }

    /**
     * The line for a task that ended with [endedBy]; [answer] is the phone question's answer, [action]
     * the routed command. [shown]: the model answered the person in words now on screen; those words
     * may come from their messages, so they're never spoken, only pointed at. [reason]: the run's
     * own reason in Valet's words ([com.matthias.valet.brain.TaskLoop.Outcome.reason]), said for a
     * failure instead of a general line: never "the details are on screen".
     */
    fun forOutcome(endedBy: String, action: JSONObject? = null, answer: String? = null, shown: Boolean = false,
                   reason: String? = null, checked: Boolean = true): String = when (endedBy) {
        "answer" -> answer ?: "Done"
        "pattern" -> action?.let { forAction(it) } ?: "Done"
        // An answer on screen is announced by its own plan ([forAnswer]). Without one, only the model
        // says it's done: said so.
        "done" -> if (checked || answer != null || shown) "Done" else com.matthias.valet.brain.TaskLoop.NOT_CHECKED_LINE.removeSuffix(".")
        "skill", "check_success" -> "Done"
        // "Saidia checked: auto-rotate is off." (TaskLoop.CHECKED): Saidia's own line, from Android's values.
        "checked" -> answer ?: "Done"
        // The run is over by then: the card had no answer in time. Not "Waiting for your OK".
        "held" -> said(reason) ?: "No answer on the card, so I didn't do it"
        "declined" -> "Okay, I didn't do it"
        "stopped" -> "Stopped"
        "test_stop" -> "Stopped by a test"
        // Valet's own line, never the screen's: why it stopped at a private screen (PrivateScreens).
        "private" -> answer ?: "Stopped"
        "payment" -> com.matthias.valet.hands.PaymentStep.LINE
        "brain_offline" -> said(reason) ?: "I couldn't do that"
        "cloud_not_agreed" -> "The cloud needs your OK first. Open Saidia to give it"
        "sign_in_needed" -> com.matthias.valet.brain.SignInWords.SPOKEN
        "valet_silent" -> "Saidia's service isn't answering"
        "needs_access" -> "I need notification access first. Open Saidia to turn it on"
        // Failures say why, in Valet's words: never the model's reason, which may quote the screen.
        "gave_up" -> said(reason) ?: "I couldn't do that"
        "step_limit", "loop_stop", "false_done" -> said(reason) ?: "I couldn't do that"
        "taken_over" -> "Okay, the phone is yours"
        else -> said(reason) ?: "I couldn't do that"
    }

    /**
     * After "what are my new notifications?": only the count. The summary is private text, and
     * private text is read aloud only while the person approves it (PRD "Voice out").
     */
    fun forNotifications(count: Int): String = when (count) {
        0 -> "No new notifications"
        1 -> "You have 1 notification. The summary is on screen"
        else -> "You have $count notifications. The summary is on screen"
    }

    /**
     * What Valet says when an answer is ready, by [ReadAloud]'s plan. [lead]: "Done", or the
     * notification count line; [notifications]: the answer is the notification summary. Null:
     * say nothing (Silent, or TalkBack reads the answer from the screen). Names only the sender Valet matched, or a place.
     */
    fun forAnswer(plan: ReadAloud.Plan, lead: String = "Done", notifications: Boolean = false): String? {
        val it = if (notifications) "the summary" else "the answer"
        return when (plan) {
            ReadAloud.Plan.Quiet, ReadAloud.Plan.ToTalkBack -> null
            ReadAloud.Plan.Locked -> "$lead. Unlock your phone to see $it"
            is ReadAloud.Plan.Speak -> if (notifications) "$lead. ${plan.text}" else plan.text
            // Ruling 5: where it's from, then the question. The app's name is Valet's
            // own knowledge (which apps the run read), never the model's words.
            is ReadAloud.Plan.Ask -> "$lead. ${from(plan.source)}Want me to read ${if (notifications) "the summary" else "it"}?"
            is ReadAloud.Plan.Point -> plan.source?.let { "$lead. It's from $it" } ?: lead
            ReadAloud.Plan.Withheld -> "$lead. It has a code in it, so I won't read it aloud"
        }
    }

    private fun from(source: String?) = source?.let { "It's from $it. " } ?: ""

    /** "You have 6 notifications", the lead before the summary's line. */
    fun countLead(count: Int): String = if (count == 1) "You have 1 notification" else "You have $count notifications"

    /** The line for a routed command that worked. */
    fun forAction(action: JSONObject): String = when (action.optString("action")) {
        "open_app" -> if (action.optString("copy") == "second") "Opened your second ${action.optString("name")}" else "Opened ${action.optString("name")}"
        "close_app" -> if (action.optBoolean("was_open", true)) "Closed ${action.optString("name")}" else "${action.optString("name")} wasn't open"
        // Never the message itself: that's read aloud only while asking (PRD "Voice out").
        "send_message" -> "Sent to ${action.optString("name")}"
        "shortcut" -> when (action.optString("name")) {
            "set_timer" -> if (action.optBoolean("reminder")) "I'll remind you in ${duration(action.optInt("seconds"))}: ${action.optString("label")}"
                else "Timer set for ${duration(action.optInt("seconds"))}"
            // Said for someone not looking, where "Done" told them nothing (Samsung).
            "torch" -> if (action.optBoolean("on", true)) "Flashlight on" else "Flashlight off"
            // Draft: the calendar's editor is open, filled in; the person keeps it.
            // Drafts.
            "web_search" -> "Here's what the web found"
            "directions" -> "Here it is in your maps app"
            "volume" -> when (action.optString("op")) {
                "up" -> "Volume up"
                "down" -> "Volume down"
                "mute" -> "Sound muted"
                "unmute" -> "Sound back on"
                else -> "Volume set to ${action.optInt("percent")}%"
            }
            "calendar_add" -> "Your event is ready in your calendar. Check it, then tap Save"
            "sms" -> if (action.optBoolean("instead")) "${action.optString("contact")} isn't on WhatsApp here, so I've written a text. Tap Send when you're ready"
                else "I've written it. Tap Send when you're ready"
            // Drafts. Said only once the alarm sound has stopped (ActionRunner.stopRinging).
            "clock" -> when (action.optString("what")) {
                "stop_alarm" -> "Alarm stopped"
                "snooze_alarm" -> "Alarm snoozed"
                "stop_timer" -> "Timer stopped"
                "show_alarms" -> "Here are your alarms"
                "show_timers" -> "Here are your timers"
                else -> "Done"
            }
            "set_alarm" -> if (action.optBoolean("reminder"))
                "I'll remind you at ${com.matthias.valet.data.ClockWords.time(action.optInt("hour"), action.optInt("minute"))}: ${action.optString("label")}"
                else "Alarm set for ${com.matthias.valet.data.ClockWords.time(action.optInt("hour"), action.optInt("minute"))}" +
                (action.optString("label").ifBlank { null }?.let { " called $it" } ?: "")
            "settings_page" -> "${pageName(action.optString("page"))} settings are open"
            "call" -> if (action.optBoolean("dialler")) "Tap the green Call button"
                else "Calling ${action.optString("contact")}" + (action.optString("from").ifEmpty { null }?.let { " from ${it.replace(SIM_NAME, "")}" } ?: "")
            "whatsapp_call" -> (if (action.optBoolean("video")) "Video calling " else "Calling ") + "${action.optString("contact")} on WhatsApp"
            "youtube_search" -> "Here's YouTube's search"
            // As the call ending that stops at the dialler ("Tap the green Call button").
            "dial" -> "The number's ready. Tap the green Call button"
            else -> "Done"
        }
        else -> "Done"
    }

    /** "10 minutes", "1 hour 30 minutes", "45 seconds". */
    fun duration(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return listOfNotNull(
            h.takeIf { it > 0 }?.let { "$it hour" + if (it == 1) "" else "s" },
            m.takeIf { it > 0 }?.let { "$it minute" + if (it == 1) "" else "s" },
            s.takeIf { it > 0 || seconds == 0 }?.let { "$it second" + if (it == 1) "" else "s" },
        ).joinToString(" ")
    }

    private fun pageName(page: String) = when (page) {
        "wifi" -> "Wi-Fi"
        "settings" -> "Phone"
        "airplane" -> "Airplane mode"
        "date" -> "Date and time"
        else -> page.replaceFirstChar { it.uppercase() }
    }

    /** "SIM 2 (Personal)" is said "SIM 2": the number only. */
    private val SIM_NAME = Regex("(?<=^SIM \\d{1,2})\\s*\\(.*\\)$")
}
