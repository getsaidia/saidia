// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject

/**
 * Hand-written skills: a short list of
 * Valet's own actions for a common job, with its elements found by what they are (kind,
 * label, state), never by number, and what each step should lead to.
 *
 * A skill file (app/src/main/assets/skills/<id>.json):
 *
 *     {"id": "settings_search",
 *      "triggers": ["^find (?:the )?(?<query>.+?) settings?$"],    // whole request, after Router.core
 *      "starts": "com.android.settings",                             // else its first step opens it
 *      "usual_path": "open Settings → tap Search → type the words",
 *      "steps": [
 *        {"do": "open_app", "name": "Settings", "fresh": true,              // on its main page
 *         "skip_if_in": "com.android.settings",                            // in front, and
 *         "skip_if": [{"kind": "button|text field", "label": "(?i)^search"}]},  // showing Search
 *        {"do": "tap", "match": {"kind": "button|text field", "label": "(?i)^search"},
 *         "skip_if": {"kind": "text field", "state": "focused"},          // search already open
 *         "expect": {"screen": "text field[^\n]*focused"}},
 *        {"do": "type", "match": {"kind": "text field", "state": "focused"}, "text": "{query}",
 *         "expect": {"screen": "(?i){query}"}}],
 *      "checks": [{"kind": "screen", "expect": "(?i){query}"}]}
 *
 * Before each step its match must find exactly one element (none or several: hand over to
 * the model, with the usual path as a hint); after it, its expect must hold. Blanks
 * ({query}) are filled from the trigger's named groups; inside a regular expression they're
 * matched literally. A step is skipped when its skip_if_in app (one package, or several as
 * "a|b") is in front and (if it has
 * skip_if) one of the skip_if elements is on screen; skip_if alone needs only the element.
 * Steps run through Valet's normal hands, so RiskCheck still asks before
 * anything risky, and a skill can never carry "confirmed".
 */
object Skills {
    /** The handover said a step's page wasn't showing yet, rather than that nothing was found. */
    fun tooEarly(why: String?) = why != null && why.endsWith(TOO_EARLY)
    private const val TOO_EARLY = "the screen didn't show what it should"


    /** [label] and a step's [Step.expect] are patterns with {blanks}: made into Regex only once filled. */
    data class Matcher(val kind: Regex?, val label: String?, val state: String?)
    data class Step(val doing: String, val match: Matcher?, val text: String?, val name: String?,
                    val direction: String?, val skipIfIn: String?, val expect: String?,
                    val skipIf: List<Matcher> = emptyList(), val fresh: Boolean = false)
    data class Skill(val id: String, val triggers: List<Regex>, val starts: String?, val usualPath: String,
                     val steps: List<Step>, val checks: JSONArray)

    /** A request matched to a skill, with its blanks filled in. */
    data class Use(val skill: Skill, val blanks: Map<String, String>)

    private val DOINGS = setOf("tap", "long_press", "type", "submit", "scroll", "open_app", "back", "home",
        "open_quick_settings", "open_notifications", "find_and_tap")

    fun parse(json: String): Skill {
        val o = JSONObject(json)
        val steps = o.getJSONArray("steps").let { a -> (0 until a.length()).map { step(a.getJSONObject(it)) } }
        if (steps.isEmpty()) throw IllegalArgumentException("a skill needs steps")
        return Skill(
            id = o.getString("id"),
            triggers = o.getJSONArray("triggers").let { a -> (0 until a.length()).map { Regex(a.getString(it), RegexOption.IGNORE_CASE) } },
            starts = o.optString("starts").ifEmpty { null },
            usualPath = o.optString("usual_path"),
            steps = steps,
            checks = o.optJSONArray("checks") ?: JSONArray(),
        )
    }

    private fun step(o: JSONObject): Step {
        val doing = o.getString("do")
        if (doing !in DOINGS) throw IllegalArgumentException("a skill can't do \"$doing\"")
        if (o.has("confirmed")) throw IllegalArgumentException("a skill can never carry \"confirmed\"")
        return Step(
            doing = doing,
            match = o.optJSONObject("match")?.let(::matcher),
            text = o.optString("text").ifEmpty { null },
            name = o.optString("name").ifEmpty { null },
            direction = o.optString("direction").ifEmpty { null },
            skipIfIn = o.optString("skip_if_in").ifEmpty { null },
            expect = o.optJSONObject("expect")?.optString("screen")?.ifEmpty { null },
            // One element, or a list of which any will do.
            skipIf = o.optJSONArray("skip_if")?.let { a -> (0 until a.length()).map { matcher(a.getJSONObject(it)) } }
                ?: o.optJSONObject("skip_if")?.let { listOf(matcher(it)) }.orEmpty(),
            fresh = o.optBoolean("fresh", false),
        )
    }

    private fun matcher(m: JSONObject) = Matcher(m.optString("kind").ifEmpty { null }?.let { Regex("^(?:$it)$") },
        m.optString("label").ifEmpty { null }, m.optString("state").ifEmpty { null })

    /** The first skill whose trigger matches the whole request, with its blanks. */
    fun match(skills: List<Skill>, request: String): Use? {
        val core = Router.core(request) ?: return null
        for (skill in skills) for (trigger in skill.triggers) {
            val m = trigger.matchEntire(core) ?: continue
            val names = Regex("\\(\\?<(\\w+)>").findAll(trigger.pattern).map { it.groupValues[1] }.toList()
            val blanks = names.associateWith { (m.groups as MatchNamedGroupCollection)[it]?.value?.trim().orEmpty() }
            if (blanks.values.any { it.isEmpty() }) continue
            return Use(skill, blanks)
        }
        return null
    }

    /** [template] with its {blanks} filled in, as plain text. */
    fun fill(template: String, blanks: Map<String, String>): String =
        blanks.entries.fold(template) { t, (k, v) -> t.replace("{$k}", v) }

    /** [pattern] with its {blanks} filled in, each matched literally. */
    fun fillRegex(pattern: String, blanks: Map<String, String>, options: Set<RegexOption> = emptySet()): Regex =
        Regex(blanks.entries.fold(pattern) { t, (k, v) -> t.replace("{$k}", Regex.escape(v)) }, options)

    sealed class Found {
        data class One(val element: ScreenElement) : Found()
        data class Several(val elements: List<ScreenElement>) : Found()
        object None : Found()
    }

    /** The elements on [screen] that [m] describes: kind and label as regular expressions, and a state word. */
    fun find(m: Matcher, screen: ScreenText, blanks: Map<String, String> = emptyMap()): Found {
        val label = m.label?.let { fillRegex(it, blanks) }
        val hits = screen.elements.filter { e ->
            (m.kind == null || m.kind.matches(e.kind)) &&
                (label == null || label.containsMatchIn(e.label)) &&
                (m.state == null || m.state in e.states)
        }
        return when (hits.size) {
            0 -> Found.None
            1 -> Found.One(hits[0])
            else -> Found.Several(hits)
        }
    }

    /** Whether a step's expect holds on [screen] (no expect: it does). */
    fun expectHolds(step: Step, screen: ScreenText, blanks: Map<String, String>): Boolean =
        step.expect?.let { fillRegex(it, blanks, setOf(RegexOption.MULTILINE)).containsMatchIn(screen.text) } ?: true

    /** The action a step takes, on its element (if it matches one). */
    fun actionFor(step: Step, element: ScreenElement?, blanks: Map<String, String>): Action = when (step.doing) {
        "tap" -> Action.Tap(element!!.number)
        "long_press" -> Action.LongPress(element!!.number)
        "type" -> Action.Type(element!!.number, fill(step.text.orEmpty(), blanks))
        "submit" -> Action.Submit(element?.number)
        "scroll" -> Action.Scroll(Direction.valueOf((step.direction ?: "down").replaceFirstChar { it.uppercase() }), element?.number)
        "open_app" -> Action.OpenApp(fill(step.name.orEmpty(), blanks), fresh = step.fresh)
        "back" -> Action.Back
        "home" -> Action.Home
        "open_quick_settings" -> Action.OpenQuickSettings
        "open_notifications" -> Action.OpenNotifications
        "find_and_tap" -> Action.FindAndTap(fill(step.text.orEmpty(), blanks))
        else -> throw IllegalStateException(step.doing)
    }

    /** What a skill does next, decided on the screen just read ([next]). */
    sealed class Next {
        /** Run step [index] (0-based) as [action]. */
        data class Run(val index: Int, val action: Action) : Next()
        /** The skill doesn't fit this screen: the model takes over, told [why]. */
        data class Handover(val why: String) : Next()
        /** Every step ran and held: only the skill's checks are left. */
        object Finished : Next()
    }

    /**
     * The skill's next move after step [done] (0-based; -1 before the first), on [screen],
     * with [front] the app in front: the last step's expect must hold, steps whose
     * skip_if_in app is already in front are skipped, and the next step's match must find
     * exactly one element.
     */
    fun next(use: Use, done: Int, screen: ScreenText, front: String?): Next {
        val steps = use.skill.steps
        if (done >= 0 && !expectHolds(steps[done], screen, use.blanks)) {
            return Next.Handover("after ${stepName(use, done)}, $TOO_EARLY")
        }
        var i = done + 1
        while (i < steps.size && skipped(steps[i], screen, front, use.blanks)) i++
        if (i >= steps.size) return Next.Finished
        val step = steps[i]
        val element = step.match?.let { m ->
            when (val f = find(m, screen, use.blanks)) {
                is Found.One -> f.element
                is Found.Several -> return Next.Handover("for ${stepName(use, i)}, ${f.elements.size} elements fit, not one")
                Found.None -> return Next.Handover("for ${stepName(use, i)}, nothing on screen fits")
            }
        }
        return Next.Run(i, actionFor(step, element, use.blanks))
    }

    /**
     * Whether [step] is already done: its skip_if_in app is in front and, if it has skip_if,
     * one of those elements is on screen. Both, not either: Settings in front on a sub-page
     * with no Search isn't where the search starts (Pixel 7).
     */
    private fun skipped(step: Step, screen: ScreenText, front: String?, blanks: Map<String, String>): Boolean {
        if (step.skipIfIn == null && step.skipIf.isEmpty()) return false
        val inApp = step.skipIfIn == null || front != null && Regex("^(?:${step.skipIfIn})$").matches(front)
        return inApp && (step.skipIf.isEmpty() || step.skipIf.any { find(it, screen, blanks) != Found.None })
    }

    /** "step 2 of 3 (tap)", for Valet's lines. */
    fun stepName(use: Use, index: Int) = "step ${index + 1} of ${use.skill.steps.size} (${use.skill.steps[index].doing})"

    /** The line the model's first view gets after a handover: why, and the skill's usual path. */
    fun handoverNote(use: Use, why: String) =
        "Saidia: a skill tried this and stopped: $why." + (if (use.skill.usualPath.isNotEmpty()) " The usual path is ${use.skill.usualPath}." else "")

    /**
     * The checks, with blanks filled in, for the start envelope ([GoalChecks]). A settings
     * search's results may show any of the setting's names: Samsung found "Display, Screen
     * timeout" for "sleep", and the check, holding only "sleep", called it not found.
     */
    fun checksFor(use: Use): JSONArray {
        val out = JSONArray()
        fun filled(k: String, v: String): String {
            val names = if (use.skill.id == "settings_search" && k == "query") listOf(v) + SettingNames.alternatives(v).map { it.name } else listOf(v)
            return if (names.size == 1) Regex.escape(v) else names.joinToString("|", "(?:", ")") { Regex.escape(it) }
        }
        for (i in 0 until use.skill.checks.length()) {
            val c = JSONObject(use.skill.checks.getJSONObject(i).toString())
            if (c.has("expect")) {
                c.put("expect", use.blanks.entries.fold(c.getString("expect")) { t, (k, v) -> t.replace("{$k}", filled(k, v)) })
            }
            out.put(c)
        }
        return out
    }
}
