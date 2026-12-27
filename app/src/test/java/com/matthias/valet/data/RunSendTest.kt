// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import com.matthias.valet.data.RunSend.Result
import org.junit.Assert.assertEquals
import org.junit.Test

/** Sending a run to the Saidia team: how Saidia Cloud's answers read. */
class RunSendTest {

    private fun error(status: String, message: String) = """{"error":{"code":0,"status":"$status","message":"$message"}}"""

    @Test
    fun `a sent run shows its id`() {
        assertEquals(Result.Sent("r-7f3k2q"), RunSend.outcome(201, """{"id":"r-7f3k2q"}"""))
        assertEquals("Sent \u00b7 r-7f3k2q", RunSend.sentLine("r-7f3k2q"))
        // A 201 with no id isn't a send the team can find.
        assertEquals(Result.Failed(RunSend.FAILED), RunSend.outcome(201, "{}"))
    }

    @Test
    fun `refusals the relay writes for the person are shown as written, the rest say try again later`() {
        val big = "That run is too big to send (over 10 MB)."
        assertEquals(Result.Failed(big), RunSend.outcome(413, error("VALET_TOO_BIG", big)))
        val cap = "That's today's limit for sending runs. It resets at midnight UTC."
        assertEquals(Result.Failed(cap), RunSend.outcome(429, error("VALET_RUNS_CAP", cap)))
        val notTester = "Sending runs to the Saidia team is only for test phones. Share the run instead."
        assertEquals(Result.NotTester(notTester), RunSend.outcome(403, error("VALET_NOT_TESTER", notTester)))
        for ((code, body) in listOf(503 to error("VALET_BUSY", "Saidia Cloud is busy right now."),
                507 to error("VALET_RUNS_FULL", "Saidia Cloud can't take more runs right now."),
                500 to "oops", 502 to null, 401 to error("VALET_TOKEN", "Saidia Cloud didn't recognise this phone.")))
            assertEquals("$code", Result.Failed("Couldn\u2019t send. Try again later."), RunSend.outcome(code, body))
    }

    @Test
    fun `the tester check is 204 yes, 403 no, anything else unknown`() {
        assertEquals(true, RunSend.testerAnswer(204))
        assertEquals(false, RunSend.testerAnswer(403))
        for (code in listOf(200, 401, 500, 503)) assertEquals("$code", null, RunSend.testerAnswer(code))
    }

    @Test
    fun `sizes read plainly`() {
        assertEquals("1.2 MB", RunSend.size(1_234_567))
        assertEquals("640 KB", RunSend.size(640_000))
        assertEquals("1 KB", RunSend.size(300))
    }
}
