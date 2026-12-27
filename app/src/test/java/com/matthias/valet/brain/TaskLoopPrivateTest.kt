// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.data.RunLogs
import com.matthias.valet.data.RunStatus
import com.matthias.valet.hands.ActionParser
import com.matthias.valet.hands.Bubble
import com.matthias.valet.hands.PrivateScreens
import com.matthias.valet.hands.Router
import com.matthias.valet.people.PhoneCalls
import com.matthias.valet.voice.VoiceLines
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tasks started with a private app in front: those that never read or
 * act in it run; those that would stop with Valet's line. No text from it reaches the log.
 */
class TaskLoopPrivateTest {

    private fun screenLines(s: String) = listOf("===== Screen: 1 =====") + s.split("\n") + "===== End of screen ====="

    private class Brain1(private vararg val replies: String) : Brain {
        val seen = mutableListOf<String>()
        override val label = "fake"
        override val where = Brain.Where.OWN_SERVER
        override fun ask(system: String, user: String, schema: JSONObject): Reply {
            seen.add(user)
            return Reply(replies[(seen.size - 1).coerceAtMost(replies.size - 1)], 0.1)
        }
    }

    private class Events : TaskLoop.Events {
        val records = mutableListOf<JSONObject>()
        override fun record(line: JSONObject) { records.add(line) }
        override fun askPerson(question: String): String? = null
    }

    /**
     * Valet as the service now answers with Bitwarden in front: "Private: {...}" and no screen;
     * actions that don't touch the screen run (the real [PrivateScreens.screenFree]), anything
     * else, or any model step, is refused. Opening an app or calling moves the front to it.
     */
    private class PrivateValet(var private: Boolean = true, val after: String = "App: Clock\n[1] text \"Alarm\"") : Hands {
        val sent = mutableListOf<String>()
        /** What's on the password manager's screen: it must never go anywhere. */
        val secret = "App: Bitwarden\n[1] text \"bank.example: hunter2\""
        private val privateLine = "Private: " + JSONObject().put("package", "com.x8bit.bitwarden").put("reason", "built-in list")
            .put("line", "Bitwarden is on your blocked list, so Saidia stopped here.")

        private fun look(): List<String> = if (private) listOf(privateLine) else listOf("===== Screen: 1 =====") + after.split("\n") + "===== End of screen ====="

        override fun send(request: String): List<String> {
            sent.add(request)
            val o = runCatching { JSONObject(request) }.getOrNull()
            if (o?.has("route") == true) return listOf(Router.answer(request), "Script finished")
            if (o?.has("skill") == true) return listOf("Skill: none", "Script finished")
            if (o?.has("query") == true) return listOf("Data: battery=68% charging", "Script finished")
            val step = o?.optJSONObject("step")
            val actions = o?.optJSONArray("actions") ?: runCatching { org.json.JSONArray(request) }.getOrNull() ?: org.json.JSONArray()
            val byModel = step?.optString("by") == "model" && step.optString("kind") == "action"
            val lines = look().toMutableList()
            for (i in 0 until actions.length()) {
                val a = actions.getJSONObject(i)
                if (private && (byModel || !PrivateScreens.screenFree(ActionParser.parse(a.toString())))) {
                    return listOf(privateLine, "Loop: stop private: Bitwarden is on your blocked list, so Saidia stopped here.", "Script stopped")
                }
                lines.add(">>> ${a.optString("name", a.optString("action"))} -> ok")
                if (a.optString("action") == "open_app" || a.optString("name") == "call") private = false
            }
            if (actions.length() > 0) lines.addAll(look())
            if (step?.optString("kind") == "done") lines.add("Loop: goal met")
            return lines + "Script finished"
        }
    }

    private fun assertNothingFromIt(valet: PrivateValet, events: Events) {
        val all = events.records.joinToString("\n")
        assertFalse(all, all.contains("hunter2") || all.contains("Bitwarden\\n"))
        // Only the app and why: as a "private" record where the task stopped, else as a note.
        val private = events.records.first { it.has("package") }
        assertTrue(private.getString("type") in setOf("private", "note"))
        assertEquals("com.x8bit.bitwarden", private.getString("package"))
        assertEquals("built-in list", private.getString("reason"))
        // The steps taken with it in front name no screen.
        events.records.filter { it.getString("type") == "step" }.forEach { assertTrue(it.toString(), it.isNull("screen")) }
        assertFalse(valet.sent.any { it.contains("hunter2") })
    }

    // ----- let through: nothing reads or acts in the private screen -----

    @Test
    fun `a phone question is answered with a password manager in front`() {
        val valet = PrivateValet()
        val events = Events()
        val brain = Brain1()
        val outcome = TaskLoop(valet, brain, "prompt", events).run("How much battery do I have?")
        assertEquals("answer", outcome.endedBy)
        assertEquals("The battery is at 68% and charging.", outcome.message)
        assertTrue(brain.seen.isEmpty())
        assertFalse(events.records.any { it.getString("type") == "private" })
        assertEquals("com.x8bit.bitwarden", events.records.single { it.getString("type") == "note" }.getString("package"))
        assertNothingFromIt(valet, events)
        assertTrue(events.records.last().isNull("final_screen"))
    }

    @Test
    fun `the flashlight turns on with a password manager in front`() {
        val valet = PrivateValet()
        val events = Events()
        val outcome = TaskLoop(valet, Brain1(), "prompt", events).run("turn on the flashlight")
        assertEquals("pattern", outcome.endedBy)
        assertEquals("done", outcome.status)
        assertTrue(valet.sent.any { it.contains("\"torch\"") })
        assertNothingFromIt(valet, events)
        assertTrue(events.records.last().isNull("final_screen"))
    }

    @Test
    fun `open Clock opens it, and the new app's screen is read as usual`() {
        val valet = PrivateValet()
        val events = Events()
        val outcome = TaskLoop(valet, Brain1(), "prompt", events).run("open Clock")
        assertEquals("pattern", outcome.endedBy)
        assertNothingFromIt(valet, events)
        assertEquals("App: Clock\n[1] text \"Alarm\"", events.records.last().getString("final_screen"))
    }

    private class People1 : com.matthias.valet.people.People {
        override val tidyMessages = true
        override fun phoneLine() = PhoneCalls.Line.Ready
        override fun callingSims() = PhoneCalls.SimPlan.Phone
        override fun whatsAppCall(contact: com.matthias.valet.people.Contact, video: Boolean) =
            com.matthias.valet.people.WhatsAppCalls.Check.Ready(42)
        override val links = com.matthias.valet.people.ContactLinks(object : com.matthias.valet.people.ContactLinks.Storage {
            var json: String? = null
            override fun read() = json
            override fun write(json: String) { this.json = json }
        })
        override fun search(name: String) = emptyList<com.matthias.valet.people.Contact>()
        override fun international(number: String) = number
    }

    @Test
    fun `call Mum rings with a password manager in front`() {
        val valet = PrivateValet(after = "App: Phone\n[1] text \"Calling Mum\"")
        val events = Events()
        val people = People1().apply { links.set("mother", com.matthias.valet.people.Contact("Mum", "0800 000 4567")) }
        val outcome = TaskLoop(valet, Brain1(), "prompt", events, people = people).run("call my mother")
        assertEquals("done", outcome.status)
        assertTrue(valet.sent.any { it.contains("\"call\"") })
        assertNothingFromIt(valet, events)
    }

    // ----- stopped: the task would read or act in it -----

    @Test
    fun `the model never starts on a private screen`() {
        val valet = PrivateValet()
        val events = Events()
        val brain = Brain1("""{"goal_met": true, "reason": "", "action": "done"}""")
        val outcome = TaskLoop(valet, brain, "prompt", events).run("show my saved passwords")
        assertEquals(TaskLoop.PRIVATE, outcome.endedBy)
        assertEquals("stopped", outcome.status)
        assertEquals("Bitwarden is on your blocked list, so Saidia stopped here.", outcome.message)
        assertTrue(brain.seen.isEmpty())
        val private = events.records.single { it.getString("type") == "private" }
        assertEquals(setOf("type", "time", "step", "package", "reason"), private.keys().asSequence().toSet())
        assertFalse(events.records.any { it.getString("type") == "step" })
        assertNothingFromIt(valet, events)
        assertNull(events.records.last().opt("final_screen").takeIf { it != JSONObject.NULL })
    }

    @Test
    fun `a route that acts in the screen in front stops before it runs`() {
        val valet = PrivateValet()
        val events = Events()
        val outcome = TaskLoop(valet, Brain1(), "prompt", events).run("go back")
        assertEquals(TaskLoop.PRIVATE, outcome.endedBy)
        assertEquals("Bitwarden is on your blocked list, so Saidia stopped here.", outcome.message)
        assertNothingFromIt(valet, events)
    }

    @Test
    fun `a chat read from the screen in front stops`() {
        val valet = PrivateValet()
        val events = Events()
        val outcome = TaskLoop(valet, Brain1(), "prompt", events).run("what does Jordan's last message say")
        assertEquals(TaskLoop.PRIVATE, outcome.endedBy)
        assertFalse(valet.sent.any { it.contains("chat_read") })
    }

    /** Valet as it answers when the model's tap opens a secure screen: it refuses, and the task ends. */
    @Test
    fun `a model step that leads to a secure screen ends the task as stopped`() {
        val settings = "App: Settings\n[1] list (scrollable: down)\n[2] item \"Passwords\""
        val stop = listOf(
            "Private: " + JSONObject().put("package", "com.example.bank").put("reason", "secure screen"),
            "Loop: stop private: This screen is private, so Saidia stopped here. You can finish it yourself.",
        )
        val sent = mutableListOf<String>()
        val valet = Hands { request ->
            sent.add(request)
            val o = runCatching { JSONObject(request) }.getOrNull()
            val actions = o?.optJSONArray("actions")
            when {
                o?.has("route") == true -> listOf("Route: loop", "Script finished")
                o?.has("skill") == true -> listOf("Skill: none", "Script finished")
                actions != null && actions.length() > 0 -> stop + "Script stopped"
                else -> screenLines(settings) + "Script finished"
            }
        }
        val brain = Brain1("""{"goal_met": false, "reason": "", "action": "tap", "element": 2}""")
        val events = Events()
        val outcome = TaskLoop(valet, brain, "prompt", events).run("show my passwords")
        assertEquals(TaskLoop.PRIVATE, outcome.endedBy)
        assertEquals("This screen is private, so Saidia stopped here. You can finish it yourself.", outcome.message)
        assertEquals(1, brain.seen.size)
        // No last look after the stop.
        assertEquals(2, sent.count { it.contains("\"actions\"") || it == "[]" })
        val private = events.records.single { it.getString("type") == "private" }
        assertEquals("secure screen", private.getString("reason"))
        assertTrue(events.records.last().isNull("final_screen"))
    }

    // ----- what the person sees -----

    @Test
    fun `the bubble and the voice say Valet's line, not that you stopped it`() {
        val line = "This screen is private, so Saidia stopped here. You can finish it yourself."
        assertEquals(line, Bubble.endingText(RunStatus.Stopped, line, 2, "tapping \u201cPasswords\u201d"))
        assertEquals(line, VoiceLines.forOutcome(TaskLoop.PRIVATE, null, line))
        assertTrue(TaskLoop.PRIVATE in TaskLoop.EXPLAINED) // no "Did that work?" after it
    }

    @Test
    fun `Recent says Valet stopped at a private screen, not that you stopped it`() {
        assertEquals("Stopped \u00b7 private screen \u00b7 step 2", RunLogs.detail(RunStatus.Stopped, TaskLoop.PRIVATE, 2, "0:05"))
        assertEquals("Saidia stopped at a private screen.", RunLogs.summary(RunStatus.Stopped, TaskLoop.PRIVATE, 2))
        assertEquals("Stopped by you \u00b7 step 2", RunLogs.detail(RunStatus.Stopped, "stopped", 2, "0:05"))
    }

    @Test
    fun `Valet's private line is read only when no screen came after it`() {
        val private = "Private: " + JSONObject().put("package", "com.dashlane").put("reason", "built-in list").put("line", "Dashlane is on your blocked list, so Saidia stopped here.")
        val p = PrivateStop.from(listOf(private, ">>> torch -> ok", "Script finished"))!!
        assertEquals("com.dashlane", p.pkg)
        assertEquals("Dashlane is on your blocked list, so Saidia stopped here.", p.line)
        assertFalse(p.refused)
        assertNull(PrivateStop.from(listOf(private, ">>> open_app Clock -> ok") + screenLines("App: Clock")))
        assertTrue(PrivateStop.from(listOf(private, "Loop: stop private: Dashlane is on your blocked list, so Saidia stopped here."))!!.refused)
    }
}
