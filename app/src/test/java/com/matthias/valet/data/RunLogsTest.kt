// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Home's Recent list from the real run logs: what's shown, and what never is. */
class RunLogsTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun start(goal: String, brain: String = "Gemini 3.1 Flash-Lite") =
        JSONObject().put("type", "start").put("goal", goal).put("brain", JSONObject().put("label", brain)).toString()
    private fun step(action: JSONObject, result: String = "ok") =
        JSONObject().put("type", "step").put("action", action).put("result", result).toString()
    private fun end(status: String, endedBy: String, steps: Int, seconds: Double, message: String = "") =
        JSONObject().put("type", "end").put("status", status).put("ended_by", endedBy).put("steps", steps)
            .put("seconds", seconds).put("message", message).toString()

    @Test
    fun `the run page's thumbs and comment come back from the run's log, the last of each`() {
        val fb = { worked: Boolean -> com.matthias.valet.brain.TaskLoop.feedbackRecord(worked, "t").toString() }
        val plain = RunLogs.parse("a", listOf(start("Turn on Wi-Fi"), end("done", "done", 2, 8.0)))!!
        assertNull(plain.thumbs)
        assertNull(plain.comment)
        val run = RunLogs.parse("b", listOf(start("Turn on Wi-Fi"), end("done", "done", 2, 8.0), fb(true),
            RunLogs.commentRecord("  it opened Settings twice ", "t").toString(), fb(false)))!!
        assertEquals(false, run.thumbs)
        assertEquals("it opened Settings twice", run.comment)
        // An emptied box clears the comment.
        val cleared = RunLogs.parse("c", listOf(start("Turn on Wi-Fi"), RunLogs.commentRecord("first", "t").toString(),
            RunLogs.commentRecord(" ", "t").toString()))!!
        assertNull(cleared.comment)
    }

    @Test
    fun `a step names the element it touched, from the screen it saw, never what was typed`() {
        fun stepOn(action: JSONObject, screen: String) = JSONObject().put("type", "step").put("action", action).put("screen", screen).put("result", "ok")
        val screen = "App: WhatsApp\n[7] item \"Matthias\" (long-press)\n[12] edit \"Message\"\n[14] button \"Send\"\n[20] button \"Call 0800 000 0101\""
        val labels = listOf(
            JSONObject().put("action", "tap").put("element", 7),
            JSONObject().put("action", "type").put("element", 12).put("text", "my secret reply"),
            JSONObject().put("action", "tap").put("element", 14),
            JSONObject().put("action", "tap").put("element", 20),
            JSONObject().put("action", "type").put("element", 99).put("text", "my secret reply"), // not on the screen
            JSONObject().put("action", "scroll").put("direction", "down"),
        ).map { RunLogs.stepOf(stepOn(it, screen)).label }
        assertEquals("Tapped " + com.matthias.valet.hands.Clip.quoted("Matthias"), labels[0])
        assertEquals("Typed in " + com.matthias.valet.hands.Clip.quoted("Message"), labels[1])
        assertEquals("Tapped " + com.matthias.valet.hands.Clip.quoted("Send"), labels[2])
        assertFalse(labels[3], "0800" in labels[3]) // the redaction patterns still apply
        assertEquals("Typed", labels[4])
        assertEquals("Scrolled down", labels[5])
        assertFalse(labels.any { "secret" in it })
    }

    @Test
    fun `a finished run, with nothing private from its steps or the model`() {
        val run = RunLogs.parse("2026-12-24T22-14-13", listOf(
            start("Message Matthias \"on my way\""),
            step(JSONObject().put("action", "open_app").put("name", "WhatsApp")),
            step(JSONObject().put("action", "tap").put("element", 7)),
            step(JSONObject().put("action", "type").put("element", 12).put("text", "my secret reply")),
            step(JSONObject().put("action", "tap").put("element", 14), "failed: not done: sending a message, so the person must OK it first"),
            step(JSONObject().put("action", "done").put("goal_met", true).put("reason", "Jordan said the code is 4821")),
            end("done", "done", 5, 34.2, "Done in 5 steps. The model says: Jordan said the code is 4821"),
        ))!!
        assertEquals("Message Matthias \"on my way\"", run.goal)
        assertEquals(RunStatus.Done, run.status)
        // An older log: no "checked", and only the model said done, so not checked.
        assertEquals("Done · not checked · 5 steps · 0:34", run.detail)
        assertEquals("Finished in 5 steps. Saidia couldn’t check the result.", run.summary)
        assertFalse(run.checked)
        assertEquals("Gemini 3.1 Flash-Lite", run.model)
        assertEquals("2026-12-24T22-14-13", run.id)
        assertEquals(listOf("Opened WhatsApp", "Tapped", "Typed", "Tapped · waited for your OK", "Finished"), run.steps.map { it.label })
        // A log without screen text (older ones): no element words, and never the typed text.
        assertEquals("tap [7]", run.steps[1].action)
        assertTrue(run.steps[3].askedUser)
        val shown = listOf(run.goal, run.summary, run.detail, run.model) + run.steps.flatMap { listOf(it.label, it.action) }
        assertFalse(shown.any { "secret" in it || "4821" in it || "Jordan" in it })
    }

    @Test
    fun `a done run says whether Saidia checked it, and a failed one what it left open`() {
        val checked = { status: String, endedBy: String, c: Boolean? -> RunLogs.parse("a", listOf(start("Turn on Wi-Fi"),
            JSONObject(end(status, endedBy, 2, 14.0)).apply { c?.let { put("checked", it) } }.toString()))!! }
        assertEquals("Done · 2 steps · 0:14", checked("done", "done", true).detail)
        assertTrue(checked("done", "done", true).checked)
        assertEquals("Done · not checked · 2 steps · 0:14", checked("done", "done", false).detail)
        assertEquals("Done · not checked · 0:14", checked("done", "done", false).statusLine)
        // Older logs: a route's or check's done was checked; the model's own word or an unseen alarm wasn't.
        assertTrue(checked("done", "check_success", null).checked)
        assertFalse(checked("done", "unchecked", null).checked)
        val left = RunLogs.parse("b", listOf(start("Add lunch on Friday"),
            JSONObject(end("failed", "gave_up", 4, 30.0)).put("left_open", "Calendar").toString()))!!
        assertEquals("Calendar", left.leftOpen)
        assertEquals("It didn’t finish: ${left.summary.substringAfter("finish: ").substringBefore(".")}. Calendar left open.", left.summary)
        assertTrue(left.reason!!.endsWith("I left Calendar open where I stopped."))
    }

    @Test
    fun `stopped, failed and cut-off runs`() {
        val stopped = RunLogs.parse("a", listOf(start("Turn on dark mode"), end("stopped", "stopped", 3, 9.0)))!!
        assertEquals("Stopped by you · step 3", stopped.detail)
        assertEquals(RunStatus.Stopped, stopped.status)
        val failed = RunLogs.parse("b", listOf(start("Set an alarm"), end("failed", "step_limit", 15, 112.0)))!!
        assertEquals("Didn’t finish · it took too long", failed.detail)
        assertEquals("It didn’t finish: it took too long.", failed.summary)
        // A run cut off before its end line (the app was killed) still shows, as not finished.
        val cut = RunLogs.parse("c", listOf(start("Open Clock"), step(JSONObject().put("action", "open_app").put("name", "Clock"))))!!
        assertEquals(RunStatus.Failed, cut.status)
        assertEquals("Didn’t finish · it ended early", cut.detail)
        assertNull(RunLogs.parse("d", listOf("""{"type":"note"}""", "not json")))
        // A refusal before any step says why, not a generic "it stopped".
        val telegram = RunLogs.parse("e", listOf(start("call mum on Telegram"), end("failed", "call_app_unsupported", 0, 0.4)))!!
        assertEquals("Didn\u2019t finish \u00b7 Saidia can\u2019t call on that app yet", telegram.detail)
        // The run's own screen: the status small, and why it didn't finish in Saidia's words.
        assertEquals("Stopped by you", stopped.statusLine)
        assertEquals("Didn\u2019t finish", failed.statusLine)
        assertEquals("I couldn't do that.", failed.reason)
        assertNull(stopped.reason)
    }

    @Test
    fun `newest five first, unreadable logs skipped`() {
        val dir = tmp.newFolder("sessions")
        for (i in 1..7) java.io.File(dir, "2026-12-24T10-0$i-00.jsonl").writeText(start("Goal $i") + "\n" + end("done", "done", 1, 2.0) + "\n")
        java.io.File(dir, "2026-12-24T10-09-00.jsonl").writeText("garbage\n")
        java.io.File(dir, "2026-12-24T10-07-00").mkdirs() // a screenshot folder
        assertEquals(listOf("Goal 7", "Goal 6", "Goal 5", "Goal 4", "Goal 3"), RunLogs.recent(dir).map { it.goal })
        assertEquals(emptyList<Run>(), RunLogs.recent(java.io.File(dir, "missing")))
    }

    @Test
    fun `every ending Valet explains has its own reason in Recent`() {
        for (ending in com.matthias.valet.brain.TaskLoop.EXPLAINED) {
            val run = RunLogs.parse("x", listOf(start("Goal"), end("failed", ending, 0, 1.0)))!!
            assertFalse("$ending: ${run.detail}", run.detail.endsWith("it stopped"))
        }
    }

    @Test
    fun `the newer endings say why in the rows, and the run screen names the brain plainly`() {
        for (ending in listOf("no_contact", "person_unsure", "no_answer", "app_not_open", "not_at_top", "unchecked", "stalled", "failed")) {
            val run = RunLogs.parse("x", listOf(start("Goal"), end("failed", ending, 0, 1.0)))!!
            assertTrue("$ending: ${run.detail}", run.detail.startsWith("Didn\u2019t finish \u00b7 ") && !run.detail.endsWith("it stopped"))
        }
        assertEquals("Saidia Cloud", RunLogs.brainName("gemini gemini-3.5-flash-lite via Valet Cloud"))
        assertEquals("On this phone", RunLogs.brainName("on-phone gemma-e2b.task (gpu)"))
        assertEquals("Your server", RunLogs.brainName("ollama qwen2.5:14b at 10.0.0.2"))
        assertEquals("Gemini", RunLogs.brainName("gemini gemini-3.5-flash"))
    }

    @Test
    fun `a run Saidia answered on the phone says so in its step and its chip`() {
        val answer = JSONObject().put("type", "step").put("by", "valet").put("pattern", "phone_question")
            .put("action", JSONObject().put("query", org.json.JSONArray(listOf("battery"))).put("question", "battery"))
            .put("result", "ok: 80%").toString()
        val run = RunLogs.parse("x", listOf(start("What's my battery", "gemini gemini-3.5-flash-lite via Valet Cloud"),
            answer, end("done", "answer", 1, 0.4)))!!
        assertEquals("Answered on the phone", run.steps.single().label)
        assertFalse(run.usedModel)

        val modelled = RunLogs.parse("y", listOf(start("Turn on dark mode"), step(JSONObject().put("action", "tap").put("element", 3)),
            end("done", "done", 1, 3.0)))!!
        assertTrue(modelled.usedModel)
        // Ended before any step (a cloud limit): it asked, or was about to.
        assertTrue(RunLogs.parse("z", listOf(start("Goal"), end("failed", "brain_offline", 0, 1.0)))!!.usedModel)
    }

    private fun failedRun(brain: String, end: JSONObject) =
        RunLogs.parse("2026-12-25T12-00-00", listOf(start("Turn on Bluetooth", brain), end.toString()))!!
    private fun offline(message: String, failure: String? = null) =
        JSONObject().put("type", "end").put("status", "failed").put("ended_by", "brain_offline").put("steps", 0)
            .put("seconds", 7.2).put("message", message).apply { failure?.let { put("cloud_failure", it) } }

    @Test
    fun `a run that hit the daily limit says so, not that the model couldn't be reached`() {
        val capped = failedRun("gemini gemini-3.5-flash-lite via Valet Cloud",
            offline("You've used today's cloud limit. It resets at 1:00 tonight.", "daily_limit"))
        assertEquals("Didn\u2019t finish \u00b7 today\u2019s cloud limit is used up", capped.detail)
        assertEquals("It didn\u2019t finish: today\u2019s cloud limit is used up.", capped.summary)
        // Gemini with the person's own key.
        val gemini = failedRun("gemini gemini-3.5-flash-lite", offline("You've used today's Gemini limit for your key. It resets at 9:00 tomorrow.", "daily_limit"))
        assertEquals("Didn\u2019t finish \u00b7 today\u2019s Gemini limit is used up", gemini.detail)
        // Logs from before cloud_failure was written: Valet's own line for the limit.
        val old = failedRun("gemini gemini-3.5-flash-lite via Valet Cloud",
            offline("The brain couldn't answer: Your Saidia Cloud daily limit is used up (100 model requests). It resets at midnight UTC."))
        assertEquals("Didn\u2019t finish \u00b7 today\u2019s cloud limit is used up", old.detail)
    }

    @Test
    fun `a real network failure still says it couldn't connect`() {
        for (failure in listOf("offline", "not_responding", null)) {
            val run = failedRun("gemini gemini-3.5-flash-lite via Valet Cloud",
                offline("The brain couldn't answer: No internet: Saidia can't reach Saidia Cloud.", failure))
            assertEquals("Didn\u2019t finish \u00b7 couldn\u2019t connect", run.detail)
        }
    }

    @Test
    fun `the end record names the cloud failure`() {
        val end = com.matthias.valet.brain.TaskLoop.endRecord(
            com.matthias.valet.brain.TaskLoop.Outcome("brain_offline", "capped", 0, cloudFailure = com.matthias.valet.brain.CloudFailure.DAILY_LIMIT),
            "gemini x via Valet Cloud", startedAt = 0L, now = 1000L)
        assertEquals("daily_limit", end.optString("cloud_failure"))
        val plain = com.matthias.valet.brain.TaskLoop.endRecord(com.matthias.valet.brain.TaskLoop.Outcome("done", "Done", 1), "m", 0L, 1000L)
        assertFalse(plain.has("cloud_failure"))
    }

    @Test fun `a run with no step yet never reads 0 steps or step 0`() {
        assertEquals("Done \u00b7 1:00", RunLogs.detail(RunStatus.Done, "pattern", 0, "1:00"))
        assertEquals("Finished.", RunLogs.summary(RunStatus.Done, "pattern", 0))
        assertEquals("Stopped by you \u00b7 1:00", RunLogs.detail(RunStatus.Stopped, "stopped", 0, "1:00"))
    }

    @Test
    fun `a test's stop reads as a test's, never the person's`() {
        val t = com.matthias.valet.brain.TaskLoop.TEST_STOP
        assertEquals("stopped", com.matthias.valet.brain.TaskLoop.Outcome(t, com.matthias.valet.brain.TaskLoop.TEST_STOP_LINE, 2).status)
        assertEquals("Stopped by a test \u00b7 step 2", RunLogs.detail(RunStatus.Stopped, t, 2, "0:10"))
        assertEquals("Stopped by a test \u00b7 0:10", RunLogs.detail(RunStatus.Stopped, t, 0, "0:10"))
        assertEquals("Stopped by a test", RunLogs.statusLine(RunStatus.Stopped, t, "0:10"))
        assertEquals("A test stopped it at step 2.", RunLogs.summary(RunStatus.Stopped, t, 2))
        assertEquals("Stopped by a test", com.matthias.valet.voice.VoiceLines.forOutcome(t, null))
        assertEquals("You stopped it before its first step.", RunLogs.summary(RunStatus.Stopped, "stopped", 0))
        assertEquals("Stopped \u00b7 private screen", RunLogs.detail(RunStatus.Stopped, com.matthias.valet.brain.TaskLoop.PRIVATE, 0, "0:03"))
        assertEquals("Done \u00b7 2 steps \u00b7 0:05", RunLogs.detail(RunStatus.Done, "pattern", 2, "0:05"))
    }

    @Test
    fun `a run stopped by everyone's limit says so in Recent`() {
        val end = org.json.JSONObject().put("type", "end").put("ended_by", "brain_offline").put("cloud_failure", "everyone_limit")
            .put("message", "Saidia Cloud has reached today's limit for everyone. It resets at 1:00 tonight.")
        assertEquals(RunLogs.Limit.EVERYONE, RunLogs.limitOf(end, "gemini x via Valet Cloud"))
    }

    @Test
    fun `no answer on the card reads as not done, never you said no`() {
        assertEquals("Not done", RunLogs.statusLine(RunStatus.Failed, "held", "0:54"))
        assertEquals("It didn\u2019t finish: no answer on the card.", RunLogs.summary(RunStatus.Failed, "held", 1))
        assertEquals("It didn\u2019t finish: you said no.", RunLogs.summary(RunStatus.Failed, "declined", 1))
        assertEquals("Didn\u2019t finish", RunLogs.statusLine(RunStatus.Failed, "gave_up", "0:54"))
        // Spoken at the end: the run's own line, not "Waiting for your OK".
        val held = com.matthias.valet.brain.TaskLoop.Outcome("held", "No answer on the card in time. Nothing was sent.", 1)
        assertEquals("No answer on the card in time. Nothing was sent",
            com.matthias.valet.voice.VoiceLines.forOutcome(held.endedBy, reason = held.reason))
        assertEquals("No answer on the card, so I didn't do it", com.matthias.valet.voice.VoiceLines.forOutcome("held"))
    }
}
