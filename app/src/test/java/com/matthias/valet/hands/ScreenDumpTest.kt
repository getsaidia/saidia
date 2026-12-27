// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenDumpTest {
    @Test fun `a capture comes back from its JSON as it was`() {
        val field = ScreenNode("EditText", text = "matthias@example.com", hint = "Email", editable = true, box = Box(10, 20, 300, 80))
        val pass = ScreenNode("EditText", password = true, showingHint = true, text = "Password", box = Box(10, 100, 300, 160))
        val root = ScreenNode("FrameLayout", box = Box(0, 0, 1080, 2400), children = listOf(field, pass), viewId = "root")
        val windows = listOf(CapturedWindow("Sign in", WindowKind.App, "com.example.mail", Box(0, 0, 1080, 2400), true, root, layer = 2))
        val back = ScreenDump.fromJson(org.json.JSONObject(ScreenDump.toJson(windows, Box(0, 0, 1080, 2400)).toString()))
        assertEquals(1080, back.screenWidth)
        assertEquals(2400, back.screenHeight)
        assertEquals(windows, back.windows)
    }
}
