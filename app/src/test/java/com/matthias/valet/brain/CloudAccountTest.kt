// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.brain.CloudAccount.State
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Sign-in's rules on the phone, against a small relay on this computer. */
class CloudAccountTest {

    private val now = 1_800_000_000_000L
    private val install = "00000000-0000-4000-8000-000000000001"
    private val schema = JSONObject("""{"type":"object"}""")
    private val gemini = """{"candidates":[{"content":{"parts":[{"text":"{}"}]},"finishReason":"STOP"}]}"""

    private class Request(val headers: Map<String, String>, val body: String)

    /** Answers each request with the next of [replies] (status, body, headers); gives back what was asked. */
    private fun relay(vararg replies: Triple<Int, String, Map<String, String>>, use: (String) -> Unit): List<Request> {
        val seen = java.util.concurrent.CopyOnWriteArrayList<Request>()
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    for ((code, reply, headers) in replies) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        input.readLine()
                        val got = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
                        val body = CharArray(got["content-length"]?.toInt() ?: 0).also { b -> var n = 0; while (n < b.size) n += input.read(b, n, b.size - n) }
                        seen += Request(got, String(body))
                        val bytes = reply.toByteArray()
                        val extra = headers.entries.joinToString("") { (k, v) -> "$k: $v\r\n" }
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\n${extra}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes); flush()
                        }
                    }
                }
            }
            use("http://127.0.0.1:${server.localPort}")
        }
        return seen
    }

    private class Kept(var now: String?) : CloudAccount.RelaySession {
        var endsMs = 0L
        var refused: String? = null
        override fun token() = now
        override fun renewed(sentWith: String, session: CloudAccount.Session) { if (sentWith == now) { now = session.token; endsMs = session.endsMs } }
        override fun refused(sentWith: String) { refused = sentWith; now = null }
    }

    @Test
    fun `the state follows the session, its end and the build`() {
        fun state(inBuild: Boolean = true, has: Boolean = true, ends: Long = now + 1, was: Boolean = true) = CloudAccount.stateOf(inBuild, has, ends, now, was)
        assertEquals(State.SIGNED_IN, state())
        assertEquals(State.LAPSED, state(ends = now))
        assertEquals(State.LAPSED, state(has = false)) // refused by the relay, or restored from a backup
        assertEquals(State.SIGNED_OUT, state(has = false, ends = 0, was = false))
        assertEquals(State.NOT_IN_BUILD, state(inBuild = false))
    }

    @Test
    fun `only a signed-in phone, or a build without sign-in, may use the cloud`() {
        assertNull(CloudAccount.problem(State.SIGNED_IN))
        assertNull(CloudAccount.problem(State.NOT_IN_BUILD))
        assertEquals(SignInWords.NEEDED, CloudAccount.problem(State.SIGNED_OUT))
        assertEquals(SignInWords.LAPSED, CloudAccount.problem(State.LAPSED))
    }

    @Test
    fun `a renewal needs both of its headers`() {
        assertEquals(CloudAccount.Session("s1.a.b", 5000), CloudAccount.renewal("s1.a.b", "5"))
        for ((t, e) in listOf(null to "5", "s1.a.b" to null, "" to "5", "s1.a.b" to "soon", "s1.a.b" to "0")) assertNull(CloudAccount.renewal(t, e))
    }

    @Test
    fun `signed in, a request carries the session and never the install token`() {
        val asked = relay(Triple(200, gemini, emptyMap())) { url ->
            GeminiBrain("gemini-3.5-flash-lite", "", GeminiBrain.Relay(url, install, Kept("s1.old.mac"))).ask("s", "u", schema)
        }
        assertEquals("Bearer s1.old.mac", asked.single().headers["authorization"])
        assertNull(asked.single().headers["x-valet-install"])
    }

    @Test
    fun `without sign-in the install token goes as before`() {
        val asked = relay(Triple(200, gemini, emptyMap())) { url ->
            GeminiBrain("gemini-3.5-flash-lite", "", GeminiBrain.Relay(url, install)).ask("s", "u", schema)
        }
        assertEquals(install, asked.single().headers["x-valet-install"])
        assertNull(asked.single().headers["authorization"])
    }

    @Test
    fun `a renewed session is used from the next request of the same task`() {
        val kept = Kept("s1.old.mac")
        val renewal = mapOf(CloudAccount.RENEWED_HEADER to "s1.new.mac", CloudAccount.RENEWED_ENDS_HEADER to "1900000000")
        val asked = relay(Triple(200, gemini, renewal), Triple(200, gemini, emptyMap())) { url ->
            val brain = GeminiBrain("gemini-3.5-flash-lite", "", GeminiBrain.Relay(url, install, kept))
            brain.ask("s", "u", schema)
            brain.ask("s", "u", schema)
        }
        assertEquals(listOf("Bearer s1.old.mac", "Bearer s1.new.mac"), asked.map { it.headers["authorization"] })
        assertEquals(1_900_000_000_000L, kept.endsMs)
    }

    @Test
    fun `a refused session asks for sign-in, and nothing more is sent with it`() {
        val kept = Kept("s1.old.mac")
        val no = """{"error":{"code":401,"status":"VALET_SIGN_IN","message":"Your Saidia Cloud sign-in has ended."}}"""
        val asked = relay(Triple(401, no, mapOf(CODE_HEADER to "VALET_SIGN_IN"))) { url ->
            val brain = GeminiBrain("gemini-3.5-flash-lite", "", GeminiBrain.Relay(url, install, kept))
            repeat(2) {
                try { brain.ask("s", "u", schema); fail("expected a sign-in") } catch (e: SignInNeeded) { assertEquals(SignInWords.LAPSED + ".", e.message) }
            }
        }
        assertEquals(1, asked.size)
        assertEquals("s1.old.mac", kept.refused)
    }

    @Test
    fun `only the relay's own sign-in refusal ends a session`() {
        assertTrue(CloudAccount.isRefusal(401, """{"error":{"status":"VALET_SIGN_IN"}}"""))
        assertFalse(CloudAccount.isRefusal(401, "<html>Log in to the hotel Wi-Fi</html>"))
        assertFalse(CloudAccount.isRefusal(401, """{"error":{"status":"UNAUTHENTICATED"}}"""))
        assertFalse(CloudAccount.isRefusal(401, null))
        assertFalse(CloudAccount.isRefusal(503, """{"error":{"status":"VALET_SIGN_IN"}}"""))
    }

    private fun exchange(code: Int, body: String): Pair<CloudSignIn.Outcome, Pair<CloudAccount.Session, String>?> {
        var kept: Pair<CloudAccount.Session, String>? = null
        var outcome: CloudSignIn.Outcome? = null
        val asked = relay(Triple(code, body, emptyMap())) { url -> outcome = CloudSignIn.exchange("$url/", "google.id.token") { s, a -> kept = s to a } }
        assertEquals("google.id.token", JSONObject(asked.single().body).getString("id_token"))
        assertNull(asked.single().headers["x-valet-install"])
        return outcome!! to kept
    }

    @Test
    fun `Google's token is exchanged for a session`() {
        val (outcome, kept) = exchange(200, """{"session":"s1.a.b","expires":1900000000,"account":"0123456789abcdef"}""")
        assertEquals(CloudSignIn.Outcome.SignedIn, outcome)
        assertEquals(CloudAccount.Session("s1.a.b", 1_900_000_000_000L) to "0123456789abcdef", kept)
    }

    @Test
    fun `a refused or odd answer keeps nothing and says why plainly`() {
        val (refused, a) = exchange(503, """{"error":{"code":503,"status":"VALET_BUSY","message":"The relay's line."}}""")
        assertEquals(CloudSignIn.Outcome.Failed("The relay's line."), refused)
        val (odd, b) = exchange(200, """{"hello":"there"}""")
        assertEquals(CloudSignIn.Outcome.Failed(SignInWords.FAILED), odd)
        val (html, c) = exchange(502, "<html>Bad gateway</html>")
        assertEquals(CloudSignIn.Outcome.Failed(SignInWords.FAILED), html)
        for (k in listOf(a, b, c)) assertNull(k)
    }

    @Test
    fun `no connection is said as that`() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        assertEquals(CloudSignIn.Outcome.Failed(SignInWords.OFFLINE), CloudSignIn.exchange("http://127.0.0.1:$port", "t") { _, _ -> fail("kept") })
    }
}
