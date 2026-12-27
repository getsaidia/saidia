// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Saidia's own check that a spoken goal really happened, read from Android ([PhoneData]), not
 * from the model's word or the screen: "let the Saidia app test itself".
 * "Turn on Wi-Fi" is done when wifi_on says so; "turn the volume up" when the media
 * volume went up.
 *
 * Each check fails only when Android says plainly it isn't so. When a value is unknown, or could
 * honestly be either way (dark mode on a schedule, an earlier alarm already set, brightness already
 * at its top), it passes, so a task that worked is never called failed. Goals it doesn't know get
 * no check. A clause with a "don't" gets none either.
 *
 * A failed check after the model's done is told to the model ("Saidia checked: Wi-Fi is still
 * off.") at most twice, then the run ends; after a routed task, the person hears it at once.
 */
object GoalFromWords {

    /**
     * One check: the [PhoneData] [names] read before and after, and whether the after values
     * show the goal met. [fact] is what Android shows when they don't, as a plain state with no
     * instruction ("Wi-Fi is still off"): the model hears "Saidia checked: <fact>." and the person "I couldn't
     * finish: <fact>.".
     */
    class Check(val names: List<String>, val fact: String,
                /** What Android shows once it's done ("auto-rotate is off"), for "Saidia checked: …"; null: never claimed. */
                val doneFact: String? = null,
                /** Android says plainly it IS done: known values only, no schedule or "can't tell". */
                private val sure: ((before: Map<String, String?>, after: Map<String, String?>) -> Boolean)? = null,
                private val test: (before: Map<String, String?>, after: Map<String, String?>) -> Boolean) {
        /** True unless Android says plainly the goal isn't met. */
        fun met(before: Map<String, String?>, after: Map<String, String?>): Boolean = test(before, after)
        /** True only when Android says plainly the goal is met ([doneFact] can be said). */
        fun confirmed(before: Map<String, String?>, after: Map<String, String?>): Boolean =
            doneFact != null && sure?.invoke(before, after) == true
    }

    /** The checks for [goal], one per clause that names a thing Saidia can read; empty if none. */
    fun checks(goal: String, now: LocalDateTime = LocalDateTime.now()): List<Check> =
        Hints.norm(goal).split(" and then ", " and ", " then ").map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { clause(it, now) }

    private val NOT = Regex("\\b(?:don t|dont|do not|never|not|how|why|what|is|are|can i|should)\\b")

    private fun clause(raw: String, now: LocalDateTime): Check? {
        val c = raw.removePrefix("please ").removeSuffix(" please").removePrefix("can you ").removePrefix("could you ").trim()
        if (NOT.containsMatchIn(c)) return null
        return switch(c) ?: lightOrDark(c) ?: brightness(c) ?: volume(c) ?: silent(c) ?: alarm(c, now)
    }

    // ----- on/off switches -----

    /** A thing's setting, and the values that mean on and off. */
    private class Switch(val words: Regex, val name: String, val shown: String, val on: Regex, val off: Regex)

    private val SWITCHES = listOf(
        // wifi_on: 1 on, 2 on with airplane mode, 0 off, 3 off by airplane mode.
        Switch(Regex("^(?:the )?(?:wi ?fi|wireless)$"), "wifi_on", "Wi-Fi", Regex("^[12]$"), Regex("^[03]$")),
        // bluetooth_on: 1 on, 2 on with airplane mode, 0 off.
        Switch(Regex("^(?:the )?bluetooth$"), "bluetooth_on", "Bluetooth", Regex("^[12]$"), Regex("^0$")),
        Switch(Regex("^(?:the )?(?:airplane|aeroplane|flight|plane) mode$"), "airplane_mode_on", "airplane mode", Regex("^1$"), Regex("^0$")),
        Switch(Regex("^(?:the )?(?:auto ?rotat(?:e|ion)|screen rotation|rotation|auto rotate screen)$"), "accelerometer_rotation", "auto-rotate",
            Regex("^1$"), Regex("^0$")),
        // dark_mode: "auto" or "custom" is a schedule, on or off by the hour: never a fail.
        Switch(Regex("^(?:the )?(?:dark (?:mode|theme)|night mode)$"), "dark_mode", "dark mode", Regex("^(?:yes|auto|custom)$"), Regex("^(?:no|auto|custom)$")),
        Switch(Regex("^(?:the )?(?:light (?:mode|theme))$"), "dark_mode", "light mode", Regex("^(?:no|auto|custom)$"), Regex("^(?:yes|auto|custom)$")),
    )

    private fun switch(c: String): Check? {
        val (thing, state) = SwitchGoal.wanted(c) ?: return null
        val s = SWITCHES.firstOrNull { it.words.matches(thing.removePrefix("my ")) } ?: return null
        val want = if (state == "on") s.on else s.off
        val other = if (state == "on") "off" else "on"
        // Light mode is said as dark mode, as Android has it: "light mode on" fails as "dark mode is still on".
        val fact = if (s.shown == "light mode") "dark mode is still $state" else "${s.shown} is still $other"
        // Sure only on the plain values: dark mode "auto" or "custom" is a schedule, never claimed.
        val strict = Regex(want.pattern.replace("|auto|custom", ""))
        val done = if (s.shown == "light mode") "dark mode is ${other}" else "${s.shown} is $state"
        return Check(listOf(s.name), fact, done, sure = { _, after -> after.known(s.name)?.let { strict.matches(it) } == true }) { _, after ->
            after.known(s.name)?.let { want.matches(it) } ?: true
        }
    }

    /** "Switch to dark mode", "turn my phone into light mode", "make it dark mode", "use the light theme". */
    private val TO_MODE = Regex("^(?:switch|change|turn|set|put|make|use|go)\\b.*?\\b(?:to |into |in |on )?(?:the )?(dark|light|night) (?:mode|theme)$")

    private fun lightOrDark(c: String): Check? {
        if (SwitchGoal.wanted(c) != null) return null
        val m = TO_MODE.matchEntire(c) ?: return null
        val dark = m.groupValues[1] != "light"
        val want = if (dark) Regex("^(?:yes|auto|custom)$") else Regex("^(?:no|auto|custom)$")
        return Check(listOf("dark_mode"), if (dark) "dark mode is still off" else "dark mode is still on",
            if (dark) "dark mode is on" else "dark mode is off",
            sure = { _, after -> after.known("dark_mode") == if (dark) "yes" else "no" }) { _, after ->
            after.known("dark_mode")?.let { want.matches(it) } ?: true
        }
    }

    // ----- up and down -----

    private val BRIGHTER = Regex("^(?:(?:turn|put) up|increase|raise|boost|max(?:imi[sz]e)?) (?:the |my )?(?:screen )?brightness(?: up)?$|" +
        "^(?:turn|put) (?:the |my )?(?:screen )?brightness up$|^(?:make )?(?:the |my )?screen brighter$|^brighter$|^brightness up$")
    private val DIMMER = Regex("^(?:(?:turn|put) down|decrease|lower|reduce|dim) (?:the |my )?(?:screen )?brightness(?: down)?$|" +
        "^(?:turn|put) (?:the |my )?(?:screen )?brightness down$|^(?:make )?(?:the |my )?screen (?:darker|dimmer)$|^dim (?:the |my )?screen$|^brightness down$")

    /** Android's screen_brightness setting runs 0 to 255. */
    private const val BRIGHTEST = 255

    private fun brightness(c: String): Check? {
        val up = when {
            BRIGHTER.matches(c) -> true
            DIMMER.matches(c) -> false
            else -> return null
        }
        fun level(m: Map<String, String?>) = m.known("screen_brightness")?.toIntOrNull()
        return Check(listOf("screen_brightness"), "the brightness didn't change", if (up) "the brightness went up" else "the brightness went down",
            sure = { before, after -> val b = level(before); val a = level(after); b != null && a != null && if (up) a > b else a < b }) { before, after ->
            val b = before.known("screen_brightness")?.toIntOrNull()
            val a = after.known("screen_brightness")?.toIntOrNull()
            when {
                b == null || a == null -> true
                up -> a > b || b >= BRIGHTEST
                else -> a < b || b <= 0
            }
        }
    }

    private val LOUDER = Regex("^(?:(?:turn|put) up|increase|raise) (?:the |my )?(?:volume|sound|music)(?: up)?$|" +
        "^(?:turn|put) (?:the |my )?(?:volume|sound|music) up$|^volume up$|^louder$|^make it louder$")
    private val QUIETER = Regex("^(?:(?:turn|put) down|decrease|lower|reduce) (?:the |my )?(?:volume|sound|music)(?: down)?$|" +
        "^(?:turn|put) (?:the |my )?(?:volume|sound|music) down$|^volume down$|^quieter$|^make it quieter$")
    private val MUTE = Regex("^mute (?:the )?(?:volume|sound|music|media)$")

    private fun volume(c: String): Check? {
        val way = when {
            LOUDER.matches(c) -> 1
            QUIETER.matches(c) -> -1
            MUTE.matches(c) -> 0
            else -> return null
        }
        return Check(listOf("media_volume"), if (way == 0) "the media volume isn't muted" else "the volume didn't change",
            when { way == 0 -> "the media volume is muted"; way > 0 -> "the volume went up"; else -> "the volume went down" },
            sure = { before, after ->
                val b = level(before.known("media_volume")); val a = level(after.known("media_volume"))
                a != null && when { way == 0 -> a.first == 0; b == null -> false; way > 0 -> a.first > b.first; else -> a.first < b.first }
            }) { before, after ->
            val b = level(before.known("media_volume"))
            val a = level(after.known("media_volume"))
            when {
                a == null -> true
                way == 0 -> a.first == 0
                b == null -> true
                way > 0 -> a.first > b.first || b.first >= b.second
                else -> a.first < b.first || b.first <= 0
            }
        }
    }

    /** "7/15" as (7, 15). */
    private fun level(v: String?): Pair<Int, Int>? {
        val (now, max) = v?.split('/')?.takeIf { it.size == 2 } ?: return null
        return (now.toIntOrNull() ?: return null) to (max.toIntOrNull() ?: return null)
    }

    /** "Put my phone on silent", "silent mode on", "set it to vibrate". */
    private val SILENT = Regex("^(?:(?:put|set|switch|turn) )?(?:the |my )?(?:phone |ringer )?(?:on |to |into )?(silent|vibrate)(?: mode)?(?: on)?$|" +
        "^(?:put|set|switch|turn) (?:the |my )?(?:phone|ringer|it) (?:on |to |into )(silent|vibrate)(?: mode)?$|^turn on (silent|vibrate)(?: mode)?$|^mute (?:my |the )?phone$")

    private fun silent(c: String): Check? {
        if (!SILENT.matches(c)) return null
        return Check(listOf("ringer_mode"), "the phone is still set to ring", "the phone is set not to ring",
            sure = { _, after -> after.known("ringer_mode").let { it == "vibrate" || it == "silent" } }) { _, after ->
            after.known("ringer_mode")?.let { it != "normal" } ?: true
        }
    }

    // ----- alarms -----

    /** "Set an alarm for 7", "wake me up at 6 30 am", "alarm for 7 15 pm". Not a day ("on Monday", "tomorrow" is fine) or "in 10 minutes". */
    private val ALARM = Regex("^(?:set (?:an |a |my |the )?alarm|(?:wake|get) me up|alarm)(?: for| at)+ (\\d{1,2})(?: (\\d{2}))?(?: ?(am|pm|a m|p m|in the morning|in the evening|at night|tonight))?(?: tomorrow)?$")

    private fun alarm(c: String, now: LocalDateTime): Check? {
        val m = ALARM.matchEntire(c.replace(Regex("(\\d)(am|pm)\\b"), "$1 $2")) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (h > 23 || min > 59) return null
        val half = m.groupValues[3].replace(" ", "")
        val hours = when {
            half in setOf("am", "inthemorning") -> listOf(if (h == 12) 0 else h).filter { h <= 12 }
            half in setOf("pm", "intheevening", "atnight", "tonight") -> listOf(if (h == 12) 12 else h + 12).filter { h <= 12 }
            h in 1..12 -> listOf(h % 12, h % 12 + 12)
            else -> listOf(h)
        }
        if (hours.isEmpty()) return null
        // When it should ring next: the earliest of the times it could mean.
        val due = hours.map { hh ->
            val t = now.withHour(hh).withMinute(min).withSecond(0).withNano(0)
            if (t.isAfter(now)) t else t.plusDays(1)
        }
        val said = hours.joinToString(" or ") { com.matthias.valet.data.ClockWords.time(it, min) }
        return Check(listOf("next_alarm"), "no alarm is set for $said") { _, after ->
            val v = after.known("next_alarm") ?: return@Check true
            if (v == "none") return@Check false
            val next = runCatching { LocalDateTime.parse(v, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull() ?: return@Check true
            // Ours, or an earlier one (ours may be after it): fine. A later one only: ours isn't set.
            due.any { !next.isAfter(it) }
        }
    }

    private fun Map<String, String?>.known(name: String) = this[name]?.takeIf { it.isNotBlank() && it != "unknown" }
}
