// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.Clip
import org.json.JSONObject

/**
 * One step in the person's words, for the bubble: "tapping “Search”", "opening WhatsApp".
 * The model's history keeps ModelView.named; this is only for showing. Kept short, because
 * the bubble is small and sits over the app being worked.
 */
object StepWords {

    private const val MAX = 40

    fun of(action: JSONObject, screen: String?): String {
        val target = target(action, screen)
        fun s(key: String) = Clip.quoted(Clip.headTail(action.optString(key), 24, 0))
        val words = when (action.optString("action")) {
            "tap" -> "tapping ${target ?: "the screen"}"
            "long_press" -> "long-pressing ${target ?: "the screen"}"
            "submit" -> "pressing Enter"
            "type" -> "typing ${s("text")}"
            "set_value" -> "setting ${target ?: "a value"}"
            "scroll_to_top" -> "scrolling to the top"
            "scroll" -> "scrolling ${action.optString("direction", "down")}"
            "swipe" -> "swiping ${action.optString("direction")}"
            "open_app" -> "opening ${action.optString("name")}"
            "close_app" -> "closing ${action.optString("name")}"
            "back" -> "going back"
            "home" -> "going to the home screen"
            "open_quick_settings" -> "opening Quick Settings"
            "open_notifications", "read_notifications", "summarise_notifications" -> "looking at your notifications"
            "wait" -> "waiting for the screen"
            "find_and_tap" -> "looking for ${s("text")}"
            "send_message" -> "messaging ${action.optString("name")}"
            "dial" -> "opening the dialler"
            "ask_user" -> "asking you"
            "done" -> "checking it's done"
            "shortcut" -> shortcut(action, past = false)
            else -> "working" // never the model's own word for it, such as "press_key [4]"
        }
        return Clip.headTail(words, MAX - 1, 0)
    }

    /**
     * What a code-only action did, for the ending: "Opened Wi-Fi settings", "Set a timer for
     * 10 minutes". Null for actions that have no plain words here (the caller keeps its own).
     */
    fun done(action: JSONObject): String? = when (action.optString("action")) {
        "shortcut" -> shortcut(action, past = true).replaceFirstChar { it.uppercase() }
        // Draft: the second of two copies, as asked.
        "open_app" -> if (action.optString("copy") == "second") "Opened your second ${action.optString("name")}" else "Opened ${action.optString("name")}"
        "close_app" -> if (action.optBoolean("was_open", true)) "Closed ${action.optString("name")}" else "${action.optString("name")} wasn't open"
        "home" -> "Went to the home screen"
        "back" -> "Went back"
        else -> null
    }

    /**
     * A screen step in the past, for the run page's step list: "Tapped “Send”", "Typed in “Message”",
     * "Scrolled down", with the element's words from [screen] (the screen the model saw) instead of
     * its number. Never what was typed: the list shows on the phone, but a typed message stays in
     * "See each step". Null for other actions (the caller keeps its own words; [done] is separate).
     */
    fun past(action: JSONObject, screen: String?): String? {
        // Only from the screen's own line for that element: without it, ModelView.named falls back
        // to the action itself, which for "type" holds the typed text.
        val number = action.opt("element")?.let { if (it is Number) it.toLong().toString() else it.toString() }
        val onScreen = number != null && screen != null && screen.lineSequence().any { it.trimStart().startsWith("[$number] ") }
        // The element alone, named as a plain tap: ModelView.named adds a type step's text (even empty), which never shows here.
        val bare = JSONObject().put("action", "tap").put("element", action.opt("element"))
        val target = if (onScreen) target(bare, screen) else null
        val words = when (action.optString("action")) {
            "tap" -> target?.let { "Tapped $it" } ?: "Tapped"
            "long_press" -> target?.let { "Pressed and held $it" } ?: "Pressed and held"
            "type" -> if (target != null) "Typed in $target" else "Typed"
            "set_value" -> "Set ${target ?: "a value"}"
            "submit" -> "Pressed Enter"
            "find_and_tap" -> "Tapped " + Clip.quoted(Clip.headTail(action.optString("text"), 24, 0))
            else -> return null
        }
        return Clip.headTail(words, 2 * MAX, 0)
    }

    /** A shortcut in words, "opening Wi-Fi settings" or, [past], "opened Wi-Fi settings". */
    private fun shortcut(action: JSONObject, past: Boolean): String {
        fun v(now: String, then: String) = if (past) then else now
        return when (action.optString("name")) {
            "set_timer" -> if (action.optBoolean("reminder"))
                "${v("setting", "set")} a reminder in ${duration(action.optInt("seconds"))}, \u201c${action.optString("label")}\u201d"
                else "${v("setting", "set")} a timer for ${duration(action.optInt("seconds"))}"
            "torch" -> "${v("turning", "turned")} the flashlight ${if (action.optBoolean("on", true)) "on" else "off"}"
            "web_search" -> "${v("searching", "searched")} the web for ${Clip.quoted(Clip.headTail(action.optString("query"), 24, 0))}"
            "directions" -> "${v("showing", "showed")} ${Clip.quoted(Clip.headTail(action.optString("place"), 24, 0))} in your maps app"
            "volume" -> when (action.optString("op")) {
                "up" -> v("turning the volume up", "turned the volume up")
                "down" -> v("turning the volume down", "turned the volume down")
                "mute" -> v("muting the sound", "muted the sound")
                "unmute" -> v("unmuting the sound", "unmuted the sound")
                else -> "${v("setting", "set")} the volume to ${action.optInt("percent")}%"
            }
            "calendar_add" -> "${v("opening", "opened")} a new calendar event, " + Clip.quoted(Clip.headTail(action.optString("title"), 32, 0)) +
                com.matthias.valet.hands.EventWords.whenWords(action.optString("day").ifEmpty { null },
                    if (action.has("start")) action.optInt("start") else null).let { if (it.isEmpty()) "" else " $it" }
            "clock" -> when (action.optString("what")) {
                "stop_alarm" -> "${v("stopping", "stopped")} the alarm"
                "snooze_alarm" -> "${v("snoozing", "snoozed")} the alarm"
                "stop_timer" -> "${v("stopping", "stopped")} the timer"
                "show_alarms" -> "${v("opening", "opened")} your alarms"
                "show_timers" -> "${v("opening", "opened")} your timers"
                else -> v("using the Clock", "used the Clock")
            }
            "set_alarm" -> if (action.optBoolean("reminder"))
                "${v("setting", "set")} a reminder for ${clock(action.optInt("hour"), action.optInt("minute"))}, \u201c${action.optString("label")}\u201d"
                else "${v("setting", "set")} an alarm for ${clock(action.optInt("hour"), action.optInt("minute"))}" +
                (action.optString("label").ifBlank { null }?.let { " called \u201c$it\u201d" } ?: "")
            "settings_page" -> "${v("opening", "opened")} ${PAGES[action.optString("page")] ?: "Settings"}"
            "youtube_search" -> "${v("searching", "searched")} YouTube for ${Clip.quoted(Clip.headTail(action.optString("query"), 24, 0))}"
            "play_search" -> "${v("playing", "played")} " + (action.optString("query").takeIf { it.isNotBlank() }
                ?.let { Clip.quoted(Clip.headTail(it, 24, 0)) + " " } ?: "") + "in " + appName(action.optString("app"))
            "dial" -> "${v("opening", "opened")} the dialler"
            "call" -> "${v("calling", "called")} ${action.optString("contact").ifEmpty { "the number" }}"
            "whatsapp_call" -> (if (action.optBoolean("video")) v("video calling", "video called") else v("calling", "called")) +
                " ${action.optString("contact")} on WhatsApp"
            "whatsapp_chat" -> "${v("opening", "opened")} the chat in WhatsApp"
            "sms" -> "${v("writing", "wrote")} a text to ${action.optString("contact")} in your messages app"
            else -> v("using a shortcut", "used a shortcut")
        }
    }

    /** 600 -> "10 minutes", 5400 -> "1 hour 30 minutes", 45 -> "45 seconds". */
    fun duration(seconds: Int): String {
        val h = seconds / 3600; val m = seconds % 3600 / 60; val s = seconds % 60
        fun unit(n: Int, w: String) = if (n == 1) "1 $w" else "$n ${w}s"
        return listOfNotNull(h.takeIf { it > 0 }?.let { unit(it, "hour") }, m.takeIf { it > 0 }?.let { unit(it, "minute") },
            s.takeIf { it > 0 || seconds == 0 }?.let { unit(it, "second") }).joinToString(" ")
    }

    /** 6, 30 -> "6:30 am"; 18, 5 -> "6:05 pm"; 0, 0 -> "12:00 am". */
    fun clock(hour: Int, minute: Int): String = com.matthias.valet.data.ClockWords.time(hour, minute)

    /** A music app's name from its package, for "playing … in Spotify". */
    private fun appName(pkg: String): String = when (pkg) {
        "com.spotify.music" -> "Spotify"
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        else -> "the music app"
    }

    private val PAGES = mapOf("wifi" to "Wi-Fi settings", "bluetooth" to "Bluetooth settings", "display" to "Display settings",
        "sound" to "Sound settings", "battery" to "Battery settings", "apps" to "App settings", "location" to "Location settings",
        "security" to "Security settings", "accessibility" to "Accessibility settings", "date" to "Date and time settings",
        "language" to "Language settings", "storage" to "Storage settings", "network" to "Network settings",
        "airplane" to "Airplane mode settings", "settings" to "Settings")

    /** The element's label in quotes ("“Wi-Fi”"), or its kind when it has none; null without an element. */
    private fun target(action: JSONObject, screen: String?): String? {
        if (!action.has("element")) return null
        // As a plain tap on it, so the text typed or the value set is never taken for its name.
        val named = ModelView.named(JSONObject().put("action", "tap").put("element", action.get("element")), screen)
        val label = Regex("\"(.*)\"$").find(named)?.groupValues?.get(1)
        // "id: search button" is the app's own code name, for the model: its kind instead.
        if (!label.isNullOrEmpty() && !label.startsWith("id: ")) return Clip.quoted(label)
        // "tap [4] button": the kind, which says more than the number.
        return named.substringAfter("] ", "").substringBefore(" \"").takeIf { it.isNotEmpty() && "[" !in it }
            ?.let { (if (it.first().lowercaseChar() in "aeiou") "an " else "a ") + it }
    }
}
