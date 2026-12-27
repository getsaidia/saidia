// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The same setting under the names different phone makers give it. Xiaomi calls screen
 * timeout "Sleep", and its Settings search finds nothing for "screen timeout"; that made
 * "find the screen timeout setting" fail with every brain (a Xiaomi tablet).
 *
 * When Valet's settings search finds nothing for the name the person used, it tries the
 * other names, in order, before handing over to the model. Code only: the model never sees
 * this list.
 */
object SettingNames {

    /** Each group: names for one setting, the most common first. */
    private val GROUPS = listOf(
        listOf("screen timeout", "sleep", "screen off", "display timeout", "screen time-out", "auto-lock"),
        listOf("auto rotate", "auto-rotate", "rotate screen", "screen rotation", "auto rotate screen"),
        listOf("dark mode", "dark theme", "night mode"),
        listOf("font size", "text size", "font"),
        listOf("hotspot", "personal hotspot", "portable hotspot", "mobile hotspot", "tethering"),
        listOf("battery saver", "power saving", "battery saver mode", "low power mode", "power saving mode"),
        listOf("do not disturb", "dnd", "focus", "quiet mode"),
        listOf("screen lock", "lock screen", "screen lock type", "passcode", "password"),
        listOf("mobile data", "cellular data", "data usage", "sim cards"),
        listOf("ringtone", "phone ringtone", "ringtones"),
        listOf("brightness", "screen brightness", "display brightness"),
        listOf("airplane mode", "flight mode", "aeroplane mode"),
        listOf("nfc", "nfc and contactless payments", "connected devices"),
        listOf("location", "location services", "gps"),
        listOf("developer options", "developer settings"),
    )

    /** Another name for the setting, [name], and the goal asked with it. */
    data class Other(val name: String, val goal: String)

    /**
     * The goal again with each other name for the setting it mentions ("Find the screen
     * timeout setting" -> "Find the sleep setting", …), or empty when it names none of these.
     */
    fun alternatives(goal: String): List<Other> {
        val lower = goal.lowercase()
        // The longest name found wins: "screen lock type" over "screen lock".
        val (group, name) = GROUPS.flatMap { g -> g.map { g to it } }
            .filter { (_, n) -> Regex("(?<![a-z])${Regex.escape(n)}(?![a-z])").containsMatchIn(lower) }
            .maxByOrNull { it.second.length } ?: return emptyList()
        val at = Regex("(?<![a-z])${Regex.escape(name)}(?![a-z])").find(lower)!!.range
        return group.filter { it != name }.map { Other(it, goal.substring(0, at.first) + it + goal.substring(at.last + 1)) }
    }
}
