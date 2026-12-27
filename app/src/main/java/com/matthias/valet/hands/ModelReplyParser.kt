// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.ActionParser.BadAction
import org.json.JSONException
import org.json.JSONObject

/**
 * The model's parser, kept apart from [ActionParser], which
 * reads what the person's tools, skills and Valet's own code send. The model may only:
 * - use the model's actions ([ACTIONS], the same list as tools/valet_brain.py): never
 *   "shortcut" or a data query, which only trusted code sends;
 * - set each action's own fields ([FIELDS], as valet_brain.FIELDS). Everything else is
 *   dropped before reading, "confirmed" and "cancel" above all: a model reply saying
 *   `"confirmed": true` is still held back for the person's OK ([RiskCheck]), because
 *   only the person's yes, sent by their tool or the app, may carry it.
 *
 * Valet reads every action in a step labelled `"by": "model"` with this parser.
 */
object ModelReplyParser {

    val ACTIONS = listOf(
        "tap", "find_and_tap", "long_press", "type", "submit", "set_value", "scroll", "scroll_to_top", "swipe", "open_app",
        "back", "home", "open_quick_settings", "open_notifications", "send_message", "wait", "ask_user", "done",
    )

    val FIELDS = mapOf(
        "tap" to listOf("element"), "find_and_tap" to listOf("text", "element"), "long_press" to listOf("element"),
        "type" to listOf("element", "text"), "submit" to listOf("element"), "set_value" to listOf("element", "value"),
        "scroll" to listOf("direction", "element"), "scroll_to_top" to listOf("element"), "swipe" to listOf("direction", "element"),
        "open_app" to listOf("name"), "ask_user" to listOf("question"), "send_message" to listOf("name", "text"),
    )

    /** Fields the model may leave out; an empty value (null, "", 0) counts as left out. */
    private val OPTIONAL = setOf("scroll" to "element", "scroll_to_top" to "element", "swipe" to "element", "submit" to "element", "find_and_tap" to "element")

    /** One action the model wrote. */
    fun parse(json: String): Action = try {
        fromObject(JSONObject(json.trim()))
    } catch (e: JSONException) {
        throw BadAction("not valid JSON: ${e.message}")
    }

    /** A model step's actions: one, or a list. */
    fun parseList(json: String): List<Action> = ActionParser.parseListWith(json, ::fromObject)

    private fun fromObject(o: JSONObject): Action {
        val name = o.opt("action") as? String ?: throw BadAction("missing \"action\"")
        if (name !in ACTIONS) {
            throw BadAction(if (name == "shortcut") "shortcuts come only from Saidia's own code, never from the model" else "unknown action \"$name\"")
        }
        val kept = JSONObject().put("action", name)
        for (field in FIELDS[name].orEmpty()) {
            if (!o.has(field)) continue
            val value = o.get(field)
            if ((name to field) in OPTIONAL && (value == JSONObject.NULL || value == "" || value == 0)) continue
            kept.put(field, value)
        }
        return ActionParser.fromObject(kept)
    }
}
