// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StopPolicyTest {

    private val go = StopPolicy.Verdict.Go

    @Test
    fun `a step past the limit is refused before it runs`() {
        val p = StopPolicy()
        assertEquals(null, p.overLimit(15, 15))
        assertEquals("step_limit", p.overLimit(16, 15)?.kind)
        assertEquals("the 15-step limit was reached", p.overLimit(16, 15)?.message)
        assertEquals(null, p.overLimit(3, 0)) // no limit given
    }

    @Test
    fun `the same action on the same screen warns the second time and stops the third`() {
        val p = StopPolicy().apply { start("A") }
        assertEquals(go, p.before("tap [3]", false, "A", byModel = true))
        assertEquals(StopPolicy.Verdict.Warn(StopPolicy.REPEAT_WARNING), p.before("tap [3]", false, "A", byModel = true))
        val stop = p.before("tap [3]", false, "A", byModel = true) as StopPolicy.Verdict.Stop
        assertEquals("repeat", stop.kind)
        assertTrue(stop.message, stop.message.contains("3 times"))
    }

    @Test
    fun `a person's actions don't count towards repeats`() {
        val p = StopPolicy().apply { start("A") }
        repeat(5) { assertEquals(go, p.before("tap [3]", false, "A", byModel = false)) }
    }

    @Test
    fun `a fourth wait in a row stops, and anything else in between resets the count`() {
        val p = StopPolicy().apply { start("A") }
        // a different screen each time, so it isn't a repeat
        assertEquals(go, p.before("wait", true, "s1", true))
        assertEquals(go, p.before("wait", true, "s2", true))
        assertEquals(go, p.before("back", false, "s3", true)) // resets
        repeat(3) { assertEquals(go, p.before("wait", true, "w$it", true)) }
        assertEquals("waits", (p.before("wait", true, "w9", true) as StopPolicy.Verdict.Stop).kind)
    }

    private fun StopPolicy.afterOk(screen: String, step: Int, limit: Int = 30) = after(screen, step, limit, true, StopPolicy.Outcome.Ok)

    @Test
    fun `no new screen hints at 4, warns at 6, stops at 8`() {
        val p = StopPolicy().apply { start("A") }
        val notes = (1..8).map { p.afterOk("A", it) }
        assertNull(notes[2].note)
        assertEquals("Saidia: 4 steps without reaching a new screen. Look for another way.", notes[3].note)
        assertTrue(notes[5].note!!.startsWith("Saidia: stuck for 6 steps. If the goal can't be reached, reply done with goal_met false"))
        assertEquals("no_progress", notes[7].stop?.kind)
    }

    @Test
    fun `failed steps hint at 2 and stop at 3, and a success resets`() {
        val p = StopPolicy().apply { start("A") }
        val f = StopPolicy.Outcome.Failed
        assertNull(p.after("B", 1, 30, true, f).note)
        assertEquals("Saidia: the last 2 actions failed. Look for another way.", p.after("C", 2, 30, true, f).note)
        assertEquals(StopPolicy.After(), p.after("E", 3, 30, true, StopPolicy.Outcome.Ok)) // reset
        repeat(2) { p.after("F$it", 4 + it, 30, true, f) }
        val stop = p.after("G", 6, 30, true, f).stop
        assertEquals("failures", stop?.kind)
        assertEquals("the last 3 actions failed", stop?.message)
    }

    @Test
    fun `steps that changed nothing hint at 2 and stop at 3`() {
        val p = StopPolicy().apply { start("A") }
        val u = StopPolicy.Outcome.Unchanged
        p.after("A", 1, 30, true, u)
        assertEquals("Saidia: the last 2 actions changed nothing on screen. Look for another way.", p.after("A", 2, 30, true, u).note)
        assertEquals("unchanged", p.after("A", 3, 30, true, u).stop?.kind)
    }

    @Test
    fun `a mix of failed steps and steps that changed nothing stops at 3 too, as stalled`() {
        val p = StopPolicy().apply { start("A") }
        assertNull(p.after("A", 1, 30, true, StopPolicy.Outcome.Failed).note)
        assertEquals("Saidia: stuck for 2 steps. If the goal can't be reached, reply done with goal_met false and say why.",
            p.after("A", 2, 30, true, StopPolicy.Outcome.Unchanged).note)
        val stop = p.after("A", 3, 30, true, StopPolicy.Outcome.Failed).stop
        assertEquals("stalled", stop?.kind)
        assertEquals("the last 3 actions failed or changed nothing", stop?.message)
        // Two bad steps, then one that worked: the count starts again.
        val q = StopPolicy().apply { start("A") }
        q.after("A", 1, 30, true, StopPolicy.Outcome.Failed)
        q.after("A", 2, 30, true, StopPolicy.Outcome.Unchanged)
        q.after("B", 3, 30, true, StopPolicy.Outcome.Ok)
        q.after("B", 4, 30, true, StopPolicy.Outcome.Failed)
        assertNull(q.after("B", 5, 30, true, StopPolicy.Outcome.Unchanged).stop)
    }

    @Test
    fun `typing digits is a change, a ticking clock isn't`() {
        val v = StopPolicy.Companion::changeView
        // A calculator's display, 1 then 12; a timer's keypad, 00:00:05 then 00:00:50.
        assertTrue(v("[4] text \"1\"") != v("[4] text \"12\""))
        assertTrue(v("[2] text \"00:00:05\"") != v("[2] text \"00:00:50\""))
        // The shade's clock, and a 12-hour one, between two looks at the same screen.
        assertEquals(v("[2] button \"22:11\"\n[3] switch \"Wi-Fi\""), v("[5] button \"22:12\"\n[6] switch \"Wi-Fi\""))
        assertEquals(v("[2] text \"6:27 pm\""), v("[2] text \"6:28 PM\""))
        // A tap that typed a digit isn't "changed nothing"; one that changed only the clock is.
        assertEquals(StopPolicy.Outcome.Ok, StopPolicy.outcomeOf("ok", "tap [4]", v("[4] text \"1\""), v("[4] text \"12\"")))
        assertEquals(StopPolicy.Outcome.Unchanged, StopPolicy.outcomeOf("ok", "tap [4]", v("[2] button \"22:11\""), v("[2] button \"22:12\"")))
    }

    @Test
    fun `the step budget says 5 left, warns with 2 left, then stops at the limit`() {
        val p = StopPolicy().apply { start("A") }
        assertEquals("Saidia: 5 steps left.", p.afterOk("S10", 10, 15).note)
        assertNull(p.afterOk("S11", 11, 15).note)
        assertEquals("Saidia: 2 steps left: if you can't finish, reply done with goal_met false and say why.", p.afterOk("S13", 13, 15).note)
        assertEquals("Saidia: 1 step left: if you can't finish, reply done with goal_met false and say why.", p.afterOk("S14", 14, 15).note)
        assertEquals("step_limit", p.afterOk("S15", 15, 15).stop?.kind)
    }

    @Test
    fun `an invalid reply counts as a failure but not towards progress`() {
        val p = StopPolicy().apply { start("A") }
        repeat(2) { p.after("", it + 1, 30, countProgress = false, outcome = StopPolicy.Outcome.Failed) }
        assertEquals("failures", p.after("", 3, 30, countProgress = false, outcome = StopPolicy.Outcome.Failed).stop?.kind)
    }

    @Test
    fun `how a step went`() {
        val o = StopPolicy.Companion
        assertEquals(StopPolicy.Outcome.Failed, o.outcomeOf("failed: there is no element [9]", "tap [9]", "a", "a"))
        assertEquals(StopPolicy.Outcome.Failed, o.outcomeOf("not run: stuck in a loop", "tap [9]", "a", "a"))
        assertEquals(StopPolicy.Outcome.Ok, o.outcomeOf("failed: not done: this could send something, so the person must OK it first", "tap [9]", "a", "a"))
        assertEquals(StopPolicy.Outcome.Unchanged, o.outcomeOf("no change (end of list)", "scroll down", "a", "a"))
        assertEquals(StopPolicy.Outcome.Ok, o.outcomeOf("ok", "wait", "a", "a"))
        assertEquals(StopPolicy.Outcome.Unchanged, o.outcomeOf("ok", "tap [3]", "a", "a"))
        assertEquals(StopPolicy.Outcome.Ok, o.outcomeOf("ok", "tap [3]", "a", "b"))
    }

    @Test
    fun `the gist ignores element numbers and changing digits`() {
        assertEquals(StopPolicy.gist("[3] text \"10:42\"\n[4] item \"2 unread\""), StopPolicy.gist("[7] text \"10:43\"\n[9] item \"5 unread\""))
        assertTrue(StopPolicy.gist("[3] text \"Wi-Fi\"") != StopPolicy.gist("[3] text \"Bluetooth\""))
    }

    /**
     * Real runs (tools/stop-fixtures.py: 40 suite runs and recorded sessions, screens as
     * fingerprints): the Kotlin rules stop each at the same step and for the same reason as
     * play-model's rules did.
     */
    @Test
    fun `recorded runs stop where the reference rules stop them`() {
        val dir = javaClass.classLoader?.getResource("stop")?.let { File(it.toURI()) }
        val files = dir?.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        assertTrue("no recorded cases found", files.size >= 10)
        val wrong = mutableListOf<String>()
        for (file in files) {
            val c = JSONObject(file.readText())
            val expected = c.optJSONObject("expected")?.let { it.getInt("step") to it.getString("kind") }
            val got = simulate(c)
            if (got != expected) wrong += "${c.getString("source")}: expected $expected, got $got"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Steps the case through StopPolicy the way the loop does; (step, kind) of the stop, or null. */
    private fun simulate(c: JSONObject): Pair<Int, String>? {
        val p = StopPolicy().apply { start(c.getString("first")) }
        val limit = c.getInt("limit")
        val steps = c.getJSONArray("steps")
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i)
            val n = i + 1
            when (s.getString("kind")) {
                "done" -> return null
                "invalid" -> p.after("", n, limit, countProgress = false, outcome = StopPolicy.Outcome.Failed).stop?.let { return n to it.kind }
                else -> {
                    val v = p.before(s.getString("key"), s.getBoolean("wait"), s.getString("before"), s.getString("by") == "model")
                    if (v is StopPolicy.Verdict.Stop) return n to v.kind
                    if (s.isNull("after")) return null
                    val outcome = StopPolicy.Outcome.valueOf(s.getString("outcome").replaceFirstChar { it.uppercase() })
                    p.after(s.getString("after"), n, limit, countProgress = true, outcome = outcome).stop?.let { return n to it.kind }
                }
            }
        }
        return null
    }
}
