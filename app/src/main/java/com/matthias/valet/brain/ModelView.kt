// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.ModelReplyParser
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * What the model is shown and what it may answer, the app's copy of tools/valet_brain.py, so a task run from the app
 * sends the model the
 * same text as one run from the desktop test tool. ModelViewTest checks every function here against
 * the Python's own output (tools/brain_kotlin_cases.py).
 *
 * Actions travel as the model's JSON objects (org.json), as in the Python; [ModelReplyParser]
 * turns them into Valet's actions when they run.
 */
object ModelView {

    /** How many recent actions the model sees. */
    const val HISTORY_SHOWN = 5

    val DIRECTIONS = listOf("up", "down", "left", "right")

    /** The model's actions and their fields: one list for the whole app ([ModelReplyParser]). */
    val ACTIONS: List<String> get() = ModelReplyParser.ACTIONS
    private val FIELDS: Map<String, List<String>> get() = ModelReplyParser.FIELDS
    private val OPTIONAL = setOf("scroll" to "element", "scroll_to_top" to "element", "swipe" to "element", "submit" to "element", "find_and_tap" to "element")

    /** Each field's type, as valet_brain.FIELD_SPECS. */
    private fun fieldSpec(field: String): JSONObject = when (field) {
        "element" -> JSONObject().put("type", "integer")
        "direction" -> JSONObject().put("type", "string").put("enum", JSONArray(DIRECTIONS))
        "value" -> JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 100)
        else -> JSONObject().put("type", "string") // text, name, question
    }

    /**
     * One action's reply, as valet_brain.action_shape: goal_met, reason, the action, then its own
     * fields in the prompt's order, required unless OPTIONAL. [elements]: the only element numbers
     * allowed (an empty list leaves "element" out: nothing on screen to point at). JSONObject
     * keeps insertion order, and a grammar writes fields in the order listed.
     */
    private fun actionShape(action: String, elements: List<Int>?): JSONObject {
        val props = JSONObject()
            .put("goal_met", JSONObject().put("type", "boolean"))
            .put("reason", JSONObject().put("type", "string"))
            .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf(action))))
        val fields = FIELDS[action].orEmpty().filter { !(it == "element" && elements != null && elements.isEmpty()) }
        for (f in fields) {
            val spec = fieldSpec(f)
            if (f == "element" && !elements.isNullOrEmpty()) spec.put("enum", JSONArray(elements))
            props.put(f, spec)
        }
        val required = listOf("goal_met", "reason", "action") + fields.filter { (action to it) !in OPTIONAL }
        return JSONObject().put("type", "object").put("properties", props)
            .put("required", JSONArray(required)).put("additionalProperties", false)
    }

    /**
     * The reply format, as valet_brain.reply_schema: one shape per action (anyOf), so each action
     * comes with its own fields. goal_met and reason come first, so the model judges whether the
     * goal is met before it picks an action. A fresh copy each call.
     */
    fun replySchema(actions: List<String> = ACTIONS, elements: List<Int>? = null): JSONObject =
        JSONObject().put("anyOf", JSONArray(actions.map { actionShape(it, elements) }))

    /** The actions a reply format offers, as valet_brain.schema_actions. */
    fun schemaActions(schema: JSONObject): List<String> {
        val shapes = schema.getJSONArray("anyOf")
        return (0 until shapes.length()).map {
            shapes.getJSONObject(it).getJSONObject("properties").getJSONObject("action").getJSONArray("enum").getString(0)
        }
    }

    /** The element numbers a reply format allows ([] if any number, or none), as valet_brain.schema_elements. */
    fun schemaElements(schema: JSONObject): List<Int> {
        val shapes = schema.getJSONArray("anyOf")
        for (i in 0 until shapes.length()) {
            val list = shapes.getJSONObject(i).getJSONObject("properties").optJSONObject("element")?.optJSONArray("enum") ?: continue
            return (0 until list.length()).map { list.getInt(it) }
        }
        return emptyList()
    }

    private val NEEDS_ELEMENT = setOf("tap", "long_press", "type", "submit", "set_value")
    private val FIELD_KINDS = listOf("text field")
    private val NUMBERED = Regex("^\\[(\\d+)] ")
    private val LIST_WORD = Regex("\\blist\\b")
    private val BUSY = Regex("(?i)\\b(loading|please wait)\\b")
    private val APP_LINE = Regex("(?m)^App: ")

    /**
     * [replySchema] narrowed to this screen, as valet_brain.reply_schema_for: "element" may only
     * be a number on the screen, and actions that can't apply here are left out. Small models
     * then can't pick element 31 on a 20-element screen. [lastAction] is the previous action's
     * name (wait is offered right after open_app).
     */
    fun replySchemaFor(screen: String?, lastAction: String? = null): JSONObject {
        if (screen.isNullOrEmpty()) return replySchema()
        val lines = pyLines(screen)
        val numbers = lines.mapNotNull { NUMBERED.find(it)?.groupValues?.get(1)?.toInt() }
        val kinds = lines.filter { NUMBERED.containsMatchIn(it) }
            .joinToString(" ") { it.replaceFirst(NUMBERED, "").split(" \"")[0] }
        var actions = ACTIONS.filter { !(it in NEEDS_ELEMENT && numbers.isEmpty()) }
        if (FIELD_KINDS.none { it in kinds }) actions = actions - setOf("type", "submit")
        if ("slider" !in kinds) actions = actions - "set_value"
        val hasList = LIST_WORD.containsMatchIn(kinds)
        if ("long-press" !in screen) actions = actions - "long_press"
        if (!("carousel" in kinds || lines.any { it.startsWith("Panel:") } || !hasList)) actions = actions - "swipe"
        if (!("progress bar" in kinds || BUSY.containsMatchIn(screen) || lastAction == "open_app")) actions = actions - "wait"
        if (!hasList) actions = actions - "find_and_tap" - "scroll_to_top"
        if (!(hasList || FIELD_KINDS.any { it in kinds }) || !APP_LINE.containsMatchIn(screen)) actions = actions - "send_message"
        return replySchema(actions, numbers)
    }

    /** The actions offered on this screen ([replySchemaFor]'s list), or null without a screen: valet_brain.allowed_actions. */
    fun allowedActions(screen: String?, lastAction: String? = null): List<String>? {
        if (screen.isNullOrEmpty()) return null
        return schemaActions(replySchemaFor(screen, lastAction))
    }

    /**
     * [schema] in the form Claude's structured outputs accept: no number bounds (they're a
     * 400 there), and `additionalProperties: false` on each shape. A top-level anyOf is fine there
     * as long as nothing else sits beside it. Valet still checks the value.
     */
    fun forClaude(schema: JSONObject): JSONObject {
        val copy = JSONObject(schema.toString())
        val shapes = copy.getJSONArray("anyOf")
        for (i in 0 until shapes.length()) {
            val shape = shapes.getJSONObject(i).put("additionalProperties", false)
            val properties = shape.getJSONObject("properties")
            for (key in properties.keys()) properties.getJSONObject(key).apply { remove("minimum"); remove("maximum") }
        }
        return copy
    }

    /** The system prompt file's text, without its `<!-- comments -->`, as valet_brain.load_prompt. */
    fun prompt(fileText: String): String = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(fileText, "").trim()

    /**
     * What the model sees for one step, as valet_brain.model_view: the goal, "Step 5 of 30",
     * the screen, Valet's note on how the task is going, and the last few actions.
     */
    fun view(goal: String, screen: String?, history: List<String>, step: Int? = null, limit: Int? = null, note: String? = null,
             allowed: List<String>? = null): String {
        val lines = mutableListOf("Goal: $goal")
        if (step != null && limit != null) lines.add("Step $step of $limit")
        lines.add(if (screen.isNullOrEmpty()) "(no screen read yet)" else screen)
        // The actions offered on this screen, so the model knows its choices.
        if (!allowed.isNullOrEmpty()) lines.add("You can: " + allowed.joinToString(", "))
        if (!note.isNullOrEmpty()) lines.add(note)
        if (history.isNotEmpty()) lines.add("Last actions: " + history.takeLast(HISTORY_SHOWN).joinToString("; "))
        return lines.joinToString("\n")
    }

    /** The short form Valet uses in its action history, as valet_brain.describe. */
    fun describe(action: JSONObject): String {
        val a = action.opt("action")?.toString()
        val el = if (action.has("element")) " [${py(action.get("element"))}]" else ""
        fun s(key: String) = py(action.opt(key) ?: "")
        return when (a) {
            "tap", "long_press", "submit" -> a + el
            "set_value" -> "set_value$el ${py(action.opt("value"))}"
            "type" -> "type$el \"${s("text")}\""
            "scroll" -> "scroll ${py(action.opt("direction"))}$el"
            "scroll_to_top" -> "scroll_to_top$el"
            "swipe" -> "swipe ${py(action.opt("direction"))}$el"
            "open_app" -> "open_app ${py(action.opt("name"))}"
            "close_app" -> "close_app ${py(action.opt("name"))}"
            "send_message" -> "send_message \"${s("name")}\" \"${s("text")}\""
            "find_and_tap" -> "find_and_tap \"${s("text")}\"" + (if (action.has("element")) " in [${py(action.get("element"))}]" else "")
            "ask_user" -> "ask_user \"${py(action.opt("question"))}\""
            else -> py(action.opt("action"))
        }
    }

    /**
     * The action with what its element is, for the model's history, as play-model's named():
     * `tap [21] item "Display & brightness"`. Numbers shift from screen to screen, so a bare
     * "tap [21]" tells the model little a step later. States are left out (they change).
     */
    fun named(action: JSONObject, screen: String?): String {
        val text = describe(action)
        if (!action.has("element")) return text
        val number = py(action.get("element"))
        val prefix = "[$number] "
        val line = pyLines(screen.orEmpty()).firstOrNull { it.startsWith(prefix) } ?: return text
        val body = line.substring(prefix.length).replaceFirst(Regex(" \\([^()]*\\)$"), "")
        val cut = body.indexOf(" \"")
        val kind = if (cut < 0) body else body.substring(0, cut)
        var label = if (cut < 0) "" else body.substring(cut + 2)
        if (label.endsWith("\"")) label = label.dropLast(1)
        if (label.codePointCount(0, label.length) > 40) label = label.substring(0, label.offsetByCodePoints(0, 40)).trimEnd() + "…"
        val what = kind + if (label.isNotEmpty()) " \"$label\"" else ""
        return text.replaceFirst("[$number]", "[$number] $what")
    }

    /**
     * The action as you'd say it, with what its element number points at, as valet_brain.explain:
     * `tap [21] = item "Display & brightness"`. Only for showing the person; the history keeps [named].
     */
    fun explain(action: JSONObject, screen: String?): String {
        val text = describe(action)
        if (!action.has("element")) return text
        val prefix = "[${py(action.get("element"))}] "
        val line = pyLines(screen.orEmpty()).firstOrNull { it.startsWith(prefix) }
            ?: return "$text = (no element ${prefix.trim()} on this screen)"
        return "$text = ${line.substring(prefix.length)}"
    }

    /** The model's goal_met and reason, if it gave them, as valet_brain.judgement. Missing goal_met counts as not met. */
    fun judgement(reply: String): Pair<Boolean, String?> {
        val raw = parseJson(reply) as? JSONObject ?: return false to null
        val reason = (raw.opt("reason") as? String)?.takeIf { it.isNotEmpty() }
        return (raw.opt("goal_met") == true) to reason
    }

    /**
     * The model's reply as an action with only the fields it uses, as valet_brain.clean.
     * Returns the action, or null and why not.
     */
    fun clean(reply: String): Pair<JSONObject?, String?> {
        val raw = try {
            JSONTokener(reply).nextValue() // org.json reads a bare word as a string: that fails just below
        } catch (e: JSONException) {
            return null to "not valid JSON: ${e.message}"
        }
        val name = (raw as? JSONObject)?.opt("action") as? String
        if (raw !is JSONObject || name !in ACTIONS) return null to "unknown action in ${reply.take(80)}"
        val action = JSONObject().put("action", name)
        for (field in FIELDS[name].orEmpty()) {
            val value = raw.opt(field)
            if (value == null || value == JSONObject.NULL) continue
            if ((name to field) in OPTIONAL && isNothing(value)) continue
            action.put(field, value)
        }
        return action to null
    }

    /** The screen without element numbers, which shift when anything else changes. */
    fun screenKey(screen: String?): String = pyLines(screen.orEmpty()).joinToString("\n") { it.replaceFirst(NUMBERED, "") }

    /** [screenKey] with every number blanked: a clock ticking doesn't make it a new screen. */
    fun screenGist(screen: String?): String = Regex("\\p{Nd}+").replace(screenKey(screen), "#")

    /** The screen's first line, App: … or Panel: …, as a short name; null if there is none. */
    fun frontOf(screen: String?): String? {
        val first = screen.orEmpty().substringBefore("\n")
        return when {
            first.startsWith("App: ") -> first.removePrefix("App: ")
            first.startsWith("Panel: ") -> "a system panel"
            else -> null
        }
    }

    /**
     * Says so when an action "worked" but the screen stayed the same (play-model's
     * note_no_change), and when it brought another app to the front (note_app_change).
     */
    fun noteResult(action: JSONObject, result: String, before: String?, after: String?): String {
        var out = result
        val name = action.opt("action")
        if (name !in setOf("scroll", "scroll_to_top", "swipe", "wait", "ask_user", "done") && out.startsWith("ok") &&
            before != null && after != null && screenKey(before) == screenKey(after)) {
            out += ", but nothing changed on screen"
        }
        val was = frontOf(before)
        val now = frontOf(after)
        if (now != null && was != null && now != was && !out.startsWith("failed")) out = "$out; now in $now"
        return out
    }

    // ----- small helpers that make Kotlin print and split like Python -----

    /** Python's str.splitlines() for the line breaks Valet writes. */
    private fun pyLines(s: String): List<String> = if (s.isEmpty()) emptyList() else s.removeSuffix("\n").split("\n").map { it.removeSuffix("\r") }

    /** A JSON value printed as Python's f-string would print it. */
    private fun py(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "None"
        true -> "True"
        false -> "False"
        else -> v.toString()
    }

    /** Python's `value in (None, "", 0)`, where False == 0 too. */
    private fun isNothing(v: Any): Boolean = v == "" || v == false || (v is Number && v.toDouble() == 0.0)

    private fun parseJson(s: String): Any? = try {
        JSONTokener(s).nextValue()
    } catch (e: JSONException) {
        null
    }
}
