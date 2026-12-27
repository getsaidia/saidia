// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.json.JSONObject
import java.io.File

/**
 * The person's real runs, read from the app's run logs (files/sessions/<time>.jsonl, written
 * by brain/Tasks.kt), for Home's Recent list and the run summary.
 *
 * Only what the person typed or said (the goal) and how the run went (status, steps, time,
 * brain, kinds of action) is shown. Never the model's messages, what was typed into apps, or
 * anything read off a screen: those can hold other people's messages.
 */
object RunLogs {

    const val RECENT = 5

    /** How long runs are kept, on the full list (draft wording): [RunCleanup]'s rule. */
    const val KEPT = RunCleanup.SETTINGS_LINE

    /** Every run in [dir], newest first. */
    fun all(dir: File): List<Run> = recent(dir, Int.MAX_VALUE)

    /** The newest [n] runs in [dir], newest first; logs that can't be read are skipped. */
    fun recent(dir: File, n: Int = RECENT): List<Run> =
        (dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") } ?: emptyArray())
            .sortedByDescending { it.name } // the names are start times, so this is newest first
            .asSequence()
            .mapNotNull { f -> runCatching { parse(f.nameWithoutExtension, f.readLines()) }.getOrNull() }
            .take(n)
            .toList()

    /** One run from its log [lines]; null without a start line (not a run log). [id]: the file's name. */
    fun parse(id: String, lines: List<String>): Run? {
        val records = lines.mapNotNull { l -> l.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } }
        val start = records.firstOrNull { it.optString("type") == "start" } ?: return null
        val goal = start.optString("goal").trim().ifEmpty { return null }
        val end = records.lastOrNull { it.optString("type") == "end" }
        val steps = records.filter { it.optString("type") == "step" }.map(::stepOf)
        val endedBy = end?.optString("ended_by").orEmpty()
        val status = when (end?.optString("status")) {
            "done" -> RunStatus.Done
            "stopped" -> RunStatus.Stopped
            else -> RunStatus.Failed
        }
        val count = end?.optInt("steps", steps.size) ?: steps.size
        val seconds = end?.optDouble("seconds", Double.NaN)?.takeUnless { it.isNaN() }
        val duration = seconds?.let { clock(it) } ?: "\u2013"
        val brain = start.optJSONObject("brain")?.optString("label")?.takeIf { it.isNotBlank() } ?: "Model"
        val limit = limitOf(end, brain)
        // Older logs have no "checked": the model's own "done" and an unchecked route weren't checked.
        val checked = status != RunStatus.Done || (end?.optBoolean("checked", endedBy != "done" && endedBy != UNCHECKED) ?: true)
        val leftOpen = end?.optString("left_open")?.takeIf { it.isNotBlank() }
        return Run(
            goal = goal,
            summary = summary(status, endedBy, count, limit, checked, leftOpen),
            status = status,
            detail = detail(status, endedBy, count, duration, limit, checked),
            steps = steps,
            duration = duration,
            model = brain,
            id = id,
            reason = if (status == RunStatus.Failed) reasonOf(end, endedBy, count) else null,
            statusLine = statusLine(status, endedBy, duration, checked),
            usedModel = usedModel(records),
            thumbs = records.lastOrNull { it.optString("type") == "feedback" && it.has("worked") }?.optBoolean("worked"),
            comment = records.lastOrNull { it.optString("type") == "comment" }?.optString("text")?.trim()?.takeIf { it.isNotEmpty() },
            phone = PhoneDetails.line(start.optJSONObject("phone")),
            checked = checked,
            leftOpen = leftOpen,
        )
    }

    /** The run page's comment, as a record for the run's own log (an empty one clears an earlier comment). */
    fun commentRecord(text: String, time: String = com.matthias.valet.brain.TaskLoop.now()): JSONObject =
        JSONObject().put("type", "comment").put("time", time).put("text", text.trim())

    /**
     * Whether a run asked a model: no for a run whose every step was one of Saidia's own routes
     * (a "pattern" record with no model reply). A run that ended before any step (a cloud limit,
     * an outage) counts as yes: it asked, or was about to.
     */
    fun usedModel(records: List<JSONObject>): Boolean {
        val steps = records.filter { it.optString("type") == "step" }
        return steps.isEmpty() || steps.any { !it.has("pattern") || it.has("model_output") }
    }

    /** The chip for a run that never asked a model, in place of the brain's name. */
    const val NO_MODEL = "On the phone (no model)"

    /**
     * The run's screen puts the task first and the status small ("for our current success rate i think it is best
     * not highlight the status"); the words are the ones
     * the screen already used.
     */
    fun statusLine(status: RunStatus, endedBy: String, duration: String, checked: Boolean = true): String = when (status) {
        RunStatus.Done -> if (checked) "Done \u00b7 $duration" else "$NOT_CHECKED \u00b7 $duration"
        RunStatus.Stopped -> if (endedBy == PRIVATE) "Stopped \u00b7 private screen" else if (endedBy == PAYMENT) "Stopped \u00b7 payment step"
            else if (endedBy == TEST_STOP) "Stopped by a test" else "Stopped by you"
        // Nobody answered the Allow card: nothing went wrong, it just wasn't done (a Xiaomi tablet).
        RunStatus.Failed -> if (endedBy == "held") "Not done" else "Didn\u2019t finish"
    }

    /** Why a run didn't finish, as the task said it at the end: the run's reason, never the model's words. */
    private fun reasonOf(end: JSONObject?, endedBy: String, steps: Int): String? {
        end ?: return null
        val failure = end.optString("cloud_failure").takeIf { it.isNotBlank() }
            ?.let { f -> com.matthias.valet.brain.CloudFailure.entries.firstOrNull { it.name.equals(f, ignoreCase = true) } }
        return com.matthias.valet.brain.TaskLoop.Outcome(endedBy, end.optString("message"), steps, cloudFailure = failure,
            leftOpen = end.optString("left_open").takeIf { it.isNotBlank() })
            .reason.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * The brain as ordinary people see it on a run's screen: "Saidia Cloud", "On this phone", "Your
     * server", "Gemini" or "Claude"; the full label ("gemini … via Valet Cloud") stays in the log
     * and the shared copy.
     */
    fun brainName(label: String): String = when {
        "via Valet Cloud" in label || "via Saidia Cloud" in label -> "Saidia Cloud"
        label.startsWith("on-phone") -> "On this phone"
        label.startsWith("ollama") || label.startsWith("openai-compatible") -> "Your server"
        label.startsWith("gemini") -> "Gemini"
        label.startsWith("claude") -> "Claude"
        else -> label
    }

    /** A daily limit that ended a run: Valet Cloud's, or Gemini's for the person's own key. */
    enum class Limit { CLOUD, GEMINI, EVERYONE }

    /**
     * The daily limit that ended a run, from its end record: the cloud failure it names, or, in logs
     * from before that was written, Valet's own line for it. Null for any other ending.
     */
    fun limitOf(end: JSONObject?, brain: String): Limit? {
        end ?: return null
        if (end.optString("ended_by") != "brain_offline") return null
        if (end.optString("cloud_failure") == "everyone_limit") return Limit.EVERYONE
        val message = end.optString("message")
        val daily = end.optString("cloud_failure") == "daily_limit" ||
            OLD_LIMIT_LINES.any { it in message }
        if (!daily) return null
        return if ("Valet Cloud" in brain || "Saidia Cloud" in brain || "today\u2019s cloud limit" in message || "today's cloud limit" in message) Limit.CLOUD else Limit.GEMINI
    }

    /** Valet's own lines for a daily limit, as older logs hold them (the relay's, and the app's). */
    private val OLD_LIMIT_LINES = listOf("Valet Cloud daily limit is used up", "Saidia Cloud daily limit is used up", "today's cloud limit", "Gemini's daily limit for this key is used up")

    /** The line under the goal in Recent: "Done · 2 steps · 0:05", "Stopped by you · step 3". */
    fun detail(status: RunStatus, endedBy: String, steps: Int, duration: String, limit: Limit? = null, checked: Boolean = true): String =
        // Only the model said so, or nothing could be seen.
        if (status == RunStatus.Done && !checked) { if (steps < 1) "$NOT_CHECKED \u00b7 $duration" else "$NOT_CHECKED \u00b7 ${plural(steps)} \u00b7 $duration" }
        else when (status) {
        // No "0 steps" or "step 0": a run that waited on a question read as stuck (Redmi test). Draft wording.
        RunStatus.Done -> if (steps < 1) "Done \u00b7 $duration" else "Done \u00b7 ${plural(steps)} \u00b7 $duration"
        // A private screen or a blocked app: Valet stopped, not the person (PrivateScreens).
        RunStatus.Stopped -> when {
            endedBy == PRIVATE -> "Stopped \u00b7 private screen" + if (steps < 1) "" else " \u00b7 step $steps"
            endedBy == PAYMENT -> "Stopped \u00b7 payment step" + if (steps < 1) "" else " \u00b7 step $steps" // draft
            // The debug hook's stop: debug builds only.
            endedBy == TEST_STOP -> "Stopped by a test \u00b7 " + if (steps < 1) duration else "step $steps"
            steps < 1 -> "Stopped by you \u00b7 $duration"
            else -> "Stopped by you \u00b7 step $steps"
        }
        // "Didn't finish", as the run's screen and the bubble say it.
        RunStatus.Failed -> "Didn\u2019t finish \u00b7 ${why(endedBy, limit)}"
    }

    /** The summary's line, in Valet's own words: never the model's message, which may quote a screen. */
    fun summary(status: RunStatus, endedBy: String, steps: Int, limit: Limit? = null, checked: Boolean = true, leftOpen: String? = null): String = when (status) {
        RunStatus.Done -> (if (steps < 1) "Finished." else "Finished in ${plural(steps)}.") + if (checked) "" else " $NOT_CHECKED_SUMMARY"
        RunStatus.Stopped -> when {
            endedBy == PRIVATE -> "Saidia stopped at a private screen."
            endedBy == PAYMENT -> "Saidia stopped before a payment, for you to finish." // draft
            endedBy == TEST_STOP -> if (steps < 1) "A test stopped it before its first step." else "A test stopped it at step $steps."
            steps < 1 -> "You stopped it before its first step."
            else -> "You stopped it at step $steps."
        }
        RunStatus.Failed -> "It didn\u2019t finish: ${why(endedBy, limit)}." + (leftOpen?.let { " ${com.matthias.valet.brain.TaskLoop.leftOpenShort(it)}." } ?: "")
    }

    private const val NOT_CHECKED = com.matthias.valet.brain.TaskLoop.NOT_CHECKED_STATUS
    private const val UNCHECKED = com.matthias.valet.brain.TaskLoop.UNCHECKED
    /** Draft. */
    const val NOT_CHECKED_SUMMARY = "Saidia couldn\u2019t check the result."

    private const val PRIVATE = com.matthias.valet.brain.TaskLoop.PRIVATE
    private const val PAYMENT = com.matthias.valet.brain.TaskLoop.PAYMENT
    private const val TEST_STOP = com.matthias.valet.brain.TaskLoop.TEST_STOP

    private fun why(endedBy: String, limit: Limit? = null): String = when {
        
        limit == Limit.CLOUD -> "today\u2019s cloud limit is used up"
        limit == Limit.GEMINI -> "today\u2019s Gemini limit is used up"
        limit == Limit.EVERYONE -> "Saidia Cloud\u2019s limit for everyone is reached" // draft
        else -> whyOf(endedBy)
    }

    private fun whyOf(endedBy: String): String = when (endedBy) {
        // Never "the model" or "the step limit".
        "step_limit" -> "it took too long"
        "gave_up" -> "Saidia couldn\u2019t do it"
        "loop_stop" -> "it got stuck"
        "brain_offline" -> "couldn\u2019t connect"
        com.matthias.valet.brain.TaskLoop.CLOUD_NOT_AGREED -> "the cloud needs your OK first"
        com.matthias.valet.brain.TaskLoop.SIGN_IN_NEEDED -> com.matthias.valet.brain.SignInWords.RUN_LIST
        "valet_silent" -> "Saidia\u2019s service stopped answering"
        "needs_access" -> "needed notification access"
        "declined" -> "you said no"
        "held" -> "no answer on the card" // draft: not "you said no", nobody did
        "false_done" -> "the phone showed it wasn’t done" // draft: true with or without the model
        "taken_over" -> "you took over"
        "call_app_unsupported" -> "Saidia can\u2019t call on that app yet"
        "no_phone" -> "this device can\u2019t make phone calls"
        com.matthias.valet.brain.TaskLoop.NO_SMS_APP -> "this device can\u2019t send texts"
        "no_sim" -> "there\u2019s no SIM card"
        "sim_locked" -> "the SIM card is locked"
        "no_contacts_access" -> "needed access to your contacts"
        "not_on_whatsapp" -> "they aren\u2019t on WhatsApp"
        "whatsapp_no_chat" -> "WhatsApp didn\u2019t open their chat"
        "whatsapp_not_installed" -> "WhatsApp isn\u2019t installed"
        "whatsapp_not_set_up" -> "WhatsApp isn\u2019t set up yet"
        com.matthias.valet.brain.TaskLoop.NO_SUCH_APP -> "there\u2019s no app by that name" // draft
        com.matthias.valet.brain.TaskLoop.CLOSE_FAILED -> "the app couldn\u2019t be closed" // draft
        com.matthias.valet.brain.TaskLoop.WHATSAPP_NO_CALLS_HERE -> "WhatsApp here can\u2019t call: not set up, or linked to another phone" // draft
        // The newer endings, short: no row says "it stopped" when the log knows why.
        "no_contact" -> "no contact by that name"
        "person_unsure" -> "it couldn\u2019t tell who you meant"
        "no_answer" -> "no answer to its question"
        "unanswered" -> "it had no answer" // draft
        "model_missing" -> "the phone\u2019s model isn\u2019t downloaded" // draft
        com.matthias.valet.brain.TaskLoop.APP_NOT_OPEN -> "the app didn\u2019t open"
        com.matthias.valet.brain.TaskLoop.NOT_AT_TOP -> "it couldn\u2019t reach the top of the list"
        com.matthias.valet.brain.TaskLoop.UNCHECKED -> "it couldn\u2019t check it worked"
        com.matthias.valet.brain.Tasks.STALLED -> "nothing moved for too long"
        "failed" -> "a step didn\u2019t work"
        "no_country" -> "the number has no country code"
        "error" -> "something went wrong"
        PRIVATE -> "the screen was private"
        PAYMENT -> "the next step needed a payment" // draft
        "" -> "it ended early"
        else -> "it stopped"
    }

    /**
     * A step in plain words from its action's kind, with an app's name at most: never the
     * element's label or typed text. Steps where Valet held an action for the person's OK, or
     * the model asked them something, are marked [Step.askedUser].
     */
    fun stepOf(record: JSONObject): Step {
        val action = record.optJSONObject("action") ?: JSONObject()
        val name = action.optString("action")
        val result = record.optString("result")
        val held = result.startsWith("failed: not done:")
        // A screen step names what it touched ("Tapped “Send”"), not its number.
        val screen = record.optString("screen").takeIf { record.has("screen") && !record.isNull("screen") }
        // The element's words pass the redaction patterns (numbers, emails, links), as the model's copy did.
        val label = (com.matthias.valet.brain.StepWords.past(action, screen)?.let { NO_PATTERNS.text(it) ?: it } ?: when (name) {
            "open_app" -> action.optString("name").takeIf { it.isNotBlank() }?.let { "Opened $it" } ?: "Opened an app"
            "tap", "find_and_tap" -> "Tapped"
            "long_press" -> "Pressed and held"
            "type" -> "Typed"
            "scroll" -> "Scrolled ${action.optString("direction")}".trim()
            "swipe" -> "Swiped ${action.optString("direction")}".trim()
            "back" -> "Went back"
            "home" -> "Went to the home screen"
            "wait" -> "Waited"
            "open_notifications" -> "Opened the notifications"
            "open_quick_settings" -> "Opened Quick Settings"
            "send_message" -> "Sent a message"
            "ask_user" -> "Asked you"
            "read_notifications" -> "Read your notifications"
            "done" -> if (action.optBoolean("goal_met", true)) "Finished" else "Gave up"
            // Saidia's own routes write no action name: say what happened.
            "" -> when (record.optString("pattern")) {
                "phone_question" -> "Answered on the phone"
                "chat_read" -> "Read the chat"
                else -> "A step"
            }
            else -> name.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }).let { if (held) "$it \u00b7 waited for your OK" else it }
        val element = action.optInt("element", -1)
        val code = if (element >= 0) "$name [$element]" else name
        return Step(label, code, askedUser = held || name == "ask_user")
    }

    private val NO_PATTERNS = com.matthias.valet.hands.Redactor()

    /** "0:05", "1:32". */
    fun clock(seconds: Double): String {
        val s = seconds.toLong().coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun plural(n: Int) = "$n step" + if (n == 1) "" else "s"
}
