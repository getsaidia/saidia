// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The app's real Valet Cloud request against a running relay, end to end. Skipped unless
 * VALET_RELAY_TEST_URL is set, so the normal test run never leaves the computer:
 *
 *   (cd relay && PORT=8787 STUB_GEMINI=1 DAILY_CAP=2 node dev/serve.js) &
 *   VALET_RELAY_TEST_URL=http://127.0.0.1:8787 ./gradlew :app:testDebugUnitTest --tests '*ValetCloudRelayTest*'
 *
 * With the stub relay and DAILY_CAP=2: two steps answer, the third is the cap's plain line.
 */
class ValetCloudRelayTest {

    @Test
    fun `steps go through the relay, then the cap says so`() {
        val url = System.getenv("VALET_RELAY_TEST_URL")
        assumeTrue("no relay to test against", !url.isNullOrBlank())
        val token = java.util.UUID.randomUUID().toString() // a new install: its own count
        val brain = GeminiBrain(GeminiBrain.DEFAULT_MODEL, key = "", relay = GeminiBrain.Relay(url!!, token))
        val schema = JSONObject("""{"anyOf":[{"type":"object","properties":{"action":{"type":"string"}},"required":["action"]}]}""")
        repeat(2) { assertTrue(brain.ask("system", "user", schema).text.contains("\"action\"")) }
        val capped = runCatching { brain.ask("system", "user", schema) }.exceptionOrNull()
        assertTrue("$capped", capped is BrainOffline)
        assertTrue(capped!!.message!!, capped.message!!.startsWith("Your Valet Cloud daily limit is used up (2 model requests)"))
        // The model list from the same relay.
        val s = ValetCloudModels.parse(Http.getJson("$url/v1/models").toString())!!
        assertEquals(GeminiBrain.DEFAULT_MODEL, s.first().id)
    }
}
