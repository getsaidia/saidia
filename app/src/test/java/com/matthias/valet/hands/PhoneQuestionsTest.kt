// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.PhoneQuestions.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class PhoneQuestionsTest {

    private val now = LocalDateTime.of(2026, 12, 24, 14, 5)

    @Test
    fun `the PRD's task 4, and other ways to ask`() {
        for (s in listOf("How much battery do I have?", "how much battery do I have", "How much battery is left?",
            "how much battery have I got", "what's my battery", "What\u2019s my battery level?", "battery level",
            "what is the battery percentage", "how's my battery", "Valet, how much battery do I have?",
            "can you tell me how much battery is left", "check my battery", "battery", "how much charge is left")) {
            assertEquals(s, Kind.BATTERY, PhoneQuestions.match(s))
        }
        assertEquals(Kind.CHARGING, PhoneQuestions.match("Is my phone charging?"))
    }

    @Test
    fun `time, date and alarm`() {
        assertEquals(Kind.TIME, PhoneQuestions.match("What time is it?"))
        assertEquals(Kind.TIME, PhoneQuestions.match("what's the time"))
        assertEquals(Kind.DATE, PhoneQuestions.match("What's the date today?"))
        assertEquals(Kind.DATE, PhoneQuestions.match("what day is it"))
        assertEquals(Kind.NEXT_ALARM, PhoneQuestions.match("When is my next alarm?"))
    }

    @Test
    fun `switches, volume, ringer and storage (research 27)`() {
        val asks = mapOf(
            "Is Wi-Fi on?" to Kind.WIFI, "is wifi off" to Kind.WIFI, "is my wifi turned on" to Kind.WIFI,
            "Is Bluetooth on?" to Kind.BLUETOOTH, "is the bluetooth switched off" to Kind.BLUETOOTH,
            "Is my phone in airplane mode?" to Kind.AIRPLANE, "am I in flight mode" to Kind.AIRPLANE, "is airplane mode on" to Kind.AIRPLANE,
            "is mobile data on" to Kind.MOBILE_DATA, "Is battery saver on?" to Kind.BATTERY_SAVER, "is power saving mode on" to Kind.BATTERY_SAVER,
            "What's the volume?" to Kind.VOLUME, "how loud is my phone" to Kind.VOLUME, "what is my media volume at" to Kind.VOLUME,
            "Is my phone on silent?" to Kind.RINGER, "is the phone on vibrate" to Kind.RINGER, "is my ringer on" to Kind.RINGER,
            "How much storage do I have left?" to Kind.STORAGE, "how much space is left on my phone" to Kind.STORAGE,
            "how much free space do I have" to Kind.STORAGE, "is my phone full" to Kind.STORAGE)
        for ((s, k) in asks) assertEquals(s, k, PhoneQuestions.match(s))
        for (s in listOf("turn on wifi", "is wifi connected to my router", "how much storage does WhatsApp use", "what's the volume of a sphere",
                "set the volume to 50", "is bluetooth on and turn it off")) assertNull(s, PhoneQuestions.match(s))
    }

    @Test
    fun `their answers say what is so, and never guess`() {
        fun a(k: Kind, vararg v: Pair<String, String?>) = PhoneQuestions.answer(k, mapOf(*v), now)
        assertEquals("Wi-Fi is on.", a(Kind.WIFI, "wifi_on" to "1"))
        assertEquals("Wi-Fi is on.", a(Kind.WIFI, "wifi_on" to "2"))
        assertEquals("Wi-Fi is off.", a(Kind.WIFI, "wifi_on" to "0"))
        assertEquals("Android didn't say whether Wi-Fi is on.", a(Kind.WIFI, "wifi_on" to null))
        assertEquals("Bluetooth is off.", a(Kind.BLUETOOTH, "bluetooth_on" to "0"))
        assertEquals("Airplane mode is on.", a(Kind.AIRPLANE, "airplane_mode_on" to "1"))
        assertEquals("Android didn't say whether mobile data is on.", a(Kind.MOBILE_DATA, "mobile_data" to "unknown"))
        assertEquals("Battery saver is on.", a(Kind.BATTERY_SAVER, "battery_saver" to "yes"))
        assertEquals("Media volume is at 46%.", a(Kind.VOLUME, "media_volume" to "7/15"))
        assertEquals("Media volume is off.", a(Kind.VOLUME, "media_volume" to "0/15"))
        assertEquals("Android didn't say how loud the phone is.", a(Kind.VOLUME, "media_volume" to "7/0"))
        assertEquals("Your phone is on silent.", a(Kind.RINGER, "ringer_mode" to "silent"))
        assertEquals("Your ringer is on.", a(Kind.RINGER, "ringer_mode" to "normal"))
        assertEquals("You have 12.3 GB free of 128 GB.", a(Kind.STORAGE, "storage" to "12300000000/128000000000"))
        assertEquals("Android didn't say how much storage is free.", a(Kind.STORAGE, "storage" to null))
    }

    @Test
    fun `anything more goes to the model`() {
        for (s in listOf("how much battery does WhatsApp use", "turn on battery saver", "open battery settings",
            "how much battery do I have and turn on battery saver", "what's my battery health in settings", "time to go",
            "how do I check the battery", "")) {
            assertNull(s, PhoneQuestions.match(s))
        }
    }

    @Test
    fun `answers come from Android's values, never a guess`() {
        assertEquals("The battery is at 68% and charging.", PhoneQuestions.answer(Kind.BATTERY, mapOf("battery" to "68% charging"), now))
        assertEquals("The battery is at 68%.", PhoneQuestions.answer(Kind.BATTERY, mapOf("battery" to "68% not charging"), now))
        assertEquals("No, it isn't charging. The battery is at 40%.", PhoneQuestions.answer(Kind.CHARGING, mapOf("battery" to "40% not charging"), now))
        assertEquals("Android didn't say how much battery is left.", PhoneQuestions.answer(Kind.BATTERY, mapOf("battery" to "unknown"), now))
        assertEquals("It's 14:05.", PhoneQuestions.answer(Kind.TIME, emptyMap(), now))
        assertEquals("It's Thursday 24 December.", PhoneQuestions.answer(Kind.DATE, emptyMap(), now))
        assertEquals("Your next alarm is tomorrow at 06:30.", PhoneQuestions.answer(Kind.NEXT_ALARM, mapOf("next_alarm" to "2026-12-25 06:30"), now))
        assertEquals("No alarm is set.", PhoneQuestions.answer(Kind.NEXT_ALARM, mapOf("next_alarm" to "none"), now))
    }

    @Test
    fun `the next alarm is said as the phone shows times, and never where Android's is early`() {
        val alarm = mapOf("next_alarm" to "2026-12-24 18:50", "next_alarm_early" to "no")
        try {
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.UK }
            com.matthias.valet.data.ClockWords.is24 = { false }
            assertEquals("Your next alarm is today at 6:50 pm.", PhoneQuestions.answer(Kind.NEXT_ALARM, alarm, now))
            assertEquals("It's 2:05 pm.", PhoneQuestions.answer(Kind.TIME, emptyMap(), now))
            com.matthias.valet.data.ClockWords.is24 = { true }
            assertEquals("Your next alarm is today at 18:50.", PhoneQuestions.answer(Kind.NEXT_ALARM, alarm, now))
            // Xiaomi's Clock: 18:50 set, Android says 17:50. No time is said: the alarm list opens.
            assertEquals(PhoneQuestions.SHOW_ALARMS, PhoneQuestions.answer(Kind.NEXT_ALARM, alarm + ("next_alarm_early" to "yes"), now))
        } finally {
            com.matthias.valet.data.ClockWords.is24 = { true }
            com.matthias.valet.data.ClockWords.locale = { java.util.Locale.getDefault() }
        }
    }

    @Test
    fun `values from a query's answer lines`() {
        assertEquals(mapOf("battery" to "68% charging", "next_alarm" to "none"),
            PhoneQuestions.values(listOf("Data: battery=68% charging", "Data: next_alarm=none", "Script finished")))
        assertEquals(emptyMap<String, String?>(), PhoneQuestions.values(listOf("Data: failed: unknown \"x\"")))
    }

    @Test
    fun `read, say and give me ask the same question`() {
        for (said in listOf("Read the battery percentage", "read out my battery level", "read me the battery percentage",
                "say the battery level", "give me my battery percentage", "find out the battery level")) {
            assertEquals(said, PhoneQuestions.Kind.BATTERY, PhoneQuestions.match(said))
        }
        // An action on the battery is not a question: it goes on to the router and the model.
        assertEquals(null, PhoneQuestions.match("Change my battery percentage"))
        assertEquals(null, PhoneQuestions.match("read my messages"))
    }

    @Test
    fun `Valet's name as recognisers hear it`() {
        // "Hey Valley" went to the model on the Samsung.
        assertEquals(Kind.BATTERY, PhoneQuestions.match("Hey Valley, how much battery do I have"))
        assertEquals(Kind.BATTERY, PhoneQuestions.match("Hey Valerie how much battery do I have"))
        assertEquals(Kind.TIME, PhoneQuestions.match("Valley, what time is it"))
        assertEquals(Kind.TIME, PhoneQuestions.match("Hello Valet what time is it"))
    }

    @Test
    fun `what can you do is answered by Saidia itself`() {
        // Seen in testing: on the cloud it went to the model, which ended "done".
        for (said in listOf("So what can we do now", "what can you do?", "What can you do for me", "How can we do now",
                "Okay, what can I do", "Who are you?", "help", "What can you help me with")) {
            assertEquals(said, PhoneQuestions.Kind.ABOUT, PhoneQuestions.match(said))
        }
        assertEquals(PhoneQuestions.ABOUT_LINE, PhoneQuestions.answer(PhoneQuestions.Kind.ABOUT, emptyMap(), java.time.LocalDateTime.now()))
        // Not a request to do something.
        for (said in listOf("What can you do with this photo", "help me call mum", "open help")) assertEquals(said, null, PhoneQuestions.match(said))
    }

    @Test
    fun `is my phone in dark mode is answered from Android`() {
        for (said in listOf("Is my phone in dark mode?", "is dark mode on", "Is the phone using dark mode", "am I in dark mode", "Is it in night mode?"))
            assertEquals(said, PhoneQuestions.Kind.DARK_MODE, PhoneQuestions.match(said))
        val now = java.time.LocalDateTime.now()
        assertEquals("Yes, dark mode is on.", PhoneQuestions.answer(PhoneQuestions.Kind.DARK_MODE, mapOf("dark_mode" to "yes"), now))
        assertEquals("No, dark mode is off.", PhoneQuestions.answer(PhoneQuestions.Kind.DARK_MODE, mapOf("dark_mode" to "no"), now))
        assertEquals("Android didn't say whether dark mode is on.", PhoneQuestions.answer(PhoneQuestions.Kind.DARK_MODE, mapOf("dark_mode" to "unknown"), now))
        // Asking it to change isn't the question.
        for (said in listOf("turn on dark mode", "switch to dark mode")) assertEquals(said, null, PhoneQuestions.match(said))
    }

    /** The Samsung A10s: "whats my battery" went to the model. Short forms typed without the apostrophe, or misspelt. */
    @Test
    fun `whats, wats and hows typed in a hurry are the same questions`() {
        for (asked in listOf("whats my battery", "wats my battery", "wat's my battery", "Whats my battery?", "what s my battery",
                "wat is my battery", "hows my battery", "whats my phones battery")) assertEquals(asked, Kind.BATTERY, PhoneQuestions.match(asked))
        assertEquals(Kind.TIME, PhoneQuestions.match("whats the time"))
        assertEquals(Kind.DATE, PhoneQuestions.match("whats todays date"))
        assertEquals(Kind.NEXT_ALARM, PhoneQuestions.match("whats my next alarm"))
        // Whole words only: a word that only starts like one is left alone.
        assertEquals("whatsapp battery", PhoneQuestions.typed("whatsapp battery"))
        assertNull(PhoneQuestions.match("whatsapp my battery"))
    }
}
