// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The bubble's step lines, in the person's words. */
class StepWordsTest {

    private val screen = "App: Settings\n[1] list (scrollable: down)\n[2] item \"Display & brightness\"\n[3] switch \"Wi-Fi\" (off)\n[4] button"

    private fun words(json: String) = StepWords.of(JSONObject(json), screen)

    @Test
    fun `a tap names what it taps`() {
        assertEquals("tapping \"Wi-Fi\"", words("""{"action": "tap", "element": 3}"""))
        assertEquals("tapping a button", words("""{"action": "tap", "element": 4}"""))
    }

    @Test
    fun `no code names or model words reach the bubble`() {
        val s = "App: Notes\n[1] button \"id: fab add\"\n[2] image\n[3] text field \"id: search src text\" (focused)"
        fun w(json: String) = StepWords.of(JSONObject(json), s)
        assertEquals("tapping a button", w("""{"action": "tap", "element": 1}"""))
        assertEquals("tapping an image", w("""{"action": "tap", "element": 2}"""))
        assertEquals("long-pressing a text field", w("""{"action": "long_press", "element": 3}"""))
        assertEquals("tapping the screen", w("""{"action": "tap", "element": 9}"""))
        assertEquals("scrolling to the top", w("""{"action": "scroll_to_top", "element": 1}"""))
        assertEquals("opening Quick Settings", w("""{"action": "open_quick_settings"}"""))
        assertEquals("looking at your notifications", w("""{"action": "open_notifications"}"""))
        assertEquals("setting \"Brightness\"",
            StepWords.of(JSONObject("""{"action": "set_value", "element": 5, "value": 50}"""), "[5] slider \"Brightness\" (20%)"))
        assertEquals("working", w("""{"action": "press_key", "element": 1}"""))
    }

    @Test
    fun `other actions in plain words`() {
        assertEquals("opening WhatsApp", words("""{"action": "open_app", "name": "WhatsApp"}"""))
        assertEquals("scrolling down", words("""{"action": "scroll", "direction": "down"}"""))
        assertEquals("going back", words("""{"action": "back"}"""))
        assertEquals("messaging Mummy", words("""{"action": "send_message", "name": "Mummy", "text": "running late"}"""))
    }

    @Test
    fun `long text is cut short for the small bubble`() {
        val w = words("""{"action": "type", "element": 1, "text": "I'm running late, I'll be there in about twenty minutes"}""")
        assertEquals(true, w.length <= 40)
        assertEquals(true, w.startsWith("typing \"I'm running late"))
    }

    @Test
    fun `shortcuts say what they do, not shortcut`() {
        assertEquals("opening Wi-Fi settings", words("""{"action": "shortcut", "name": "settings_page", "page": "wifi"}"""))
        assertEquals("setting a timer for 10 minutes", words("""{"action": "shortcut", "name": "set_timer", "seconds": 600}"""))
        assertEquals("searching YouTube for \"jollof rice\"",
            words("""{"action": "shortcut", "name": "youtube_search", "query": "jollof rice"}"""))
        assertEquals("calling Mum on WhatsApp", words("""{"action": "shortcut", "name": "whatsapp_call", "row": 42, "contact": "Mum"}"""))
        assertEquals("video calling Mum on WhatsApp",
            words("""{"action": "shortcut", "name": "whatsapp_call", "row": 42, "contact": "Mum", "video": true}"""))
    }

    @Test
    fun `endings of code-only tasks in plain words`() {
        fun done(json: String) = StepWords.done(JSONObject(json))
        assertEquals("Opened Wi-Fi settings", done("""{"action": "shortcut", "name": "settings_page", "page": "wifi"}"""))
        assertEquals("Set a timer for 1 hour 30 minutes", done("""{"action": "shortcut", "name": "set_timer", "seconds": 5400}"""))
        assertEquals("Set an alarm for 06:30", done("""{"action": "shortcut", "name": "set_alarm", "hour": 6, "minute": 30}"""))
        assertEquals("Set an alarm for 18:50 called \u201cMedicine\u201d",
            done("""{"action": "shortcut", "name": "set_alarm", "hour": 18, "minute": 50, "label": "Medicine"}"""))
        assertEquals("Searched YouTube for \"jollof rice\"",
            done("""{"action": "shortcut", "name": "youtube_search", "query": "jollof rice"}"""))
        assertEquals("Opened WhatsApp", done("""{"action": "open_app", "name": "WhatsApp"}"""))
        assertEquals("Stopped the alarm", done("""{"action": "shortcut", "name": "clock", "what": "stop_alarm"}"""))
        val dentist = """{"action": "shortcut", "name": "calendar_add", "title": "Dentist", "day": "friday", "start": 900, "minutes": 60}"""
        assertEquals("Opened a new calendar event, \"Dentist\" on Friday at 15:00", done(dentist))
        try {
            // A 12-hour phone (ClockWords): the time as it shows its own.
            com.matthias.valet.data.ClockWords.is24 = { false }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.UK }
            assertEquals("Opened a new calendar event, \"Dentist\" on Friday at 3:00 pm", done(dentist))
        } finally {
            com.matthias.valet.data.ClockWords.is24 = { true }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.getDefault() }
        }
        assertEquals("Set the volume to 50%", done("""{"action": "shortcut", "name": "volume", "op": "set", "percent": 50}"""))
        assertEquals("Searched the web for \"weather\"", done("""{"action": "shortcut", "name": "web_search", "query": "weather"}"""))
        assertEquals("Opened your timers", done("""{"action": "shortcut", "name": "clock", "what": "show_timers"}"""))
        assertEquals(null, done("""{"action": "tap", "element": 3}"""))
    }

    @Test
    fun `times and durations read naturally`() {
        try {
            // As the phone shows times (ClockWords): a 12-hour phone in British English here.
            com.matthias.valet.data.ClockWords.is24 = { false }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.UK }
            assertEquals("12:00 am", StepWords.clock(0, 0))
            assertEquals("6:05 pm", StepWords.clock(18, 5))
            assertEquals("12:15 pm", StepWords.clock(12, 15))
        } finally {
            com.matthias.valet.data.ClockWords.is24 = { true }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.getDefault() }
        }
        assertEquals("18:05", StepWords.clock(18, 5))
        assertEquals("45 seconds", StepWords.duration(45))
        assertEquals("1 minute", StepWords.duration(60))
    }
}
