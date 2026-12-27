// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/** A server that takes the request and never answers (a stale tunnel) ends the step plainly, in time. */
class HttpTimeoutTest {

    @Test
    fun `a server that never answers times out with a plain message`() {
        ServerSocket(0).use { server ->
            val held = mutableListOf<java.net.Socket>()
            thread(isDaemon = true) { runCatching { while (true) held.add(server.accept()) } } // accept, then say nothing
            val started = System.nanoTime()
            try {
                Http.post("http://127.0.0.1:${server.localPort}/api/chat", JSONObject().put("model", "x"), timeoutMs = 700)
                fail("expected a timeout")
            } catch (e: BrainTimeout) {
                assertEquals("The brain didn't answer in 1 s (127.0.0.1:${server.localPort}).", e.message)
            }
            val seconds = (System.nanoTime() - started) / 1e9
            assertTrue("took $seconds s", seconds < 5)
            held.forEach { it.close() }
        }
    }

    @Test
    fun `nothing listening is unreachable, not a hang`() {
        val port = ServerSocket(0).use { it.localPort } // closed again: nothing there
        try {
            Http.post("http://127.0.0.1:$port/api/chat", JSONObject(), timeoutMs = 700)
            fail("expected unreachable")
        } catch (e: Unreachable) {
            assertTrue(e.message, e.message!!.startsWith("can't reach 127.0.0.1:$port"))
        }
    }

    @Test
    fun `the whole exchange has a deadline beyond the socket timeouts`() {
        assertEquals(Http.CONNECT_MS + 120_000L + 5_000, Http.deadlineMs(Http.READ_MS))
    }

    @Test
    fun `a timeout ends the run as failed, saying so`() {
        val hands = Hands { request ->
            val o = runCatching { JSONObject(request) }.getOrNull()
            when {
                o?.has("route") == true -> listOf("Route: loop", "Script finished")
                o?.has("skill") == true -> listOf("Skill: none", "Script finished")
                else -> listOf("===== Screen: 1 =====", "App: Settings", "[1] item \"Wi-Fi\"", "===== End of screen =====", "Script finished")
            }
        }
        val brain = object : Brain {
            override val label = "ollama test"
            override val where = Brain.Where.OWN_SERVER
            override fun ask(system: String, user: String, schema: JSONObject): Reply = throw BrainTimeout(120, "127.0.0.1:11435")
        }
        val outcome = TaskLoop(hands, brain, "p", object : TaskLoop.Events { override fun askPerson(question: String): String? = null }).run("x")
        assertEquals("brain_offline", outcome.endedBy)
        assertEquals("failed", outcome.status)
        assertEquals("The brain didn't answer in 120 s (127.0.0.1:11435).", outcome.message)
    }
}
