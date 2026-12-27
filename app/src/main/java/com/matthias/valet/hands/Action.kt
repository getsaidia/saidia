// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import com.matthias.valet.people.PhoneCalls

enum class Direction { Up, Down, Left, Right }

/**
 * One thing Valet can do, as listed in the plan's actions table.
 * The model sends these as JSON, like {"action":"tap","element":7}.
 *
 * Directions:
 * - scroll "down" shows what's further down the list (your finger moves up).
 * - swipe "left" moves your finger to the left, like turning a page forward.
 */
sealed class Action {
    companion object {
        /**
         * Shortcuts whose app works unseen (EXTRA_SKIP_UI): no window to wait for, no screen change
         * to wait for. Their own checks read Android (the next alarm), not the screen.
         */
        fun showsNothing(action: Action) = Commands.traits(action).showsNothing
    }

    /** [confirmed]: the person OK'd it (see [RiskCheck]); only the tool or app sets it, after asking. */
    data class Tap(val element: Int, val confirmed: Boolean = false) : Action()
    data class LongPress(val element: Int, val confirmed: Boolean = false) : Action()
    data class Type(val element: Int, val text: String) : Action()
    data class Scroll(val direction: Direction, val element: Int? = null) : Action()
    /** Scrolls the list ([element], else the biggest) all the way back to its top, and confirms it ([ScrollTop]). */
    data class ScrollToTop(val element: Int? = null) : Action()
    /** Without an element, across the middle of the screen; with one, inside that element. */
    data class Swipe(val direction: Direction, val element: Int? = null) : Action()
    /** Presses the keyboard's Enter / Search / Go key on the field being typed into (or [element]). */
    data class Submit(val element: Int? = null, val confirmed: Boolean = false) : Action()
    /** Sets a slider to [percent] of its range, 0–100. */
    data class SetValue(val element: Int, val percent: Int) : Action()
    /**
     * [fresh]: start the app on its main page in a new task, even if it's already in front,
     * instead of bringing back the page it was left on. Only Valet's own skills set it (the
     * model's open_app has no such field); it reads the same in the model's history. [strict]:
     * only an app with that very name, give or take spaces and a letter or two ([AppMatch]); for an
     * app Valet picked out of a longer request ("order food on chow deck").
     */
    data class OpenApp(val name: String, val fresh: Boolean = false, val strict: Boolean = false) : Action()
    /** Closes an app: Recents, its card removed, checked gone ([CloseApp]). Valet's own route only, never the model's. */
    data class CloseApp(val name: String) : Action()
    data object Back : Action()
    data object Home : Action()
    data object OpenQuickSettings : Action()
    data object OpenNotifications : Action()
    data object Wait : Action()
    data class AskUser(val question: String) : Action()
    data object Done : Action()

    /**
     * Taps the element whose label is [text] ([FindMatch]), scrolling
     * the list ([element], else the largest) to find it when it isn't on screen yet. The tap
     * itself is a normal tap, with every check a tap gets. [scrolls] is Valet's own count
     * while it searches; the parser never sets it.
     */
    data class FindAndTap(val text: String, val element: Int? = null, val confirmed: Boolean = false, val scrolls: Int = 0) : Action()

    /**
     * Sends [text] in the chat called [name] in the messaging app in front ([MessageFlow]): never without the
     * person's OK ([confirmed]), and "ok" only once the
     * text shows in the chat. [step] is Valet's own count while it works; the parser never sets it.
     * [cancel]: the person said no, so clear the text it typed from the box instead of sending
     * (only the tool or app sets it, after asking, like [confirmed]).
     */
    data class SendMessage(val name: String, val text: String, val confirmed: Boolean = false, val step: Int = 0,
                           val cancel: Boolean = false,
                           /** Their number, digits only: a chat titled with it (or ending in it) is theirs too ([MessageFlow.sameChat]). */
                           val number: String? = null) : Action()

    // Trusted shortcuts ([Shortcuts]): never from the model.
    /** [reminder]: "remind me in 20 minutes to …" ([ReminderWords]): said as a reminder, not a timer. */
    data class SetTimer(val seconds: Int, val label: String? = null, val reminder: Boolean = false) : Action()
    /** The flashlight on or off: first run's first task, done by code (no permission needed). */
    data class Torch(val on: Boolean) : Action()
    /** [reminder]: "remind me at 6 to …" ([ReminderWords]): said as a reminder, not an alarm. */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null, val reminder: Boolean = false) : Action()
    /**
     * Asks the Clock app to stop or snooze the ringing alarm, stop the timer, or show the
     * alarms or timers: AlarmClock's own intents, so no screen and no model.
     * Stop and snooze count as done only once no alarm sound plays ([ActionRunner]); a clock that
     * ignores the intent is stopped from its notification's own button.
     */
    data class Clock(val kind: ClockKind) : Action()
    /**
     * Opens the calendar's own new-event editor filled in ([EventWords]): the person checks it
     * and taps Save, so nothing is kept without them. [day] today, tomorrow or a weekday (null:
     * the editor's default); [start] minutes after midnight, null for all day.
     */
    /** The phone's own web search for [query] (ACTION_WEB_SEARCH): its search app shows the results. */
    data class WebSearch(val query: String) : Action()
    /** The default maps app showing [place] (a geo: link): directions are a tap away there. */
    data class Directions(val place: String) : Action()
    /** The media volume: [op] up, down, mute, unmute or set ([percent] 0 to 100); read back after. */
    data class Volume(val op: String, val percent: Int? = null) : Action()
    data class AddEvent(val title: String, val day: String? = null, val start: Int? = null, val minutes: Int = 60,
                        val note: String? = null) : Action()
    data class OpenSettingsPage(val page: String) : Action()
    /** Opens the dialler with [number] filled in; it doesn't call. Still needs the person's OK. */
    data class Dial(val number: String, val confirmed: Boolean = false) : Action()
    /**
     * Calls [number], the contact [name] (PRD task 6): never without the person's OK on the card.
     * Rings straight away when Valet may place calls (CALL_PHONE, asked for after the first
     * Allow), else opens the dialler with it. [sim]: the SIM it rings from, the phone's default
     * on a phone with two, or the one the person picked. [sims]: on a phone set to "Ask every
     * time", the SIMs the card offers, one button each; the person's pick becomes [sim].
     * Neither: the phone decides as it always does.
     */
    data class Call(val number: String, val name: String, val confirmed: Boolean = false,
                    val sim: PhoneCalls.Sim? = null, val sims: List<PhoneCalls.Sim> = emptyList()) : Action()
    /**
     * A WhatsApp voice or [video] call to the contact [name], through WhatsApp's own [row] in
     * the phone's contacts ([com.matthias.valet.people.WhatsAppCalls]): never without the
     * person's OK on the card, and never a phone call instead.
     */
    data class WhatsAppCall(val row: Long, val name: String, val video: Boolean = false, val confirmed: Boolean = false) : Action()
    /**
     * Opens WhatsApp's chat with [number] (full international digits) with [text] in the box,
     * through WhatsApp's own click-to-chat link (PRD task 7). It sends nothing: send_message
     * then checks the chat, asks the person and taps Send.
     */
    /** The chat with [row] (WhatsApp's "Message" row) when Saidia has it, else by the link with [number]. */
    data class WhatsAppChat(val number: String?, val text: String, val row: Long? = null) : Action()
    /**
     * Opens the phone's messages app with a text to [number] filled in ([text]). It sends nothing:
     * the person taps Send, so Saidia needs no SMS permission and shows no card. The messages app picks the SIM.
     */
    data class Sms(val number: String, val text: String, val contact: String) : Action()
    /** Opens YouTube's results for [query] (PRD task 9). */
    data class SearchYouTube(val query: String) : Action()
    /**
     * Asks the music app [pkg] to find [query] and play it (Android's "play from search", as
     * Spotify and YouTube Music take it); an empty query plays anything.
     */
    data class PlayFromSearch(val query: String, val pkg: String) : Action()

    /** Only Valet's own code and the person's tools may send these, never the model ([Commands]). */
    val trustedOnly: Boolean get() = Commands.traits(this).trusted

    /** Short form for the action history, e.g. `tap [7]` or `type [3] "on my way"`. */
    fun describe(): String = when (this) {
        is Tap -> "tap [$element]"
        is LongPress -> "long_press [$element]"
        is Type -> "type [$element] \"$text\""
        is Scroll -> "scroll ${direction.name.lowercase()}" + (element?.let { " [$it]" } ?: "")
        is Swipe -> "swipe ${direction.name.lowercase()}" + (element?.let { " [$it]" } ?: "")
        is ScrollToTop -> "scroll_to_top" + (element?.let { " [$it]" } ?: "")
        is Submit -> "submit" + (element?.let { " [$it]" } ?: "")
        is SetValue -> "set_value [$element] $percent%"
        is OpenApp -> "open_app $name"
        is CloseApp -> "close_app $name"
        Back -> "back"
        Home -> "home"
        OpenQuickSettings -> "open_quick_settings"
        OpenNotifications -> "open_notifications"
        Wait -> "wait"
        is AskUser -> "ask_user \"$question\""
        Done -> "done"
        is FindAndTap -> "find_and_tap \"$text\"" + (element?.let { " in [$it]" } ?: "")
        is SendMessage -> "send_message \"$name\" \"$text\""
        is SetTimer -> "shortcut set_timer ${seconds}s" + (label?.let { " \"$it\"" } ?: "")
        is Torch -> "shortcut torch ${if (on) "on" else "off"}"
        is Clock -> "shortcut clock ${kind.word}"
        is WebSearch -> "shortcut web_search \"$query\""
        is Directions -> "shortcut directions \"$place\""
        is Volume -> "shortcut volume $op" + (percent?.let { " $it%" } ?: "")
        is AddEvent -> "shortcut calendar_add \"$title\"" + (day?.let { " $it" } ?: "") +
            (start?.let { " %02d:%02d".format(it / 60, it % 60) + " ${minutes}min" } ?: "")
        is SetAlarm -> "shortcut set_alarm %02d:%02d".format(hour, minute) + (label?.let { " \"$it\"" } ?: "")
        is OpenSettingsPage -> "shortcut settings_page $page"
        is Dial -> "shortcut dial $number"
        is Call -> "shortcut call \"$name\" $number" + (sim?.let { " from ${it.label}" } ?: "")
        is WhatsAppCall -> "shortcut whatsapp_call \"$name\"" + if (video) " video" else ""
        is WhatsAppChat -> "shortcut whatsapp_chat ${number ?: "row $row"} \"$text\""
        is Sms -> "shortcut sms \"$contact\" \"$text\""
        is SearchYouTube -> "shortcut youtube_search \"$query\""
        is PlayFromSearch -> "shortcut play_search \"$query\" in $pkg"
    }
}

/**
 * Reads actions from JSON. Errors say exactly what's wrong, so in stage 2 the
 * model can be told and try again.
 */
object ActionParser {

    class BadAction(message: String) : Exception(message)

    /** One action: {"action":"tap","element":7} */
    fun parse(json: String): Action = try {
        fromObject(JSONObject(json.trim()))
    } catch (e: JSONException) {
        throw BadAction("not valid JSON: ${e.message}")
    }

    /** A script: one action, or a list of them: [{"action":"home"}, {"action":"open_app","name":"Settings"}] */
    fun parseList(json: String): List<Action> = parseListWith(json, ::fromObject)

    /** [parseList] with [read] for each action: [ModelReplyParser] reads the model's steps this way. */
    internal fun parseListWith(json: String, read: (JSONObject) -> Action): List<Action> {
        val text = json.trim()
        return try {
            if (text.startsWith("[")) {
                val array = JSONArray(text)
                (0 until array.length()).map { i ->
                    try {
                        read(array.getJSONObject(i))
                    } catch (e: BadAction) {
                        throw BadAction("action ${i + 1}: ${e.message}")
                    }
                }
            } else {
                listOf(read(JSONObject(text)))
            }
        } catch (e: JSONException) {
            throw BadAction("not valid JSON: ${e.message}")
        }
    }

    internal fun fromObject(o: JSONObject): Action {
        val name = o.optString("action").ifEmpty { throw BadAction("missing \"action\"") }
        return when (name) {
            "tap" -> Action.Tap(element(o), confirmed(o))
            "long_press" -> Action.LongPress(element(o), confirmed(o))
            "type" -> Action.Type(element(o), text(o, "text"))
            "scroll" -> Action.Scroll(direction(o), optionalElement(o))
            "scroll_to_top" -> Action.ScrollToTop(optionalElement(o))
            "swipe" -> Action.Swipe(direction(o), optionalElement(o))
            "submit" -> Action.Submit(optionalElement(o), confirmed(o))
            "set_value" -> Action.SetValue(element(o), percent(o))
            "open_app" -> Action.OpenApp(text(o, "name").ifBlank { throw BadAction("\"name\" is empty") }, strict = o.optBoolean("strict"))
            "close_app" -> Action.CloseApp(text(o, "name").ifBlank { throw BadAction("\"name\" is empty") })
            "back" -> Action.Back
            "home" -> Action.Home
            "open_quick_settings" -> Action.OpenQuickSettings
            "open_notifications" -> Action.OpenNotifications
            "wait" -> Action.Wait
            "ask_user" -> Action.AskUser(text(o, "question"))
            "done" -> Action.Done
            "find_and_tap" -> Action.FindAndTap(
                text(o, "text").trim().ifBlank { throw BadAction("\"text\" is empty") }, optionalElement(o), confirmed(o))
            "shortcut" -> shortcut(o)
            "send_message" -> {
                val cancel = o.opt("cancel") == true
                if (cancel && confirmed(o)) throw BadAction("\"cancel\" and \"confirmed\" can't both be set")
                Action.SendMessage(
                    text(o, "name").trim().ifBlank { throw BadAction("\"name\" is empty") },
                    text(o, "text").ifBlank { throw BadAction("\"text\" is empty") }, confirmed(o), cancel = cancel,
                    number = o.optString("number").filter { it.isDigit() }.takeIf { it.length >= 7 })
            }
            else -> throw BadAction("unknown action \"$name\"")
        }
    }

    /** {"action":"shortcut","name":"set_timer","seconds":300}: see [Shortcuts]. */
    private fun shortcut(o: JSONObject): Action = when (val name = o.optString("name")) {
        "set_timer" -> Action.SetTimer(
            whole(o, "seconds", 1..Shortcuts.MAX_TIMER_SECONDS), label(o), o.optBoolean("reminder"))
        "set_alarm" -> Action.SetAlarm(whole(o, "hour", 0..23), whole(o, "minute", 0..59), label(o), o.optBoolean("reminder"))
        "torch" -> Action.Torch(o.optBoolean("on", true))
        "web_search" -> Action.WebSearch(text(o, "query").trim().ifBlank { throw BadAction("\"query\" is empty") })
        "directions" -> Action.Directions(text(o, "place").trim().ifBlank { throw BadAction("\"place\" is empty") })
        "volume" -> {
            val op = o.optString("op").trim()
            if (op !in setOf("up", "down", "mute", "unmute", "set")) throw BadAction("\"op\" must be up, down, mute, unmute or set, got \"$op\"")
            Action.Volume(op, if (op == "set") whole(o, "percent", 0..100) else null)
        }
        "calendar_add" -> {
            val day = o.optString("day").trim().lowercase().ifEmpty { null }
            if (day != null && day !in setOf("today", "tomorrow", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"))
                throw BadAction("\"day\" must be today, tomorrow or a weekday, got \"$day\"")
            Action.AddEvent(text(o, "title").trim().ifBlank { throw BadAction("\"title\" is empty") }, day,
                if (o.has("start")) whole(o, "start", 0..1439) else null,
                if (o.has("minutes")) whole(o, "minutes", 1..1440) else 60,
                o.optString("note").trim().ifEmpty { null })
        }
        "clock" -> Action.Clock(ClockKind.entries.firstOrNull { it.word == o.optString("what") }
            ?: throw BadAction("\"what\" must be one of ${ClockKind.entries.joinToString(", ") { it.word }}"))
        "settings_page" -> {
            val page = o.optString("page").trim().lowercase()
            if (page !in Shortcuts.PAGES) throw BadAction("\"page\" must be one of ${Shortcuts.PAGES.keys.joinToString(", ")}, got \"$page\"")
            Action.OpenSettingsPage(page)
        }
        "dial" -> {
            val number = text(o, "number").trim()
            if (!Shortcuts.validNumber(number)) throw BadAction("\"number\" must be a phone number, got \"$number\"")
            Action.Dial(number, confirmed(o))
        }
        "call" -> {
            val number = text(o, "number").trim()
            if (!Shortcuts.validNumber(number)) throw BadAction("\"number\" must be a phone number, got \"$number\"")
            // The SIMs come from Valet's own code, never the model's: shortcuts are trusted-only.
            // A SIM already set (the phone's default) means there's nothing to pick.
            val sim = o.optJSONObject("sim")?.let(PhoneCalls.Sim::fromJson)
            val sims = o.optJSONArray("sims")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(PhoneCalls.Sim::fromJson) } }.orEmpty()
            Action.Call(number, text(o, "contact").trim().ifBlank { throw BadAction("\"contact\" is empty") }, confirmed(o),
                sim, sims.takeIf { sim == null && it.size > 1 }.orEmpty())
        }
        "whatsapp_call" -> {
            val row = (o.opt("row") as? Number)?.toLong()?.takeIf { it > 0 } ?: throw BadAction("\"row\" must be a contacts data row's id")
            Action.WhatsAppCall(row, text(o, "contact").trim().ifBlank { throw BadAction("\"contact\" is empty") },
                o.opt("video") == true, confirmed(o))
        }
        "whatsapp_chat" -> {
            val row = (o.opt("row") as? Number)?.toLong()?.takeIf { it > 0 }
            val number = o.optString("number").trim().ifEmpty { null }
            if (number == null && row == null) throw BadAction("\"number\" or \"row\" is needed")
            if (number != null && !Regex("^\\d{7,15}$").matches(number)) throw BadAction("\"number\" must be 7 to 15 digits in international form, got \"$number\"")
            Action.WhatsAppChat(number, text(o, "text").ifBlank { throw BadAction("\"text\" is empty") }, row)
        }
        "sms" -> {
            val number = text(o, "number").trim()
            if (!Shortcuts.validNumber(number)) throw BadAction("\"number\" must be a phone number, got \"$number\"")
            Action.Sms(number, text(o, "text").ifBlank { throw BadAction("\"text\" is empty") },
                text(o, "contact").trim().ifBlank { throw BadAction("\"contact\" is empty") })
        }
        "youtube_search" -> Action.SearchYouTube(text(o, "query").trim().ifBlank { throw BadAction("\"query\" is empty") })
        "play_search" -> Action.PlayFromSearch(o.optString("query").trim(), text(o, "app").trim().ifBlank { throw BadAction("\"app\" is empty") })
        else -> throw BadAction("unknown shortcut \"$name\": set_timer, set_alarm, clock, calendar_add, web_search, directions, volume, settings_page, dial, call, whatsapp_call, whatsapp_chat, sms or youtube_search")
    }

    /** A whole number in [range], given as a number (not text). */
    private fun whole(o: JSONObject, key: String, range: IntRange): Int {
        val n = o.opt(key) as? Number ?: throw BadAction("\"$key\" must be a number")
        val v = n.toInt().takeIf { it.toDouble() == n.toDouble() && it in range }
        return v ?: throw BadAction("\"$key\" must be a whole number from ${range.first} to ${range.last}, got $n")
    }

    private fun label(o: JSONObject): String? =
        if (!o.has("label") || o.isNull("label")) null else o.optString("label").trim().ifEmpty { null }

    /** Only exactly true counts: "yes", 1 or "true" don't. */
    private fun confirmed(o: JSONObject) = o.opt("confirmed") == true

    private fun element(o: JSONObject): Int {
        if (!o.has("element")) throw BadAction("\"${o.optString("action")}\" needs \"element\"")
        val n = o.opt("element")
        val number = when (n) {
            is Int -> n
            is Number -> n.toInt().takeIf { it.toDouble() == n.toDouble() }
            is String -> n.trim('[', ']', ' ').toIntOrNull() // the model may write "7" or "[7]"
            else -> null
        }
        return number?.takeIf { it > 0 } ?: throw BadAction("\"element\" must be a number from the screen, got $n")
    }

    /**
     * An element that may be left out. Models also "leave it out" by writing null, 0 or ""
     * (the reply schema has every field), so those count as missing too.
     */
    private fun optionalElement(o: JSONObject): Int? {
        if (!o.has("element") || o.isNull("element")) return null
        val n = o.opt("element")
        if (n == 0 || (n is String && n.trim('[', ']', ' ').let { it.isEmpty() || it == "0" })) return null
        return element(o)
    }

    /** A slider value, 0–100: a number, or text like "40" or "40%". */
    private fun percent(o: JSONObject): Int {
        if (!o.has("value") || o.isNull("value")) throw BadAction("\"set_value\" needs \"value\" (0–100)")
        val v = when (val raw = o.opt("value")) {
            is Number -> raw.toDouble()
            is String -> raw.trim().removeSuffix("%").trim().toDoubleOrNull()
            else -> null
        }
        return v?.takeIf { it in 0.0..100.0 }?.let { Math.round(it).toInt() }
            ?: throw BadAction("\"value\" must be a number from 0 to 100, got ${o.opt("value")}")
    }

    private fun direction(o: JSONObject): Direction {
        val d = o.optString("direction").lowercase()
        return Direction.entries.firstOrNull { it.name.lowercase() == d }
            ?: throw BadAction("\"direction\" must be up, down, left or right, got \"$d\"")
    }

    /** A text field. JSON null counts as missing: Android's optString would turn it into the word "null". */
    private fun text(o: JSONObject, key: String): String {
        if (!o.has(key) || o.isNull(key)) throw BadAction("\"${o.optString("action")}\" needs \"$key\"")
        return o.optString(key)
    }
}

/** What [Action.Clock] asks the Clock app for. [shows]: it opens the Clock app on a page. */
enum class ClockKind(val word: String, val shows: Boolean) {
    STOP_ALARM("stop_alarm", false),
    SNOOZE_ALARM("snooze_alarm", false),
    STOP_TIMER("stop_timer", false),
    SHOW_ALARMS("show_alarms", true),
    SHOW_TIMERS("show_timers", true),
}
