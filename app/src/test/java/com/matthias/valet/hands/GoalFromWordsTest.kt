// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class GoalFromWordsTest {

    private val now = LocalDateTime.of(2026, 12, 25, 22, 0)

    private fun one(goal: String) = GoalFromWords.checks(goal, now).single()
    private fun met(goal: String, after: Map<String, String?>, before: Map<String, String?> = emptyMap()) = one(goal).met(before, after)

    @Test
    fun `switches are read from Android`() {
        assertEquals(listOf("wifi_on"), one("Turn on Wi-Fi").names)
        assertTrue(met("Turn on Wi-Fi", mapOf("wifi_on" to "1")))
        assertFalse(met("turn on wifi please", mapOf("wifi_on" to "0")))
        assertEquals("Wi-Fi is still off", one("Turn on Wi-Fi").fact)
        assertTrue(met("turn wifi off", mapOf("wifi_on" to "0")))
        assertFalse(met("Turn off Bluetooth", mapOf("bluetooth_on" to "1")))
        assertEquals("Bluetooth is still on", one("Turn off Bluetooth").fact)
        assertTrue(met("enable flight mode", mapOf("airplane_mode_on" to "1")))
        assertFalse(met("turn on auto rotate", mapOf("accelerometer_rotation" to "0")))
        assertFalse(met("turn on dark mode", mapOf("dark_mode" to "no")))
        assertTrue(met("turn on dark mode", mapOf("dark_mode" to "yes")))
    }

    @Test
    fun `an unknown value or a schedule is never a fail`() {
        assertTrue(met("Turn on Wi-Fi", emptyMap()))
        assertTrue(met("Turn on Wi-Fi", mapOf("wifi_on" to "unknown")))
        assertTrue(met("turn on dark mode", mapOf("dark_mode" to "auto")))
        assertTrue(met("switch to light mode", mapOf("dark_mode" to "custom")))
    }

    @Test
    fun `light and dark mode in other words`() {
        // The tablet walkthrough's words.
        assertFalse(met("Turn my phone into light mode", mapOf("dark_mode" to "yes")))
        assertTrue(met("Turn my phone into light mode", mapOf("dark_mode" to "no")))
        assertEquals("dark mode is still on", one("switch to light mode").fact)
        assertEquals("dark mode is still on", one("turn on light mode").fact)
        assertFalse(met("change to dark theme", mapOf("dark_mode" to "no")))
    }

    @Test
    fun `brightness and volume go the asked way`() {
        assertFalse(met("turn up the brightness", mapOf("screen_brightness" to "100"), mapOf("screen_brightness" to "100")))
        assertTrue(met("turn up the brightness", mapOf("screen_brightness" to "180"), mapOf("screen_brightness" to "100")))
        assertTrue(met("turn up the brightness", mapOf("screen_brightness" to "255"), mapOf("screen_brightness" to "255"))) // at the top already
        assertFalse(met("dim the screen", mapOf("screen_brightness" to "120"), mapOf("screen_brightness" to "100")))
        assertFalse(met("turn the volume up", mapOf("media_volume" to "5/15"), mapOf("media_volume" to "5/15")))
        assertTrue(met("volume up", mapOf("media_volume" to "6/15"), mapOf("media_volume" to "5/15")))
        assertTrue(met("louder", mapOf("media_volume" to "15/15"), mapOf("media_volume" to "15/15")))
        assertFalse(met("lower the volume", mapOf("media_volume" to "5/15"), mapOf("media_volume" to "5/15")))
        assertTrue(met("mute the volume", mapOf("media_volume" to "0/15")))
        assertFalse(met("mute the music", mapOf("media_volume" to "3/15")))
        assertEquals("the volume didn't change", one("volume down").fact)
    }

    @Test
    fun `silent mode`() {
        assertFalse(met("put my phone on silent", mapOf("ringer_mode" to "normal")))
        assertTrue(met("put my phone on silent", mapOf("ringer_mode" to "vibrate")))
        assertTrue(met("set it to vibrate", mapOf("ringer_mode" to "vibrate")))
        assertEquals("the phone is still set to ring", one("silent mode").fact)
    }

    @Test
    fun `an alarm is set when it rings next, or an earlier one hides it`() {
        // 22:00 now: "7" is 07:00 tomorrow (or 19:00 tomorrow).
        assertTrue(met("Set an alarm for 7", mapOf("next_alarm" to "2026-12-26 07:00")))
        assertTrue(met("set an alarm for 7 am", mapOf("next_alarm" to "2026-12-26 06:00"))) // an earlier one
        assertFalse(met("set an alarm for 7 am", mapOf("next_alarm" to "2026-12-26 08:00")))
        assertFalse(met("set an alarm for 6:30am", mapOf("next_alarm" to "none")))
        assertEquals("no alarm is set for 06:30", one("set an alarm for 6:30am").fact)
        assertEquals("no alarm is set for 07:00 or 19:00", one("Set an alarm for 7").fact)
        assertTrue(met("wake me up at 23 15", mapOf("next_alarm" to "2026-12-25 23:15")))
        assertTrue(met("set an alarm for 7 pm", mapOf("next_alarm" to "unknown")))
    }

    @Test
    fun `goals it can't read get no check`() {
        for (g in listOf("open YouTube", "turn on the torch", "is Wi-Fi on?", "don't turn on Bluetooth", "how do I turn on dark mode",
                "set an alarm for Monday at 7", "set a timer for 5 minutes", "call Mum", "turn on mobile data"))
            assertTrue(g, GoalFromWords.checks(g, now).isEmpty())
    }

    @Test
    fun `each clause gets its own check`() {
        assertEquals(listOf(listOf("wifi_on"), listOf("bluetooth_on")),
            GoalFromWords.checks("turn on Wi-Fi and then turn off Bluetooth", now).map { it.names })
        assertEquals(listOf(listOf("dark_mode")), GoalFromWords.checks("open settings and turn on dark mode", now).map { it.names })
    }

    @Test
    fun `a check says it's done only on plain values`() {
        val wifi = one("Turn on Wi-Fi")
        assertEquals("Wi-Fi is on", wifi.doneFact)
        assertTrue(wifi.confirmed(emptyMap(), mapOf("wifi_on" to "1")))
        assertFalse(wifi.confirmed(emptyMap(), mapOf("wifi_on" to "unknown")))
        val dark = one("turn on dark mode")
        assertFalse(dark.confirmed(emptyMap(), mapOf("dark_mode" to "auto"))) // a schedule passes, but isn't claimed
        assertTrue(dark.confirmed(emptyMap(), mapOf("dark_mode" to "yes")))
        assertEquals("dark mode is off", one("turn on light mode").doneFact)
        assertEquals("dark mode is off", one("switch to light mode").doneFact)
        val up = one("turn up the brightness")
        assertFalse(up.confirmed(mapOf("screen_brightness" to "255"), mapOf("screen_brightness" to "255")))
        assertTrue(up.confirmed(mapOf("screen_brightness" to "100"), mapOf("screen_brightness" to "150")))
        assertEquals("the media volume is muted", one("mute the volume").doneFact)
        assertEquals(null, one("set an alarm for 7").doneFact) // an earlier alarm can hide it: never claimed
    }
}
