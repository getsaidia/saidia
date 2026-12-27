// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Holds a tap that would undo the goal: the goal is "turn on dark mode" and the model taps
 * the Dark mode switch while it's already on. Gemma 4 E2B did this on a Xiaomi tablet, twice: once on `[30] switch
 * "Dark mode" (on)` in plain view, once through
 * find_and_tap, which scrolled to the switch and tapped it unseen. Both times dark mode went
 * off, and the model then turned it back on.
 *
 * Narrow on purpose: only a switch, toggle or checkbox whose name is the goal's thing word
 * for word ("Dark mode", "Bluetooth", "the torch"), or one of a few other names for it ([SAME]), and only goals
 * worded "turn/switch on X",
 * "turn X on", "enable/disable X" (the first part, before "and" or "then"). Anything else is
 * tapped as asked. The goal comes with the task's start envelope; tasks without one aren't checked.
 */
object SwitchGoal {

    private val TURN_ON_X = Regex("^(?:turn|switch|put)\\s+(on|off)\\s+(.+)$")
    private val TURN_X_ON = Regex("^(?:turn|switch|put)\\s+(.+?)\\s+(on|off)$")
    private val ENABLE_X = Regex("^(enable|disable)\\s+(.+)$")

    /** The goal's (thing, "on" or "off"), the thing as [Hints.norm] writes it; null if the goal isn't worded that way. */
    fun wanted(goal: String): Pair<String, String>? {
        val clause = Hints.norm(goal).split(" and ", " then ").first().removePrefix("please ").removeSuffix(" please").trim()
        val (thing, state) = TURN_ON_X.find(clause)?.let { it.groupValues[2] to it.groupValues[1] }
            ?: TURN_X_ON.find(clause)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: ENABLE_X.find(clause)?.let { it.groupValues[2] to if (it.groupValues[1] == "enable") "on" else "off" }
            ?: return null
        return thing.removePrefix("the ").trim().takeIf { it.isNotEmpty() }?.let { it to state }
    }

    /**
     * A switch's name from its label: the first part that isn't its state. Xiaomi writes
     * "Wi-Fi, Connected"; stock Android 13's tiles write the state first, "On, Bluetooth."
     */
    private fun nameOf(label: String): String =
        label.split(',').map { Hints.norm(it) }.firstOrNull { it.isNotEmpty() && it !in STATE_WORDS }.orEmpty()

    private val STATE_WORDS = setOf("on", "off", "checked", "unchecked", "not checked")

    /** One switch's other names: the goal says "dark mode", stock Android's switch "Dark theme". */
    private val SAME = listOf(
        setOf("dark mode", "dark theme"),
        setOf("torch", "flashlight"),
        setOf("wi fi", "wifi"),
        setOf("airplane mode", "aeroplane mode", "flight mode"),
    )

    private fun sameThing(name: String, thing: String) =
        name == thing || SAME.any { name in it && thing in it }

    /** The result to give instead of tapping [element], or null to tap it. */
    fun hold(goal: String?, element: ScreenElement?): String? {
        if (goal == null || element == null) return null
        val (thing, want) = wanted(goal) ?: return null
        val state = SwitchCheck.stateOf(element) ?: return null
        val already = state == want || (want == "on" && state == "checked") || (want == "off" && state == "unchecked")
        if (!already || !sameThing(nameOf(element.label), thing)) return null
        return "failed: not tapped: ${Clip.headTail(element.describe(), 60, 0)} is already $state, " +
            "as the goal asks; a tap would turn it ${if (want == "on") "off" else "on"}. If that was the whole goal, it's done"
    }
}
