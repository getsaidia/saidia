// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject

/**
 * How the brain loop reaches Valet's hands: one request line (a step envelope, a route or
 * skill query), the same lines the desktop test tool sends over adb, and Valet's lines back until
 * "Script finished" or "Script stopped". Blocking: call it off the main thread.
 */
fun interface Hands {
    /** Valet's lines for [request]; empty if Valet isn't running. */
    fun send(request: String): List<String>
}

/**
 * A private screen in front (hands/PrivateScreens.kt), whose text Valet never sent: [pkg],
 * [reason] as the run log names it ("secure screen", "built-in list", "your list", "check
 * failed"), and [line], the person's ending should the task stop there. [refused]: Valet
 * stopped the request itself, since it would have read or acted in that screen.
 * Thrown by [TaskLoop] to end the task wherever the screen is needed.
 */
class PrivateStop(val pkg: String, val reason: String, val line: String, val refused: Boolean) : Exception(line) {
    companion object {
        /**
         * The private screen in front after [lines]: their last "Private: {...}" line, when no
         * screen came after it; null when a screen came after it, or there's no such line.
         */
        fun from(lines: List<String>): PrivateStop? {
            val at = lines.indexOfLast { it.startsWith(PRIVATE_PREFIX) }
            if (at < 0 || lines.indexOfLast { it.startsWith(SCREEN_PREFIX) } > at) return null
            val o = runCatching { JSONObject(lines[at].removePrefix(PRIVATE_PREFIX)) }.getOrNull() ?: JSONObject()
            val stop = lines.firstOrNull { it.startsWith(STOP_PREFIX) }?.removePrefix(STOP_PREFIX)
            val line = stop ?: o.optString("line").ifEmpty { com.matthias.valet.hands.PrivateScreens.SECURE_LINE }
            return PrivateStop(o.optString("package"), o.optString("reason"), line, refused = stop != null)
        }

        /** Whether [lines] hold a screen. */
        fun hasScreen(lines: List<String>) = lines.any { it.startsWith(SCREEN_PREFIX) }

        private const val PRIVATE_PREFIX = "Private: "
        private const val STOP_PREFIX = "Loop: stop private: "
        private const val SCREEN_PREFIX = "===== Screen:"
    }
}

/**
 * Valet's lines for one request, read as play-model's parse_valet_lines reads them: each
 * action's result, the last screen, the stop rules' verdict, and a skill's lines.
 */
class ValetLines(lines: List<String>) {

    /** Each action's result, from its ">>> action -> result" line ("failed: ..." if Valet refused the script). */
    val results = mutableListOf<String>()
    /** The last screen Valet read, as the model sees it; null if none. */
    var screen: String? = null
        private set
    /** Whether Valet answered at all (its last line). */
    val finished = lines.any { it == "Script finished" || it == "Script stopped" }

    // The stop rules' verdict on this step (StopPolicy.kt).
    var warn: String? = null; private set
    var note: String? = null; private set
    var goalMet = false; private set
    var notDone: String? = null; private set
    /** (kind, message): repeat, waits, failures, unchanged, no_progress, step_limit, false_done, person. */
    var stop: Pair<String, String>? = null; private set

    // A skill's lines (Skills.kt).
    var skillStart: JSONObject? = null; private set
    /** "done", "handover" or "none"; null when this wasn't a skill. */
    var skillEnd: String? = null; private set
    var skillHandover: JSONObject? = null; private set
    val skillSteps = mutableListOf<String>()

    /** The open chat's messages, for a {"chat_read": {}} request (hands/ChatReader.kt); null otherwise. */
    var chat: List<com.matthias.valet.hands.ChatReader.Message>? = null; private set

    /** The router's answer, {pattern, action, checks}; null for "Route: loop" or no route query. */
    var route: JSONObject? = null; private set

    init {
        var current: MutableList<String>? = null
        for (line in lines) {
            when {
                line.startsWith("Skill: ") -> {
                    val how = line.removePrefix("Skill: ").substringBefore(" ")
                    val rest = line.removePrefix("Skill: ").substringAfter(" ", "")
                    if (how == "start") skillStart = runCatching { JSONObject(rest) }.getOrNull()
                    else {
                        skillEnd = how
                        if (how == "handover" && rest.isNotEmpty()) skillHandover = runCatching { JSONObject(rest) }.getOrNull()
                    }
                }
                line.startsWith("Chat: ") -> chat = com.matthias.valet.hands.ChatReader.fromJson(line.removePrefix("Chat: "))
                line.startsWith("Route: ") -> if (line != "Route: loop") route = runCatching { JSONObject(line.removePrefix("Route: ")) }.getOrNull()
                line.startsWith("Loop: warn: ") -> warn = line.removePrefix("Loop: warn: ")
                line.startsWith("Loop: note: ") -> note = line.removePrefix("Loop: note: ")
                line == "Loop: goal met" -> goalMet = true
                line.startsWith("Loop: not done: ") -> notDone = line.removePrefix("Loop: not done: ")
                line.startsWith("Loop: stop ") -> {
                    val rest = line.removePrefix("Loop: stop ")
                    stop = rest.substringBefore(": ") to rest.substringAfter(": ", "")
                }
                line.startsWith(">>> ") && !line.startsWith(">>> done ->") -> {
                    results.add(line.removePrefix(">>> ").substringAfter(" -> "))
                    skillSteps.add(line.removePrefix(">>> "))
                }
                line.startsWith("Script: ") && "actions" !in line -> results.add("failed: " + line.removePrefix("Script: "))
                line.startsWith("===== Screen:") -> current = mutableListOf()
                line.startsWith("===== End of screen") -> { current?.let { screen = it.joinToString("\n") }; current = null }
                current != null && !line.startsWith(RAW_PREFIX) -> current.add(line)
            }
        }
    }

    companion object {
        private const val RAW_PREFIX = "===== Raw screen: "
    }
}
