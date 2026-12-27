// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalChecksTest {

    private class Phone(val values: Map<String, String>, val front: String?, val text: String) : GoalChecks.Reader {
        override fun value(name: String) = values[name]
        override fun foreground() = front
        override fun screen() = text
    }

    private fun checks(json: String) = GoalChecks.parse(JSONArray(json))

    @Test
    fun `all checks must pass`() {
        val c = checks("""[{"kind":"setting","name":"dark_mode","expect":"^yes$"},{"kind":"foreground","expect":"settings"}]""")
        assertEquals(GoalChecks.Result.Met, GoalChecks.evaluate(c, Phone(mapOf("dark_mode" to "yes"), "com.android.settings", "")))
        val r = GoalChecks.evaluate(c, Phone(mapOf("dark_mode" to "no"), "com.android.settings", ""))
        assertEquals(GoalChecks.Result.NotMet("dark_mode is no"), r)
    }

    @Test
    fun `a screen check looks at any line, and says replaces the wording`() {
        val c = checks("""[{"kind":"screen","expect":"^\\[\\d+\\] text \"Total 5 minutes\"","says":"a 5-minute timer is running"}]""")
        val screen = "App: Clock\n[3] button \"Pause\"\n[4] text \"Total 5 minutes\""
        assertEquals(GoalChecks.Result.Met, GoalChecks.evaluate(c, Phone(emptyMap(), "x", screen)))
        assertEquals(GoalChecks.Result.NotMet("\"a 5-minute timer is running\" isn't true yet"),
            GoalChecks.evaluate(c, Phone(emptyMap(), "x", "App: Clock\n[3] button \"Start\"")))
    }

    @Test
    fun `no checks means nothing to say, and unknown names are refused`() {
        assertNull(GoalChecks.evaluate(emptyList(), Phone(emptyMap(), null, "")))
        assertTrue(runCatching { checks("""[{"kind":"setting","name":"account_email","expect":"x"}]""") }.isFailure)
        assertTrue(runCatching { checks("""[{"kind":"shell","expect":"x"}]""") }.isFailure)
    }

    @Test
    fun `a false done is refused once, then stops`() {
        val p = StopPolicy().apply { start("A") }
        assertEquals(StopPolicy.Verdict.Warn("not done: dark_mode is no"), p.falseDone("dark_mode is no"))
        assertEquals("false_done", (p.falseDone("dark_mode is no") as StopPolicy.Verdict.Stop).kind)
    }

    private class Calling(val seen: Boolean, val front: String?) : GoalChecks.Reader {
        override fun value(name: String): String? = null
        override fun foreground() = front
        override fun screen() = ""
        override fun callSeen() = seen
    }

    @Test
    fun `a call placed and then hung up at once is a call made`() {
        // A Xiaomi tablet: the person ended the call at once and Saidia came back in front.
        val c = checks("""[{"kind":"call","expect":"dialer|incallui","says":"the call was placed, or the dialler is open"}]""")
        assertEquals(GoalChecks.Result.Met, GoalChecks.evaluate(c, Calling(seen = true, front = "com.matthias.valet")))
    }

    @Test
    fun `with no call seen, the dialler in front still passes and anything else fails`() {
        val c = checks("""[{"kind":"call","expect":"dialer|incallui","says":"the call was placed, or the dialler is open"}]""")
        assertEquals(GoalChecks.Result.Met, GoalChecks.evaluate(c, Calling(seen = false, front = "com.google.android.dialer")))
        assertTrue(GoalChecks.evaluate(c, Calling(seen = false, front = "com.matthias.valet")) is GoalChecks.Result.NotMet)
    }

    @Test
    fun `a reader that can't see calls never passes a call check by itself`() {
        val c = checks("""[{"kind":"call","expect":"dialer"}]""")
        assertTrue(GoalChecks.evaluate(c, Phone(emptyMap(), "com.matthias.valet", "")) is GoalChecks.Result.NotMet)
    }

    private class Alarms(val before: AlarmCheck.Next?, val after: AlarmCheck.Next?) : GoalChecks.Reader {
        override fun value(name: String): String? = null
        override fun foreground(): String? = null
        override fun screen() = ""
        override fun nextAlarm() = after
        override fun alarmBefore() = before
        override fun now(): java.time.LocalDateTime = java.time.LocalDateTime.of(2026, 12, 26, 16, 52)
    }

    @Test
    fun `an alarm check reads Android's next alarm before and after`() {
        val c = checks("""[{"kind": "alarm", "at": "18:50", "says": "an alarm is set for 18:50"}]""")
        fun next(h: Int, m: Int) = AlarmCheck.Next(java.time.LocalDateTime.of(2026, 12, 26, h, m), "com.android.deskclock")
        assertEquals(GoalChecks.Result.Met, GoalChecks.evaluate(c, Alarms(null, next(17, 50))))
        assertEquals(GoalChecks.Result.NotMet("\"an alarm is set for 18:50\" isn't true yet"), GoalChecks.evaluate(c, Alarms(next(17, 50), next(17, 50))))
        assertEquals(GoalChecks.Result.NotMet("no alarm is set for 18:50"),
            GoalChecks.evaluate(checks("""[{"kind": "alarm", "at": "18:50"}]"""), Alarms(null, null)))
        assertTrue(runCatching { checks("""[{"kind": "alarm", "at": "half six"}]""") }.isFailure)
    }
}
