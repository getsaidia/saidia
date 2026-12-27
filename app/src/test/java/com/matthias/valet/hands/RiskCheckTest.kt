// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RiskCheckTest {

    private fun screen(vararg labels: Pair<String, String>, states: Map<Int, List<String>> = emptyMap()) = ScreenText(
        "",
        labels.mapIndexed { i, (kind, label) ->
            val box = Box(0, 100 * i, 1080, 100 * i + 100)
            ScreenElement(i + 1, kind, label, states[i + 1].orEmpty(), box, ScreenNode(className = "View", box = box))
        },
    )

    private fun tap(label: String, kind: String = "button") = RiskCheck.reason(Action.Tap(1), screen(kind to label))

    @Test
    fun `sending, paying, deleting, calling and agreeing need an OK`() {
        assertEquals("could send something", tap("Send"))
        assertEquals("could send something", tap("Post"))
        assertEquals("could pay or buy something", tap("Pay £5.00"))
        assertEquals("could pay or buy something", tap("Place order"))
        assertEquals("could delete something", tap("Delete chat", kind = "item"))
        assertEquals("could delete something", tap("Clear data"))
        assertEquals("could start a call", tap("Video call", kind = "image"))
        assertEquals("could start a call", tap("Call Mum"))
        assertEquals("agrees to something for the person", tap("Agree and continue"))
        assertEquals("can't easily be undone", tap("Sign out"))
    }

    @Test
    fun `a stopwatch's or timer's Reset isn't a delete, and other resets still hold`() {
        // The Samsung's Clock, B3: the stopwatch tab is selected.
        val stopwatch = screen("image" to "31.89Seconds", "button" to "Reset", "button" to "Resume", "image" to "Stopwatch",
            "button" to "Timer", states = mapOf(4 to listOf("selected")))
        assertEquals(null, RiskCheck.reason(Action.Tap(2), stopwatch))
        val timer = screen("button" to "Reset", "text" to "Timer", states = mapOf(2 to listOf("selected")))
        assertEquals(null, RiskCheck.reason(Action.Tap(1), timer))
        assertEquals(null, tap("Reset stopwatch"))
        assertEquals(null, tap("Reset timer"))
        // Not a stopwatch screen, or not a plain Reset: held as before.
        assertEquals("could delete something", tap("Reset"))
        assertEquals("could delete something", tap("Factory reset"))
        assertEquals("could delete something", tap("Reset settings"))
        val settingsWithTimerTab = screen("button" to "Reset all settings", "text" to "Timer", states = mapOf(2 to listOf("selected")))
        assertEquals("could delete something", RiskCheck.reason(Action.Tap(1), settingsWithTimerTab))
        // An alarm's delete still holds on the Clock.
        assertEquals("could delete something", RiskCheck.reason(Action.Tap(1),
            screen("button" to "Delete", "text" to "Stopwatch", states = mapOf(2 to listOf("selected")))))
    }

    @Test
    fun `only whole words at the start count`() {
        assertNull(tap("Quick Share"))
        assertNull(tap("Sent"))
        assertNull(tap("Postcode"))
        assertNull(tap("Calls", kind = "item"))
        assertNull(tap("Call log", kind = "item"))
        assertNull(tap("Call settings", kind = "item"))
        assertNull(tap("Clear")) // the search box's clear button
        assertNull(tap("Sleep, After 5 minutes of inactivity", kind = "item"))
    }

    @Test
    fun `switches, sliders and text fields are never held up`() {
        assertNull(tap("Allow notifications", kind = "switch"))
        assertNull(tap("Delete after 30 days", kind = "checkbox"))
        assertNull(tap("Send a message", kind = "text field"))
    }

    @Test
    fun `a plain OK in a dialog about deleting needs an OK`() {
        val dialog = screen("text" to "Delete this chat?", "button" to "Cancel", "button" to "OK")
        assertEquals("confirms \"Delete this chat?\"", RiskCheck.reason(Action.Tap(3), dialog))
        assertNull(RiskCheck.reason(Action.Tap(2), dialog)) // Cancel is always fine
        val harmless = screen("text" to "Turn on location?", "button" to "OK")
        assertNull(RiskCheck.reason(Action.Tap(2), harmless))
    }

    @Test
    fun `the person's OK lets it through`() {
        val s = screen("button" to "Send")
        assertNull(RiskCheck.reason(Action.Tap(1, confirmed = true), s))
        assertEquals("could send something", RiskCheck.reason(Action.LongPress(1), s))
        assertNull(RiskCheck.reason(Action.LongPress(1, confirmed = true), s))
    }

    @Test
    fun `enter sends in a message box but only searches in a search box`() {
        val chat = screen("text field" to "Message", "image" to "Attach", states = mapOf(1 to listOf("focused")))
        assertEquals("could send something", RiskCheck.reason(Action.Submit(), chat))
        assertNull(RiskCheck.reason(Action.Submit(confirmed = true), chat))
        val search = screen("text field" to "Search settings", "button" to "Send feedback", states = mapOf(1 to listOf("focused")))
        assertNull(RiskCheck.reason(Action.Submit(), search))
        val unnamed = screen("text field" to "id: input", "button" to "Send", states = mapOf(1 to listOf("focused")))
        assertEquals("could send something", RiskCheck.reason(Action.Submit(1), unnamed))
    }

    @Test
    fun `the refusal starts with failed`() {
        assertEquals("failed: not done: this could send something, so the person must OK it first", RiskCheck.refusal("could send something"))
    }

    @Test
    fun `an icon known only by its view id is checked by that id`() {
        assertEquals("could send something", tap("id: send"))
        assertEquals("could delete something", tap("id: delete forever"))
        val box = Box(0, 0, 100, 100)
        val icon = ScreenElement(1, "button", "", emptyList(), box,
            ScreenNode(className = "ImageButton", viewId = "com.google.android.gm:id/send", box = box))
        assertEquals("could send something", RiskCheck.reason(Action.Tap(1), ScreenText("", listOf(icon))))
        // Enter in a compose box is held while a Send icon with only an id is on screen.
        val field = ScreenElement(2, "text field", "Compose email", listOf("focused"), box, ScreenNode(className = "EditText", box = box))
        assertEquals("could send something", RiskCheck.reason(Action.Submit(2), ScreenText("", listOf(icon, field))))
        assertNull(tap("id: sender name", kind = "text"))
    }

    @Test
    fun `typing into a Send button, swiping inside it, and Enter with no screen are held`() {
        assertEquals("could send something", RiskCheck.reason(Action.Type(1, "see you at 5"), screen("button" to "Send")))
        assertNull(RiskCheck.reason(Action.Type(1, "see you at 5"), screen("text field" to "Subject")))
        assertEquals("could send something", RiskCheck.reason(Action.Swipe(Direction.Left, 1), screen("button" to "Send")))
        assertNull(RiskCheck.reason(Action.Swipe(Direction.Left, 1), screen("list" to "")))
        assertEquals("could send something", RiskCheck.reason(Action.Submit(), null))
        assertNull(RiskCheck.reason(Action.Submit(confirmed = true), null))
        // Enter in a compose box is held even with no Send button showing.
        assertEquals("could send something", RiskCheck.reason(Action.Submit(1), screen("text field" to "Compose email")))
        assertNull(RiskCheck.reason(Action.Submit(1), screen("text field" to "Search settings")))
    }

    /** A Xiaomi Clock's alarm list as Valet reads it (made-up rows): each row an item and its switch, side by side. */
    private fun clock(): ScreenText {
        val rows = listOf("06:00, Once" to "off", "06:30, Once" to "on", "06:30, Once" to "off", "06:45, Weekdays" to "off")
        val elements = rows.flatMapIndexed { i, (label, state) ->
            val top = 300 + 200 * i
            val item = Box(0, top, 850, top + 200)
            val sw = Box(870, top + 60, 1040, top + 140)
            listOf(ScreenElement(2 * i + 1, "item", label, listOf("long-press"), item, ScreenNode(className = "View", box = item)),
                ScreenElement(2 * i + 2, "switch", "", listOf(state), sw, ScreenNode(className = "Switch", box = sw)))
        }
        return ScreenText("App: Clock", elements)
    }

    @Test
    fun `switching an alarm on or off needs the OK, and the card says which and which way`() {
        val screen = clock()
        assertEquals(RiskCheck.ALARM_REASON, RiskCheck.reason(Action.Tap(4), screen)) // the 06:30 that's on
        assertEquals(RiskCheck.ALARM_REASON, RiskCheck.reason(Action.Tap(6), screen)) // another 06:30, off
        assertEquals("switch the 06:30 alarm off", RiskCheck.alarmWhat(screen.element(4)!!, screen))
        assertEquals("switch the 06:30 alarm on", RiskCheck.alarmWhat(screen.element(6)!!, screen))
        assertNull(RiskCheck.reason(Action.Tap(4, confirmed = true), screen))
    }

    @Test
    fun `a calendar's events beside a toggle are not alarms`() {
        // Google Calendar's Create button is a toggle; tall event boxes with time ranges cross its row.
        val fab = Box(2300, 1300, 2460, 1460)
        val chip = Box(1500, 1100, 2200, 1600)
        val screen = ScreenText("App: Calendar", listOf(
            ScreenElement(1, "toggle", "Creation menu", listOf("off"), fab, ScreenNode(className = "ToggleButton", box = fab)),
            ScreenElement(2, "button", "Design session, 19:00\u201320:00", emptyList(), chip, ScreenNode(className = "View", box = chip)),
            ScreenElement(3, "button", "Standup, 07:00 - 07:15", emptyList(), chip, ScreenNode(className = "View", box = chip))))
        assertNull(RiskCheck.reason(Action.Tap(1), screen))
        // A single time beside a switch is still an alarm's.
        val alarm = ScreenText("App: Clock", listOf(
            ScreenElement(1, "switch", "", listOf("off"), fab, ScreenNode(className = "Switch", box = fab)),
            ScreenElement(2, "item", "07:00 Once", emptyList(), chip, ScreenNode(className = "View", box = chip))))
        assertEquals(RiskCheck.ALARM_REASON, RiskCheck.reason(Action.Tap(1), alarm))
    }

    @Test
    fun `other switches still don't ask, and opening an alarm's row doesn't either`() {
        assertNull(tap("Wi-Fi", kind = "switch"))
        assertNull(RiskCheck.reason(Action.Tap(3), clock())) // the row itself opens the alarm to edit
        assertEquals("could delete something", tap("Delete", kind = "button")) // deleting one already asks
    }

    /**
     * Wi-Fi, dark mode and Bluetooth switch without asking: in Settings,
     * where the dark theme's page shows a schedule time on its own row, and in Quick Settings, with
     * the shade's clock above the tiles. None may read as an alarm's switch or a risky button.
     */
    @Test
    fun `Wi-Fi, dark mode and Bluetooth switch without asking, in Settings and Quick Settings`() {
        fun el(n: Int, kind: String, label: String, top: Int, states: List<String> = emptyList(), left: Int = 0, right: Int = 1080) =
            Box(left, top, right, top + 120).let { ScreenElement(n, kind, label, states, it, ScreenNode(className = "View", box = it)) }
        val wifi = ScreenText("App: Settings", listOf(
            el(1, "switch", "Use Wi-Fi", 300, listOf("on")),
            el(2, "item", "HomeNet, Connected", 420), el(3, "item", "Office 5G, Saved", 540)))
        val bluetooth = ScreenText("App: Settings", listOf(
            el(1, "switch", "Bluetooth", 300, listOf("off")),
            el(2, "item", "Galaxy Buds2, Connected, battery 80%", 420)))
        val dark = ScreenText("App: Settings", listOf(
            el(1, "switch", "Use Dark theme", 300, listOf("off")),
            el(2, "item", "Schedule, Turns on at custom time", 420),
            el(3, "item", "Start time, 22:00", 540), el(4, "item", "End time, 07:00", 660)))
        val shade = ScreenText("App: Quick Settings", listOf(
            el(1, "text", "09:41", 40, right = 200),
            el(2, "switch", "Internet, HomeNet", 220, listOf("on"), right = 520),
            el(3, "switch", "Bluetooth", 220, listOf("off"), left = 560),
            el(4, "switch", "Dark theme", 360, listOf("off"), right = 520),
            el(5, "button", "Airplane mode", 360, left = 560)))
        for ((screen, n) in listOf(wifi to 1, bluetooth to 1, dark to 1, shade to 2, shade to 3, shade to 4)) {
            assertNull("${screen.elements[n - 1].label} asked", RiskCheck.reason(Action.Tap(n), screen))
        }
        // The same tiles opened as buttons (older phones' Quick Settings) don't ask either.
        for (label in listOf("Wi-Fi", "Bluetooth, on", "Dark theme", "Dark mode")) assertNull(label, tap(label))
    }
}
