// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterTest {

    private fun pattern(s: String) = Router.route(s)?.pattern

    @Test
    fun `the six patterns, with polite filler`() {
        assertEquals("open_app", pattern("open WhatsApp"))
        assertEquals(Action.OpenApp("WhatsApp"), Router.route("Please open the WhatsApp app")?.action)
        assertEquals("home", pattern("go home"))
        assertEquals("home", pattern("Go to the home screen, please"))
        assertEquals("back", pattern("go back"))
        assertEquals(Action.SetTimer(300), Router.route("set a timer for 5 minutes")?.action)
        assertEquals(Action.SetTimer(300), Router.route("can you start a five minute timer for me")?.action)
        assertEquals(Action.SetAlarm(7, 30), Router.route("set an alarm for 7:30 am")?.action)
        assertEquals(Action.SetAlarm(19, 0), Router.route("set an alarm for 7 pm")?.action)
        assertEquals(Action.OpenSettingsPage("wifi"), Router.route("open Wi-Fi settings")?.action)
        assertEquals(Action.OpenSettingsPage("display"), Router.route("show the display settings")?.action)
        assertEquals(Action.Dial("+44 20 7946 0000"), Router.route("call +44 20 7946 0000")?.action)
    }

    @Test
    fun `questions, several steps, messages and vague things go to the model`() {
        for (s in listOf(
            "how do I send money to Matthias", "send money to Matthias", "open WhatsApp and message Gift",
            "open settings then turn on Bluetooth", "set an alarm?", "what time is it", "turn on bluetooth",
            "call Mum", "message Matthias see you at 5", "set an alarm for 7", "start the stopwatch",
            "switch to dark mode", "open it", "set a timer", "can I open the camera",
        )) assertNull(s, Router.route(s))
    }

    @Test
    fun `each match brings its check, and the answer is a trusted script`() {
        val alarm = Router.route("set an alarm at 6:05")!!
        assertEquals("06:05", alarm.checks.single()["at"])
        val o = JSONObject(alarm.toJson())
        assertEquals("shortcut", o.getJSONObject("action").getString("action"))
        assertEquals("set_alarm", o.getJSONObject("action").getString("name"))
        assertEquals("Route: loop", Router.answer("""{"route":"text Matthias happy birthday"}"""))
        assertTrue(Router.answer("""{"route":"open display settings"}""").contains("\"settings_page\""))
        assertTrue(Router.isQuery("""{"route":"go home"}"""))
    }

    @Test
    fun `search YouTube, with its checks`() {
        for (s in listOf("search YouTube for jollof rice", "search youtube jollof rice", "Please look up jollof rice on YouTube",
            "find jollof rice on youtube", "youtube search for jollof rice", "search for jollof rice on YouTube")) {
            assertEquals(s, Action.SearchYouTube("jollof rice"), Router.route(s)?.action)
        }
        val m = Router.route("search YouTube for how to tie a tie")!!
        assertEquals(Action.SearchYouTube("how to tie a tie"), m.action)
        assertEquals(listOf("foreground", "screen"), m.checks.map { it["kind"] })
        val json = JSONObject(m.toJson())
        assertEquals("youtube_search", json.getJSONObject("action").getString("name"))
        assertEquals("how to tie a tie", json.getJSONObject("action").getString("query"))
        assertEquals("youtube_open", Router.route("search YouTube")?.pattern) // nothing to search for: opens YouTube and says how
        // Playing isn't a search route: YouTube's search first, then the model picks the video, and PlayCheck decides.
        assertEquals("youtube_play", Router.route("play Burna Boy on YouTube")?.pattern)
    }

    // ----- PRD stage 2: tasks 1-5 as spoken, and as a recogniser writes them -----

    @Test
    fun `the PRD's tasks 1 to 5, as written, route without the model`() {
        assertEquals(Action.OpenApp("WhatsApp"), Router.route("Open WhatsApp")?.action)
        assertEquals(Action.SetTimer(600), Router.route("Set a timer for 10 minutes")?.action)
        assertEquals(Action.SetAlarm(6, 30), Router.route("Wake me at 6:30")?.action)
        assertEquals(Action.OpenSettingsPage("wifi"), Router.route("Open Wi-Fi settings")?.action)
        // Task 4 is a question: PhoneQuestions answers it (PhoneQuestionsTest), not the router.
        assertNull(Router.route("How much battery do I have?"))
    }

    @Test
    fun `opening an app, said in other ways`() {
        for (s in listOf("open whatsapp", "Open WhatsApp.", "Launch WhatsApp", "open up WhatsApp", "go to WhatsApp",
            "take me to WhatsApp", "Valet, open WhatsApp", "hey valet open WhatsApp please", "can you open WhatsApp for me",
            "Open the WhatsApp app")) {
            assertEquals(s, "open_app", pattern(s))
        }
        assertEquals("open_app", pattern("open What's App")) // ActionRunner matches it by its letters (SpokenTest)
    }

    @Test
    fun `timers, said in other ways`() {
        val tenMinutes = listOf("set a timer for ten minutes", "Set a 10 minute timer", "set a ten-minute timer", "set timer for 10 mins",
            "start a timer for 10 minutes", "timer for 10 minutes", "Timer 10 minutes", "set the timer for 10 minutes",
            "Can you set a timer for 10 minutes, please?".removeSuffix("?"), "set a timer of 10 minutes", "start a 10 minute countdown")
        for (s in tenMinutes) assertEquals(s, Action.SetTimer(600), Router.route(s)?.action)
        assertEquals(Action.SetTimer(5400), Router.route("set a timer for 1 hour and 30 minutes")?.action)
        assertEquals(Action.SetTimer(5400), Router.route("set a timer for an hour and a half")?.action)
        assertEquals(Action.SetTimer(1800), Router.route("set a timer for half an hour")?.action)
        assertEquals(Action.SetTimer(90), Router.route("set a timer for 90 seconds")?.action)
        assertEquals(Action.SetTimer(2700), Router.route("set a timer for forty five minutes")?.action)
        assertEquals(Action.SetTimer(420), Router.route("set a timer for seven minutes")?.action)
    }

    @Test
    fun `wake-ups and alarms, said in other ways`() {
        val halfSix = listOf("wake me at 6:30", "Wake me up at 6:30.", "wake me up at 6:30 am", "Wake me at 6:30 a.m.",
            "wake me at six thirty", "wake me up at half past six", "wake me at half six", "wake me up at 6.30",
            "wake me up at 6 30", "wake me up tomorrow at 6:30", "wake me up at 6:30 tomorrow", "wake me at 6:30 in the morning",
            "set an alarm for 6:30", "set alarm for 6:30 am", "set my alarm for 6:30", "alarm at 6:30", "set an alarm for 630",
            "please wake me up at 6:30", "can you wake me at 6:30")
        for (s in halfSix) assertEquals(s, Action.SetAlarm(6, 30), Router.route(s)?.action)
        assertEquals(Action.SetAlarm(6, 0), Router.route("wake me up at 6")?.action) // waking: the morning, as 6:30 is
        assertEquals(Action.SetAlarm(6, 0), Router.route("wake me at six o'clock")?.action)
        assertEquals(Action.SetAlarm(6, 45), Router.route("wake me at quarter to seven")?.action)
        assertEquals(Action.SetAlarm(18, 30), Router.route("wake me at 6:30 pm")?.action)
        assertEquals(Action.SetAlarm(18, 30), Router.route("set an alarm for 6:30 in the evening")?.action)
        assertEquals(mapOf("kind" to "alarm", "at" to "06:30", "says" to "an alarm is set for 06:30"), Router.route("wake me at 6:30")!!.checks.single())
    }

    @Test
    fun `an alarm takes its name and today or tonight`() {
        // A Xiaomi tablet: this went to the model, which couldn't turn MIUI's time wheels.
        assertEquals(Action.SetAlarm(18, 50, "Medicine"), Router.route("Set an alarm for 6:50 pm labelled Medicine")?.action)
        assertEquals(Action.SetAlarm(18, 50, "Medicine"), Router.route("set an alarm for 6:50 pm labeled \u201cMedicine\u201d")?.action)
        assertEquals(Action.SetAlarm(6, 0, "Gym"), Router.route("set an alarm called Gym for 6 am")?.action)
        assertEquals(Action.SetAlarm(7, 15, "take the bins out"), Router.route("wake me at 7:15 named take the bins out")?.action)
        assertEquals(Action.SetAlarm(18, 50), Router.route("set an alarm for 6:50 pm today")?.action)
        assertEquals(Action.SetAlarm(19, 0), Router.route("set an alarm for 7 tonight")?.action)
        assertEquals(Action.SetAlarm(19, 30), Router.route("set an alarm for tonight at 7:30")?.action)
        assertEquals(Action.SetAlarm(9, 0), Router.route("set an alarm for 9 this morning")?.action)
        assertEquals(Action.SetAlarm(18, 50, "Call Matthias"), Router.route("Set an alarm for 6:50 pm today called Call Matthias")?.action)
        assertNull(Router.route("set an alarm for 7 today")) // morning or evening: the model asks
        assertNull(Router.route("set an alarm for tonight at 12"))
        val o = JSONObject(Router.route("set an alarm called Gym for 6 am")!!.toJson()).getJSONObject("action")
        assertEquals("Gym", o.getString("label"))
    }

    @Test
    fun `Wi-Fi settings, said in other ways`() {
        for (s in listOf("open wifi settings", "Open WiFi settings", "open Wi Fi settings", "open the Wi-Fi settings",
            "go to Wi-Fi settings", "take me to Wi-Fi settings", "show me the Wi-Fi settings", "Wi-Fi settings",
            "open Wi-Fi setting", "open settings for Wi-Fi", "open Wi-Fi", "open wifi", "open the bluetooth settings".replace("bluetooth", "wifi"))) {
            assertEquals(s, Action.OpenSettingsPage("wifi"), Router.route(s)?.action)
        }
        assertEquals(Action.OpenSettingsPage("bluetooth"), Router.route("open bluetooth")?.action)
    }

    @Test
    fun `a time's own and is allowed, a second task is not`() {
        for (s in listOf(
            "set a timer for 5 minutes and open WhatsApp", "wake me at 6:30 and turn on Wi-Fi",
            "set a timer for 5 minutes then call Mum", "set an alarm for 7", "set an alarm for 25:00",
            "set a timer for 25 hours", "set a timer for 2.5 seconds", "wake me at 6:30?", "wake me when it's 6:30",
            "set a timer for seventeen", "set an alarm for half past", "should I set an alarm for 7:30",
        )) assertNull(s, Router.route(s))
    }

    @Test
    fun `search YouTube with nothing to search for opens YouTube and says how to search`() {
        for (said in listOf("Search for YouTube", "search YouTube", "search on YouTube", "YouTube search", "open YouTube search")) {
            val m = Router.route(said)
            assertEquals(said, "youtube_open", m?.pattern)
            assertEquals(said, Action.OpenApp("YouTube"), m?.action)
            assertEquals(said, Router.YOUTUBE_HINT, m?.note)
        }
        assertEquals("youtube_search", Router.route("search YouTube for jollof rice")?.pattern)
        assertTrue(Router.route("search YouTube")!!.toJson().contains("\"note\""))
    }

    @Test
    fun `play on Spotify or YouTube Music is the app's own play-from-search, and on YouTube its search`() {
        assertEquals(Action.PlayFromSearch("Burna Boy", "com.spotify.music"), Router.route("Play Burna Boy on Spotify")?.action)
        assertEquals("play_search", Router.route("can you play Burna Boy on Spotify please")?.pattern)
        assertEquals(Action.PlayFromSearch("Wizkid", "com.google.android.apps.youtube.music"), Router.route("put on Wizkid in YouTube Music")?.action)
        // Nothing named: the app plays anything.
        assertEquals(Action.PlayFromSearch("", "com.spotify.music"), Router.route("play some music on Spotify")?.action)
        val yt = Router.route("play Last Last on YouTube")
        assertEquals("youtube_play", yt?.pattern)
        assertEquals(Action.SearchYouTube("Last Last"), yt?.action)
        // The model's: no app, nothing named on YouTube, or two things.
        assertEquals(null, Router.route("play Burna Boy"))
        assertEquals(null, Router.route("play some music on YouTube"))
        assertEquals(null, Router.route("play Burna Boy and Wizkid on Spotify"))
        assertTrue(Action.PlayFromSearch("x", "com.spotify.music").trustedOnly)
        assertTrue(Router.route("Play Burna Boy on Spotify")!!.toJson().contains("\"play_search\""))
    }

    @Test
    fun `stop or snooze a ringing alarm, stop a timer, show alarms (research 27, 4)`() {
        fun clock(s: String) = (Router.route(s)?.action as? Action.Clock)?.kind
        for (s in listOf("stop the alarm", "Stop the alarm.", "turn off the alarm", "dismiss my alarm", "silence the alarm", "alarm off",
                "stop the alarm please")) assertEquals(s, ClockKind.STOP_ALARM, clock(s))
        for (s in listOf("snooze", "Snooze!", "snooze the alarm", "snooze it")) assertEquals(s, ClockKind.SNOOZE_ALARM, clock(s))
        for (s in listOf("stop the timer", "cancel the timer", "cancel my timer", "turn off the timer", "timer off"))
            assertEquals(s, ClockKind.STOP_TIMER, clock(s))
        assertEquals(ClockKind.SHOW_ALARMS, clock("show my alarms"))
        assertEquals(ClockKind.SHOW_ALARMS, clock("open my alarms"))
        assertEquals(ClockKind.SHOW_TIMERS, clock("show me my timers"))
        assertEquals("clock", pattern("stop the alarm"))
        assertEquals("clock_show", pattern("show my alarms"))
        // An alarm to come is the model's, with its card; so are other things said with these words.
        for (s in listOf("cancel my 7 am alarm", "cancel the alarm for tomorrow", "turn off my 6:30 alarm", "stop", "snooze for 10 minutes",
                "stop the music", "delete my alarms", "set a timer for 5 minutes and stop the alarm")) {
            assertTrue(s, clock(s) == null)
        }
        assertEquals("timer", pattern("set a timer for 5 minutes"))
        // Only Saidia's own code sends it, as a shortcut.
        assertEquals(Action.Clock(ClockKind.SNOOZE_ALARM), ActionParser.parse("""{"action":"shortcut","name":"clock","what":"snooze_alarm"}"""))
        assertTrue(Action.Clock(ClockKind.SNOOZE_ALARM).trustedOnly)
        assertTrue(Router.route("stop the alarm")!!.toJson().contains("\"what\":\"stop_alarm\""))
    }

    @Test
    fun `a calendar event opens the calendar filled in, with its check and a note to tap Save`() {
        val m = Router.route("Add a calendar event called Design session today from 7 pm to 8 pm, with the note: the site and the app")!!
        assertEquals("calendar_add", m.pattern)
        assertEquals(Action.AddEvent("Design session", "today", 19 * 60, 60, "the site and the app"), m.action)
        assertEquals("calendar", m.checks.single()["expect"])
        assertEquals(Router.EVENT_HINT, m.note)
        val json = JSONObject(m.toJson()).getJSONObject("action")
        assertEquals(m.action, ActionParser.parse(json.toString()))
        assertTrue(m.action.trustedOnly)
        assertNull(Router.route("add milk to my shopping list"))
    }

    @Test
    fun `reminders are labelled alarms and timers, and another day's a calendar event (research 27, decision 7)`() {
        val before = Router.now
        try {
            Router.now = { java.time.LocalDateTime.of(2026, 12, 27, 15, 0) } // a Sunday, 3 pm
            val inTwenty = Router.route("Remind me to check the oven in 20 minutes")!!
            assertEquals("reminder", inTwenty.pattern)
            assertEquals(Action.SetTimer(1200, "Check the oven", reminder = true), inTwenty.action)
            val atSix = Router.route("remind me at 6 to call Mum")!!
            assertEquals(Action.SetAlarm(18, 0, "Call Mum", reminder = true), atSix.action)
            assertEquals("18:00", atSix.checks.single()["at"])
            val json = JSONObject(atSix.toJson()).getJSONObject("action")
            assertEquals(atSix.action, ActionParser.parse(json.toString()))
            assertEquals("I'll remind you at 18:00: Call Mum".replace("18:00", com.matthias.valet.data.ClockWords.time(18, 0)),
                com.matthias.valet.voice.VoiceLines.forAction(json))
            assertEquals("I'll remind you in 20 minutes: Check the oven",
                com.matthias.valet.voice.VoiceLines.forAction(JSONObject(inTwenty.toJson()).getJSONObject("action")))
            // Tomorrow at 9 (am), asked at 3 pm: the alarm's next 9 am is tomorrow's.
            assertEquals(Action.SetAlarm(9, 0, "Take the bins out", reminder = true),
                Router.route("remind me to take the bins out tomorrow at 9")!!.action)
            // Asked at 8 am, today's 9 am comes first, so an alarm would ring today. A calendar event instead.
            Router.now = { java.time.LocalDateTime.of(2026, 12, 27, 8, 0) }
            val tomorrow = Router.route("remind me to take the bins out tomorrow at 9")!!
            assertEquals("calendar_add", tomorrow.pattern)
            assertEquals(Action.AddEvent("Take the bins out", "tomorrow", 9 * 60, 30), tomorrow.action)
            assertEquals(Router.EVENT_HINT, tomorrow.note)
            // No time: the model's.
            assertNull(Router.route("remind me to call Mum"))
        } finally {
            Router.now = before
        }
    }

    @Test
    fun `web search, weather, directions and volume (research 27)`() {
        fun act(s: String) = Router.route(s)?.action
        assertEquals(Action.WebSearch("bus times to Ikeja"), act("search the web for bus times to Ikeja"))
        assertEquals(Action.WebSearch("pepper soup recipe"), act("Google pepper soup recipe"))
        assertEquals(Action.WebSearch("cheap flights"), act("look up online cheap flights"))
        assertEquals(Action.WebSearch("weather"), act("What's the weather?"))
        assertEquals(Action.WebSearch("weather tomorrow"), act("what's the weather like tomorrow"))
        assertEquals(Action.WebSearch("weather in Nairobi"), act("weather in Nairobi"))
        assertEquals(Action.WebSearch("rain weather today"), act("Will it rain today?"))
        assertEquals(Action.Directions("the train station"), act("directions to the train station"))
        assertEquals(Action.Directions("5 Hill Road"), act("navigate to 5 Hill Road"))
        assertEquals(Action.Directions("the nearest pharmacy"), act("How do I get to the nearest pharmacy?"))
        assertEquals(Action.Volume("up"), act("turn the volume up"))
        assertEquals(Action.Volume("down"), act("volume down"))
        assertEquals(Action.Volume("up"), act("louder"))
        assertEquals(Action.Volume("mute"), act("mute"))
        assertEquals(Action.Volume("unmute"), act("unmute the sound"))
        assertEquals(Action.Volume("set", 50), act("set the volume to 50 percent"))
        assertEquals(Action.Volume("set", 100), act("volume to max"))
        assertEquals(Action.Volume("set", 30), act("set the volume to thirty"))
        // Others stay where they were: an app, a search inside an app, a question code answers, two things.
        assertEquals(Action.OpenApp("WhatsApp"), act("take me to WhatsApp"))
        assertEquals("youtube_search", Router.route("search YouTube for piano")?.pattern)
        for (s in listOf("search for Matthias", "look up Matthias in WhatsApp", "what's the volume", "mute my phone", "set the volume to 150",
                "what's the weather and set an alarm for 7", "how do I get to settings in WhatsApp and back", "is it hot in here",
                "directions", "navigate to there")) {
            assertTrue("$s -> ${act(s)}", act(s) !is Action.WebSearch && act(s) !is Action.Directions && act(s) !is Action.Volume)
        }
        assertTrue(Action.WebSearch("x").trustedOnly)
        assertEquals(Action.Volume("set", 40), ActionParser.parse("""{"action":"shortcut","name":"volume","op":"set","percent":40}"""))
    }

    @Test
    fun `the flashlight is a shortcut the model never sends`() {
        assertEquals(Action.Torch(true), Router.route("Turn on the flashlight")?.action)
        assertEquals(Action.Torch(false), Router.route("turn the torch off")?.action)
        assertEquals(Action.Torch(true), Router.route("switch on my flash light please")?.action)
        assertEquals(null, Router.route("turn on the flashlight and call Mum"))
        assertTrue(Action.Torch(true).trustedOnly)
        assertTrue(Router.route("turn on the flashlight")!!.toJson().contains("\"torch\""))
    }

    @Test
    fun `the name as recognisers hear it is dropped from the front`() {
        assertEquals(Action.Torch(true), Router.route("Hey Valley, turn on the flashlight")?.action)
        assertEquals(Action.Torch(true), Router.route("Valerie, turn on the flashlight")?.action)
        assertEquals(Action.Torch(true), Router.route("hello valet turn on the flashlight")?.action)
    }

    @Test
    fun `close an app by name, never it or all or the music`() {
        assertEquals(Action.CloseApp("YouTube"), Router.route("close YouTube")?.action)
        assertEquals(Action.CloseApp("camera"), Router.route("please quit the camera app")?.action)
        assertEquals(Action.CloseApp("WhatsApp"), Router.route("can you close WhatsApp for me")?.action)
        assertEquals(Action.CloseApp("Google Maps"), Router.route("force close Google Maps")?.action)
        assertEquals("close_app", pattern("shut down Chrome"))
        assertEquals(Action.CloseApp("Settings"), Router.route("close Settings")?.action)
        assertEquals("settings_page", pattern("open wifi settings"))
        for (s in listOf("close it", "close all apps", "close this tab", "stop the music", "close YouTube and open Spotify", "close the window"))
            assertEquals(s, null, Router.route(s))
        val action = org.json.JSONObject(Router.route("close YouTube")!!.toJson()).getJSONObject("action")
        assertEquals("close_app", action.getString("action"))
        assertEquals("YouTube", action.getString("name"))
    }

    @Test
    fun `a request that names an app at its end gives the app to open first`() {
        assertEquals("chow deck", Router.namedApp("Can you order me food on chow deck"))
        assertEquals("Spotify", Router.namedApp("play some jazz on Spotify please"))
        assertEquals("Bolt", Router.namedApp("book me a ride with Bolt"))
        assertEquals("chowdeck", Router.namedApp("order rice and beans from item7 in the chowdeck app"))
        assertEquals("Chowdeck", Router.namedApp("get rice on item7 in Chowdeck"))
        assertEquals("YouTube", Router.namedApp("play the news on YouTube"))
    }

    @Test
    fun `phrases whose on or with isn't an app's give none`() {
        assertNull(Router.namedApp("turn on Bluetooth"))
        assertNull(Router.namedApp("switch on dark mode"))
        assertNull(Router.namedApp("sign in with Google"))
        assertNull(Router.namedApp("log in with Facebook"))
        assertNull(Router.namedApp("put the phone on silent"))
        assertNull(Router.namedApp("call mum on speaker"))
        assertNull(Router.namedApp("what's on Netflix?"))
        assertNull(Router.namedApp("on Spotify"))
        assertNull(Router.namedApp("order food"))
    }

    @Test
    fun `settings with no page named opens Settings, without the model`() {
        for (t in listOf("open settings", "Open Settings.", "open the settings", "settings", "go to my settings", "launch the settings app"))
            assertEquals(t, Action.OpenSettingsPage("settings"), Router.route(t)?.action)
        assertNull(Router.route("open WhatsApp settings")) // another app's: the model's, as before
        assertNull(Router.route("open settings then turn on Bluetooth"))
    }
}
