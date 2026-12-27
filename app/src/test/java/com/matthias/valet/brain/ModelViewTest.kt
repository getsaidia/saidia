// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.sameJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The app's brain loop shows the model exactly what the desktop test tool shows it: every case here
 * is what tools/valet_brain.py gave (tools/brain_kotlin_cases.py).
 */
class ModelViewTest {

    private val cases = JSONObject(javaClass.getResource("/brain/cases.json")!!.readText())
    private val screens = cases.getJSONObject("screens")

    private fun screen(name: Any?): String? = if (name == null || name == JSONObject.NULL) null else screens.getString(name as String)
    private fun str(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.getString(key)
    private fun objects(key: String) = cases.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test
    fun `the full reply schema is the Python's`() {
        assertTrue(sameJson(ModelView.replySchema(), cases.getJSONObject("reply_schema")))
    }

    @Test
    fun `each screen narrows the schema as the Python does`() {
        for (c in objects("schemas")) {
            val got = ModelView.replySchemaFor(screen(c.opt("screen")), str(c, "last_action"))
            assertTrue("${c.opt("screen")} after ${c.opt("last_action")}: $got", sameJson(got, c.getJSONObject("expected")))
        }
    }

    @Test
    fun `the model sees the same text`() {
        for (c in objects("views")) {
            val history = c.getJSONArray("history").let { a -> (0 until a.length()).map { a.getString(it) } }
            val got = ModelView.view(c.getString("goal"), screen(c.opt("screen")), history,
                c.optInt("step").takeIf { !c.isNull("step") }, c.optInt("limit").takeIf { !c.isNull("limit") }, str(c, "note"),
                if (c.has("allowed") && !c.isNull("allowed")) ModelView.allowedActions(screen(c.opt("screen")), str(c, "last_action")) else null)
            assertEquals(c.getString("expected"), got)
        }
    }

    @Test
    fun `actions read the same in the history`() {
        for (c in objects("actions")) {
            val action = c.getJSONObject("action")
            assertEquals(c.getString("describe"), ModelView.describe(action))
            val named = c.getJSONObject("named")
            for (name in named.keys()) assertEquals("$action on $name", named.getString(name), ModelView.named(action, screens.getString(name)))
        }
    }

    @Test
    fun `replies are read the same`() {
        for (c in objects("replies")) {
            val reply = c.getString("reply")
            val (action, error) = ModelView.clean(reply)
            assertEquals(reply, c.getBoolean("error"), error != null)
            if (!c.isNull("action")) assertTrue("$reply -> $action", sameJson(action!!, c.getJSONObject("action")))
            else assertNull(action)
            val (goalMet, reason) = ModelView.judgement(reply)
            assertEquals(reply, c.getBoolean("goal_met"), goalMet)
            assertEquals(reply, str(c, "reason"), reason)
        }
    }

    @Test
    fun `results get the same notes`() {
        for (c in objects("notes")) {
            val got = ModelView.noteResult(c.getJSONObject("action"), c.getString("result"), screen(c.get("before")), screen(c.opt("after")))
            assertEquals(c.toString(), c.getString("expected"), got)
        }
    }

    @Test
    fun `screens are compared the same`() {
        for (c in objects("gists")) {
            val s = screen(c.getString("screen"))
            assertEquals(c.getString("key"), ModelView.screenKey(s))
            assertEquals(c.getString("gist"), ModelView.screenGist(s))
            assertEquals(str(c, "front"), ModelView.frontOf(s))
        }
    }

    @Test
    fun `the prompt file loses its comments as in the Python`() {
        val text = ModelView.prompt(File("../tools/prompt.md").readText())
        val sha = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("rerun tools/brain_kotlin_cases.py after editing prompt.md", cases.getJSONObject("prompt").getString("sha256"), sha)
    }

    @Test
    fun `Claude's copy of the schema has no number bounds and no extra fields`() {
        val claude = ModelView.forClaude(ModelView.replySchema())
        assertFalse(claude.toString().contains("minimum"))
        assertEquals(setOf("anyOf"), claude.keys().asSequence().toSet()) // nothing beside a top-level anyOf (a 400)
        val shapes = claude.getJSONArray("anyOf")
        for (i in 0 until shapes.length()) assertEquals(false, shapes.getJSONObject(i).get("additionalProperties"))
    }

    @Test
    fun `each action requires its own fields, in the prompt's order`() {
        val schema = ModelView.replySchemaFor("App: Settings\n[1] list (scrollable: down)\n[2] item \"Wi-Fi\"")
        fun shape(action: String): JSONObject {
            val shapes = schema.getJSONArray("anyOf")
            return (0 until shapes.length()).map { shapes.getJSONObject(it) }
                .first { it.getJSONObject("properties").getJSONObject("action").getJSONArray("enum").getString(0) == action }
        }
        assertEquals("[\"goal_met\",\"reason\",\"action\",\"element\"]", shape("tap").getJSONArray("required").toString())
        assertEquals("[\"goal_met\",\"reason\",\"action\",\"text\"]", shape("find_and_tap").getJSONArray("required").toString())
        assertEquals(listOf("goal_met", "reason", "action", "text", "element"), shape("find_and_tap").getJSONObject("properties").keys().asSequence().toList())
        assertEquals(listOf(1, 2), ModelView.schemaElements(schema))
    }

    @Test
    fun `the prompt carries the scroll_to_top line exactly, and lists offer it`() {
        val text = ModelView.prompt(File("../tools/prompt.md").readText())
        assertTrue(text.contains("- scroll_to_top: scrolls a list all the way to its top and checks it got there. " +
            "Use it before reading the latest or newest item in a list."))
        assertTrue(text.contains("| scroll_to_top | element (optional) |"))
        assertTrue("scroll_to_top" in ModelView.allowedActions("App: Gmail\n[1] list (scrollable: up, down)\n[2] item \"Row\"")!!)
        assertFalse("scroll_to_top" in ModelView.allowedActions("App: Camera\n[1] button \"Shutter\"")!!)
    }
}
