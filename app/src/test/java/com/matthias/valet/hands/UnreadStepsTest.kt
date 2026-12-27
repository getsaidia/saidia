// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadStepsTest {
    private fun checks(vararg kinds: Pair<String, String>) = GoalChecks.parse(JSONArray().apply {
        kinds.forEach { (kind, expect) -> put(JSONObject().put("kind", kind).put("expect", expect).apply { if (kind == "setting") put("name", "wifi_on") }) }
    })
    private val inFront = checks("foreground" to "settings")
    private val wifi = Action.OpenSettingsPage("wifi")

    @Test
    fun `a page Saidia opened itself, checked only by the app in front, isn't read`() {
        assertTrue(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = wifi, last = true, checks = inFront))
        assertTrue(UnreadSteps.skipBefore(byModel = false, lookBefore = false, kind = "done", actions = emptyList(), checks = inFront))
        assertTrue(UnreadSteps.skipBefore(byModel = false, lookBefore = false, kind = "action", actions = listOf(wifi), checks = inFront))
    }

    @Test
    fun `any screen Saidia didn't open itself still gets the read and the private check`() {
        // The model's step: always read, whatever the envelope asks.
        assertFalse(UnreadSteps.skipAfter(byModel = true, lookAfter = false, action = wifi, last = true, checks = inFront))
        assertFalse(UnreadSteps.skipBefore(byModel = true, lookBefore = false, kind = "action", actions = listOf(wifi), checks = inFront))
        // An action that uses the screen in front.
        assertFalse(UnreadSteps.skipBefore(byModel = false, lookBefore = false, kind = "action", actions = listOf(Action.Tap(3)), checks = inFront))
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = Action.Tap(3), last = true, checks = inFront))
        // A check that looks at more than the app in front, or none at all.
        val wifiOn = checks("setting" to "1")
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = wifi, last = true, checks = wifiOn))
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = wifi, last = true, checks = checks("foreground" to "settings", "screen" to "Wi-Fi")))
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = wifi, last = true, checks = emptyList()))
        assertFalse(UnreadSteps.skipBefore(byModel = false, lookBefore = false, kind = "done", actions = emptyList(), checks = wifiOn))
        // More to run after it, or not asked for.
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = false, action = wifi, last = false, checks = inFront))
        assertFalse(UnreadSteps.skipAfter(byModel = false, lookAfter = true, action = wifi, last = true, checks = inFront))
        assertFalse(UnreadSteps.skipBefore(byModel = false, lookBefore = true, kind = "action", actions = listOf(wifi), checks = inFront))
    }

    @Test
    fun `a launch waits by the window until its app or another window is in front`() {
        val yt = "com.google.android.youtube"; val home = "com.sec.android.app.launcher"; val self = "com.matthias.valet"
        assertFalse(UnreadSteps.appWaitOver(home, yt, home, self, 1_000))
        assertFalse(UnreadSteps.appWaitOver(null, yt, home, self, 1_000))
        assertFalse(UnreadSteps.appWaitOver(self, yt, home, self, 1_000)) // Saidia's own window doesn't end it
        assertTrue(UnreadSteps.appWaitOver(yt, yt, home, self, 1_000))
        // A picker or a dialog came up instead: the settle reads it.
        assertTrue(UnreadSteps.appWaitOver("com.miui.securitycore", "com.whatsapp", home, self, 300))
        assertTrue(UnreadSteps.appWaitOver(home, yt, home, self, UnreadSteps.APP_WAIT_MS))
    }
}
