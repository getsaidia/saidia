// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Valet Cloud: Gemini through Valet's relay, with no key on the phone. */
class ValetCloudTest {

    @Test
    fun `a fresh install starts on Valet Cloud, an existing one keeps what it had`() {
        assertEquals(BrainSettings.VALET, BrainSettings.initialKind(brainSettingsSaved = false, consented = false))
        assertEquals(BrainSettings.OLLAMA, BrainSettings.initialKind(brainSettingsSaved = true, consented = false))
        assertEquals(BrainSettings.OLLAMA, BrainSettings.initialKind(brainSettingsSaved = false, consented = true))
        // A build with no relay (the public source) starts on the phone's own model.
        assertEquals(BrainSettings.PHONE, BrainSettings.initialKind(brainSettingsSaved = false, consented = false, relayInBuild = false))
        assertEquals(BrainSettings.OLLAMA, BrainSettings.initialKind(brainSettingsSaved = true, consented = false, relayInBuild = false))
    }

    @Test
    fun `the install token is made once and then kept`() {
        var saved: String? = null
        var saves = 0
        val first = BrainSettings.tokenOf(saved) { saved = it; saves++ }
        assertTrue(first.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")))
        assertEquals(first, BrainSettings.tokenOf(saved) { saved = it; saves++ })
        assertEquals(1, saves)
    }

    @Test
    fun `private text is hidden and screenshots allowed as for Gemini`() {
        assertTrue(BrainSettings.isCloudKind(BrainSettings.VALET, openAiIsCloud = false))
        assertEquals(BrainSettings.isCloudKind(BrainSettings.GEMINI, false), BrainSettings.isCloudKind(BrainSettings.VALET, false))
        assertTrue(BrainSettings.screenshotKind(BrainSettings.VALET))
        assertFalse(BrainSettings.screenshotKind(BrainSettings.OLLAMA))
    }

    @Test
    fun `a build without the relay's address says so plainly`() {
        assertEquals(BrainSettings.VALET_NOT_SET_UP, BrainSettings.relayProblem(""))
        assertEquals(BrainSettings.VALET_NOT_SET_UP, BrainSettings.relayProblem("  "))
        assertNull(BrainSettings.relayProblem("https://example-relay.example.workers.dev"))
    }

    @Test
    fun `the relay's refusals and Gemini's errors become plain lines`() {
        fun read(code: Int, body: String) = ValetCloudErrors.read(code, body, "gemini-3.5-flash-lite")
        val cap = read(429, """{"error":{"code":429,"status":"VALET_DAILY_CAP","message":"Your Valet Cloud daily limit is used up (100 model requests). It resets at midnight UTC."}}""")
        assertEquals(GeminiErrors.Kind.QUOTA_DAY, cap.kind)
        assertTrue(cap.message.startsWith("Your Valet Cloud daily limit"))
        assertEquals(GeminiErrors.Kind.KEY, read(401, """{"error":{"code":401,"status":"VALET_TOKEN","message":"Valet Cloud didn't recognise this phone."}}""").kind)
        // Gemini's own key trouble is Valet's to fix: never "paste a new key".
        val key = read(400, """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""")
        assertFalse(key.message.contains("paste", ignoreCase = true))
        assertFalse(key.message.contains("AI Studio"))
        // Something that isn't the relay at all (a captive portal, a wrong address).
        assertEquals("Saidia Cloud is having trouble. Try again in a moment.", read(502, "<html>Bad gateway</html>").message)
        assertTrue(read(404, "Not found").message.startsWith("Saidia Cloud answered with something unexpected"))
    }

    /** A relay on this computer that answers [code] with [body], keeping what it was sent. */
    private fun relay(code: Int, body: String, seen: MutableMap<String, String?>, run: (String) -> Unit) {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val request = input.readLine() ?: return@use
                        seen["path"] = request.split(" ").getOrNull(1)
                        var length = 0
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            val (name, value) = line.split(":", limit = 2).map { it.trim() }.let { it[0].lowercase() to it.getOrElse(1) { "" } }
                            when (name) {
                                "content-length" -> length = value.toInt()
                                "x-valet-install" -> seen["token"] = value
                                "x-goog-api-key" -> seen["key"] = value
                            }
                        }
                        repeat(length) { input.read() }
                        val bytes = body.toByteArray()
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(bytes); flush()
                        }
                    }
                }
            }
            run("http://127.0.0.1:${server.localPort}")
        }
    }

    private val schema = JSONObject("""{"type":"object","properties":{"action":{"type":"string"}}}""")
    private val token = "00000000-0000-4000-8000-000000000001"

    @Test
    fun `asks the relay with the install's token and no key`() {
        val seen = mutableMapOf<String, String?>()
        val reply = """{"candidates":[{"content":{"parts":[{"text":"{\"action\":\"done\"}"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":3}}"""
        relay(200, reply, seen) { url ->
            val brain = GeminiBrain("gemini-3.5-flash-lite", key = "", relay = GeminiBrain.Relay(url, token))
            val r = brain.ask("system", "user", schema)
            assertEquals("{\"action\":\"done\"}", r.text)
            assertEquals("gemini gemini-3.5-flash-lite via Valet Cloud", brain.label)
            assertEquals(Brain.Where.CLOUD, brain.where)
        }
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", seen["path"])
        assertEquals(token, seen["token"])
        assertNull(seen["key"])
    }

    @Test
    fun `the daily cap reaches the person as the relay wrote it`() {
        val seen = mutableMapOf<String, String?>()
        relay(429, """{"error":{"code":429,"status":"VALET_DAILY_CAP","message":"Your Valet Cloud daily limit is used up (100 model requests). It resets at midnight UTC."}}""", seen) { url ->
            try {
                GeminiBrain("gemini-3.5-flash-lite", key = "", relay = GeminiBrain.Relay(url, token)).ask("s", "u", schema)
                fail("expected the cap")
            } catch (e: BrainOffline) {
                assertEquals("Your Valet Cloud daily limit is used up (100 model requests). It resets at midnight UTC.", e.message)
            }
        }
    }

    @Test
    fun `once the cap is reached the next ask is refused at once, without a request`() {
        val memory = object : GeminiBrain.CapMemory {
            var kept: Pair<Long, String>? = null
            override fun get() = kept
            override fun set(untilMs: Long, message: String) { kept = untilMs to message }
        }
        val line = "Your Valet Cloud daily limit is used up (100 model requests). It resets at midnight UTC."
        var relayUrl = ""
        relay(429, """{"error":{"code":429,"status":"VALET_DAILY_CAP","message":"$line"}}""", mutableMapOf()) { url ->
            relayUrl = url
            try { GeminiBrain("gemini-3.5-flash-lite", key = "", relay = GeminiBrain.Relay(url, token), capMemory = memory).ask("s", "u", schema); fail("expected the cap") }
            catch (e: CloudProblem) { assertEquals(GeminiErrors.Kind.QUOTA_DAY, e.kind) }
        }
        assertEquals(line, memory.kept?.second)
        // The relay has gone (it answered once): a request now would fail to connect. The cap is said at once instead.
        try { GeminiBrain("gemini-3.5-flash-lite", key = "", relay = GeminiBrain.Relay(relayUrl, token), capMemory = memory).ask("s", "u", schema); fail("expected the cap") }
        catch (e: CloudProblem) { assertEquals(GeminiErrors.Kind.QUOTA_DAY, e.kind); assertEquals(line, e.message) }
    }

    @Test
    fun `the cap is asked again at midnight UTC, or within the hour`() {
        val day = 86_400_000L
        val lateEvening = 20 * day + 23 * 3_600_000L + 30 * 60_000L // 23:30 UTC
        assertEquals(21 * day, GeminiBrain.askAgainAt(lateEvening))
        val morning = 20 * day + 9 * 3_600_000L
        assertEquals(morning + GeminiBrain.CAP_RECHECK_MS, GeminiBrain.askAgainAt(morning))
    }

    @Test
    fun `an unreachable relay is a plain line, not an exception's text`() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        try {
            GeminiBrain("gemini-3.5-flash-lite", key = "", relay = GeminiBrain.Relay("http://127.0.0.1:$port", token)).ask("s", "u", schema)
            fail("expected unreachable")
        } catch (e: Unreachable) {
            assertEquals("Can't reach Saidia Cloud. Check Wi-Fi or mobile data, or try again later.", e.message)
        }
    }

    @Test
    fun `a quick run is logged under the same label as a model run`() {
        // The training export matches from the label's start: "gemini <model>" either way.
        val m = "gemini-3.5-flash-lite"
        assertEquals(GeminiBrain(m, key = "", relay = GeminiBrain.Relay("https://r.example", token)).label, GeminiBrain.labelFor(m, viaRelay = true))
        assertEquals("gemini $m via Valet Cloud", GeminiBrain.labelFor(m, viaRelay = true))
        assertEquals(GeminiBrain(m, key = "k").label, GeminiBrain.labelFor(m, viaRelay = false))
        assertEquals(OllamaBrain("http://10.0.2.2:11434", "qwen2.5:14b").label, OllamaBrain.labelFor("qwen2.5:14b", "http://10.0.2.2:11434"))
        assertEquals(OpenAiCompatibleBrain("http://h:8080/v1", "x", null, Brain.Where.OWN_SERVER).label, OpenAiCompatibleBrain.labelFor("x", "http://h:8080/v1"))
    }

    @Test
    fun `the model list is the relay's when it reads, else the built-in one`() {
        assertEquals(ValetCloudModels.BUILT_IN, ValetCloudModels.list(""))
        assertEquals(ValetCloudModels.BUILT_IN, ValetCloudModels.list("""{"models":[]}"""))
        val fromRelay = ValetCloudModels.list("""{"models":[{"id":"gemini-4-flash-lite","title":"Gemini 4 Flash-Lite","line":"New."}]}""")
        assertEquals(listOf(ValetCloudModels.Model("gemini-4-flash-lite", "Gemini 4 Flash-Lite", "New.")), fromRelay)
        // The app's list and the relay's start the same.
        assertEquals(listOf(GeminiBrain.DEFAULT_MODEL, GeminiBrain.CHEAPER_MODEL), ValetCloudModels.BUILT_IN.map { it.id })
    }

    @Test
    fun `a 503 says whose it was, Gemini's or Saidia Cloud's, and the run log gets its code`() {
        fun read(code: Int, body: String) = ValetCloudErrors.read(code, body, "gemini-3.5-flash-lite")
        val gemini = """{"error":{"code":503,"message":"The model is overloaded. Please try again later.","status":"UNAVAILABLE"}}"""
        val relay = """{"error":{"code":503,"status":"VALET_BUSY","message":"Saidia Cloud is busy right now. Try again in a moment."}}"""
        val edge = "<html>503 Service Unavailable</html>"
        assertEquals("Google's Gemini is overloaded right now. Try again in a moment.", read(503, gemini).message)
        assertEquals(GeminiErrors.Kind.BUSY, read(503, gemini).kind)
        assertEquals("Saidia Cloud is busy right now. Try again in a moment.", read(503, relay).message)
        assertEquals("Saidia Cloud is having trouble. Try again in a moment.", read(503, edge).message)
        assertEquals("503 gemini UNAVAILABLE", CloudCode.of(503, gemini, viaRelay = true))
        assertEquals("503 relay VALET_BUSY", CloudCode.of(503, relay, viaRelay = true))
        assertEquals("503 edge", CloudCode.of(503, edge, viaRelay = true))
        assertEquals("503 gemini", CloudCode.of(503, edge, viaRelay = false))
        // Never a message, nor a status that isn't a plain name.
        assertEquals("500 gemini", CloudCode.of(500, """{"error":{"status":"call Matthias on 0800"}}""", viaRelay = true))
        val end = TaskLoop.endRecord(TaskLoop.Outcome("brain_offline", "x", 0, cloudCode = "503 gemini UNAVAILABLE"), "m", 0L, 1000L)
        assertEquals("503 gemini UNAVAILABLE", end.optString("cloud_code"))
        assertFalse(TaskLoop.endRecord(TaskLoop.Outcome("done", "Done", 1), "m", 0L, 1000L).has("cloud_code"))
    }

    /** The billing-gated words: exactly as approved. */
    @Test
    fun `the paid-service lines are word for word`() {
        assertEquals("Screen text (private text hidden first) and, when needed, a screenshot go to Google through Saidia Cloud. Free during this preview.",
            ValetCloudModels.BUILT_IN[0].line)
        assertEquals("Another cheaper model. Free during this preview.", ValetCloudModels.BUILT_IN[1].line)
        assertEquals("Saidia Cloud is free during this preview. It uses Google\u2019s paid service: Google doesn\u2019t use what\u2019s sent to improve " +
            "its products, and keeps it for a limited time to check for misuse.", com.matthias.valet.ui.screens.firstrun.CloudAgreement.POINTS[2].second)
    }
}
