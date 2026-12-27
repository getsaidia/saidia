// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The task loop's screenshots for brains that can see them, and the data a run used. */
class TaskLoopScreenshotTest {

    private fun screenLines(s: String) = listOf("===== Screen: 1 =====") + s.split("\n") + "===== End of screen ====="

    private class Valet(val screen: String) : Hands {
        override fun send(request: String): List<String> {
            val o = runCatching { JSONObject(request) }.getOrNull()
            return when {
                o?.has("route") == true -> listOf("Route: loop", "Script finished")
                o?.has("skill") == true -> listOf("Skill: none", "Script finished")
                else -> {
                    val acting = (o?.optJSONArray("actions")?.length() ?: 0) > 0
                    (if (acting) listOf(">>> tap [1] -> ok") else emptyList()) +
                        listOf("===== Screen: 1 =====") + screen.split("\n") + listOf("===== End of screen =====", "Script finished")
                }
            }
        }
    }

    /** A cloud brain that sees images and says how many bytes each step took. */
    private class SeeingBrain(vararg replies: String, override val takesScreenshots: Boolean = true) : Brain {
        val replies = replies.toMutableList()
        val shots = mutableListOf<Screenshot?>()
        override val label = "gemini test"
        override val where = Brain.Where.CLOUD
        override fun ask(system: String, user: String, schema: JSONObject) = ask(system, user, schema, null)
        override fun ask(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): Reply {
            shots.add(screenshot)
            return Reply(replies.removeAt(0), 0.5, 3000, 40, sentBytes = 10_000 + (screenshot?.jpeg?.size ?: 0).toLong(), receivedBytes = 900)
        }
    }

    private class Events : TaskLoop.Events {
        val records = mutableListOf<JSONObject>()
        val saved = mutableListOf<Int>()
        override fun record(line: JSONObject) { records.add(line) }
        override fun askPerson(question: String): String? = null
        override fun saveScreenshot(step: Int, jpeg: ByteArray): String { saved.add(step); return "run/screen-%03d.jpg".format(step) }
    }

    private val game = "App: Game\n[1] button \"Pause\""
    private val done = """{"goal_met": true, "reason": "ok", "action": "done"}"""

    @Test
    fun `a thin screen goes with a screenshot, and the log says why`() {
        val brain = SeeingBrain(done)
        val events = Events()
        val outcome = TaskLoop(Valet(game), brain, "p", events, screenshots = { Screenshot(ByteArray(60_000), 461, 1024) }).run("pause the game")
        assertNotNull(brain.shots[0])
        val step = events.records.first { it.getString("type") == "step" }
        assertEquals("only 1 element in the text", step.getString("screenshot_why"))
        assertEquals("run/screen-001.jpg", step.getString("screenshot"))
        assertEquals(60_000, step.getJSONObject("screenshot_sent").getInt("bytes"))
        // The run's data: the bodies counted, the screenshot among them.
        val data = outcome.data!!
        assertEquals(70_000, data.sent)
        assertEquals(900, data.received)
        assertEquals(1, data.screenshots)
        assertFalse(data.measured)
        assertEquals(70_000, events.records.last().getJSONObject("data").getLong("sent_bytes"))
    }

    @Test
    fun `a full screen goes as text only`() {
        val full = "App: Settings\n[1] list\n[2] item \"A\"\n[3] item \"B\"\n[4] item \"C\""
        val brain = SeeingBrain(done)
        val events = Events()
        TaskLoop(Valet(full), brain, "p", events, screenshots = { Screenshot(ByteArray(10), 1, 1) }).run("x")
        assertNull(brain.shots[0])
        assertTrue(events.saved.isEmpty())
        assertFalse(events.records.first { it.getString("type") == "step" }.has("screenshot_why"))
    }

    @Test
    fun `brains that can't see images, or a switched-off setting, get none`() {
        val blind = SeeingBrain(done, takesScreenshots = false)
        TaskLoop(Valet(game), blind, "p", Events(), screenshots = { Screenshot(ByteArray(10), 1, 1) }).run("x")
        assertNull(blind.shots[0])
        val off = SeeingBrain(done)
        TaskLoop(Valet(game), off, "p", Events(), screenshots = null).run("x")
        assertNull(off.shots[0])
    }

    @Test
    fun `a screenshot that can't be taken is logged, and the step goes on`() {
        val brain = SeeingBrain(done)
        val events = Events()
        TaskLoop(Valet(game), brain, "p", events, screenshots = { null }).run("x")
        assertNull(brain.shots[0])
        assertTrue(events.records.first { it.getString("type") == "step" }.getString("screenshot_error").startsWith("none sent"))
    }

    @Test
    fun `the traffic Android counted wins over the bodies`() {
        val events = object : TaskLoop.Events {
            override fun askPerson(question: String): String? = null
            override fun traffic() = 15_000L to 4_000L
        }
        val outcome = TaskLoop(Valet(game), SeeingBrain(done), "p", events).run("x")
        assertEquals(DataUsed(15_000, 4_000, 0, 0, true), outcome.data)
    }
}
