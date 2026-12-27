// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Simple requests done without the model.
 * A request either matches one of the [ROUTES] as a whole sentence, and becomes one trusted
 * action with its goal check, or it goes to the model loop untouched.
 *
 * - The whole sentence must match, allowing polite filler ("please", "can you", "for me").
 * - "and" or "then" means several things: the loop. So does any question ("how do I …",
 *   "…?"), and any message: the model picks out who and what, code does the sending.
 * - Each match brings what Valet can check afterwards; a failed pattern hands the original
 *   request to the loop.
 *
 * Patterns: open an app, back / home, set an alarm, set a timer, open a settings page, call
 * a number (the dialler opens with it, and RiskCheck still asks the person first), and search
 * YouTube (PRD task 9: YouTube's own search intent, then a check that its results show).
 * Calls and messages to a person ("call my mother") are read by people/PersonRequest first.
 *
 * PRD stage 2: tasks 1-5 are spoken, so the patterns take the ways people say them ("wake me
 * at 6:30", "set a 10 minute timer", "open Wi-Fi") and the ways a recogniser writes numbers
 * and times ([Spoken]). A timer's or alarm's own "and" ("1 hour and 30 minutes") is part of
 * its time, not a second task; the whole sentence still has to be one time.
 */
object Router {

    data class Match(val pattern: String, val action: Action, val checks: List<Map<String, String>> = emptyList(),
                     /** Said after the ending, for the person: what to do next ("To search, say …"). */
                     val note: String? = null) {
        /** The answer to a route query on the script link: the action as a trusted script, and its checks. */
        fun toJson(): String = org.json.JSONObject().apply {
            put("pattern", pattern)
            put("action", when (val a = action) {
                Action.Home -> org.json.JSONObject().put("action", "home")
                Action.Back -> org.json.JSONObject().put("action", "back")
                is Action.OpenApp -> org.json.JSONObject().put("action", "open_app").put("name", a.name)
                is Action.CloseApp -> org.json.JSONObject().put("action", "close_app").put("name", a.name)
                is Action.SetTimer -> org.json.JSONObject().put("action", "shortcut").put("name", "set_timer").put("seconds", a.seconds)
                    .apply { a.label?.let { put("label", it) }; if (a.reminder) put("reminder", true) }
                is Action.Torch -> org.json.JSONObject().put("action", "shortcut").put("name", "torch").put("on", a.on)
                is Action.Clock -> org.json.JSONObject().put("action", "shortcut").put("name", "clock").put("what", a.kind.word)
                is Action.WebSearch -> org.json.JSONObject().put("action", "shortcut").put("name", "web_search").put("query", a.query)
                is Action.Directions -> org.json.JSONObject().put("action", "shortcut").put("name", "directions").put("place", a.place)
                is Action.Volume -> org.json.JSONObject().put("action", "shortcut").put("name", "volume").put("op", a.op).apply { a.percent?.let { put("percent", it) } }
                is Action.AddEvent -> org.json.JSONObject().put("action", "shortcut").put("name", "calendar_add").put("title", a.title).apply {
                    a.day?.let { put("day", it) }; a.start?.let { put("start", it); put("minutes", a.minutes) }; a.note?.let { put("note", it) }
                }
                is Action.SetAlarm -> org.json.JSONObject().put("action", "shortcut").put("name", "set_alarm").put("hour", a.hour).put("minute", a.minute)
                    .apply { a.label?.let { put("label", it) }; if (a.reminder) put("reminder", true) }
                is Action.OpenSettingsPage -> org.json.JSONObject().put("action", "shortcut").put("name", "settings_page").put("page", a.page)
                is Action.Dial -> org.json.JSONObject().put("action", "shortcut").put("name", "dial").put("number", a.number)
                is Action.SearchYouTube -> org.json.JSONObject().put("action", "shortcut").put("name", "youtube_search").put("query", a.query)
                is Action.PlayFromSearch -> org.json.JSONObject().put("action", "shortcut").put("name", "play_search").put("query", a.query).put("app", a.pkg)
                else -> throw IllegalStateException("no pattern makes ${a.describe()}")
            })
            put("checks", org.json.JSONArray(checks.map { org.json.JSONObject(it) }))
            note?.let { put("note", it) }
        }.toString()
    }

    /** Whether a line from the link is a route query: {"route": "set a timer for 5 minutes"}. */
    fun isQuery(line: String): Boolean {
        val t = line.trim()
        if (!t.startsWith("{")) return false
        return try { org.json.JSONObject(t).has("route") } catch (e: org.json.JSONException) { false }
    }

    /** The link's answer: "Route: {pattern, action, checks}" or "Route: loop". */
    fun answer(line: String): String {
        val request = try { org.json.JSONObject(line.trim()).optString("route") } catch (e: org.json.JSONException) { "" }
        return "Route: " + (route(request)?.toJson() ?: "loop")
    }

    private val LEAD = Regex("^${com.matthias.valet.voice.SpokenName.LEAD}?(?:(?:please|pls|kindly)\\s+)?(?:(?:can|could|would|will) you\\s+)?(?:please\\s+)?",
        RegexOption.IGNORE_CASE)
    private val TAIL = Regex("(?:,?\\s+(?:please|for me|thanks|thank you|now|right now))+$", RegexOption.IGNORE_CASE)
    private val SEVERAL = Regex("\\b(and|then|after|also)\\b", RegexOption.IGNORE_CASE)
    private val QUESTION = Regex("^(how|what|why|when|where|which|who|should|is|are|do|does|did|can i|could i)\\b",
        RegexOption.IGNORE_CASE)

    // Only "open" and "launch": "start the stopwatch" or "switch to dark mode" aren't apps.
    private val OPEN = Regex("^(?:open(?:\\s+up)?|launch|go to|take me to)\\s+(?:the\\s+|my\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE)
    private val TORCH = Regex("^(?:turn|switch|put)\\s+(?:(on|off)\\s+(?:the\\s+|my\\s+)?(?:flash\\s?light|torch)|(?:the\\s+|my\\s+)?(?:flash\\s?light|torch)\\s+(on|off))$",
        RegexOption.IGNORE_CASE)
    // "close YouTube", "quit the camera app", "shut WhatsApp". Not "stop": "stop the music" isn't closing an app.
    private val CLOSE = Regex("^(?:close|quit|exit|shut(?:\\s+down)?|force\\s+close|kill)\\s+(?:the\\s+|my\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE)
    /** What "close …" may name that isn't an app: these go to the model, or mean something else. */
    private val NOT_AN_APP = setOf("it", "this", "that", "all", "all apps", "everything", "apps", "all my apps", "the apps",
        "tab", "tabs", "this tab", "window", "this window", "the window", "notifications", "the notifications", "door", "the door")
    private val HOME = Regex("^(?:go\\s+)?(?:to\\s+)?(?:the\\s+)?home(?:\\s+screen)?$", RegexOption.IGNORE_CASE)
    private val THE = "(?:the\\s+|my\\s+|that\\s+|this\\s+)?"
    private val CLOCK_DO: List<Pair<ClockKind, Regex>> = listOf(
        ClockKind.STOP_ALARM to "(?:stop|dismiss|turn off|switch off|shut off|silence|end)\\s+${THE}alarm|alarm\\s+off|stop\\s+(?:the\\s+)?ringing",
        ClockKind.SNOOZE_ALARM to "snooze(?:\\s+${THE}alarm)?(?:\\s+it)?",
        ClockKind.STOP_TIMER to "(?:stop|dismiss|cancel|turn off|switch off|silence|end)\\s+${THE}(?:timer|countdown)|timer\\s+off",
    ).map { (k, p) -> k to Regex("^(?:$p)$", RegexOption.IGNORE_CASE) }
    private val CLOCK_SHOW: List<Pair<ClockKind, Regex>> = listOf(
        ClockKind.SHOW_ALARMS to "(?:show|open|see|check)\\s+(?:me\\s+)?(?:all\\s+)?(?:my\\s+|the\\s+)?alarms",
        ClockKind.SHOW_TIMERS to "(?:show|open|see|check)\\s+(?:me\\s+)?(?:all\\s+)?(?:my\\s+|the\\s+)?timers?",
    ).map { (k, p) -> k to Regex("^(?:$p)$", RegexOption.IGNORE_CASE) }
    private val BACK = Regex("^(?:go\\s+)?back$", RegexOption.IGNORE_CASE)
    // A timer: "set a timer for 10 minutes", "set a 10 minute timer", "start a timer for an hour
    // and a half", "timer for 5 minutes". The duration itself is read by Spoken.duration.
    private val TIMER = listOf(
        Regex("^(?:(?:set|start|make|create|put on)\\s+)?(?:a\\s+|an\\s+|the\\s+|my\\s+)?(?:timer|countdown)\\s+(?:for\\s+|of\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:set|start|make|create|put on)\\s+(?:a\\s+|an\\s+|the\\s+)?(.+?)\\s+(?:timer|countdown)$", RegexOption.IGNORE_CASE),
        Regex("^(?:set|start)\\s+(?:a\\s+|an\\s+)?(?:timer\\s+for\\s+)?(.+)$", RegexOption.IGNORE_CASE), // "start 5 minutes"
    )
    // An alarm: "set an alarm for 6:30", "alarm at 7 am", "wake me at 6:30", "wake me up at half
    // six tomorrow". The time itself is read by Spoken.clock.
    private val ALARM = Regex("^(?:(?:set|create|make|add)\\s+(?:an?\\s+|my\\s+|the\\s+)?alarm|alarm)\\s+(?:for\\s+|at\\s+)?(.+)$",
        RegexOption.IGNORE_CASE)
    private val WAKE = Regex("^(?:wake\\s+me(?:\\s+up)?|get\\s+me\\s+up)(?:\\s+tomorrow(?:\\s+morning)?)?\\s+(?:at|by|for)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val SETTINGS = Regex("^(?:(?:open|show me|show|go to|take me to|bring up|launch)\\s+)?(?:the\\s+|my\\s+)?([a-z -]+?)\\s+settings?$",
        RegexOption.IGNORE_CASE)
    /** "Open settings", with no page named: [SETTINGS] took "open" for the page, so it went to the model. */
    private val SETTINGS_ALONE = Regex("^(?:(?:open(?:\\s+up)?|show me|show|go to|take me to|bring up|launch)\\s+)?(?:the\\s+|my\\s+)?settings(?:\\s+app)?$",
        RegexOption.IGNORE_CASE)
    private val SETTINGS_FOR = Regex("^(?:open|show me|show|go to|take me to|bring up)\\s+(?:the\\s+)?settings?\\s+for\\s+(?:the\\s+|my\\s+)?([a-z -]+)$",
        RegexOption.IGNORE_CASE)
    private val CALL = Regex("^(?:call|dial|ring|phone)\\s+(\\+?[0-9][0-9 ()-]{1,30})$", RegexOption.IGNORE_CASE)

    private val YOUTUBE = listOf(
        Regex("^(?:search|look up|find)\\s+(?:on\\s+|in\\s+)?youtube\\s+(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:search\\s+(?:for\\s+)?|look up\\s+|find\\s+)(.+?)\\s+(?:on|in)\\s+youtube$", RegexOption.IGNORE_CASE),
        Regex("^youtube\\s+search\\s+(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE),
    )

    private val PAGE_WORDS = mapOf("wi-fi" to "wifi", "wifi" to "wifi", "wi fi" to "wifi", "wireless" to "wifi", "bluetooth" to "bluetooth",
        "display" to "display", "screen" to "display", "brightness" to "display", "sound" to "sound", "volume" to "sound",
        "battery" to "battery", "apps" to "apps", "app" to "apps", "location" to "location", "security" to "security",
        "accessibility" to "accessibility", "date" to "date", "time" to "date", "language" to "language",
        "storage" to "storage", "network" to "network", "mobile network" to "network", "airplane" to "airplane",
        "airplane mode" to "airplane", "flight mode" to "airplane", "aeroplane mode" to "airplane", "internet" to "network",
        "mobile data" to "network", "sim" to "network", "phone" to "settings")
    /** "Open Wi-Fi" means its settings page: there is no Wi-Fi app. Only words that are never an app's name. */
    private val OPEN_AS_PAGE = setOf("wi-fi", "wifi", "wi fi", "bluetooth", "airplane mode", "flight mode", "aeroplane mode")

    /** "Search YouTube" with nothing to search for (or "search for YouTube", as a recogniser hears it). */
    private val YOUTUBE_ALONE = Regex("^(?:search|look up|find)\\s+(?:for\\s+|on\\s+|in\\s+)?youtube(?:\\s+search)?$|^youtube\\s+search$|^open\\s+youtube\\s+search$",
        RegexOption.IGNORE_CASE)
    /** Said after a calendar event opens filled in. */
    const val EVENT_HINT = "Check it, then tap Save."
    const val YOUTUBE_HINT = "To search, say \u201csearch YouTube for\u201d and what you want."

    private val WEB = listOf(
        Regex("^(?:search|look up|find|check)\\s+(?:on\\s+)?(?:the\\s+web|the\\s+internet|online|google)\\s+for\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:search|look up)\\s+(?:the\\s+web|the\\s+internet|online|google)\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:google|web search)\\s+(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE),
    )
    private val WEATHER = Regex("^(?:(?:what(?:'s| is)|how(?:'s| is)|tell me|check|show me|get)\\s+)?(?:the\\s+)?(?:weather|forecast|weather forecast)" +
        "(?:\\s+(?:like|going to be like|looking like|be like|forecast))?((?:\\s+(?:today|tonight|tomorrow|this week|this weekend|outside|now|in\\s+[\\p{L} .'-]{2,40}))*)$|" +
        "^(?:will|is)\\s+it\\s+(?:going\\s+to\\s+)?(rain|be sunny|be hot|be cold|snow|be windy|rain(?:ing)?)((?:\\s+(?:today|tonight|tomorrow|this week|this weekend|later|in\\s+[\\p{L} .'-]{2,40}))*)$",
        RegexOption.IGNORE_CASE)
    private val DIRECTIONS = Regex("^(?:(?:get|give me|show me|find)\\s+)?(?:the\\s+)?(?:directions|the way|a route|route)\\s+(?:to|for)\\s+(.+)$|" +
        "^navigate\\s+(?:me\\s+)?to\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val DIRECTIONS_ASKED = Regex("^(?:how\\s+(?:do|can)\\s+i\\s+(?:get|go)|what(?:'s| is)\\s+the\\s+(?:way|route))\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val VOLUME_SET = Regex("^(?:set|turn|put|change)\\s+(?:the\\s+|my\\s+)?(?:media\\s+|music\\s+)?volume\\s+(?:to|at)\\s+(.+)$|^volume\\s+(?:to\\s+)?(\\d{1,3}\\s*(?:%|percent)?|max(?:imum)?|full|half|zero)$", RegexOption.IGNORE_CASE)
    private val VOLUME_STEP = Regex("^(?:(?:turn|put)\\s+(?:the\\s+|my\\s+)?(?:media\\s+|music\\s+)?(?:volume|sound|music)\\s+(up|down)|(?:turn|put)\\s+(up|down)\\s+(?:the\\s+|my\\s+)?(?:volume|sound|music)|volume\\s+(up|down)|(louder|quieter|softer))$", RegexOption.IGNORE_CASE)
    private val MUTE = Regex("^(un)?mute(?:\\s+(?:the\\s+|my\\s+)?(?:volume|sound|music|media|audio))?$", RegexOption.IGNORE_CASE)

    /** "weather tomorrow in Lagos" for the search, or null. Rain and the like keep their word ("rain tomorrow"). */
    private fun weather(q: String): String? {
        val m = WEATHER.matchEntire(q) ?: return null
        val rest = (m.groupValues[1].ifEmpty { m.groupValues[3] }).trim().replace(Regex("\\s+"), " ")
        val what = m.groupValues[2].lowercase().removePrefix("be ").let { if (it.startsWith("rain")) "rain" else it }
        return listOf(if (what.isEmpty()) "weather" else "$what weather", rest).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** The place said, or null when it's too long or names nothing ("there"). */
    private fun place(s: String?): String? {
        val p = s?.trim()?.removeSurrounding("\"")?.trim()?.removeSuffix(" please")?.trim() ?: return null
        if (p.isEmpty() || p.length > MAX_QUERY || p.lowercase() in setOf("there", "here", "it", "home screen")) return null
        return p
    }

    private fun volume(t: String): Action.Volume? {
        MUTE.matchEntire(t)?.let { return Action.Volume(if (it.groupValues[1].isEmpty()) "mute" else "unmute") }
        VOLUME_STEP.matchEntire(t)?.let { m ->
            val w = (1..4).map { m.groupValues[it] }.first { it.isNotEmpty() }.lowercase()
            return Action.Volume(if (w == "up" || w == "louder") "up" else "down")
        }
        VOLUME_SET.matchEntire(t)?.let { m ->
            val v = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim().lowercase()
            val percent = when (v) {
                "max", "maximum", "full", "100%", "the max", "the maximum" -> 100
                "half", "half way", "halfway", "50%" -> 50
                "zero", "0", "nothing", "off" -> 0
                else -> Regex("^(\\d{1,3})\\s*(?:%|percent)?$").matchEntire(v)?.groupValues?.get(1)?.toInt()
                    ?: Spoken.number(v.removeSuffix(" percent").removeSuffix("%").trim())
            } ?: return null
            if (percent !in 0..100) return null
            return Action.Volume("set", percent)
        }
        return null
    }

    /** The longest YouTube search Valet types for you. */
    private const val MAX_QUERY = 100

    /** The request without polite filler, or null when it isn't one simple command. */
    fun core(request: String): String? {
        val t = polite(request) ?: return null
        if (QUESTION.containsMatchIn(t) || SEVERAL.containsMatchIn(t)) return null
        return t
    }

    /** The request without polite filler or end punctuation; null for a question ("…?") or nothing. */
    private fun polite(request: String): String? {
        var t = request.trim().trimEnd('.', '!').trim()
        if (t.endsWith("?")) return null
        t = TAIL.replace(LEAD.replace(t, ""), "").trim().trimEnd(',', '.').trim()
        return t.ifEmpty { null }
    }

    /** How the loop treats a route once it ran ([com.matthias.valet.brain.TaskLoop]). */
    enum class Treat {
        /** It changes something (an alarm set, the torch on): once it ran, the goal never goes to the model. */
        ACTING,
        /** It opens an app and checks it's in front: the loop waits for the app to come up. */
        LAUNCH,
        /** It starts a play goal; the model takes over if nothing plays ([PlayCheck]). */
        PLAY,
    }

    /**
     * One command the Router knows: its [name] (the pattern the loop and the records see), how
     * the loop treats it, and [match], which reads a request. [timed]: it reads the request
     * before the "one thing only" rule, since its own time may hold an "and" ("an hour and a
     * half"). What each action is (its card, whether it's trusted) is in [Commands].
     */
    class Route(val name: String, val treats: Set<Treat> = emptySet(), val timed: Boolean = false,
                /** It takes a question ("what's the weather?"), read before the question rule. */
                val asks: Boolean = false,
                /** A [Match], [LOOP] (this route's sentence, but it can't be done: the model's), or null (not this route's). */
                val match: (String) -> Match?)

    /** A route's "this is mine, but the model should do it" (an unknown settings page, a bad number). */
    private val LOOP = Match("loop", Action.Done)

    /**
     * Every route, in the order they're tried: the first that takes the request wins. Add a
     * command here, its action's line in [Commands.traits], and its words in StepWords and VoiceLines.
     */
    val ROUTES: List<Route> = listOf(
        // "Remind me to call Mum at 6": a labelled alarm or timer, or for another day a calendar event. Before the timer and
// alarm, whose words it doesn't use.
        Route("reminder", setOf(Treat.ACTING), timed = true) { reminder(it) },
        Route("timer", setOf(Treat.ACTING), timed = true) { timer(it) },
        Route("alarm", setOf(Treat.ACTING), timed = true) { alarm(it) },
        // Timed too: the note is the person's own words and may hold an "and".
        Route("calendar_add", setOf(Treat.LAUNCH), timed = true) { t ->
            EventWords.parse(t)?.let { e ->
                Match("calendar_add", Action.AddEvent(e.title, e.day, e.start, e.minutes, e.note),
                    listOf(mapOf("kind" to "foreground", "expect" to "calendar", "says" to "the calendar is open")), note = EVENT_HINT)
            }
        },
        Route("home") { t -> HOME.matchEntire(t)?.let { Match("home", Action.Home) } },
        // First run's first task ("Turn on the flashlight"): instant and certain, no model
        // and no Valet Cloud requests.
        Route("torch", setOf(Treat.ACTING)) { t ->
            TORCH.matchEntire(t)?.let { m -> Match("torch", Action.Torch(m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase() == "on")) }
        },
        Route("back") { t -> BACK.matchEntire(t)?.let { Match("back", Action.Back) } },
        // Closing an app: Valet itself, never the model. Before the
        // settings pages: "close Settings" is the Settings app, not a page called "close".
        Route("close_app") { t ->
            CLOSE.matchEntire(t)?.let { m ->
                val app = m.groupValues[1].trim()
                if (app.isEmpty() || app.split(" ").size > 4 || app.lowercase() in NOT_AN_APP) LOOP
                else Match("close_app", Action.CloseApp(app)) // close_app checks itself that the card is gone
            }
        },
        // A ringing alarm or a timer, stopped or snoozed. "Cancel my 7 am alarm"
        // changes an alarm to come: not these words, so it stays the model's, with its card.
        Route("clock", setOf(Treat.ACTING)) { t -> CLOCK_DO.firstOrNull { it.second.matches(t) }?.let { Match("clock", Action.Clock(it.first)) } },
        Route("clock_show", setOf(Treat.LAUNCH)) { t ->
            CLOCK_SHOW.firstOrNull { it.second.matches(t) }?.let {
                Match("clock_show", Action.Clock(it.first), listOf(mapOf("kind" to "foreground", "expect" to "clock", "says" to "the Clock app is open")))
            }
        },
        Route("settings_page", setOf(Treat.LAUNCH)) { t ->
            if (SETTINGS_ALONE.matches(t)) settingsPage("settings")
            else (SETTINGS.matchEntire(t) ?: SETTINGS_FOR.matchEntire(t))?.let { m ->
                val page = PAGE_WORDS[m.groupValues[1].trim().lowercase()] ?: PAGE_WORDS[Spoken.tidy(m.groupValues[1])]
                if (page == null) LOOP else settingsPage(page)
            }
        },
        Route("call", setOf(Treat.LAUNCH)) { t ->
            CALL.matchEntire(t)?.let { m ->
                val number = m.groupValues[1].trim()
                if (!Shortcuts.validNumber(number)) LOOP
                else Match("call", Action.Dial(number),
                    listOf(mapOf("kind" to "foreground", "expect" to "dialer|contacts|phone", "says" to "the dialler is open")))
            }
        },
        Route("play_search", setOf(Treat.LAUNCH, Treat.PLAY)) { t -> play(t)?.takeIf { it.pattern == "play_search" } },
        Route("youtube_play", setOf(Treat.LAUNCH, Treat.PLAY)) { t -> play(t)?.takeIf { it.pattern == "youtube_play" } },
        Route("youtube_open") { t -> if (YOUTUBE_ALONE.matches(t)) Match("youtube_open", Action.OpenApp("YouTube"), note = YOUTUBE_HINT) else null },
        Route("youtube_search", setOf(Treat.LAUNCH)) { t -> youtubeSearch(t) },
        // The weather, handed to the phone's search; "how do I get to …" to the maps app.
        Route("weather", asks = true) { q -> weather(q)?.let { Match("weather", Action.WebSearch(it)) } },
        Route("directions_question", asks = true) { q ->
            DIRECTIONS_ASKED.matchEntire(q)?.let { m -> place(m.groupValues[1])?.let { Match("directions", Action.Directions(it)) } ?: LOOP }
        },
        Route("web_search") { t ->
            WEB.firstNotNullOfOrNull { it.matchEntire(t) }?.let { m ->
                val query = m.groupValues[1].trim().removeSurrounding("\"").trim()
                if (query.isEmpty() || query.length > MAX_QUERY) LOOP else Match("web_search", Action.WebSearch(query))
            }
        },
        // Before open_app: "go to"/"take me to" stay open_app's ("take me to Settings").
        Route("directions") { t ->
            DIRECTIONS.matchEntire(t)?.let { m -> place(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { Match("directions", Action.Directions(it)) } ?: LOOP }
        },
        Route("volume", setOf(Treat.ACTING)) { t -> volume(t)?.let { Match("volume", it) } },
        Route("open_app") { t ->
            OPEN.matchEntire(t)?.let { m ->
                val app = m.groupValues[1].trim()
                if (app.lowercase() in OPEN_AS_PAGE) settingsPage(PAGE_WORDS.getValue(app.lowercase()))
                else if (app.isEmpty() || app.split(" ").size > 4 || app.lowercase() in setOf("it", "this", "that", "a chat", "the chat")) LOOP
                // "Open my second WhatsApp": WhatsApp, and its picker takes the second copy ([DualApps]).
                else Match("open_app", Action.OpenApp(DualApps.baseName(app))) // open_app checks itself that the app came to the front
            }
        },
    )

    /** The patterns the loop treats as [treat]: what TaskLoop's route sets come from. */
    fun named(treat: Treat): Set<String> = ROUTES.filter { treat in it.treats }.map { it.name }.toSet()

    /** One of the patterns, or null: the request goes to the model loop. */
    fun route(request: String): Match? {
        // A timer or an alarm first: its time may hold an "and" ("an hour and a half"), and
        // the whole sentence must still be one time, so a second task can't hide in it.
        polite(request)?.let { p -> for (r in ROUTES) if (r.timed) r.match(p)?.let { return it.takeIf { m -> m !== LOOP } } }
        // A question a route answers by handing it over ("will it rain tomorrow?"), whole, and only one.
        polite(request.trim().trimEnd('?', '.', '!'))?.takeIf { !SEVERAL.containsMatchIn(it) }?.let { q ->
            for (r in ROUTES) if (r.asks) r.match(q)?.let { return it.takeIf { m -> m !== LOOP } }
        }
        val t = core(request) ?: return null
        for (r in ROUTES) if (!r.timed) r.match(t)?.let { return it.takeIf { m -> m !== LOOP } }
        return null
    }

    private fun youtubeSearch(t: String): Match? {
        for (pattern in YOUTUBE) pattern.matchEntire(t)?.let { m ->
            val query = m.groupValues[1].trim().removeSurrounding("\"").removeSurrounding("\u201c", "\u201d").trim()
            if (query.isEmpty() || query.length > MAX_QUERY) return LOOP
            return Match("youtube_search", Action.SearchYouTube(query), listOf(
                mapOf("kind" to "foreground", "expect" to "youtube", "says" to "YouTube is open"),
                mapOf("kind" to "screen", "expect" to "(?i)" + Regex.escape(query), "says" to "YouTube shows the search for $query")))
        }
        return null
    }

    /**
     * The app a longer request names at its end ("order me food on chow deck", "play jazz on
     * Spotify", "book a ride with Bolt"), or null. Only a candidate: the loop opens it by its very
     * name ([AppMatch] strict), else nothing happens and the model has the request as it was.
     * Not "turn on …"-type phrases ("switch on Bluetooth" names no app).
     */
    fun namedApp(request: String): String? {
        val t = polite(request) ?: return null
        // The last "on/in/with …": "rice on item7 in chowdeck" names Chowdeck.
        val m = PREPOSITION.findAll(t).lastOrNull() ?: return null
        val before = t.substring(0, m.range.first).trim()
        if (before.isEmpty()) return null // the whole request is "on X": nothing to do once it's open
        if (m.groupValues[1].lowercase() == "on" && NOT_AN_APP_VERB.containsMatchIn(before)) return null
        if (SIGN_IN.containsMatchIn(before)) return null // "sign in with Google": an account, not an app to open
        val name = APP_SUFFIX.replace(ARTICLE.replace(t.substring(m.range.last + 1).trim(), ""), "").trim()
        if (!APP_NAME.matches(name) || name.split(Regex("\\s+")).size > 3 || name.lowercase() in NOT_APPS) return null
        return name
    }

    private val PREPOSITION = Regex("\\s(on|in|with|using|via|through)(?=\\s)", RegexOption.IGNORE_CASE)
    private val ARTICLE = Regex("^(?:the|my)\\s+", RegexOption.IGNORE_CASE)
    private val APP_SUFFIX = Regex("\\s+app$", RegexOption.IGNORE_CASE)
    private val APP_NAME = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'&.\\- ]{0,30}")
    /** "turn on", "switch on", "log in": the "on" is the verb's, not an app's. */
    private val NOT_AN_APP_VERB = Regex("\\b(?:turn|switch|put|log|sign|carry|keep|hold|click|tap|press|go|get)$", RegexOption.IGNORE_CASE)
    private val SIGN_IN = Regex("\\b(?:sign|log)\\s*(?:in|on|up)$|\\blogin$", RegexOption.IGNORE_CASE)
    private val NOT_APPS = setOf("phone", "the phone", "my phone", "screen", "the screen", "here", "there", "it", "this", "that",
        "me", "us", "him", "her", "them", "time", "silent", "mute", "full", "loud", "speaker", "a minute", "a moment")

    /**
     * "Play Burna Boy on Spotify": the music app's own play-from-search, which starts playback
     * itself (Spotify and YouTube Music take it); then Saidia checks that it plays (PlayCheck), and
     * the model goes on from there if it doesn't. "Play … on YouTube": YouTube's search, then the
     * model picks the video. Both only when something is named: "play music on YouTube" is the model's.
     */
    private fun play(t: String): Match? {
        val m = PLAY_ON.matchEntire(t) ?: return null
        val query = m.groupValues[1].trim().removeSurrounding("\"").removeSurrounding("\u201c", "\u201d").trim()
        if (query.length > MAX_QUERY) return null
        val pkg = PlayCheck.APPS[m.groupValues[2].lowercase()] ?: return null
        val named = PlayCheck.words(query).any { it !in GENERIC }
        if (pkg in PLAY_FROM_SEARCH) return Match("play_search", Action.PlayFromSearch(if (named) query else "", pkg),
            listOf(mapOf("kind" to "foreground", "expect" to Regex.escape(pkg), "says" to "the app is open")))
        if (pkg == PlayCheck.APPS["youtube"] && named) return Match("youtube_play", Action.SearchYouTube(query),
            listOf(mapOf("kind" to "foreground", "expect" to "youtube", "says" to "YouTube is open")))
        return null
    }

    private val PLAY_ON = Regex("^(?:play|put on|shuffle)\\s+(.+?)\\s+(?:on|in|from|with|using|via)\\s+(?:the\\s+)?(spotify|youtube music|yt music|youtube)(?:\\s+app)?$",
        RegexOption.IGNORE_CASE)
    /** Apps that start playing from Android's play-from-search themselves. */
    private val PLAY_FROM_SEARCH = setOf("com.spotify.music", "com.google.android.apps.youtube.music")
    /** Words that name nothing to search for: "play some music on Spotify" plays anything. */
    private val GENERIC = setOf("some", "music", "songs", "song", "something", "anything", "a", "the", "my", "me", "tunes", "it", "videos", "video")

    private fun settingsPage(page: String) = Match("settings_page", Action.OpenSettingsPage(page),
        listOf(mapOf("kind" to "foreground", "expect" to "settings", "says" to "Settings is open")))

    /** The time "now" for reminders ([ReminderWords]): a test sets its own. */
    @Volatile var now: () -> java.time.LocalDateTime = { java.time.LocalDateTime.now() }

    private fun reminder(t: String): Match? = when (val r = ReminderWords.parse(t, now()) ?: return null) {
        is ReminderWords.Reminder.Timer -> Match("reminder", Action.SetTimer(r.seconds, r.label, reminder = true))
        is ReminderWords.Reminder.Alarm -> Match("reminder", Action.SetAlarm(r.hour, r.minute, r.label, reminder = true),
            listOf(mapOf("kind" to "alarm", "at" to "%02d:%02d".format(r.hour, r.minute),
                "says" to "a reminder is set for ${com.matthias.valet.data.ClockWords.time(r.hour, r.minute)}")))
        // Another day: an alarm can't wait that long, so the calendar's new event, for the person to save.
        is ReminderWords.Reminder.Event -> Match("calendar_add", Action.AddEvent(r.label, r.day, r.start, 30),
            listOf(mapOf("kind" to "foreground", "expect" to "calendar", "says" to "the calendar is open")), note = EVENT_HINT)
    }

    private fun timer(t: String): Match? {
        for (pattern in TIMER) {
            val m = pattern.matchEntire(t) ?: continue
            val seconds = Spoken.duration(m.groupValues[1]) ?: continue
            if (seconds !in 1..Shortcuts.MAX_TIMER_SECONDS) return null
            return Match("timer", Action.SetTimer(seconds))
        }
        return null
    }

    private fun alarm(request: String): Match? {
        // Its name, at the end or before the time: "… for 6:50 pm labelled Medicine", "an alarm called Gym for 6"
        // (Xiaomi tablet: the model was left to turn MIUI's time wheels, and gave up).
        var t = request
        var label: String? = null
        ALARM_NAMED_FIRST.matchEntire(t)?.let { m -> t = "${m.groupValues[1]} ${m.groupValues[3]}"; label = m.groupValues[2] }
            ?: ALARM_NAMED.matchEntire(t)?.let { m -> t = m.groupValues[1]; label = m.groupValues[2] }
        label = label?.trim()?.trim('"', '\'', '\u201c', '\u201d', '\u2018', '\u2019')?.trim()?.takeIf { it.isNotEmpty() && it.length <= 60 }
        val wake = WAKE.matchEntire(t)
        val m = wake ?: ALARM.matchEntire(t) ?: return null
        // "today" and "tonight", before or after the time: tonight's 7 is 7 pm.
        var said = m.groupValues[1].trim()
        var dayHalf: String? = null
        (TODAY_AFTER.matchEntire(said) ?: TODAY_BEFORE.matchEntire(said))?.let { d ->
            said = d.groupValues[1].ifEmpty { d.groupValues[4] }.trim()
            dayHalf = when (d.groupValues[2].ifEmpty { d.groupValues[3] }.lowercase()) {
                "tonight", "this evening", "this afternoon" -> "pm"; "this morning" -> "am"; else -> null
            }
        }
        val clock = Spoken.clock(said) ?: return null
        val half = clock.half ?: dayHalf
        if (clock.half == null && dayHalf != null && clock.hour == 12) return null // "tonight at 12": noon or midnight? The model asks.
        var hour = clock.hour
        if (half == "pm" && hour in 1..11) hour += 12
        if (half == "am" && hour == 12) hour = 0
        // "Set an alarm for 7": morning or evening? Ask the model. "Wake me at 6" reads as the
        // morning, as "6:30" already does (the clock app shows the time it set).
        if (half == null && clock.hourOnly && hour in 1..12 && wake == null) return null
        val hhmm = "%02d:%02d".format(hour, clock.minute)
        // Android's next alarm, before and after ([AlarmCheck]): Xiaomi's is up to an hour early.
        return Match("alarm", Action.SetAlarm(hour, clock.minute, label),
            listOf(mapOf("kind" to "alarm", "at" to hhmm, "says" to "an alarm is set for ${com.matthias.valet.data.ClockWords.time(hour, clock.minute)}")))
    }
    private const val NAMED_WORDS = "labell?ed|called|named|titled|saying|that says"
    private val ALARM_NAMED = Regex("^(.+?)\\s+(?:$NAMED_WORDS)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ALARM_NAMED_FIRST = Regex("^((?:set|create|make|add)\\s+(?:an?\\s+|my\\s+|the\\s+)?alarm)\\s+(?:$NAMED_WORDS)\\s+(.+?)\\s+((?:for|at)\\s+.+)$",
        RegexOption.IGNORE_CASE)
    private const val DAY_WORDS = "today|tonight|this evening|this afternoon|this morning"
    private val TODAY_AFTER = Regex("^(.+?)\\s+($DAY_WORDS)()()$", RegexOption.IGNORE_CASE)
    private val TODAY_BEFORE = Regex("^()()(?:for\\s+)?($DAY_WORDS)\\s+(?:at\\s+|for\\s+)?(.+)$", RegexOption.IGNORE_CASE)
}
