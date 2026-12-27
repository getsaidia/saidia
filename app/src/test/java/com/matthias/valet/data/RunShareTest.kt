// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipFile

class RunShareTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the zip holds the run's log and its screenshots, and nothing of other runs`() {
        val sessions = tmp.newFolder("sessions")
        val id = "2026-12-25T16-34-32"
        java.io.File(sessions, "$id.jsonl").writeText("{\"type\":\"start\"}\n")
        java.io.File(sessions, id).mkdirs()
        java.io.File(sessions, "$id/screen-001.jpg").writeBytes(byteArrayOf(1, 2, 3))
        java.io.File(sessions, "2026-12-25T10-00-00.jsonl").writeText("other\n")
        val zip = RunShare.zip(sessions, id, java.io.File(tmp.root, "out/run.zip"))!!
        val names = ZipFile(zip).use { z -> z.entries().toList().map { it.name } }
        assertEquals(listOf("$id.jsonl", "$id/screen-001.jpg"), names)
    }

    @Test fun `a run whose log is gone shares nothing`() {
        assertNull(RunShare.zip(tmp.newFolder("s"), "2026-01-01T00-00-00", java.io.File(tmp.root, "x.zip")))
    }

    @Test fun `the full list's days are Today, Yesterday, then a date`() {
        val today = java.time.LocalDate.of(2026, 12, 25)
        assertEquals("Today", com.matthias.valet.ui.screens.dayHeading("2026-12-25T09-41-00", today))
        assertEquals("Yesterday", com.matthias.valet.ui.screens.dayHeading("2026-12-24T09-41-00", today))
        assertEquals(false, com.matthias.valet.ui.screens.dayHeading("2026-12-20T09-41-00", today) in setOf("Today", "Yesterday", "Earlier"))
    }

    @Test fun `what the person said goes in the zip as feedback json, and nothing when they said nothing`() {
        val sessions = tmp.newFolder("sessions2")
        val id = "2026-12-26T14-18-30"
        java.io.File(sessions, "$id.jsonl").writeText("{\"type\":\"start\"}\n")
        val zip = RunShare.zip(sessions, id, java.io.File(tmp.root, "out/f.zip"), RunFeedback("down", "  it asked three times  "))!!
        ZipFile(zip).use { z ->
            assertEquals(listOf("$id.jsonl", RunShare.FEEDBACK_FILE), z.entries().toList().map { it.name })
            val f = org.json.JSONObject(z.getInputStream(z.getEntry(RunShare.FEEDBACK_FILE)).bufferedReader().readText())
            assertEquals("down", f.getString("thumbs"))
            assertEquals("it asked three times", f.getString("comment"))
        }
        val plain = RunShare.zip(sessions, id, java.io.File(tmp.root, "out/p.zip"), RunFeedback(null, " "))!!
        assertEquals(listOf("$id.jsonl"), ZipFile(plain).use { z -> z.entries().toList().map { it.name } })
    }

    @Test fun `a yes is kept a day, a no only an hour`() {
        val at = 1_000_000L
        val hour = 60 * 60 * 1000L
        assertEquals(RunSend.Access.TESTER, RunSend.kept(RunSend.Access.TESTER, at, at + 20 * hour))
        assertNull(RunSend.kept(RunSend.Access.TESTER, at, at + 25 * hour))
        assertEquals(RunSend.Access.OPT_IN, RunSend.kept(RunSend.Access.OPT_IN, at, at + 20 * hour))
        assertEquals(RunSend.Access.NO, RunSend.kept(RunSend.Access.NO, at, at + hour / 2))
        assertNull(RunSend.kept(RunSend.Access.NO, at, at + 2 * hour))
        assertNull(RunSend.kept(RunSend.Access.NO, 0L, at))
    }

    @Test fun `the relay's answer says tester, opt-in or no, and Send shows only for a tester or after the opt-in`() {
        assertEquals(RunSend.Access.TESTER, RunSend.access(204, null))
        assertEquals(RunSend.Access.OPT_IN, RunSend.access(200, "{\"opt_in\": true}"))
        assertNull(RunSend.access(200, "{}"))
        assertEquals(RunSend.Access.NO, RunSend.access(403, "{\"error\":{}}"))
        assertNull(RunSend.access(500, null))
        assertEquals(true, RunSend.canSend(RunSend.Access.TESTER, optedIn = false))
        assertEquals(false, RunSend.canSend(RunSend.Access.OPT_IN, optedIn = false))
        assertEquals(true, RunSend.canSend(RunSend.Access.OPT_IN, optedIn = true))
        assertEquals(false, RunSend.canSend(RunSend.Access.NO, optedIn = true))
        assertNull(RunSend.canSend(null, optedIn = true))
    }

    @Test fun `unticking screenshots sends the log alone`() {
        val sessions = tmp.newFolder("sessions3")
        val id = "2026-12-26T15-00-00"
        java.io.File(sessions, "$id.jsonl").writeText("{\"type\":\"start\"}\n")
        java.io.File(sessions, id).mkdirs()
        java.io.File(sessions, "$id/screen-001.jpg").writeBytes(byteArrayOf(1))
        val zip = RunShare.zip(sessions, id, java.io.File(tmp.root, "out/n.zip"), screenshots = false)!!
        assertEquals(listOf("$id.jsonl"), ZipFile(zip).use { z -> z.entries().toList().map { it.name } })
        assertEquals(true, RunShare.SCREENSHOTS_DEFAULT)
    }
}
