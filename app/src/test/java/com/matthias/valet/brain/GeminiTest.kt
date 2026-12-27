// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Gemini's errors read for the person, the flat fallback schema, and the model names. */
class GeminiTest {

    private fun org.json.JSONArray.items(): List<Any> = (0 until length()).map { get(it) }

    private fun error(code: Int, status: String, message: String, details: String = "[]") =
        """{"error": {"code": $code, "message": "$message", "status": "$status", "details": $details}}"""

    @Test
    fun `a bad key says to paste a new one`() {
        val body = error(400, "INVALID_ARGUMENT", "API key not valid. Please pass a valid API key.",
            """[{"@type": "type.googleapis.com/google.rpc.ErrorInfo", "reason": "API_KEY_INVALID", "domain": "googleapis.com"}]""")
        val p = GeminiErrors.read(400, body, "gemini-3.5-flash-lite")
        assertEquals(GeminiErrors.Kind.KEY, p.kind)
        assertTrue(p.message, "Brain screen" in p.message && "aistudio.google.com/apikey" in p.message)
    }

    @Test
    fun `the daily free limit says when it resets`() {
        val body = error(429, "RESOURCE_EXHAUSTED", "You exceeded your current quota.",
            """[{"@type": "type.googleapis.com/google.rpc.QuotaFailure", "violations": [{"quotaId": "GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]},
               {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "35s"}]""")
        val p = GeminiErrors.read(429, body, "gemini-3.5-flash-lite")
        assertEquals(GeminiErrors.Kind.QUOTA_DAY, p.kind)
        assertTrue(p.message, "midnight Pacific" in p.message)
    }

    @Test
    fun `the per-minute limit waits as long as Google says`() {
        val body = error(429, "RESOURCE_EXHAUSTED", "Quota exceeded.",
            """[{"@type": "type.googleapis.com/google.rpc.QuotaFailure", "violations": [{"quotaId": "GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},
               {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "12.5s"}]""")
        val p = GeminiErrors.read(429, body, "gemini-3.5-flash-lite")
        assertEquals(GeminiErrors.Kind.QUOTA_MINUTE, p.kind)
        assertEquals(12, p.retryAfterS)
    }

    @Test
    fun `a wrong model name, a complex schema, a busy server`() {
        assertEquals(GeminiErrors.Kind.NO_MODEL, GeminiErrors.read(404, error(404, "NOT_FOUND", "models/gemini-9 is not found"), "gemini-9").kind)
        assertEquals(GeminiErrors.Kind.SCHEMA, GeminiErrors.read(400, error(400, "INVALID_ARGUMENT",
            "The specified schema produces a constraint that has too many states for serving."), "m").kind)
        assertEquals(GeminiErrors.Kind.BUSY, GeminiErrors.read(503, error(503, "UNAVAILABLE", "The model is overloaded."), "m").kind)
        assertEquals(GeminiErrors.Kind.OTHER, GeminiErrors.read(400, "not json", "m").kind)
    }

    @Test
    fun `the reset time is midnight Pacific in the phone's zone`() {
        // 24 December 2026, 15:00 UTC: next Pacific midnight (PST, UTC-8) is 08:00 UTC on the 25th.
        assertEquals("09:00", GeminiErrors.resetTime(ZoneId.of("Africa/Lagos"), Instant.parse("2026-12-24T15:00:00Z")))
        assertEquals("00:00", GeminiErrors.resetTime(ZoneId.of("America/Los_Angeles"), Instant.parse("2026-12-24T15:00:00Z")))
    }

    @Test
    fun `the flat schema keeps the offered actions and the screen's elements`() {
        val full = ModelView.replySchema(listOf("tap", "scroll", "done"), listOf(1, 2, 3))
        val flat = GeminiSchema.flat(full)
        assertEquals("object", flat.getString("type"))
        val props = flat.getJSONObject("properties")
        assertEquals(listOf("tap", "scroll", "done"), props.getJSONObject("action").getJSONArray("enum").items())
        assertEquals(listOf(1, 2, 3), props.getJSONObject("element").getJSONArray("enum").items())
        assertTrue(props.has("direction"))
        assertEquals(listOf("goal_met", "reason", "action"), flat.getJSONArray("required").items())
        // The full schema itself is left alone.
        assertTrue(full.has("anyOf"))
    }

    @Test
    fun `model names and generations`() {
        assertEquals("3.5 Flash-Lite", GeminiBrain.shortName("gemini-3.5-flash-lite"))
        assertEquals("2.5 Pro", GeminiBrain.shortName("gemini-2.5-pro"))
        assertTrue(GeminiBrain.isGemini3OrLater("gemini-3.5-flash-lite"))
        assertTrue(GeminiBrain.isGemini3OrLater("gemini-helium"))
        assertFalse(GeminiBrain.isGemini3OrLater("gemini-2.5-flash-lite"))
        assertEquals("gemini gemini-3.5-flash-lite", GeminiBrain(GeminiBrain.DEFAULT_MODEL, "k").label) // the training export reads this form
    }

    @Test
    fun `a blocked request and an early stop read plainly`() {
        assertEquals("Gemini refused to look at this screen (SAFETY).", GeminiErrors.blocked(JSONObject().put("blockReason", "SAFETY")))
        assertTrue("cut off" in GeminiErrors.stoppedEarly("MAX_TOKENS"))
    }
}
