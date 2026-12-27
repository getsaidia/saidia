// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.Redactor
import com.matthias.valet.hands.PlayCheck
import org.json.JSONObject
import com.matthias.valet.people.PhoneCalls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's task loop against a pretend Valet and a pretend brain: what it sends, and how runs end. */
class TaskLoopTest {

    private val settings = "App: Settings\n[1] list (scrollable: down)\n[2] item \"Display\"\n[3] switch \"Wi-Fi\" (off)"
    private val wifiOn = settings.replace("(off)", "(on)")

    private fun screenLines(s: String) = listOf("===== Screen: 1 =====") + s.split("\n") + "===== End of screen ====="

    /** A pretend Valet: answers route and skill queries with "none", envelopes with a screen and a result. */
    private class FakeValet(val screens: (JSONObject?) -> List<String>, val route: String = "Route: loop",
                            val skill: List<String> = listOf("Skill: none"),
                            /** The skill reply per goal asked, when it differs by goal; else [skill]. */
                            val skillFor: ((String) -> List<String>)? = null) : Hands {
        val sent = mutableListOf<String>()
        override fun send(request: String): List<String> {
            sent.add(request)
            val o = runCatching { JSONObject(request) }.getOrNull()
            return when {
                o?.has("route") == true -> listOf(route, "Script finished")
                o?.has("skill") == true -> (skillFor?.invoke(o.getString("skill")) ?: skill) + "Script finished"
                else -> screens(o) + "Script finished"
            }
        }
        fun envelopes() = sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONObject("step") }
    }

    private class FakeBrain(vararg replies: String, override val where: Brain.Where = Brain.Where.OWN_SERVER) : Brain {
        val replies = replies.toMutableList()
        val seen = mutableListOf<String>()
        override val label = "fake"
        override fun ask(system: String, user: String, schema: JSONObject): Reply {
            seen.add(user)
            return Reply(replies.removeAt(0), 0.1)
        }
    }

    private class Events : TaskLoop.Events {
        val records = mutableListOf<JSONObject>()
        override fun record(line: JSONObject) { records.add(line) }
        override fun askPerson(question: String) = "the blue one"
    }

    @Test
    fun `the model taps, then says the goal is met`() {
        var on = false
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) { on = true; listOf(">>> tap [3] -> ok") + screenLines(wifiOn) }
            else screenLines(if (on) wifiOn else settings)
        })
        val brain = FakeBrain(
            """{"goal_met": false, "reason": "Wi-Fi is off", "action": "tap", "element": 3}""",
            """{"goal_met": true, "reason": "Wi-Fi is on", "action": "done"}""",
        )
        val events = Events()
        val outcome = TaskLoop(valet, brain, "prompt", events).run("turn on Wi-Fi")
        assertEquals("done", outcome.endedBy)
        assertEquals(2, outcome.steps)
        // Every model step went to Valet in an envelope that asks on the phone.
        val steps = valet.envelopes()
        assertTrue(steps.all { it.getString("ask") == "phone" })
        assertEquals(listOf("start", "action"), steps.map { it.getString("kind") })
        assertEquals("model", steps[1].getString("by"))
        // The second view has the first action, named, in its history.
        assertTrue(brain.seen[1], brain.seen[1].contains("Last actions: tap [3] switch \"Wi-Fi\" -> ok"))
        assertEquals("Step 2 of 15", brain.seen[1].lines()[1])
        // The log: a start line saying which brain, the steps, an end line.
        assertEquals(listOf("start", "route", "step", "step", "end"), events.records.map { it.getString("type") })
        assertEquals(true, events.records[0].getBoolean("trainable"))
    }

    @Test
    fun `the start and end records carry the battery line, and none without one`() {
        var cpu = 100L
        val events = Events()
        TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain("""{"goal_met": false, "reason": "can't", "action": "done"}"""),
            "prompt", events, battery = { org.json.JSONObject().put("cpu_ms", cpu).also { cpu += 250 } }).run("turn on Wi-Fi")
        val start = events.records.first { it.getString("type") == "start" }
        val end = events.records.last { it.getString("type") == "end" }
        assertEquals(100L, start.getJSONObject("battery").getLong("cpu_ms"))
        assertEquals(350L, end.getJSONObject("battery").getLong("cpu_ms"))
        val plain = Events()
        TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain("""{"goal_met": false, "reason": "can't", "action": "done"}"""), "prompt", plain).run("x")
        assertTrue(plain.records.none { it.has("battery") })
    }

    @Test
    fun `no model on the phone ends at once, before anything is done`() {
        // Seen in testing: "the Gemma model file isn't on the phone yet (<path>)".
        val valet = FakeValet({ screenLines(settings) })
        val o = TaskLoop(valet, FakeBrain("""{"goal_met": true, "reason": "x", "action": "done"}"""), "prompt", Events(),
            beforeModel = { throw ModelMissing() }).run("turn on Wi-Fi")
        assertEquals(TaskLoop.Outcome(TaskLoop.MODEL_MISSING, TaskLoop.MODEL_MISSING_LINE, 0), o)
        assertTrue(TaskLoop.MODEL_MISSING in TaskLoop.EXPLAINED)
        assertFalse(o.message.contains("/"))
    }

    @Test
    fun `signed out of Saidia Cloud, only a task that needs the model asks to sign in`() {
        var asked = 0
        val signedOut = { asked++; throw SignInNeeded(SignInWords.NEEDED + ".") }
        val brain = LaterBrain("cloud", Brain.Where.CLOUD) { throw SignInNeeded(SignInWords.NEEDED + ".") }
        val answered = TaskLoop(FakeValet({ screenLines(settings) }), brain, "prompt", Events(), beforeModel = signedOut).run("what can you do?")
        assertEquals("answer", answered.endedBy)
        assertEquals(0, asked)
        val needsModel = TaskLoop(FakeValet({ screenLines(settings) }), brain, "prompt", Events(), beforeModel = signedOut).run("turn on Wi-Fi")
        assertEquals(TaskLoop.Outcome(TaskLoop.SIGN_IN_NEEDED, SignInWords.NEEDED + ".", 0), needsModel)
        assertEquals(1, asked)
        assertTrue(TaskLoop.SIGN_IN_NEEDED in TaskLoop.EXPLAINED)
    }

    @Test
    fun `Saidia's own check tells the model the fact, twice at most, then ends`() {
        var wifi = "0"
        val valet = object : Hands {
            val sent = mutableListOf<String>()
            override fun send(request: String): List<String> {
                sent.add(request)
                val o = runCatching { JSONObject(request) }.getOrNull()
                return when {
                    o?.has("query") == true -> listOf("Data: wifi_on=$wifi", "Script finished")
                    o?.has("route") == true -> listOf("Route: loop", "Script finished")
                    o?.has("skill") == true -> listOf("Skill: none", "Script finished")
                    else -> screenLines(settings) + "Script finished"
                }
            }
        }
        val done = """{"goal_met": true, "reason": "Wi-Fi is on", "action": "done"}"""
        val brain = FakeBrain(done, done, done)
        val events = Events()
        val o = TaskLoop(valet, brain, "prompt", events, pause = {}).run("turn on Wi-Fi")
        assertEquals(TaskLoop.Outcome("false_done", "I couldn't finish: Wi-Fi is still off.", 3), o)
        assertEquals("I couldn't finish: Wi-Fi is still off.", o.reason)
        assertEquals(2, brain.seen.count { "Saidia checked: Wi-Fi is still off." in it })
        assertEquals(listOf(1, 2), events.records.filter { it.has("check_note") }.map { it.getInt("told") })
        // It came on after the first note: done.
        val brain2 = FakeBrain(done, done)
        wifi = "0"
        val o2 = TaskLoop(object : Hands by valet {
            override fun send(request: String): List<String> { if (brain2.seen.size >= 2) wifi = "1"; return valet.send(request) }
        }, brain2, "prompt", Events(), pause = {}).run("turn on Wi-Fi")
        assertEquals("done", o2.endedBy)
        assertEquals(2, o2.steps)
    }

    @Test
    fun `a play goal ends as soon as the player shows its Pause control`() {
        // A Xiaomi tablet: playing from step 2, the model tapped on for 100 s, then gave up.
        var playing = false
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") playing = true
            screenLines("App: YouTube\n[1] image \"Video player\"\n" + if (playing) "[2] button \"Pause video\"" else "[2] button \"Play video\"")
        })
        val tap = """{"goal_met": false, "reason": "tap play", "action": "tap", "element": 2}"""
        val brain = FakeBrain(tap, tap, tap)
        val o = TaskLoop(valet, brain, "prompt", Events(), pause = {}, mediaPlaying = { false }).run("play my last video on YouTube")
        assertEquals(TaskLoop.Outcome("check_success", TaskLoop.PLAYING_LINE, 1), o)
        assertEquals(1, brain.seen.size)
        // Android says it plays, and nothing played before: done too, with no Pause on screen.
        var audio = false
        val o2 = TaskLoop(FakeValet({ o -> if (o?.optJSONObject("step")?.optString("kind") == "action") audio = true; screenLines(settings) }),
            FakeBrain(tap, tap), "prompt", Events(), pause = {}, mediaPlaying = { audio }).run("play some music")
        assertEquals("check_success", o2.endedBy)
        // Music that played before the task proves nothing.
        val o3 = TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(tap, """{"goal_met": false, "reason": "x", "action": "done"}"""),
            "prompt", Events(), pause = {}, mediaPlaying = { true }).run("play some jazz")
        assertEquals("gave_up", o3.endedBy)
    }

    private class PlayAnswer(val answer: String?) : TaskLoop.Events {
        val records = mutableListOf<JSONObject>()
        override fun record(line: JSONObject) { records.add(line) }
        override fun askPerson(question: String) = answer
    }

    private val miniPlayer = "App: Spotify\n[1] text \"Essence\"\n[2] text \"Wizkid\"\n[3] button \"Pause\""
    private val burnaPlaying = "App: Spotify\n[1] text \"Last Last\"\n[2] text \"Burna Boy\"\n[3] button \"Pause\""

    @Test
    fun `a play goal with a name isn't ended by another song's Pause, only by that name playing`() {
        // Play runs stopped before what was asked for played.
        var actions = 0
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") actions++
            screenLines(if (actions >= 2) burnaPlaying else miniPlayer)
        })
        val tap = """{"goal_met": false, "reason": "search", "action": "tap", "element": 1}"""
        val brain = FakeBrain(tap, tap, tap)
        val o = TaskLoop(valet, brain, "prompt", Events(), pause = {}, mediaPlaying = { true }).run("Play Burna Boy on Spotify")
        assertEquals(TaskLoop.Outcome("check_success", TaskLoop.PLAYING_LINE, 2), o)
        assertEquals(2, brain.seen.size)
    }

    @Test
    fun `a play goal the model calls done while another song plays tells the model so, twice, then ends`() {
        val done = """{"goal_met": true, "reason": "It's playing", "action": "done"}"""
        val brain = FakeBrain(done, done, done)
        val o = TaskLoop(FakeValet({ screenLines(settings) }), brain, "prompt", Events(), pause = {}, mediaPlaying = { true },
            nowPlaying = { listOf(PlayCheck.NowPlaying("Essence", "Wizkid", null, "com.spotify.music")) }).run("Play Burna Boy on Spotify")
        assertEquals(TaskLoop.Outcome("false_done", "Something else is playing, not Burna Boy.", 3), o)
        // The agreed words for the note.
        assertTrue(brain.seen[1], brain.seen[1].contains("Saidia checked: Essence is playing, not Burna Boy."))
        // No title to name: it ends at once, and the model isn't told.
        val brain1 = FakeBrain(done)
        val untitled = TaskLoop(FakeValet({ screenLines(settings) }), brain1, "prompt", Events(), pause = {}, mediaPlaying = { true },
            nowPlaying = { listOf(PlayCheck.NowPlaying(null, null, null, "com.spotify.music")) }).run("Play Burna Boy on Spotify")
        assertEquals(TaskLoop.Outcome("false_done", "Something else is playing, not Burna Boy.", 1), untitled)
        // The asked-for artist plays: done.
        val o2 = TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(done), "prompt", Events(), pause = {}, mediaPlaying = { true },
            nowPlaying = { listOf(PlayCheck.NowPlaying("Last Last", "Burna Boy", null, "com.spotify.music")) }).run("Play Burna Boy on Spotify")
        assertEquals("done", o2.endedBy)
    }

    @Test
    fun `sound that played before the run, with nothing naming it, isn't taken for the asked-for song`() {
        // A Xiaomi tablet, no Notification access: another artist played on,
        // and the run said done on Spotify's Burna Boy page.
        val artistPage = "App: Spotify\n[1] heading \"Burna Boy\"\n[2] text \"Popular\"\n[3] item \"Last Last\"\n" +
            "[4] text \"Leave\"\n[5] text \"Other Artist\"\n[6] text \"x\"\n[7] text \"y\"\n[8] text \"z\"\n[9] text \"Song\"\n[10] text \"Other Artist\"\n[11] button \"Pause\""
        val done = """{"goal_met": true, "reason": "Playing", "action": "done"}"""
        val brain = FakeBrain(done)
        val o = TaskLoop(FakeValet({ screenLines(artistPage) }), brain, "prompt", Events(), pause = {}, mediaPlaying = { true })
            .run("Play Burna Boy on Spotify")
        assertEquals(TaskLoop.Outcome("false_done", "Something is playing, but I couldn't tell it's Burna Boy.", 1), o)
        // The run started the sound: the model's done stands, as before.
        var started = false
        val tap = """{"goal_met": false, "reason": "play", "action": "tap", "element": 3}"""
        val o2 = TaskLoop(FakeValet({ r -> if (r?.optJSONObject("step")?.optString("kind") == "action") started = true; screenLines(artistPage) }),
            FakeBrain(tap, done), "prompt", Events(), pause = {}, mediaPlaying = { started }).run("Play Burna Boy on Spotify")
        assertEquals("done", o2.endedBy)
    }

    @Test
    fun `after the person says nothing, a play goal's check no longer applies`() {
        // A Xiaomi tablet: "Can you play my" (cut off), the answer "nothing", then
        // "Saidia checked: nothing is playing." twice and a give-up.
        val ask = """{"goal_met": false, "reason": "what?", "action": "ask_user", "question": "What would you like me to play?"}"""
        val done = """{"goal_met": true, "reason": "Nothing to play", "action": "done"}"""
        val events = PlayAnswer("nothing")
        val o = TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(ask, done), "prompt", events, pause = {},
            mediaPlaying = { false }).run("Can you play my")
        assertEquals("done", o.endedBy)
        assertTrue(events.records.any { it.optString("text").startsWith("play check off") })
    }

    @Test
    fun `the person's answer says what to play when the goal didn't`() {
        val ask = """{"goal_met": false, "reason": "what?", "action": "ask_user", "question": "What would you like me to play?"}"""
        val done = """{"goal_met": true, "reason": "Playing", "action": "done"}"""
        val o = TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(ask, done, done, done), "prompt", PlayAnswer("Burna Boy"), pause = {},
            mediaPlaying = { true }, nowPlaying = { listOf(PlayCheck.NowPlaying("Essence", "Wizkid", null, "com.spotify.music")) })
            .run("Can you play my")
        assertEquals(TaskLoop.Outcome("false_done", "Something else is playing, not Burna Boy.", 4), o)
    }

    @Test
    fun `play on Spotify starts from Spotify's own search, and the model takes over if it doesn't play`() {
        val route = """Route: {"pattern": "play_search", "action": {"action": "shortcut", "name": "play_search", "query": "Burna Boy",
            "app": "com.spotify.music"}, "checks": [{"kind": "foreground", "expect": "spotify", "says": "the app is open"}]}"""
            .replace("\n", " ")
        // Valet's "the app is open" check passes on every later step too, as on a Xiaomi tablet:
        // it must not end the play goal.
        fun valet(after: String) = FakeValet({ o ->
            when (o?.optJSONObject("step")?.optString("kind")) {
                "done" -> listOf("Loop: goal met")
                "action" -> listOf(">>> shortcut play_search -> ok", "Loop: goal met") + screenLines(after)
                else -> screenLines(after)
            }
        }, route = route)
        val o = TaskLoop(valet(burnaPlaying), FakeBrain(), "prompt", Events(), pause = {}, mediaPlaying = { true }).run("Play Burna Boy on Spotify")
        assertEquals("check_success", o.endedBy)
        assertEquals(TaskLoop.PLAYING_LINE, o.message)
        assertEquals(1, o.steps)
        // Only the mini-player's other song: after the wait, the model goes on, from step 2.
        val waits = mutableListOf<Long>()
        val brain = FakeBrain("""{"goal_met": false, "reason": "x", "action": "tap", "element": 1}""", """{"goal_met": false, "reason": "x", "action": "done"}""")
        val o2 = TaskLoop(valet(miniPlayer), brain, "prompt", Events(), pause = { waits.add(it) }, mediaPlaying = { true }).run("Play Burna Boy on Spotify")
        assertEquals(2, brain.seen.size)
        assertEquals("Step 2 of 15", brain.seen[0].lines()[1])
        assertEquals(TaskLoop.PLAY_ROUTE_WAIT_MS, waits.sum())
        assertEquals("gave_up", o2.endedBy)
    }

    @Test
    fun `a page Saidia opens itself is checked by the app in front and not read, unless the model carries on`() {
        val route = """Route: {"pattern": "settings_page", "action": {"action": "shortcut", "name": "settings_page", "page": "wifi"},
            "checks": [{"kind": "foreground", "expect": "settings", "says": "Settings is open"}]}""".replace("\n", " ")
        fun valet(inFront: Boolean) = FakeValet({ o ->
            when (o?.optJSONObject("step")?.optString("kind")) {
                "done" -> if (inFront) listOf("Loop: goal met") else listOf("Loop: not done: \"Settings is open\" isn't true yet")
                // The service read nothing: no screen comes back.
                "action" -> listOf(">>> shortcut settings_page -> ok")
                else -> screenLines(if (o == null) settings else "App: Home screen\n[1] icon \"Settings\"")
            }
        }, route = route)
        val events = Events()
        val v = valet(true)
        val o = TaskLoop(v, FakeBrain(), "prompt", events, pause = {}).run("open Wi-Fi settings")
        assertEquals("pattern", o.endedBy)
        val steps = v.envelopes()
        // One read before acting (the start); the checks, the command and its check ask for none.
        assertEquals(listOf("start", "start", "action", "done"), steps.map { it.getString("kind") })
        assertFalse(steps[0].has("look_before"))
        assertEquals(false, steps[1].getBoolean("look_before"))
        assertEquals(false, steps[2].getBoolean("look_before"))
        assertEquals(false, steps[2].getBoolean("look_after"))
        assertEquals(false, steps[3].getBoolean("look_before"))
        // No last look at the page, and nothing of it saved.
        assertEquals(0, v.sent.count { !it.trimStart().startsWith("{") })
        assertTrue(events.records.last { it.optString("type") == "end" }.isNull("final_screen"))
        // The check fails: the page is read, with the full check, before the model sees it.
        val v2 = valet(false)
        val brain = FakeBrain("""{"goal_met": false, "reason": "x", "action": "done"}""")
        TaskLoop(v2, brain, "prompt", Events(), pause = {}).run("open Wi-Fi settings")
        assertTrue(v2.sent.any { !it.trimStart().startsWith("{") })
        assertTrue(brain.seen[0].contains("Wi-Fi"))
        // A route whose check reads a value isn't skipped: its page is read as ever.
        assertFalse(TaskLoop.unseenPage("wifi_on", org.json.JSONArray().put(JSONObject().put("kind", "setting").put("name", "wifi_on").put("expect", "1"))))
        assertFalse(TaskLoop.unseenPage("play_search", org.json.JSONArray().put(JSONObject().put("kind", "foreground").put("expect", "spotify"))))
    }

    @Test
    fun `a launch whose page is read waits for its app by the window, an unread one doesn't need to`() {
        fun waits(checks: String): List<Boolean> {
            val route = """Route: {"pattern": "youtube_search", "action": {"action": "shortcut", "name": "youtube_search", "query": "piano"},
                "checks": $checks}""".replace("\n", " ")
            val v = FakeValet({ o -> when (o?.optJSONObject("step")?.optString("kind")) {
                "done" -> listOf("Loop: goal met")
                "action" -> listOf(">>> shortcut youtube_search -> ok") + screenLines("App: YouTube")
                else -> screenLines("App: Home screen")
            } }, route = route)
            TaskLoop(v, FakeBrain(), "prompt", Events(), pause = {}).run("Search YouTube for piano")
            return v.envelopes().filter { it.getString("kind") == "action" }.map { it.optBoolean("wait_app") }
        }
        // YouTube's route also checks the screen ("YouTube shows the search"): read once YouTube is in front.
        assertEquals(listOf(true), waits("""[{"kind": "foreground", "expect": "youtube"}, {"kind": "screen", "expect": "piano"}]"""))
        // Only the app in front: not read at all (decision 5), so nothing to wait for before a read.
        assertEquals(listOf(false), waits("""[{"kind": "foreground", "expect": "youtube"}]"""))
    }

    @Test
    fun `opening the second of two copies says so`() {
        val route = """Route: {"pattern": "open_app", "action": {"action": "open_app", "name": "WhatsApp"}}"""
        fun run(result: String) = TaskLoop(FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") listOf(">>> open_app WhatsApp -> $result") + screenLines("App: WhatsApp")
            else screenLines("App: Home screen")
        }, route = route), FakeBrain(), "prompt", Events(), pause = {}).run("open my second WhatsApp")
        val second = run(com.matthias.valet.hands.DualApps.SECOND_RESULT)
        assertEquals("Opened your second WhatsApp", second.message)
        assertEquals("Opened your second WhatsApp", com.matthias.valet.voice.VoiceLines.forOutcome(second.endedBy, second.action))
        // No picker, or the main copy: as ever.
        assertEquals("Opened WhatsApp", run("ok").message)
    }

    @Test
    fun `an approval card answered during a step is kept in that step's record`() {
        val card = com.matthias.valet.hands.CardRecord.line(
            com.matthias.valet.hands.AskPerson.Question("send this message", "it sends something", "Claude", verb = "Send"),
            1_000, com.matthias.valet.hands.AskPerson.Answer.Allow, null, 5_000, com.matthias.valet.hands.CardRecord.By.TAP)
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action" && o.optJSONObject("step")?.optString("by") == "model")
                listOf(card, ">>> tap [1] -> ok") + screenLines(settings)
            else screenLines(settings)
        })
        val events = Events()
        TaskLoop(valet, FakeBrain("""{"goal_met": false, "reason": "x", "action": "tap", "element": 1}""",
            """{"goal_met": true, "reason": "Sent.", "action": "done"}"""), "prompt", events).run("tell Claude hi")
        val steps = events.records.filter { it.optString("type") == "step" }
        val withCards = steps.filter { it.has("cards") }
        assertEquals(1, withCards.size)
        assertEquals("tap", withCards[0].getJSONObject("action").getString("action"))
        assertEquals("allowed", withCards[0].getJSONArray("cards").getJSONObject(0).getString("answer"))
    }

    @Test
    fun `a model that gives up when Android says it's done ends with Saidia's check`() {
        // The Samsung, B3: auto-rotate was off, the model said "not met".
        var rotation = "1"
        val valet = object : Hands {
            override fun send(request: String): List<String> {
                val o = runCatching { JSONObject(request) }.getOrNull()
                return when {
                    o?.has("query") == true -> listOf("Data: accelerometer_rotation=$rotation", "Script finished")
                    o?.has("route") == true -> listOf("Route: loop", "Script finished")
                    o?.has("skill") == true -> listOf("Skill: none", "Script finished")
                    else -> { if (o?.optJSONObject("step")?.optString("kind") == "action") rotation = "0"; screenLines(settings) + "Script finished" }
                }
            }
        }
        val tap = """{"goal_met": false, "reason": "tap", "action": "tap", "element": 3}"""
        val unsure = """{"goal_met": false, "reason": "not sure", "action": "done"}"""
        val o = TaskLoop(valet, FakeBrain(tap, unsure), "prompt", Events(), pause = {}).run("Turn off auto-rotate")
        assertEquals(TaskLoop.Outcome(TaskLoop.CHECKED, "Saidia checked: auto-rotate is off.", 2), o)
        assertEquals("done", o.status)
        // Already off at the start: nothing Saidia did, so no claim; the model's give-up stands.
        rotation = "0"
        val o2 = TaskLoop(valet, FakeBrain(unsure), "prompt", Events(), pause = {}).run("Turn off auto-rotate")
        assertEquals("gave_up", o2.endedBy)
        // Android can't tell: no claim.
        val blind = object : Hands by valet {
            override fun send(request: String) = if (request.contains("\"query\"")) listOf("Script finished") else valet.send(request)
        }
        assertEquals("gave_up", TaskLoop(blind, FakeBrain(tap, unsure), "prompt", Events(), pause = {}).run("Turn off auto-rotate").endedBy)
    }

    @Test
    fun `a routed app launch waits for the app to come up before going to the model`() {
        // The Samsung: YouTube's search was checked at once, before YouTube was in front.
        val route = """Route: {"pattern": "youtube_search", "action": {"action": "shortcut", "name": "youtube_search", "query": "piano"},
            "checks": [{"kind": "foreground", "expect": "youtube", "says": "YouTube is open"}]}""".replace("\n", " ")
        fun valet(upAfter: Int): FakeValet {
            var looks = 0
            return FakeValet({ o ->
                when (o?.optJSONObject("step")?.optString("kind")) {
                    "done" -> if (++looks > upAfter) listOf("Loop: goal met") else listOf("Loop: not done: YouTube is open")
                    "action" -> listOf(">>> shortcut youtube_search -> ok") + screenLines(settings)
                    else -> screenLines(settings)
                }
            }, route = route)
        }
        val waits = mutableListOf<Long>()
        val o = TaskLoop(valet(upAfter = 2), FakeBrain(), "prompt", Events(), pause = { waits.add(it) }).run("Search YouTube for piano")
        assertEquals("pattern", o.endedBy)
        // Checked only by the app in front, so not read (decision 5): its look costs nothing, and comes often.
        assertEquals(listOf(TaskLoop.UNSEEN_POLL_MS, TaskLoop.UNSEEN_POLL_MS), waits)
        // Never up within the wait: the model takes it, and its first step is step 2, after the routed one.
        val brain = FakeBrain("""{"goal_met": false, "reason": "x", "action": "tap", "element": 3}""", """{"goal_met": true, "reason": "x", "action": "done"}""")
        val never = valet(upAfter = 1000)
        val o2 = TaskLoop(never, brain, "prompt", Events(), pause = {}).run("Search YouTube for piano")
        assertEquals(3, o2.steps)
        assertEquals(listOf(2), never.envelopes().filter { it.optString("by") == "model" && it.optString("kind") != "start" }.map { it.getInt("n") }.distinct())
    }

    @Test
    fun `a play goal is done only once something plays`() {
        // Seen in testing: "the video is already playing" before it was.
        val done = """{"goal_met": true, "reason": "The video is playing", "action": "done"}"""
        fun run(playing: () -> Boolean?) = TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(done, done, done), "prompt", Events(),
            pause = {}, mediaPlaying = playing).run("Can you open YouTube and play the last video I was playing")
        // Told twice ("Saidia checked: nothing is playing."), then it ends.
        assertEquals(TaskLoop.Outcome("false_done", TaskLoop.NOT_PLAYING, 3), run { false })
        assertEquals("done", run { true }.endedBy)
        // It starts a moment later: still done.
        var looks = 0
        assertEquals("done", run { ++looks >= 4 }.endedBy)
        // The phone can't tell: the model's done stands, as before.
        assertEquals("done", run { null }.endedBy)
        // Not a play goal: no check.
        assertEquals("done", TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain(done), "prompt", Events(), pause = {},
            mediaPlaying = { false }).run("turn on Wi-Fi").endedBy)
    }

    @Test
    fun `a question the model ends with a note about it gets no Done`() {
        // Seen in testing: "Done in 1 step. The model says: The user is asking …".
        val o = TaskLoop(FakeValet({ screenLines(settings) }),
            FakeBrain("""{"goal_met": true, "reason": "The user is asking a conversational question on the home screen.", "action": "done"}"""),
            "prompt", Events()).run("Why is the sky blue")
        assertEquals(TaskLoop.Outcome(TaskLoop.UNANSWERED, "I don't have an answer for that.", 1), o)
        // A real answer is kept; and an action that's done stays done.
        // ("Is Wi-Fi on" is answered on the phone now, so a question only the screen answers.)
        // The answer repeats the screen ("HomeNet, Connected"), so it isn't chat (ChatAnswer).
        val answered = TaskLoop(FakeValet({ screenLines(settings + "\n[4] item \"HomeNet, Connected\"") }),
            FakeBrain("""{"goal_met": true, "reason": "You're on HomeNet.", "action": "done"}"""), "prompt", Events()).run("Which Wi-Fi am I on")
        assertEquals("done", answered.endedBy)
        assertEquals("You're on HomeNet.", answered.answer)
        val action = TaskLoop(FakeValet({ screenLines(settings) }),
            FakeBrain("""{"goal_met": true, "reason": "The user wanted Wi-Fi on; it is.", "action": "done"}"""), "prompt", Events()).run("turn on Wi-Fi")
        assertEquals("done", action.endedBy)
    }

    @Test
    fun `a done run is checked only when Saidia's own check ran, and a failed one says what it left open`() {
        // "turn on Wi-Fi" has Saidia's own check: the model's done is checked.
        val wifi = TaskLoop(FakeValet({ screenLines(wifiOn) }),
            FakeBrain("""{"goal_met": true, "reason": "Wi-Fi is on", "action": "done"}"""), "prompt", Events()).run("turn on Wi-Fi")
        assertEquals("done", wifi.endedBy)
        assertTrue(wifi.verified)
        assertTrue(wifi.checked)
        // No check for it: only the model's word.
        val events = Events()
        val note = TaskLoop(FakeValet({ screenLines(settings) }),
            FakeBrain("""{"goal_met": true, "reason": "", "action": "done"}"""), "prompt", events).run("find the lunch note")
        assertEquals("done", note.endedBy)
        assertFalse(note.checked)
        assertEquals(TaskLoop.NOT_CHECKED_LINE, note.shortLine)
        assertEquals(false, events.records.last { it.optString("type") == "end" }.getBoolean("checked"))
        // Started on Home, gave up in Calendar: said, and in the end record.
        var opened = false
        val left = Events()
        val o = TaskLoop(FakeValet({ m ->
            val actions = m?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) { opened = true; listOf(">>> open_app Calendar -> ok") + screenLines("App: Calendar\n[1] button \"Save\"") }
            else screenLines(if (opened) "App: Calendar\n[1] button \"Save\"" else "App: Home screen\n[1] icon \"Calendar\"")
        }), FakeBrain("""{"goal_met": false, "reason": "", "action": "open_app", "name": "Calendar"}""",
            """{"goal_met": false, "reason": "can't", "action": "done"}"""), "prompt", left).run("find the lunch note")
        assertEquals("gave_up", o.endedBy)
        assertEquals("Calendar", o.leftOpen)
        assertTrue(o.reason.endsWith("I left Calendar open where I stopped."))
        assertEquals("Calendar", left.records.last { it.optString("type") == "end" }.getString("left_open"))
        // Nothing to say when it ends where it started.
        assertEquals(null, TaskLoop.leftOpen("Settings", "Settings"))
        assertEquals(null, TaskLoop.leftOpen("Settings", "Home screen"))
        assertEquals("Chrome", TaskLoop.leftOpen("Home screen", "Chrome"))
    }

    @Test
    fun `an unusable reply is a failed step the model hears about`() {
        val valet = FakeValet({ screenLines(settings) })
        val brain = FakeBrain("not json at all", """{"goal_met": false, "reason": "can't", "action": "done"}""")
        val outcome = TaskLoop(valet, brain, "prompt", Events()).run("turn on Wi-Fi")
        assertEquals("gave_up", outcome.endedBy)
        assertTrue(brain.seen[1].contains("(invalid reply) -> failed:"))
        assertTrue(valet.envelopes().any { it.getString("kind") == "invalid" })
    }

    @Test
    fun `Valet's stop rules end the run`() {
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") listOf(">>> tap [2] -> ok", "Loop: stop no_progress: no progress in 5 steps") + screenLines(settings)
            else screenLines(settings)
        })
        val outcome = TaskLoop(valet, FakeBrain("""{"goal_met": false, "reason": "", "action": "tap", "element": 2}"""), "prompt", Events()).run("x")
        assertEquals("loop_stop", outcome.endedBy)
        assertEquals("Stopped: no progress in 5 steps", outcome.message)
    }

    @Test
    fun `a simple command goes by the router, without the model`() {
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") listOf(">>> open_app Clock -> ok") + screenLines("App: Clock")
            else screenLines(settings)
        }, route = """Route: {"pattern": "open_app", "action": {"action": "open_app", "name": "Clock"}, "checks": []}""")
        val brain = FakeBrain()
        val outcome = TaskLoop(valet, brain, "prompt", Events()).run("open clock")
        assertEquals("pattern", outcome.endedBy)
        assertTrue(brain.seen.isEmpty())
        assertEquals("valet", valet.envelopes().last { it.getString("kind") == "action" }.getString("by"))
    }

    private fun closeRun(result: String): Pair<TaskLoop.Outcome, FakeBrain> {
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") listOf(">>> close_app YouTube -> $result") + screenLines("App: Home screen")
            else screenLines(settings)
        }, route = """Route: {"pattern": "close_app", "action": {"action": "close_app", "name": "youtube"}, "checks": []}""")
        val brain = FakeBrain()
        return TaskLoop(valet, brain, "prompt", Events()).run("close youtube") to brain
    }

    @Test
    fun `close an app is Valet's own, closed or not open, never the model`() {
        val (closed, b1) = closeRun("ok: closed YouTube (by its Close)")
        assertEquals("pattern", closed.endedBy)
        assertEquals("done", closed.status)
        assertEquals("Closed YouTube.", closed.message)
        assertEquals("Closed YouTube", com.matthias.valet.voice.VoiceLines.forOutcome(closed.endedBy, closed.action))
        val (notOpen, b2) = closeRun("ok: YouTube wasn't open")
        assertEquals("YouTube wasn't open.", notOpen.message)
        assertEquals("YouTube wasn't open", com.matthias.valet.voice.VoiceLines.forOutcome(notOpen.endedBy, notOpen.action))
        val (none, b3) = closeRun("failed: no app called \"youtube\" is installed; closest: YouTube Music")
        assertEquals(TaskLoop.NO_SUCH_APP, none.endedBy)
        assertEquals("There's no app called youtube on this phone.", none.message)
        val (stuck, b4) = closeRun("failed: YouTube stayed in recent apps")
        assertEquals(TaskLoop.CLOSE_FAILED, stuck.endedBy)
        assertEquals("I couldn't close youtube.", stuck.message)
        assertTrue(listOf(b1, b2, b3, b4).all { it.seen.isEmpty() })
        assertTrue(stuck.endedBy in TaskLoop.EXPLAINED)
    }

    @Test
    fun `a battery question is answered from the phone, without the model or a tap`() {
        val valet = FakeValet({ o ->
            if (o?.has("query") == true) listOf("Data: battery=68% charging") else screenLines(settings)
        })
        val brain = FakeBrain()
        val events = Events()
        var finished: TaskLoop.Outcome? = null
        val outcome = TaskLoop(valet, brain, "prompt", object : TaskLoop.Events by events {
            override fun finished(outcome: TaskLoop.Outcome) { finished = outcome }
        }).run("How much battery do I have?")
        assertEquals("answer", outcome.endedBy)
        assertEquals("The battery is at 68% and charging.", outcome.message)
        assertEquals(outcome, finished)
        assertTrue(brain.seen.isEmpty())
        assertTrue(valet.sent.none { it.contains("\"route\"") || it.contains("\"actions\":[{") })
        assertEquals("phone_question", events.records.single { it.optString("type") == "step" }.getString("pattern"))
    }

    @Test
    fun `is Wi-Fi on is answered from the phone too, with no model call`() {
        val valet = FakeValet({ o -> if (o?.has("query") == true) listOf("Data: wifi_on=0") else screenLines(settings) })
        val brain = FakeBrain()
        val outcome = TaskLoop(valet, brain, "prompt", Events()).run("Is Wi-Fi on?")
        assertEquals("answer", outcome.endedBy)
        assertEquals("Wi-Fi is off.", outcome.message)
        assertTrue(brain.seen.isEmpty())
    }

    @Test
    fun `a routed command that fails steps aside before the model's first step`() {
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action" && o.optJSONObject("step")?.optString("by") == "valet")
                listOf(">>> open_app Nothing -> failed: no app called \"Nothing\" is installed") + screenLines(settings)
            else screenLines(settings)
        }, route = """Route: {"pattern": "open_app", "action": {"action": "open_app", "name": "Nothing"}, "checks": []}""")
        val brain = FakeBrain("""{"goal_met": false, "reason": "no such app", "action": "done"}""")
        var asked = 0
        TaskLoop(valet, brain, "prompt", Events(), beforeModel = { asked++; true }).run("open nothing")
        assertEquals(1, asked)
        assertEquals(1, brain.seen.size)
        // A fresh start envelope after stepping aside, so the model reads the new screen.
        assertEquals(2, valet.envelopes().count { it.getString("kind") == "start" && it.getString("by") == "model" })
    }

    @Test
    fun `the model's question goes to the person`() {
        val valet = FakeValet({ screenLines(settings) })
        val brain = FakeBrain(
            """{"goal_met": false, "reason": "", "action": "ask_user", "question": "Which network?"}""",
            """{"goal_met": false, "reason": "no", "action": "done"}""",
        )
        TaskLoop(valet, brain, "prompt", Events()).run("join wifi")
        assertTrue(brain.seen[1].contains("ask_user \"Which network?\" -> answer: the blue one"))
        assertEquals("ask_user", valet.envelopes()[1].getString("kind"))
    }

    @Test
    fun `a cloud brain sees stand-ins, and Valet gets the real name back`() {
        val chats = "App: WhatsApp\n[1] list\n[2] item \"Matthias Testerson\"\n[3] text field \"Search\""
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "action") listOf(">>> send_message -> ok") + screenLines(chats)
            else screenLines(chats)
        })
        val brain = FakeBrain(
            """{"goal_met": false, "reason": "", "action": "send_message", "name": "<PRIVATE_1>", "text": "hi"}""",
            """{"goal_met": true, "reason": "sent", "action": "done"}""",
            where = Brain.Where.CLAUDE,
        )
        val events = Events()
        TaskLoop(valet, brain, "prompt", events, redactor = Redactor(listOf("Matthias Testerson"))).run("text Matthias Testerson hi")
        assertFalse(brain.seen[0], brain.seen[0].contains("Matthias Testerson"))
        assertTrue(brain.seen[0].contains("<PRIVATE_1>"))
        val sent = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .first { it.optJSONObject("step")?.optString("kind") == "action" }
        assertEquals("Matthias Testerson", sent.getJSONArray("actions").getJSONObject(0).getString("name"))
        assertEquals(false, events.records[0].getBoolean("trainable"))
        assertEquals("claude", events.records[0].getJSONObject("brain").getString("where"))
    }

    @Test
    fun `an empty reply is asked again once`() {
        val valet = FakeValet({ screenLines(settings) })
        val brain = FakeBrain("", """{"goal_met": true, "reason": "on", "action": "done"}""")
        val events = Events()
        // An action's goal: a first-reply done to a question would be chat (ChatAnswer).
        assertEquals("done", TaskLoop(valet, brain, "prompt", events).run("open Display settings").endedBy)
        assertEquals(true, events.records.first { it.getString("type") == "step" }.getBoolean("retried_empty"))
    }

    // ----- calls and messages to a person (PRD tasks 6 and 7) -----

    private class FakePeople(override val tidyMessages: Boolean = true,
                             val whatsApp: com.matthias.valet.people.WhatsAppCalls.Check = com.matthias.valet.people.WhatsAppCalls.Check.Ready(42),
                             val line: PhoneCalls.Line = PhoneCalls.Line.Ready,
                             val sims: PhoneCalls.SimPlan = PhoneCalls.SimPlan.Phone,
                             var contacts: Boolean = true,
                             val setUp: Boolean? = true,
                             val chatRow: Long? = null,
                             val country: Boolean = true,
                             val found: List<com.matthias.valet.people.Contact> = listOf(com.matthias.valet.people.Contact("Mummy", "0800 000 4567", "Mobile"))) :
        com.matthias.valet.people.People {
        override val mayReadContacts get() = contacts
        override fun phoneLine() = line
        override fun callingSims() = sims
        val whatsAppAsked = mutableListOf<Pair<String, Boolean>>()
        override fun whatsAppSetUp() = setUp
        override fun whatsAppChatRow(contact: com.matthias.valet.people.Contact) = chatRow
        override fun whatsAppCall(contact: com.matthias.valet.people.Contact, video: Boolean): com.matthias.valet.people.WhatsAppCalls.Check {
            whatsAppAsked.add(contact.name to video)
            return whatsApp
        }
        override val links = com.matthias.valet.people.ContactLinks(object : com.matthias.valet.people.ContactLinks.Storage {
            var json: String? = null
            override fun read() = json
            override fun write(json: String) { this.json = json }
        })
        override fun search(name: String) = found.filter { it.name.split(" ").first().equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
        override fun international(number: String) = if (country) "234" + number.filter { it.isDigit() }.drop(1) else null
    }

    private val chat = "App: WhatsApp\n[1] text \"Mummy\"\n[2] text field \"Message\""

    /** Events that record, in order, the permission asks and the questions; [allow]: the person's answer on Android's dialog. */
    private class AskEvents(val people: FakePeople, val allow: Boolean) : TaskLoop.Events {
        val order = mutableListOf<String>()
        override fun askPerson(question: String): String { order.add("question: $question"); return "Mummy" }
        override fun askPermission(access: com.matthias.valet.people.NeededAccess): Boolean {
            order.add("permission: ${access.name}")
            if (allow) people.contacts = true
            return allow
        }
    }

    @Test
    fun `without contacts access, Android's own question comes first, then the relation question`() {
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) listOf(
                ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
                ">>> send_message \"Mummy\" \"I'm running late\" -> ok: sent in the chat \"Mummy\"; it shows in the chat",
            ) + screenLines(chat)
            else screenLines(settings)
        })
        val people = FakePeople(contacts = false)
        val events = AskEvents(people, allow = true)
        val outcome = TaskLoop(valet, FakeBrain(), "prompt", events, people = people).run("tell my mother I'm running late")
        // Allowed: the same task carries on, in the order permission, question, card.
        assertEquals(listOf("permission: Contacts", "question: Who is your mother in your contacts?"), events.order)
        assertEquals("pattern", outcome.endedBy)
        assertEquals("Mummy", people.links.get("mother")?.name)
    }

    @Test
    fun `Deny on Android's question ends plainly, before any question, and never points at settings`() {
        val people = FakePeople(contacts = false)
        val events = AskEvents(people, allow = false)
        val valet = FakeValet({ screenLines(settings) })
        val outcome = TaskLoop(valet, FakeBrain(), "prompt", events, people = people).run("call my mother")
        assertEquals(listOf("permission: Contacts"), events.order) // the relation question never came
        assertEquals("no_contacts_access", outcome.endedBy)
        assertEquals(com.matthias.valet.people.NeededAccess.Contacts.refused, outcome.message)
        assertFalse(outcome.message.contains("Settings"))
        assertTrue(actionsSent(valet).isEmpty())
    }

    @Test
    fun `a linked relation needs no contacts, so nothing is asked, except for a WhatsApp call`() {
        val people = FakePeople(contacts = false)
        people.links.set("mother", com.matthias.valet.people.Contact("Mum", "0800 000 4567"))
        assertFalse(com.matthias.valet.people.PersonResolver.needsContacts(com.matthias.valet.people.PersonRequest.parse("call my mother")!!, people.links))
        assertTrue(com.matthias.valet.people.PersonResolver.needsContacts(com.matthias.valet.people.PersonRequest.parse("call my mother on WhatsApp")!!, people.links))
        assertTrue(com.matthias.valet.people.PersonResolver.needsContacts(com.matthias.valet.people.PersonRequest.parse("call my sister")!!, people.links))
        assertTrue(com.matthias.valet.people.PersonResolver.needsContacts(com.matthias.valet.people.PersonRequest.parse("call Matthias")!!, people.links))
    }

    @Test
    fun `tell my mother I'm running late, asks who once, then WhatsApp's link and send_message, never the model`() {
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) listOf(
                ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
                ">>> send_message \"Mummy\" \"I'm running late\" -> ok: sent in the chat \"Mummy\"; it shows in the chat",
            ) + screenLines(chat)
            else screenLines(settings)
        })
        val asked = mutableListOf<String>()
        val events = object : TaskLoop.Events {
            val records = mutableListOf<JSONObject>()
            override fun record(line: JSONObject) { records.add(line) }
            override fun askPerson(question: String): String { asked.add(question); return "Mummy" }
        }
        val people = FakePeople()
        val outcome = TaskLoop(valet, FakeBrain(), "prompt", events, people = people).run("tell my mother I'm running late")
        assertEquals("pattern", outcome.endedBy)
        assertEquals("message_person", events.records.first { it.optString("type") == "step" }.getString("pattern"))
        assertEquals("Sent to Mummy on WhatsApp: \u201cI'm running late\u201d. It shows in the chat.", outcome.message)
        assertEquals(listOf("Who is your mother in your contacts?"), asked)
        assertEquals("Mummy", people.links.get("mother")?.name)
        // One trusted script, by Valet, asking on the phone: open the chat, then send_message.
        val step = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.single { it.has("actions") && it.getJSONArray("actions").length() > 0 }
        assertEquals("valet", step.getJSONObject("step").getString("by"))
        assertEquals("phone", step.getJSONObject("step").getString("ask"))
        val actions = step.getJSONArray("actions")
        assertEquals("whatsapp_chat", actions.getJSONObject(0).getString("name"))
        assertEquals("2348000004567", actions.getJSONObject(0).getString("number"))
        assertEquals("send_message", actions.getJSONObject(1).getString("action"))
        assertEquals("I'm running late", actions.getJSONObject(1).getString("text"))
        assertFalse(valet.sent.any { it.contains("\"route\"") || it.contains("\"skill\"") })
    }

    @Test
    fun `call my mother, the person's no means no call, and the model never takes over`() {
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) listOf(
                ">>> shortcut call \"Mummy\" 0800 000 4567 -> failed: not done: this calls Mummy (0800 000 4567), so the person must OK it first; the person said no on the phone",
            ) + screenLines(settings)
            else screenLines(settings)
        })
        val people = FakePeople().apply { links.set("mother", com.matthias.valet.people.Contact("Mummy", "0800 000 4567")) }
        val outcome = TaskLoop(valet, FakeBrain(), "prompt", Events(), people = people).run("call my mother")
        assertEquals("declined", outcome.endedBy)
        assertEquals("You said no. No call was made.", outcome.message)
        val call = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.single { it.has("actions") && it.getJSONArray("actions").length() > 0 }
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("call", call.getString("name"))
        assertEquals("Mummy", call.getString("contact"))
    }

    /** Runs [goal] for Mum (linked) against a Valet that answers the person task's script with [reply]; the sent requests too. */
    private fun personRun(goal: String, reply: List<String>, after: String = settings, people: FakePeople = FakePeople(),
                          verdict: String = "Loop: goal met", events: TaskLoop.Events = Events()): Pair<TaskLoop.Outcome, FakeValet> {
        val sent = mutableListOf<String>()
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            when {
                actions != null && actions.length() > 0 -> reply + screenLines(after)
                // The draft's cancel, a plain script: Valet clears the box.
                sent.lastOrNull()?.contains("\"cancel\":true") == true ->
                    listOf(">>> send_message \"Mum\" \"I'm running late\" -> ok: not sent, and the draft is cleared from the box in \"Mum\"") + screenLines(after)
                else -> screenLines(settings)
            }
        })
        people.links.set("mother", com.matthias.valet.people.Contact("Mum", "0800 000 4567"))
        val tracking = Hands { r ->
            sent.add(r)
            // The done check: Valet's verdict on the app in front.
            if (runCatching { JSONObject(r) }.getOrNull()?.optJSONObject("step")?.optString("kind") == "done") listOf(verdict) + screenLines(after)
            else valet.send(r)
        }
        return TaskLoop(tracking, FakeBrain(), "prompt", events, people = people).run(goal) to valet
    }

    private fun ending(o: TaskLoop.Outcome, doing: String) =
        com.matthias.valet.hands.Bubble.endingText(com.matthias.valet.hands.Bubble.statusOf(o.status), o.message, 1, doing)

    @Test
    fun `Don't call ends the run at once, and the bubble says no call was made`() {
        val (o, _) = personRun("call my mother", listOf(
            ">>> shortcut call \"Mum\" 0800 000 4567 -> failed: not done: this calls Mum (0800 000 4567), so the person must OK it first; the person said no on the phone"))
        assertEquals(TaskLoop.Outcome("declined", "You said no. No call was made.", 1), o)
        assertEquals("You said no. No call was made.", ending(o, "calling Mum"))
    }

    @Test
    fun `no answer on the call card ends the run too`() {
        val (o, _) = personRun("call my mother", listOf(
            ">>> shortcut call \"Mum\" 0800 000 4567 -> failed: not done: this calls Mum (0800 000 4567), so the person must OK it first"))
        assertEquals(TaskLoop.Outcome("held", "No answer on the card in time. No call was made.", 1), o)
    }

    @Test
    fun `Don't send ends the run, with the draft already taken back by Valet`() {
        val (o, valet) = personRun("tell my mother I'm running late", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> failed: not done: this would send \"I'm running late\" to the chat \"Mum\", " +
                "so the person must OK it first; the person said no on the phone; ok: not sent, and the draft is cleared from the box in \"Mum\""))
        assertEquals(TaskLoop.Outcome("declined", "You said no. Nothing was sent.", 1), o)
        assertFalse(valet.sent.any { it.contains("\"cancel\":true") }) // Valet cleared it itself on the no
    }

    @Test
    fun `no answer on the send card ends the run and clears the draft`() {
        val (o, valet) = personRun("tell my mother I'm running late", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> failed: not done: this would send \"I'm running late\" to the chat \"Mum\", so the person must OK it first"))
        assertEquals("held", o.endedBy)
        assertEquals("No answer on the card in time. Nothing was sent. The text is cleared from the box.", o.message)
        assertTrue(valet.sent.any { it.contains("\"cancel\":true") && it.contains("send_message") })
    }

    @Test
    fun `a request replaced on Valet's side ends the run with the reason`() {
        val (o, _) = personRun("call my mother", listOf(">>> (this request) -> failed: a request on the tools' debug link replaced this one"))
        assertEquals("failed", o.endedBy)
        assertEquals("A request on the tools' debug link replaced this one. No call was made.", o.message)
    }

    @Test
    fun `a message on a linked WhatsApp opens the chat by its link, with no ending first`() {
        // A Xiaomi tablet: WhatsApp linked to their phone, no rows of its own.
        val people = FakePeople(setUp = false, whatsApp = com.matthias.valet.people.WhatsAppCalls.Check.NotOnWhatsApp)
        val (o, valet) = personRun("tell my mother I'm running late", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> ${TaskLoop.HELD_BACK} the person hasn't answered"), people = people)
        assertEquals("held", o.endedBy)
        val chat = actionsSent(valet).flatMap { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.optString("name") == "whatsapp_chat" }
        assertTrue(chat.has("number"))
        assertFalse(chat.has("row"))
    }

    @Test
    fun `WhatsApp that isn't set up says so plainly`() {
        val welcome = "App: WhatsApp\n[1] text \"Welcome to WhatsApp\"\n[2] button \"Agree and continue\""
        val (o, _) = personRun("tell my mother I'm running late", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"I'm running late\" -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> failed: no chat called \"Mum\" here, and no search box to look for it"), after = welcome)
        assertEquals("whatsapp_not_set_up", o.endedBy)
        assertEquals("WhatsApp isn't set up on this phone yet. Open it and sign in first. Nothing was sent.", o.message)
    }

    // ----- calls in a named app -----

    private val whatsAppCall = "App: WhatsApp\n[1] text \"Mum\"\n[2] text \"WhatsApp voice call\"\n[3] button \"End call\""

    /** The one script's actions Valet was sent, or none. */
    private fun actionsSent(valet: FakeValet) = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONArray("actions") }
        .filter { it.length() > 0 }

    @Test
    fun `call my mother on WhatsApp, after the OK, starts WhatsApp's call and checks WhatsApp is in front`() {
        val people = FakePeople()
        val (o, valet) = personRun("call my mother on WhatsApp", listOf(">>> shortcut whatsapp_call \"Mum\" -> ok: calling Mum on WhatsApp"),
            after = whatsAppCall, people = people)
        assertEquals("pattern", o.endedBy)
        assertEquals("Calling Mum on WhatsApp.", o.message)
        assertEquals(listOf("Mum" to false), people.whatsAppAsked)
        val call = actionsSent(valet).single().getJSONObject(0)
        assertEquals("whatsapp_call", call.getString("name"))
        assertEquals(42L, call.getLong("row"))
        assertEquals("Mum", call.getString("contact"))
        assertEquals(false, call.getBoolean("video"))
        // The done check: a call seen, else WhatsApp in front, never the dialler.
        val check = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONObject("step")?.optJSONArray("checks") }
            .first { it.length() > 0 }.getJSONObject(0)
        assertEquals("call", check.getString("kind"))
        assertTrue(Regex(check.getString("expect")).containsMatchIn("com.whatsapp"))
        assertFalse(Regex(check.getString("expect")).containsMatchIn("com.google.android.dialer"))
        assertEquals("Calling Mum on WhatsApp", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `call a shared first name on WhatsApp asks which one through the answer box's choice, like every route`() {
        // A Xiaomi tablet: the which-one question must reach Tasks' askChoice (the box,
        // then speech and the mic), with its list, so "first" or "2" can answer it.
        val two = listOf(com.matthias.valet.people.Contact("Matthias Testerson", "0800 000 1111", "Mobile"),
            com.matthias.valet.people.Contact("Matthias Ember", "0800 002 2222", "Mobile"))
        val asked = mutableListOf<com.matthias.valet.people.PersonResolver.Choice>()
        val events = object : TaskLoop.Events {
            override fun record(line: JSONObject) {}
            override fun askPerson(question: String): String? = null
            override fun askChoice(choice: com.matthias.valet.people.PersonResolver.Choice): String? { asked.add(choice); return "2" }
        }
        val people = FakePeople(found = two)
        personRun("call Matthias on WhatsApp", listOf(">>> shortcut whatsapp_call \"Matthias Ember\" -> ok: calling Matthias Ember on WhatsApp"),
            whatsAppCall, people = people, events = events)
        assertEquals(1, asked.size)
        assertEquals(2, asked.single().choices.size)
        assertEquals(listOf("Matthias Ember" to false), people.whatsAppAsked)
    }

    @Test
    fun `a question is said and the mic opens only in a spoken task with spoken updates on and no screen reader`() {
        assertEquals(null, com.matthias.valet.voice.VoiceApproval.notAloud(spokenTask = true, silent = false, talkBack = false))
        assertEquals("a typed task", com.matthias.valet.voice.VoiceApproval.notAloud(false, false, false))
        // A Xiaomi tablet run: spoken updates off, so the box asked alone.
        assertEquals("spoken updates are off", com.matthias.valet.voice.VoiceApproval.notAloud(true, true, false))
        assertEquals("a screen reader is on", com.matthias.valet.voice.VoiceApproval.notAloud(true, false, true))
    }

    @Test
    fun `when you speak it speaks back, whatever spoken updates say`() {
        // A spoken request gets spoken questions, the mic and its ending.
        assertFalse(com.matthias.valet.voice.VoiceApproval.muted(silentSetting = true, spokenTask = true))
        assertTrue(com.matthias.valet.voice.VoiceApproval.muted(silentSetting = true, spokenTask = false))
        assertFalse(com.matthias.valet.voice.VoiceApproval.muted(silentSetting = false, spokenTask = false))
        // The tablet's run: spoken goal, spoken updates off. The question is now said and the mic opens.
        val silent = com.matthias.valet.voice.VoiceApproval.muted(silentSetting = true, spokenTask = true)
        assertEquals(null, com.matthias.valet.voice.VoiceApproval.notAloud(spokenTask = true, silent = silent, talkBack = false))
    }

    @Test
    fun `a WhatsApp video call says video, on the card's action and the ending`() {
        val people = FakePeople()
        val (o, valet) = personRun("video call mum on WhatsApp", listOf(">>> shortcut whatsapp_call \"Mum\" video -> ok: calling Mum on WhatsApp (video)"),
            after = whatsAppCall, people = people)
        assertEquals("Video calling Mum on WhatsApp.", o.message)
        assertEquals(listOf("Mum" to true), people.whatsAppAsked)
        assertEquals(true, actionsSent(valet).single().getJSONObject(0).getBoolean("video"))
    }

    @Test
    fun `Don't on the WhatsApp call card means no call`() {
        val (o, _) = personRun("WhatsApp call mum", listOf(
            ">>> shortcut whatsapp_call \"Mum\" -> failed: not done: this calls Mum on WhatsApp, so the person must OK it first; the person said no on the phone"))
        assertEquals(TaskLoop.Outcome("declined", "You said no. No call was made.", 1), o)
    }

    @Test
    fun `WhatsApp missing, Contacts not allowed, or Mum not on WhatsApp ends plainly, before the card and never by phone`() {
        val cases = listOf(
            com.matthias.valet.people.WhatsAppCalls.Check.NotInstalled to
                TaskLoop.Outcome("whatsapp_not_installed", "WhatsApp isn't installed on this phone. No call was made.", 0),
            com.matthias.valet.people.WhatsAppCalls.Check.NoContactsAccess to
                TaskLoop.Outcome("no_contacts_access", "Saidia can't access your contacts, so it can't find Mum in WhatsApp. No call was made.", 0),
            com.matthias.valet.people.WhatsAppCalls.Check.NotOnWhatsApp to
                TaskLoop.Outcome("not_on_whatsapp", "I couldn't find Mum (ending 4567) on WhatsApp, so no call was made.", 0))
        for ((check, expected) in cases) {
            val (o, valet) = personRun("call mum on WhatsApp", listOf(">>> should not run -> ok"), people = FakePeople(whatsApp = check))
            assertEquals(expected, o)
            assertTrue(actionsSent(valet).isEmpty()) // no card, no call of any kind
        }
    }

    @Test
    fun `a WhatsApp call with WhatsApp not set up ends at once, before any question`() {
        // A Xiaomi tablet: two which-one rounds and 53 s before not_on_whatsapp.
        val people = FakePeople(setUp = false)
        val (o, valet) = personRun("call mum on WhatsApp", listOf(">>> should not run -> ok"), people = people)
        // Or a linked device, as on a Xiaomi tablet: it has no rows of its own either.
        assertEquals(TaskLoop.Outcome(TaskLoop.WHATSAPP_NO_CALLS_HERE, TaskLoop.WHATSAPP_NOT_SET_UP, 0), o)
        assertTrue(o.message.contains("linked to another phone"))
        assertTrue(o.endedBy in TaskLoop.EXPLAINED)
        assertTrue(people.whatsAppAsked.isEmpty())
        assertTrue(actionsSent(valet).isEmpty())
        // Unknown (no contacts access yet, not installed): the usual path, which says those itself.
        val (unknown, _) = personRun("call mum on WhatsApp", listOf(">>> should not run -> ok"),
            people = FakePeople(setUp = null, whatsApp = com.matthias.valet.people.WhatsAppCalls.Check.NotInstalled))
        assertEquals("whatsapp_not_installed", unknown.endedBy)
    }

    @Test
    fun `WhatsApp's welcome screen after a WhatsApp call says it isn't set up`() {
        val welcome = "App: WhatsApp\n[1] text \"Welcome to WhatsApp\"\n[2] button \"Agree and continue\""
        val (o, _) = personRun("call mum on WhatsApp", listOf(">>> shortcut whatsapp_call \"Mum\" -> ok: calling Mum on WhatsApp"), after = welcome)
        assertEquals("whatsapp_not_set_up", o.endedBy)
        assertEquals("WhatsApp isn't set up on this phone yet. Open it and sign in first. No call was made.", o.message)
    }

    @Test
    fun `a call in an app Valet can't call with ends plainly, without asking who or calling`() {
        for ((goal, app) in listOf("call mum on Telegram" to "Telegram", "call my mother on Zoom" to "Zoom", "call mum on Signal" to "Signal",
            "call mum on Teams" to "Microsoft Teams")) {
            val people = FakePeople()
            val (o, valet) = personRun(goal, listOf(">>> should not run -> ok"), people = people)
            assertEquals(goal, TaskLoop.Outcome("call_app_unsupported",
                "Saidia can call by phone or on WhatsApp. It can't call on $app yet. Nothing was done.", 0), o)
            assertTrue(goal, actionsSent(valet).isEmpty())
            assertTrue(goal, people.whatsAppAsked.isEmpty())
            assertEquals("failed", o.status)
        }
        val (video, valet) = personRun("video call mum", listOf(">>> should not run -> ok"))
        assertEquals("Saidia can make video calls on WhatsApp only: say \u201cvideo call mum on WhatsApp\u201d. Nothing was done.", video.message)
        assertTrue(actionsSent(valet).isEmpty())
    }

    @Test
    fun `call my mother alone is still the phone call`() {
        val people = FakePeople()
        val (_, valet) = personRun("call my mother", listOf(
            ">>> shortcut call \"Mum\" 0800 000 4567 -> failed: not done: this calls Mum (0800 000 4567), so the person must OK it first"), people = people)
        assertEquals("call", actionsSent(valet).single().getJSONObject(0).getString("name"))
        assertTrue(people.whatsAppAsked.isEmpty())
    }

    // ----- phone calls that ring (the dialler, two SIMs, a device that can't call) -----

    private val sim2 = PhoneCalls.Sim("com.android.phone/.Telephony", "2", 1)
    private val work = PhoneCalls.Sim("com.android.phone/.Telephony", "1", 0, "Work")
    private val personal = PhoneCalls.Sim("com.android.phone/.Telephony", "2", 1, "Personal")

    @Test
    fun `a tablet that can't call says so before asking who, and nothing runs`() {
        val asked = mutableListOf<String>()
        val events = object : TaskLoop.Events {
            override fun askPerson(question: String): String? { asked.add(question); return null }
        }
        val valet = FakeValet({ screenLines(settings) })
        val o = TaskLoop(valet, FakeBrain(), "prompt", events, people = FakePeople(line = PhoneCalls.Line.NoPhone)).run("call my sister")
        assertEquals("no_phone", o.endedBy)
        assertEquals("This device can't make phone calls. No call was made. You can say \u201ccall my sister on WhatsApp\u201d instead.", o.message)
        assertTrue(asked.isEmpty())
        assertTrue(actionsSent(valet).isEmpty())
        // A WhatsApp call doesn't need a SIM.
        val (wa, _) = personRun("call my mother on WhatsApp", listOf(">>> shortcut whatsapp_call \"Mum\" -> ok: calling Mum on WhatsApp"),
            people = FakePeople(line = PhoneCalls.Line.NoSim))
        assertEquals("pattern", wa.endedBy)
    }

    @Test
    fun `with two SIMs and no default, the card's script offers both SIMs by their names`() {
        val (_, valet) = personRun("call my mother", listOf(
            ">>> shortcut call \"Mum\" 0800 000 4567 -> failed: not done: this calls Mum (0800 000 4567), so the person must OK it first; the person said no on the phone"),
            people = FakePeople(sims = PhoneCalls.SimPlan.Ask(listOf(work, personal))))
        val call = actionsSent(valet).single().getJSONObject(0)
        assertFalse(call.has("sim"))
        assertFalse(call.has("preferred"))
        assertEquals(listOf(work, personal), (0 until 2).map { PhoneCalls.Sim.fromJson(call.getJSONArray("sims").getJSONObject(it)) })
    }

    @Test
    fun `the SIM picked on the card is named in the ending, shown and spoken`() {
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 from SIM 2 (Personal) -> ${PhoneCalls.calling("Mum", personal)}"),
            people = FakePeople(sims = PhoneCalls.SimPlan.Ask(listOf(work, personal))))
        assertEquals("Calling Mum (0800 000 4567) from SIM 2 (Personal).", o.message)
        assertEquals("Calling Mum from SIM 2", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `with one SIM, the call goes with no SIM and the ending names none`() {
        val (o, valet) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.calling("Mum", null)}"),
            people = FakePeople())
        val call = actionsSent(valet).single().getJSONObject(0)
        assertFalse(call.has("sim"))
        assertFalse(call.has("sims"))
        assertEquals("Calling Mum (0800 000 4567).", o.message)
        assertEquals("Calling Mum", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `SIMs read only after the card leave the asking to the phone`() {
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.callingPhonePicks("Mum")}"))
        assertEquals("Calling Mum (0800 000 4567). Your phone asks which SIM: pick one on the screen.", o.message)
        assertEquals("Calling Mum", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `the phone's default SIM goes with the call, and the ending names it`() {
        val (o, valet) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 from SIM 1 (Work) -> ok: calling Mum from SIM 1 (Work)"),
            people = FakePeople(sims = PhoneCalls.SimPlan.Use(work)))
        assertEquals(work, PhoneCalls.Sim.fromJson(actionsSent(valet).single().getJSONObject(0).getJSONObject("sim")))
        assertEquals("Calling Mum (0800 000 4567) from SIM 1 (Work).", o.message)
        assertEquals("Calling Mum from SIM 1", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
        // A SIM with no name of its own goes by its slot.
        val (o2, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 from SIM 2 -> ok: calling Mum from SIM 2"),
            people = FakePeople(sims = PhoneCalls.SimPlan.Use(sim2)))
        assertEquals("Calling Mum (0800 000 4567) from SIM 2.", o2.message)
    }

    @Test
    fun `only the dialler open says to tap Call, shown and spoken, never "Calling"`() {
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.dialler("Mum")}"))
        assertEquals("pattern", o.endedBy)
        assertEquals("The dialler is open with Mum's number (0800 000 4567). Tap the green Call button.", o.message)
        assertEquals("Tap the green Call button", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `a SIM taken out since the card ends plainly`() {
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.simGone(sim2)}"))
        assertEquals(TaskLoop.Outcome("failed", "SIM 2 isn't in the phone any more. No call was made.", 1), o)
    }

    @Test
    fun `a call's done check is the call check, which a call hung up at once passes`() {
        val (o, valet) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.calling("Mum", null)}"))
        assertEquals("pattern", o.endedBy)
        val check = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONObject("step")?.optJSONArray("checks") }
            .first { it.length() > 0 }.getJSONObject(0)
        assertEquals("call", check.getString("kind"))
    }

    @Test
    fun `a call Saidia couldn't confirm ends in plain words, never the check's text`() {
        // A Xiaomi tablet: "Not done: ok: calling …; not done: "…" isn't true yet" was shown.
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.calling("Mum", null)}"),
            verdict = "Loop: not done: \"the call was placed, or the dialler is open\" isn't true yet")
        assertEquals("failed", o.endedBy)
        assertEquals("I started the call to Mum, but couldn't tell if it went through. Your recent calls will show it.", o.message)
        assertFalse(o.message.contains("not done", ignoreCase = true))
        assertFalse(o.message.contains("\""))
    }

    @Test
    fun `the dialler left for the person keeps its tap-Call line when the check can't see it any more`() {
        // A Redmi: Android didn't show the call in time, the person called and hung up,
        // and the ending read the check's text aloud.
        val (o, _) = personRun("call my mother", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ${PhoneCalls.notStarted("Mum")}"),
            verdict = "Loop: not done: \"the call was placed, or the dialler is open\" isn't true yet")
        assertEquals("pattern", o.endedBy)
        assertFalse(o.message.contains("isn't true yet"))
        assertFalse(o.message.contains("I started the call"))
        assertEquals("Tap the green Call button", com.matthias.valet.voice.VoiceLines.forOutcome(o.endedBy, o.action))
    }

    @Test
    fun `a failure with a check's or screen's wording becomes a plain line`() {
        assertEquals("I couldn't send it to Matthias on WhatsApp. Nothing was sent.",
            TaskLoop.personFailure("failed: no chat called \"Matthias\" here, and no search box to look for it", null, calling = false, inWhatsApp = false, name = "Matthias"))
        assertEquals("I couldn't start the WhatsApp call to Matthias. No call was made.",
            TaskLoop.personFailure("failed: Android refused it: Permission Denial: starting Intent", null, calling = true, inWhatsApp = true, name = "Matthias"))
        assertEquals("This device can't make phone calls. No call was made.",
            TaskLoop.personFailure(PhoneCalls.CANT_CALL, null, calling = true, inWhatsApp = false, name = "Matthias"))
        assertEquals("I couldn't call Matthias. No call was made.",
            TaskLoop.personFailure("failed: no result", null, calling = true, inWhatsApp = false, name = "Matthias"))
    }

    @Test
    fun `a first message to someone WhatsApp's contacts don't have becomes a text, filled in, before WhatsApp opens`() {
        val people = FakePeople(whatsApp = com.matthias.valet.people.WhatsAppCalls.Check.NotOnWhatsApp)
        val (o, valet) = personRun("tell my mother I'm running late", listOf(">>> shortcut sms -> ok"), after = messages, people = people)
        assertEquals("pattern", o.endedBy)
        assertEquals("I couldn't find Mum (ending 4567) on WhatsApp, so I wrote it as a text. " +
            "Your text to Mum is ready in your messages app: \u201cI'm running late\u201d. Tap Send when you're ready.", o.message)
        assertFalse(valet.sent.any { it.contains("whatsapp_chat") })
        val sms = actionsSent(valet).single().getJSONObject(0)
        assertEquals("sms", sms.getString("name"))
        assertEquals("0800 000 4567", sms.getString("number"))
        assertEquals("I'm running late", sms.getString("text"))
        assertEquals("Mum isn't on WhatsApp here, so I've written a text. Tap Send when you're ready",
            com.matthias.valet.voice.VoiceLines.forAction(o.action!!))
    }

    @Test
    fun `by SMS, the messages app opens with the text filled in, and nothing goes to WhatsApp`() {
        val (o, valet) = personRun("text my mother by SMS: I'm running late", listOf(">>> shortcut sms -> ok"), after = messages)
        assertEquals(TaskLoop.Outcome("pattern",
            "Your text to Mum is ready in your messages app: \u201cI'm running late\u201d. Tap Send when you're ready.", 1, o.action), o)
        assertFalse(valet.sent.any { it.contains("whatsapp") })
        assertEquals("I've written it. Tap Send when you're ready", com.matthias.valet.voice.VoiceLines.forAction(o.action!!))
        assertTrue(o.checked)
        // No messages app (a Wi-Fi-only tablet): said plainly, nothing sent.
        val (none, _) = personRun("SMS my mother I'm running late", listOf(">>> shortcut sms -> failed: no messages app on this phone"))
        assertEquals(TaskLoop.Outcome(TaskLoop.NO_SMS_APP, "This device can't send texts, so nothing was sent.", 1), none)
        assertTrue(none.endedBy in TaskLoop.EXPLAINED)
        // No WhatsApp on the phone: a text instead.
        val (noApp, v2) = personRun("tell my mother I'm running late", listOf(">>> shortcut sms -> ok"), after = messages,
            people = FakePeople(whatsApp = com.matthias.valet.people.WhatsAppCalls.Check.NotInstalled))
        assertTrue(noApp.message.startsWith("WhatsApp isn't on this phone, so I wrote it as a text. Your text to Mum"))
        assertEquals("sms", actionsSent(v2).single().getJSONObject(0).getString("name"))
    }

    /** Google Messages with the text in its box, as Saidia reads it. */
    private val messages = "App: Messages\n[1] text \"Mum\"\n[2] text \"0800 000 4567\"\n" +
        "[3] text field \"Text message\" (contains \"I'm running late\", focused)\n[4] button \"Send SMS\""

    @Test
    fun `a text whose box Saidia can't see filled in ends as not checked, and the run notes what was on screen`() {
        // A Redmi: Messages opened, but Saidia's look showed no box with the text.
        val empty = "App: Messages\n[1] text \"Mum\"\n[2] text \"0800 000 4567\"\n[3] text field \"Text message\" (empty)"
        val events = Events()
        val (o, valet) = personRun("text my mother by SMS: I'm running late", listOf(">>> shortcut sms -> ok"), after = empty, events = events)
        assertEquals(TaskLoop.Outcome(TaskLoop.UNCHECKED,
            "I opened your messages app with a text to Mum, but couldn't see it filled in. Check it before you tap Send.", 1, o.action), o)
        assertFalse(o.checked)
        assertEquals("sms", actionsSent(valet).single().getJSONObject(0).getString("name"))
        val note = events.records.single { it.has("sms_filled_in") }
        assertFalse(note.getBoolean("sms_filled_in"))
        // Saidia's last look (here the fake's next screen), element by element.
        assertTrue(note.getJSONArray("sms_screen").length() > 0)
        // Elements for the log: kind and label, every digit as #.
        assertEquals(listOf("text \"Mum\"", "text \"#### ### ####\"", "text field \"Text message\" (empty)"),
            SmsCheck.elements("App: Messages\n" + empty.substringAfter("\n")))
    }

    @Test
    fun `the compose box counts as filled in only when a text field contains the start of the text`() {
        assertTrue(SmsCheck.filledIn(messages, "I'm running late"))
        assertTrue(SmsCheck.filledIn("[3] text field \"Message\" (contains \"I'm running late and the trains are slow, so ...\")",
            "I'm running late and the trains are slow, so please start without me"))
        assertFalse(SmsCheck.filledIn("[1] text \"I'm running late\"\n[2] text field \"Text message\" (empty)", "I'm running late"))
        assertFalse(SmsCheck.filledIn(null, "I'm running late"))
        assertFalse(SmsCheck.filledIn(messages, "See you at six"))
    }

    @Test
    fun `WhatsApp's contact picker instead of the chat ends plainly, with only the last four digits`() {
        // A Xiaomi tablet: the link opened WhatsApp's picker, and the send looked for the chat on it.
        val picker = "App: WhatsApp\n[1] text \"Send to\u2026\"\n[2] button \"Search\""
        val (o, _) = personRun("tell my mother I'm running late", listOf(">>> shortcut whatsapp_chat -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> failed: no chat called \"Mum\" here, and no search box to look for it"), after = picker)
        assertEquals(TaskLoop.WHATSAPP_NO_CHAT, o.endedBy)
        // Never "they aren't on WhatsApp": they may be, and the picker can come up all the same.
        assertEquals("WhatsApp didn't open a chat with Mum (ending 4567). Nothing was sent.", o.message)
        assertFalse(o.message.contains("0800"))
    }

    @Test
    fun `WhatsApp's own Message row opens the chat, and no country is needed then`() {
        val people = FakePeople(chatRow = 77L, country = false)
        val (o, valet) = personRun("tell my mother I'm running late", listOf(">>> shortcut whatsapp_chat row 77 -> ok: opened by WhatsApp's contact row",
            ">>> send_message \"Mum\" \"I'm running late\" -> ok: sent in the chat \"Mum\"; it shows in the chat"), people = people)
        assertEquals("pattern", o.endedBy)
        val acts = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONArray("actions") }
            .flatMap { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val chat = acts.first { it.optString("name") == "whatsapp_chat" }
        assertEquals(77L, chat.getLong("row"))
        assertFalse(chat.has("number"))
        // The send still knows the number, for a chat WhatsApp titles with it.
        assertEquals("08000004567", acts.first { it.optString("action") == "send_message" }.getString("number"))
    }

    @Test
    fun `a Message row found means WhatsApp has them, whatever the call rows say`() {
        val people = FakePeople(chatRow = 77L, whatsApp = com.matthias.valet.people.WhatsAppCalls.Check.NotOnWhatsApp)
        val (o, _) = personRun("tell my mother I'm running late", listOf(">>> shortcut whatsapp_chat row 77 -> ok: opened by WhatsApp's contact row",
            ">>> send_message \"Mum\" \"I'm running late\" -> ok: sent in the chat \"Mum\"; it shows in the chat"), people = people)
        assertEquals("pattern", o.endedBy)
    }

    @Test
    fun `WhatsApp saying the number is invalid ends as not on WhatsApp`() {
        val dialog = "App: WhatsApp\n[1] text \"The phone number +234 800 000 4567 shared via url is invalid.\"\n[2] button \"OK\""
        val (o, _) = personRun("tell my mother I'm running late", listOf(">>> shortcut whatsapp_chat -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> failed: no chat called \"Mum\" here, and no search box to look for it"), after = dialog)
        assertEquals(TaskLoop.Outcome("not_on_whatsapp", "Mum (ending 4567) doesn't seem to be on WhatsApp with that number. Nothing was sent.", 1), o)
    }

    @Test
    fun `the send carries the number the link used, so a chat titled with it counts`() {
        val (o, valet) = personRun("tell my mother I'm running late", listOf(">>> shortcut whatsapp_chat -> ok",
            ">>> send_message \"Mum\" \"I'm running late\" -> ok: sent in the chat \"Mum\"; it shows in the chat"))
        assertEquals("pattern", o.endedBy)
        val send = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull()?.optJSONArray("actions") }
            .flatMap { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.optString("action") == "send_message" }
        assertEquals("2348000004567", send.getString("number"))
        assertEquals("2348000004567", (com.matthias.valet.hands.ActionParser.parse(send.toString()) as com.matthias.valet.hands.Action.SendMessage).number)
    }

    // ----- tidy my messages -----

    @Test
    fun `with Tidy my messages off, the words go as said`() {
        val (_, valet) = personRun("tell mum to call me", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"call me\" -> ok",
            ">>> send_message \"Mum\" \"call me\" -> failed: not done: so the person must OK it first; the person said no on the phone"),
            people = FakePeople(tidyMessages = false))
        val actions = actionsSent(valet).single()
        assertEquals("call me", actions.getJSONObject(0).getString("text"))
        assertEquals("call me", actions.getJSONObject(1).getString("text"))
    }

    @Test
    fun `with Tidy my messages on, the message is tidied`() {
        val (_, valet) = personRun("tell mum to call me", listOf(
            ">>> shortcut whatsapp_chat 2348000004567 \"Please call me\" -> ok",
            ">>> send_message \"Mum\" \"Please call me\" -> failed: not done: so the person must OK it first; the person said no on the phone"))
        assertEquals("Please call me", actionsSent(valet).single().getJSONObject(1).getString("text"))
    }

    @Test
    fun `a contact that can't be found ends the task with nothing done`() {
        val valet = FakeValet({ screenLines(settings) })
        val outcome = TaskLoop(valet, FakeBrain(), "prompt", Events(), people = FakePeople()).run("text Gift I'm on my way")
        assertEquals("no_contact", outcome.endedBy)
        assertTrue(valet.sent.none { (runCatching { JSONObject(it) }.getOrNull()?.optJSONArray("actions")?.length() ?: 0) > 0 })
    }

    // ----- see it and stop it (PRD stage 1) -----

    /** A brain that runs [during] while it "thinks" about step [at] (1-based): the person's tap mid-step. */
    private class ThinkingBrain(private val at: Int, private val during: () -> Unit, vararg replies: String) : Brain {
        val replies = replies.toMutableList()
        val seen = mutableListOf<String>()
        override val label = "fake"
        override val where = Brain.Where.OWN_SERVER
        override fun ask(system: String, user: String, schema: JSONObject): Reply {
            seen.add(user)
            if (seen.size == at) during()
            return Reply(replies.removeAt(0), 0.1)
        }
    }

    @Test
    fun `Stop while the brain thinks ends the run before its action is sent`() {
        val valet = FakeValet({ screenLines(settings) })
        lateinit var loop: TaskLoop
        val brain = ThinkingBrain(1, { loop.stop() }, """{"goal_met": false, "reason": "", "action": "tap", "element": 3}""")
        val events = Events()
        loop = TaskLoop(valet, brain, "prompt", events)
        val outcome = loop.run("turn on Wi-Fi")
        assertEquals("stopped", outcome.endedBy)
        assertEquals("stopped", outcome.status)
        assertTrue(valet.envelopes().none { it.getString("kind") == "action" })
        assertEquals("end", events.records.last().getString("type"))
    }

    @Test
    fun `Stop after a skill's handover isn't undone by the handover's new start`() {
        // The handover sends a start envelope, which clears Valet's own Stop flag; the loop's must hold.
        lateinit var loop: TaskLoop
        val valet = FakeValet({ o ->
            if (o?.optJSONObject("step")?.optString("kind") == "start" && o.optJSONObject("step")?.optString("by") == "valet") loop.stop()
            screenLines(settings)
        }, skill = listOf("Skill: start {\"id\": \"wifi\"}", ">>> tap [3] -> failed: gone", "Skill: handover {\"why\": \"gone\"}"))
        val brain = FakeBrain("""{"goal_met": false, "reason": "", "action": "tap", "element": 3}""")
        loop = TaskLoop(valet, brain, "prompt", Events())
        assertEquals("stopped", loop.run("turn on Wi-Fi").endedBy)
        assertTrue(brain.seen.isEmpty())
    }

    @Test
    fun `Take over sets the reply aside, and on hand back the screen is read again`() {
        var screensRead = 0
        val display = "App: Settings\n[1] item \"Brightness\""
        val valet = FakeValet({ o ->
            if (o == null) { screensRead++; screenLines(if (screensRead >= 1) display else settings) } // a plain look: the person moved
            else screenLines(settings)
        })
        lateinit var loop: TaskLoop
        val brain = ThinkingBrain(1, {
            loop.pause()
            Thread { Thread.sleep(50); loop.resume() }.start()
        }, """{"goal_met": false, "reason": "", "action": "tap", "element": 3}""",
            """{"goal_met": true, "reason": "fine", "action": "done"}""")
        val events = Events()
        loop = TaskLoop(valet, brain, "prompt", events)
        val outcome = loop.run("turn on Wi-Fi")
        assertEquals("done", outcome.endedBy)
        // The first reply (tap [3]) never reached Valet.
        assertTrue(valet.envelopes().none { it.getString("kind") == "action" })
        // The model was asked again, on the screen the person handed back, and told why.
        assertTrue(brain.seen[1], brain.seen[1].contains("Brightness"))
        assertTrue(brain.seen[1].contains(TaskLoop.HANDED_BACK_NOTE))
        assertEquals("Step 1 of 15", brain.seen[1].lines()[1])
        val notes = events.records.filter { it.getString("type") == "note" }.map { it.getString("text") }
        assertTrue(notes.toString(), notes.any { it.startsWith("the person took over during step 1") })
        assertTrue(notes.toString(), notes.any { it.startsWith("the person handed back") })
    }

    @Test
    fun `Stop while the person has the phone ends the run`() {
        val valet = FakeValet({ screenLines(settings) })
        lateinit var loop: TaskLoop
        val brain = ThinkingBrain(1, {
            loop.pause()
            Thread { Thread.sleep(50); loop.stop() }.start()
        }, """{"goal_met": false, "reason": "", "action": "tap", "element": 3}""")
        loop = TaskLoop(valet, brain, "prompt", Events())
        assertEquals("stopped", loop.run("x").endedBy)
    }

    @Test
    fun `each step is reported for the bubble, thinking first`() {
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) listOf(">>> tap [3] -> ok") + screenLines(wifiOn) else screenLines(settings)
        })
        val brain = FakeBrain(
            """{"goal_met": false, "reason": "", "action": "tap", "element": 3}""",
            """{"goal_met": true, "reason": "on", "action": "done"}""",
        )
        val seen = mutableListOf<Pair<Int, String?>>()
        val events = object : TaskLoop.Events {
            override fun askPerson(question: String): String? = null
            override fun progress(step: Int, doing: String?) { seen.add(step to doing) }
        }
        TaskLoop(valet, brain, "prompt", events).run("turn on Wi-Fi")
        assertEquals(listOf(1 to "checking Saidia's skills", 1 to null, 1 to "tapping \"Wi-Fi\"", 2 to null), seen)
    }

    @Test
    fun `every run's end line says how it ended, how long it took and with which brain`() {
        val valet = FakeValet({ screenLines(settings) })
        val events = Events()
        TaskLoop(valet, FakeBrain("""{"goal_met": false, "reason": "can't", "action": "done"}"""), "prompt", events).run("x")
        val end = events.records.last()
        assertEquals("end", end.getString("type"))
        assertEquals("gave_up", end.getString("ended_by"))
        assertEquals("failed", end.getString("status"))
        assertEquals("fake", end.getString("model"))
        assertTrue(end.getDouble("seconds") >= 0.0)
        assertEquals(1, end.getInt("steps"))
    }

    @Test
    fun `every way a run ends is done, stopped or failed`() {
        fun status(by: String) = TaskLoop.Outcome(by, "", 0).status
        listOf("done", "pattern", "skill", "check_success").forEach { assertEquals(it, "done", status(it)) }
        assertEquals("stopped", status("stopped"))
        listOf("gave_up", "held", "loop_stop", "step_limit", "false_done", "valet_silent", "brain_offline", "error", "taken_over")
            .forEach { assertEquals(it, "failed", status(it)) }
    }

    @Test
    fun `the answer to Did that work is a feedback line`() {
        val line = TaskLoop.feedbackRecord(false, time = "2026-12-24T10:00:00")
        assertEquals("feedback", line.getString("type"))
        assertEquals(false, line.getBoolean("worked"))
        assertEquals("Did that work?", line.getString("question"))
    }

    @Test
    fun `a settings search that finds nothing tries the setting's other names`() {
        val asked = mutableListOf<String>()
        val valet = FakeValet({ screenLines(settings) }, skillFor = { goal ->
            asked.add(goal)
            val start = "Skill: start {\"id\": \"settings_search\"}"
            if ("sleep" in goal) listOf(start, ">>> type [18] \"sleep\" -> ok", "Skill: done")
            else listOf(start, ">>> type [18] -> ok", "Skill: handover {\"why\": \"every step ran, but results for the search show isn't true yet\"}")
        })
        val brain = FakeBrain()
        val events = Events()
        val o = TaskLoop(valet, brain, "prompt", events).run("Find the screen timeout setting")
        assertEquals("skill", o.endedBy)
        assertEquals("Found it as \u201cSleep\u201d.", o.message)
        assertEquals(listOf("Find the screen timeout setting", "Find the sleep setting"), asked)
        assertTrue(brain.seen.isEmpty())
        assertEquals("Find the sleep setting", events.records.last { it.optString("type") == "step" }.optString("skill_asked"))
    }

    @Test
    fun `after three other names the model takes over, and other skills never retry`() {
        val asked = mutableListOf<String>()
        val fail = { id: String -> listOf("Skill: start {\"id\": \"$id\"}", "Skill: handover {\"why\": \"nothing found\"}") }
        val brain = FakeBrain("""{"goal_met": true, "reason": "found", "action": "done"}""")
        TaskLoop(FakeValet({ screenLines(settings) }, skillFor = { asked.add(it); fail("settings_search") }), brain, "prompt", Events())
            .run("Find the screen timeout setting")
        assertEquals(1 + TaskLoop.MAX_OTHER_NAMES, asked.size)
        assertEquals(1, brain.seen.size)

        asked.clear()
        TaskLoop(FakeValet({ screenLines(settings) }, skillFor = { asked.add(it); fail("wifi") }),
            FakeBrain("""{"goal_met": true, "reason": "on", "action": "done"}"""), "prompt", Events()).run("turn on dark mode")
        assertEquals(1, asked.size)
    }

    @Test
    fun `a settings search whose step ran too early tries the same words once before other names`() {
        val asked = mutableListOf<String>()
        val start = "Skill: start {\"id\": \"settings_search\"}"
        val valet = FakeValet({ screenLines(settings) }, skillFor = { goal ->
            asked.add(goal)
            if (asked.size == 1) listOf(start, "Skill: handover {\"why\": \"after step 2 of 3 (tap), the screen didn't show what it should\"}")
            else listOf(start, ">>> type [18] \"screen timeout\" -> ok", "Skill: done")
        })
        val o = TaskLoop(valet, FakeBrain(), "prompt", Events()).run("Find the screen timeout setting")
        assertEquals("skill", o.endedBy)
        assertEquals("Done.", o.message)
        assertEquals(listOf("Find the screen timeout setting", "Find the screen timeout setting"), asked)
    }

    /** Answers every question with [answer], and keeps the questions and records. */
    private class Answering(val answer: String?) : TaskLoop.Events {
        val asked = mutableListOf<String>()
        val records = mutableListOf<JSONObject>()
        override fun record(line: JSONObject) { records.add(line) }
        override fun askPerson(question: String): String? { asked.add(question); return answer }
    }

    @Test
    fun `Fias call Mum, misheard in front, is the call to Mum, with its card, never the model`() {
        val events = Answering(null)
        val (o, valet) = personRun("Fias call Mum", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ok: calling Mum"), events = events)
        assertEquals("pattern", o.endedBy)
        assertEquals(1, actionsSent(valet).size) // one call, through its card
        assertTrue(events.asked.isEmpty())
        assertEquals("person", events.records.single { it.optString("type") == "route" }.getString("to"))
    }

    @Test
    fun `Oracle mum asks Did you say call Mum, and only a yes goes on to the call's card`() {
        val yes = Answering("yes")
        val (o, valet) = personRun("Oracle mum", listOf(">>> shortcut call \"Mum\" 0800 000 4567 -> ok: calling Mum"), events = yes)
        assertEquals(listOf("Did you say \u201ccall Mum\u201d?"), yes.asked)
        assertEquals("pattern", o.endedBy)
        assertEquals(1, actionsSent(valet).size)

        val no = Answering("no")
        val (n, nv) = personRun("Oracle mum", listOf(">>> should not run -> ok"), events = no)
        assertEquals(TaskLoop.Outcome("declined", "Okay, I didn't do anything.", 0), n)
        assertTrue(actionsSent(nv).isEmpty())

        val silent = Answering(null)
        val (s, sv) = personRun("Oracle mum", listOf(">>> should not run -> ok"), events = silent)
        assertEquals("no_answer", s.endedBy)
        assertTrue(actionsSent(sv).isEmpty())
    }

    @Test
    fun `a goal for the model says so in its route record`() {
        val events = Answering(null)
        TaskLoop(FakeValet({ screenLines(settings) }), FakeBrain("""{"goal_met": true, "reason": "ok", "action": "done"}"""),
            "prompt", events, stepLimit = 1).run("Turn on Wi-Fi")
        assertEquals("model", events.records.single { it.optString("type") == "route" }.getString("to"))
    }

    /** An inbox of made-up test mail, scrolled down: it can go back up. */
    private val inbox = "App: Gmail\n[1] list (scrollable: up, down)\n[2] text \"Sender 12 \u00b7 Subject 12\"\n[3] text \"Sender 13 \u00b7 Subject 13\""
    private val scrollUp = """{"goal_met": false, "reason": "the latest is above", "action": "scroll", "direction": "up", "element": 1}"""

    private fun inboxRun(toTopResult: String, vararg replies: String): Triple<TaskLoop.Outcome, List<String>, FakeBrain> {
        val ran = mutableListOf<String>()
        val valet = FakeValet({ o ->
            val a = o?.optJSONArray("actions")?.optJSONObject(0)
            if (a != null) { ran.add(a.getString("action")); listOf(">>> ${a.getString("action")} -> $toTopResult") + screenLines(inbox) }
            else screenLines(inbox)
        })
        val brain = FakeBrain(*replies)
        val o = TaskLoop(valet, brain, "prompt", Answering(null), stepLimit = 3).run("Open Gmail and read me the subject of my latest email")
        return Triple(o, ran, brain)
    }

    @Test
    fun `for the latest email, the model's scroll up goes all the way to the top, confirmed`() {
        val (o, ran, _) = inboxRun("ok", scrollUp, """{"goal_met": true, "reason": "Subject 1", "action": "done"}""")
        assertEquals(listOf("scroll_to_top"), ran)
        assertEquals("done", o.endedBy)
    }

    @Test
    fun `when the top can't be confirmed, nothing is read and the model isn't asked again`() {
        val (o, ran, brain) = inboxRun(com.matthias.valet.hands.ScrollTop.NOT_CONFIRMED, scrollUp, """{"goal_met": true, "reason": "a guess", "action": "done"}""")
        assertEquals(listOf("scroll_to_top"), ran)
        assertEquals(TaskLoop.Outcome(TaskLoop.NOT_AT_TOP, "I couldn't get to the top of the list, so I didn't read anything from it.", 1), o)
        assertEquals(1, brain.seen.size)
    }

    /** "Wake me at 6:30" on a Xiaomi Clock: the alarm route runs; its check sees the alarm only on look [seenAt] (0: never). */
    private fun alarmRun(seenAt: Int): Triple<TaskLoop.Outcome, Int, FakeBrain> {
        var looks = 0
        val clock = "App: Clock\n[1] item \"06:30, Once\"\n[2] switch (on)"
        val valet = FakeValet({ o ->
            when {
                o?.optJSONObject("step")?.optString("kind") == "done" -> {
                    looks++
                    listOf(if (looks == seenAt) "Loop: goal met" else "Loop: not done: \"an alarm is set for 06:30\" isn't true yet") + screenLines(clock)
                }
                (o?.optJSONArray("actions")?.length() ?: 0) > 0 -> listOf(">>> shortcut set_alarm 06:30 -> ok") + screenLines(clock)
                else -> screenLines(clock)
            }
        }, route = """Route: {"pattern": "alarm", "action": {"action": "shortcut", "name": "set_alarm", "hour": 6, "minute": 30},
            "checks": [{"kind": "alarm", "at": "06:30", "says": "an alarm is set for 06:30"}]}""".replace("\n", " "))
        val brain = FakeBrain("""{"goal_met": false, "reason": "x", "action": "tap", "element": 2}""")
        val o = TaskLoop(valet, brain, "prompt", Answering(null), pause = {}).run("Wake me at 6:30")
        return Triple(o, looks, brain)
    }

    private fun nextAlarmRun(early: Boolean, shows: Boolean = true): Pair<TaskLoop.Outcome, FakeValet> {
        val valet = FakeValet({ o ->
            when {
                o?.has("query") == true -> listOf("Data: next_alarm=2026-12-26 17:50", "Data: next_alarm_early=${if (early) "yes" else "no"}")
                (o?.optJSONArray("actions")?.length() ?: 0) > 0 -> listOf(">>> shortcut clock show_alarms -> " + if (shows) "ok" else "failed: no clock app")
                else -> screenLines(settings)
            }
        })
        return TaskLoop(valet, FakeBrain(), "prompt", Answering(null), pause = {}).run("When is my next alarm") to valet
    }

    @Test
    fun `where Android's next alarm is early no time is said and the alarm list opens`() {
        // Xiaomi's Clock, a Xiaomi tablet: 18:50 set, Android's next alarm 17:50.
        val (o, valet) = nextAlarmRun(early = true)
        assertEquals("pattern", o.endedBy)
        assertEquals(TaskLoop.ALARMS_SHOWN, o.message)
        assertTrue(valet.sent.any { it.contains("show_alarms") })
        assertFalse(o.message.contains("17:50") || o.message.contains("5:50"))
        val (failed, _) = nextAlarmRun(early = true, shows = false)
        assertEquals(TaskLoop.ALARMS_NOT_SHOWN, failed.answer)
    }

    @Test
    fun `elsewhere the next alarm's time is said, and nothing opens`() {
        val (o, valet) = nextAlarmRun(early = false)
        assertEquals("answer", o.endedBy)
        assertTrue(o.answer!!, o.answer!!.contains("17:50"))
        assertFalse(valet.sent.any { it.contains("show_alarms") })
    }

    @Test
    fun `an alarm set but not seen by its check ends honestly, after one more look, and the model never gets the Clock`() {
        val (o, looks, brain) = alarmRun(seenAt = 0)
        assertEquals(TaskLoop.Outcome(TaskLoop.UNCHECKED, "I set an alarm for 06:30, but couldn't check it. Have a look in your Clock.", 1,
            JSONObject("""{"action": "shortcut", "name": "set_alarm", "hour": 6, "minute": 30}""")).toString(), o.toString())
        assertEquals(2, looks)
        assertTrue(brain.seen.isEmpty())
    }

    @Test
    fun `seen on the second look, it's done`() {
        val (o, looks, brain) = alarmRun(seenAt = 2)
        assertEquals("pattern", o.endedBy)
        assertEquals(2, looks)
        assertTrue(brain.seen.isEmpty())
    }

    /** A Xiaomi tablet's launcher as Valet reads it (made-up icons): its page dots are items. */
    private val launcher = "App: Home screen\n[1] button \"Camera\" (long-press)\n[2] button \"Settings\" (long-press)\n" +
        "[20] item \"1 screen\"\n[21] item \"2 screen\"\n[22] item \"3 screen\""

    private fun whatsAppRun(opensOn: Int): Pair<TaskLoop.Outcome, Int> {
        var sends = 0
        val valet = FakeValet({ o ->
            val actions = o?.optJSONArray("actions")
            if (actions != null && actions.length() > 0) {
                sends++
                if (sends < opensOn || opensOn == 0) listOf(">>> shortcut whatsapp_chat -> ok",
                    ">>> send_message \"Mummy\" \"I'm running late\" -> ${com.matthias.valet.hands.MessageFlow.NOT_OPEN}") + screenLines(launcher)
                else listOf(">>> shortcut whatsapp_chat -> ok",
                    ">>> send_message \"Mummy\" \"I'm running late\" -> ok: sent in the chat \"Mummy\"; it shows in the chat") + screenLines(chat)
            } else screenLines(launcher)
        })
        val people = FakePeople()
        people.links.set("mother", com.matthias.valet.people.Contact("Mummy", "0800 000 4567", "Mobile"))
        val o = TaskLoop(valet, FakeBrain(), "prompt", Answering(null), people = people).run("tell my mother I'm running late")
        return o to sends
    }

    @Test
    fun `WhatsApp not up yet when the send began is opened once more, and then the message goes`() {
        val (o, sends) = whatsAppRun(opensOn = 2)
        assertEquals(2, sends)
        assertEquals("pattern", o.endedBy)
    }

    @Test
    fun `WhatsApp that never comes up ends plainly, never with a no-chat claim from the launcher`() {
        val (o, sends) = whatsAppRun(opensOn = 0)
        assertEquals(2, sends)
        assertEquals(TaskLoop.Outcome(TaskLoop.APP_NOT_OPEN, "WhatsApp didn't open, so nothing was sent.", 1), o)
    }

    @Test
    fun `a no-chat claim counts only on WhatsApp's own screen`() {
        val noChat = "failed: no chat called \"Mummy\" here, and no search box to look for it; chats seen: \"1 screen\""
        assertFalse(TaskLoop.whatsAppInFront(noChat, launcher))
        assertTrue(TaskLoop.whatsAppInFront(noChat, chat)) // really not there: WhatsApp said so
        assertFalse(TaskLoop.whatsAppInFront(com.matthias.valet.hands.MessageFlow.NOT_OPEN, chat))
        assertTrue(TaskLoop.whatsAppInFront("ok: sent", launcher))
        assertTrue(com.matthias.valet.hands.MessageFlow.onHomeScreen(com.matthias.valet.hands.ScreenText(launcher, emptyList())))
        assertFalse(com.matthias.valet.hands.MessageFlow.onHomeScreen(com.matthias.valet.hands.ScreenText(chat, emptyList())))
    }

    @Test
    fun `a model's answer carries where it came from on the screen it saw`() {
        val rows = "App: Gmail\n[1] list (scrollable: down)\n[2] item \"Unread, Sender One, Subject one here, 10:32 am\"\n" +
            "[3] item \"Sender Two, Subject two here, 9:14 am\""
        val valet = FakeValet({ screenLines(rows) })
        val brain = FakeBrain("""{"goal_met": true, "reason": "It's from Sender One: Subject one here", "action": "done"}""")
        val o = TaskLoop(valet, brain, "prompt", Answering(null), stepLimit = 3).run("Read me the subject of my newest email")
        assertEquals(AnswerSource.Source("Sender One", AnswerSource.Kind.LIST_ROW), o.source)
    }

    private val doneReply = """{"goal_met": true, "reason": "ok", "action": "done"}"""

    private fun networkRun(where: Brain.Where, online: Boolean, wifiNoInternet: Boolean): Pair<TaskLoop.Outcome, FakeBrain> {
        val brain = FakeBrain(doneReply, where = where)
        val o = TaskLoop(FakeValet({ screenLines("App: Settings\n[1] button \"Wi-Fi\"") }), brain, "prompt", Answering(null),
            online = { online }, wifiNoInternet = { wifiNoInternet }).run("Open Wi-Fi settings and read the network name")
        return o to brain
    }

    @Test
    fun `a cloud brain on a Wi-Fi Android hasn't validated still sends, and a Wi-Fi that works just works`() {
        for (where in listOf(Brain.Where.CLOUD, Brain.Where.CLAUDE)) {
            val (o, brain) = networkRun(where, online = false, wifiNoInternet = true)
            assertEquals(where.name, "done", o.endedBy)
            assertEquals(1, brain.seen.size)
        }
    }

    @Test
    fun `a cloud brain with no network at all is offline, with the phone offered as before`() {
        val (o, brain) = networkRun(Brain.Where.CLOUD, online = false, wifiNoInternet = false)
        assertEquals("brain_offline", o.endedBy)
        assertEquals(CloudFailure.OFFLINE, o.cloudFailure)
        assertEquals(0, brain.seen.size)
    }

    @Test
    fun `the phone's model and the person's own server are never checked for internet`() {
        for (where in listOf(Brain.Where.PHONE, Brain.Where.OWN_SERVER)) {
            val (o, brain) = networkRun(where, online = false, wifiNoInternet = true)
            assertEquals(where.name, "done", o.endedBy)
            assertEquals(1, brain.seen.size)
        }
    }

    @Test
    fun `a cloud request that fails on a Wi-Fi with no internet says so, not "not responding"`() {
        var checks = 0
        val brain = object : Brain {
            override val label = "fake cloud"
            override val where = Brain.Where.CLOUD
            override fun ask(system: String, user: String, schema: JSONObject): Reply = throw Unreachable("timed out")
        }
        // Validated when the request went, lost by the time it failed.
        val o = TaskLoop(FakeValet({ screenLines("App: Settings") }), brain, "prompt", Answering(null),
            online = { checks++ == 0 }, wifiNoInternet = { true }).run("Open Wi-Fi settings and read the network name")
        assertEquals(TaskLoop.NO_INTERNET, o.endedBy)
        assertEquals(CloudFailure.NO_INTERNET, o.cloudFailure)
        assertEquals(TaskLoop.WIFI_NO_INTERNET, o.message)
    }

    @Test
    fun `on an unvalidated Wi-Fi the request is waited on only briefly`() {
        val d = StepDeadline(slowMs = 50, limitMs = 5_000)
        val started = System.currentTimeMillis()
        try {
            d.run("Saidia Cloud", onSlow = {}, limit = 100) { Thread.sleep(3_000); "late" }
            throw AssertionError("no time-out")
        } catch (e: BrainTimeout) {
            assertTrue(System.currentTimeMillis() - started < 2_000)
        } finally { d.close() }
        assertEquals("Your Wi-Fi has no internet. Shall I try it on the phone?", CloudFailure.offer(CloudFailure.NO_INTERNET))
        assertEquals(null, CloudFailure.offerFor(CloudFailure.NO_INTERNET, onPhone = false, mayRerun = true) { false })
    }

    @Test
    fun `the log keeps the text the model got, and the screenshot's blacked-out copy`() {
        // "What should be saved should be exactly what the model sees."
        class Looking : Brain {
            val texts = mutableListOf<String>()
            val images = mutableListOf<ByteArray?>()
            override val label = "looking"
            override val where = Brain.Where.OWN_SERVER
            override val takesScreenshots = true
            override fun ask(system: String, user: String, schema: JSONObject) = ask(system, user, schema, null)
            override fun ask(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): Reply {
                texts.add(user); images.add(screenshot?.jpeg)
                return Reply("""{"goal_met": true, "reason": "done", "action": "done"}""", 0.1)
            }
        }
        val brain = Looking()
        val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)
        val masked = byteArrayOf(-1, -40, -1, 0, 0, 0) // the run's copy, private boxes black (ShotMask)
        val saved = mutableListOf<ByteArray>()
        val events = object : TaskLoop.Events {
            val records = mutableListOf<JSONObject>()
            override fun record(line: JSONObject) { records.add(line) }
            override fun askPerson(question: String) = ""
            override fun saveScreenshot(step: Int, jpeg: ByteArray): String { saved.add(jpeg); return "s/screen-%03d.jpg".format(step) }
        }
        // A thin screen (no numbered elements), so ScreenshotRule asks for a screenshot.
        TaskLoop(FakeValet({ screenLines("App: Messages\nGift Mfano") }), brain, "prompt", events,
            redactor = Redactor(listOf("Gift Mfano")),
            screenshots = { Screenshot(jpeg, 3, 2, saved = masked, masked = 1) }).run("Read Gift Mfano's message")
        val step = events.records.first { it.optString("type") == "step" && it.has("user_text") }
        assertEquals(brain.texts.first(), step.getString("user_text"))
        assertFalse(step.getString("user_text"), "Gift Mfano" in step.getString("user_text"))
        // The model gets the screenshot whole; the run keeps the blacked-out copy.
        assertTrue(jpeg.contentEquals(brain.images.first()))
        assertTrue(masked.contentEquals(saved.single()))
        assertEquals("masked", step.getString("screenshot_saved"))
        assertEquals(1, step.getInt("masked_boxes"))
        assertEquals(TaskLoop.STORED_AS_SENT, events.records.first { it.optString("type") == "start" }.getString("stored"))
    }

    @Test
    fun `an app named at the end of the request is opened first, and the model starts inside it`() {
        val home = "[1] app \"Chowdeck\""
        val chowdeck = "[1] text \"What would you like to eat?\""
        var opened = false
        val valet = FakeValet({ o ->
            val a = o?.optJSONArray("actions")?.optJSONObject(0)
            if (a?.optString("action") == "open_app") { opened = true; listOf(">>> open_app chow deck -> ok (opened Chowdeck)") + screenLines(chowdeck) }
            else screenLines(if (opened) chowdeck else home)
        })
        val brain = FakeBrain("""{"goal_met": false, "reason": "need the dish", "action": "ask_user", "question": "Which dish?"}""",
            """{"goal_met": true, "reason": "asked", "action": "done"}""")
        val events = Events()
        TaskLoop(valet, brain, "prompt", events).run("Can you order me food on chow deck")
        val open = valet.sent.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .first { it.optJSONArray("actions")?.optJSONObject(0)?.optString("action") == "open_app" }
        assertEquals("valet", open.getJSONObject("step").getString("by"))
        assertEquals(true, open.getJSONArray("actions").getJSONObject(0).getBoolean("strict"))
        // The model's first look is inside the app, with the open in its history.
        assertTrue(brain.seen[0], brain.seen[0].contains("What would you like to eat?"))
        assertTrue(brain.seen[0], brain.seen[0].contains("open_app chow deck -> ok (opened Chowdeck)"))
        assertEquals(TaskLoop.NAMED_APP, events.records.first { it.optString("type") == "step" }.getString("pattern"))
    }

    @Test
    fun `with no app by that name nothing is opened and the model starts where it is`() {
        val valet = FakeValet({ o ->
            val a = o?.optJSONArray("actions")?.optJSONObject(0)
            if (a?.optString("action") == "open_app") listOf(">>> open_app tuesday -> failed: no app called \"tuesday\" is installed") + screenLines(settings)
            else screenLines(settings)
        })
        val brain = FakeBrain("""{"goal_met": true, "reason": "ok", "action": "done"}""")
        TaskLoop(valet, brain, "prompt", Events()).run("remind me to call the plumber on tuesday")
        assertTrue(brain.seen[0], !brain.seen[0].contains("open_app tuesday"))
    }

    @Test
    fun `chat answered in the first reply, with nothing opened, ends as chat with the answer`() {
        val home = "App: Pixel Launcher\n[1] text \"22:11\"\n[2] item \"Phone\"\n[3] item \"Clock\"\n[4] item \"Spotify\""
        fun ask(goal: String, reason: String, screen: String = home) = TaskLoop(FakeValet({ screenLines(screen) }),
            FakeBrain("""{"goal_met": true, "reason": "$reason", "action": "done"}"""), "prompt", Events()).run(goal)
        val chat = ask("What's on your mind?", "Not much. I'm here to help with your phone.")
        assertEquals(TaskLoop.CHAT, chat.endedBy)
        assertEquals("done", chat.status)
        assertEquals("Not much. I'm here to help with your phone.", chat.answer)
        assertEquals("Answered.", chat.shortLine)
        assertEquals("Answered.", ask("How far is the moon?", "About 384,400 km away, on average.").shortLine)
        assertEquals(TaskLoop.CHAT, ask("tell me a joke", "Why did the phone wear glasses? It lost its contacts.").endedBy)
        // An action's request isn't chat: it's done (and not checked).
        assertEquals("done", ask("open Spotify", "Spotify is open.").endedBy)
        // An answer that repeats the home screen's widget isn't chat either.
        val widget = home + "\n[5] text \"Dentist at 3:00 pm, Dr Testerson\""
        assertEquals("done", ask("what's next today?", "You have the dentist with Dr Testerson.", widget).endedBy)
    }

    @Test
    fun `a reply after a step ran is never chat`() {
        val brain = FakeBrain("""{"action": "tap", "element": 2}""", """{"goal_met": true, "reason": "Nothing much.", "action": "done"}""")
        val o = TaskLoop(FakeValet({ screenLines("App: Pixel Launcher\n[1] item \"Phone\"\n[2] item \"Clock\"") }), brain, "prompt", Events())
            .run("What's on your mind?")
        assertEquals("done", o.endedBy)
    }

}
