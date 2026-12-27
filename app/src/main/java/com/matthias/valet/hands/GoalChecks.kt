// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject

/**
 * Whether a task's goal is really reached, checked by Valet itself.
 * The model is often wrong about it: in one round of tests, 3 runs reached the goal
 * without saying done and 2 said done without reaching it.
 *
 * A task's checks come with its start envelope, from the tools (translated from the suite's
 * task files) or, later, from Valet's own patterns and skills. All must pass:
 * - `{"kind": "setting", "name": "dark_mode", "expect": "^yes$"}`: a value [PhoneData] reads
 * - `{"kind": "foreground", "expect": "com\\.android\\.settings"}`: the app in front
 * - `{"kind": "screen", "expect": "^\\[\\d+\\] text \"Total 5 minutes\""}`: a line of the screen
 * - `{"kind": "call", "expect": "dialer|incallui"}`: a call was under way at some point in the task
 *   ([CallWatch]: placed and then ended by the person counts), or else the app in front matches
 *   (the dialler open with the number, for the person to tap Call)
 * - `{"kind": "alarm", "at": "18:50"}`: an alarm for that time is set ([AlarmCheck]: Android's next
 *   alarm, read at the task's start and now; no `expect`)
 * `expect` is a regular expression (multi-line for the screen); `says` is an optional plain
 * description for the "not done" message.
 *
 * These steer the run; scoring stays with the test harness, which checks independently.
 */
object GoalChecks {

    data class Check(val kind: String, val name: String?, val expect: Regex, val says: String?, val at: java.time.LocalTime? = null) {
        /** For the "not done" message: what isn't true yet, in words. */
        fun describe(actual: String?): String = says?.let { "\"$it\" isn't true yet" } ?: when (kind) {
            "setting" -> "$name is ${actual ?: "unknown"}"
            "foreground", "call" -> "${actual ?: "another app"} is in front"
            "alarm" -> "no alarm is set for ${at?.let { com.matthias.valet.data.ClockWords.time(it) }}"
            else -> "the screen doesn't show what the goal needs"
        }
    }

    /** What the checks look at, so they can be tested without a phone. */
    interface Reader {
        fun value(name: String): String?
        fun foreground(): String?
        fun screen(): String
        /** Whether a call was under way at some point in this task ([CallWatch]). */
        fun callSeen(): Boolean = false
        /** Android's next alarm now, and as it was when the task started ([AlarmCheck]). */
        fun nextAlarm(): AlarmCheck.Next? = null
        fun alarmBefore(): AlarmCheck.Next? = null
        fun now(): java.time.LocalDateTime = java.time.LocalDateTime.now()
    }

    sealed class Result {
        data object Met : Result()
        data class NotMet(val why: String) : Result()
    }

    fun parse(a: JSONArray?): List<Check> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { i ->
            val o: JSONObject = a.getJSONObject(i)
            val kind = o.getString("kind")
            if (kind !in setOf("setting", "foreground", "screen", "call", "alarm")) throw ActionParser.BadAction("unknown check kind \"$kind\"")
            val name = o.optString("name").ifEmpty { null }
            if (kind == "setting" && (name == null || name !in PhoneData.ALL)) {
                throw ActionParser.BadAction("a setting check needs a known \"name\" (${PhoneData.ALL.joinToString(", ")})")
            }
            if (kind == "alarm") {
                val at = runCatching { java.time.LocalTime.parse(o.getString("at")) }.getOrNull()
                    ?: throw ActionParser.BadAction("an alarm check needs \"at\", as HH:mm")
                return@map Check(kind, null, Regex(""), o.optString("says").ifEmpty { null }, at)
            }
            val options = if (kind == "screen") setOf(RegexOption.MULTILINE) else emptySet()
            Check(kind, name, Regex(o.getString("expect"), options), o.optString("says").ifEmpty { null })
        }
    }

    /** All checks pass: [Result.Met]; else the first that fails, in words. No checks: null. */
    fun evaluate(checks: List<Check>, reader: Reader): Result? {
        if (checks.isEmpty()) return null
        for (c in checks) {
            if (c.kind == "call" && reader.callSeen()) continue
            if (c.kind == "alarm") {
                if (!AlarmCheck.isSet(c.at!!.hour, c.at.minute, reader.alarmBefore(), reader.nextAlarm(), reader.now())) return Result.NotMet(c.describe(null))
                continue
            }
            val actual = when (c.kind) {
                "setting" -> reader.value(c.name!!)
                "foreground", "call" -> reader.foreground()
                else -> reader.screen()
            }
            if (actual == null || !c.expect.containsMatchIn(actual)) {
                return Result.NotMet(c.describe(if (c.kind == "screen") null else actual))
            }
        }
        return Result.Met
    }
}
