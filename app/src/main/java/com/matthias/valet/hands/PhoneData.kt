// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Read-only phone data for the tools: the battery, dark mode, and a
 * fixed list of settings, read from Android instead of from the screen. Answering "how much
 * battery is left?" then needs no taps, and a task's check can read the same values Valet
 * would. It's a query on the script link, not an action: the model is never offered it,
 * and the tools' model parser (valet_brain.clean) doesn't know it.
 *
 * A query is one line: {"query": ["battery", "screen_brightness"]}, or {"query": "all"}.
 * The answer is one line per value, `Data: battery=68% charging`, then "Script finished".
 * Only names on the list below are read: nothing private (accounts, ids, other apps' data).
 */
object PhoneData {

    enum class Table { System, Global, Secure }

    /** The settings that can be read, with their table: the ones the task suite checks, and a few more. */
    val SETTINGS: Map<String, Table> = linkedMapOf(
        "screen_brightness" to Table.System,
        "screen_brightness_mode" to Table.System,
        "screen_off_timeout" to Table.System,
        "accelerometer_rotation" to Table.System,
        "font_scale" to Table.System,
        "bluetooth_on" to Table.Global,
        "wifi_on" to Table.Global,
        "airplane_mode_on" to Table.Global,
        "mobile_data" to Table.Global,
    )

    /** Values worked out by Valet rather than read from one setting. */
    /** media_volume: the music stream's level and top, "7/15"; ringer_mode: normal, vibrate or silent;
     *  battery_saver: yes or no; storage: free and total bytes of the phone's own storage, "12300000000/64000000000". */
    /** next_alarm_early: yes when Android's next alarm can't be said as the person's ([AlarmCheck.unsure]): early here, or another app's. */
    val DERIVED = listOf("battery", "dark_mode", "next_alarm", "next_alarm_early", "media_volume", "ringer_mode", "battery_saver", "storage")

    val ALL: List<String> get() = DERIVED + SETTINGS.keys

    sealed class Parsed {
        data class Query(val names: List<String>) : Parsed()
        data class Bad(val message: String) : Parsed()
    }

    /** Whether a line from the link is a query rather than a script. */
    fun isQuery(line: String): Boolean {
        val t = line.trim()
        if (!t.startsWith("{")) return false
        return try { JSONObject(t).has("query") } catch (e: JSONException) { false }
    }

    fun parse(line: String): Parsed {
        val o = try { JSONObject(line.trim()) } catch (e: JSONException) { return Parsed.Bad("not valid JSON: ${e.message}") }
        val names = when (val q = o.opt("query")) {
            "all" -> ALL
            is String -> listOf(q)
            is JSONArray -> (0 until q.length()).map { q.optString(it) }
            else -> return Parsed.Bad("\"query\" must be a name, a list of names, or \"all\"")
        }
        val unknown = names.filter { it !in ALL }
        if (unknown.isNotEmpty()) return Parsed.Bad("unknown ${unknown.joinToString(", ") { "\"$it\"" }}; known: ${ALL.joinToString(", ")}")
        return Parsed.Query(names.distinct())
    }

    /** One answer line. A value Android wouldn't give is "unknown", never a guess. */
    fun line(name: String, value: String?) = "Data: $name=${value ?: "unknown"}"

    fun battery(percent: Int?, charging: Boolean?): String? =
        percent?.takeIf { it in 0..100 }?.let { "$it%" + when (charging) { true -> " charging"; false -> " not charging"; null -> "" } }
}
