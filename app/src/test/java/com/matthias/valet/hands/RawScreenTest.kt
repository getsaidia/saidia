// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawScreenTest {

    private val screen = Box(0, 0, 1600, 2560)

    private fun tree() = ScreenNode(
        className = "FrameLayout", box = screen, children = listOf(
            ScreenNode("TextView", text = "Matthias: He said \"hi\"", box = Box(0, 100, 1600, 200), heading = true),
            ScreenNode("Switch", text = "Wi-Fi", box = Box(0, 300, 1600, 400), clickable = true, checkable = true, checked = true,
                stateDescription = "On"),
            ScreenNode("SeekBar", description = "Brightness", box = Box(0, 500, 1600, 560), range = Range(58f, 0f, 100f, percent = true)),
            ScreenNode("EditText", text = "secret", box = Box(0, 700, 1600, 800), editable = true, password = true, focused = true),
            ScreenNode("RecyclerView", box = Box(0, 900, 1600, 2400), scrollable = true, scrollActions = setOf("forward", "down"),
                collectionRows = 20, children = listOf(
                    ScreenNode("TextView", text = "Lock screen", box = Box(0, 900, 1600, 1000), clickable = true, itemRow = 0),
                )),
        ),
    )

    private val windows = listOf(
        CapturedWindow("Settings", WindowKind.App, "com.android.settings", screen, true, tree(), layer = 2),
        CapturedWindow(null, WindowKind.Keyboard, "com.google.android.inputmethod.latin", Box(0, 1800, 1600, 2560), false,
            ScreenNode("Button", text = "q", box = Box(0, 1800, 100, 1900), clickable = true), layer = 5),
    )
    private val apps = mapOf("com.android.settings" to "Settings", "com.google.android.inputmethod.latin" to null)

    @Test
    fun `a saved screen renders back to exactly the text the model saw`() {
        val shown = ScreenFilter.build(windows, screen, appName = { apps[it] })
        val (w, s, a) = RawScreen.fromJson(RawScreen.toJson(windows, screen, apps, shown))
        val again = ScreenFilter.build(w, s, appName = { a[it] })
        assertEquals(shown.text, again.text)
        assertEquals(shown.elements.map { it.box }, again.elements.map { it.box })
    }

    @Test
    fun `a password field's text is never saved`() {
        val shown = ScreenFilter.build(windows, screen, appName = { apps[it] })
        val json = RawScreen.toJson(windows, screen, apps, shown)
        assertFalse(json.contains("secret"))
    }

    @Test
    fun `numbered elements carry their box and node path, and the writer version`() {
        val shown = ScreenFilter.build(windows, screen, appName = { apps[it] })
        val o = JSONObject(RawScreen.toJson(windows, screen, apps, shown))
        assertEquals(RawScreen.WRITER, o.getString("writer"))
        val first = o.getJSONArray("elements").getJSONObject(0)
        assertEquals(1, first.getInt("n"))
        assertTrue(first.getString("path").startsWith("0/"))
        assertEquals(4, first.getJSONArray("box").length())
        assertEquals(shown.elements.size, o.getJSONArray("elements").length())
    }
}
