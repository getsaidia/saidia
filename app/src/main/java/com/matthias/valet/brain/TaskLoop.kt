// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.ScrollTop
import com.matthias.valet.hands.PhoneQuestions
import com.matthias.valet.hands.Router
import com.matthias.valet.hands.GoalFromWords
import com.matthias.valet.hands.PlayCheck
import com.matthias.valet.hands.PlayingScreen
import com.matthias.valet.hands.Redactor
import com.matthias.valet.hands.WhatsAppScreens
import com.matthias.valet.people.People
import com.matthias.valet.people.PersonRequest
import com.matthias.valet.people.PersonResolver
import com.matthias.valet.people.PhoneCalls
import com.matthias.valet.hands.SettingNames
import com.matthias.valet.hands.Skills
import com.matthias.valet.people.WhatsAppCalls
import org.json.JSONArray
import org.json.JSONObject

/**
 * One task run from the app, start to end: the app's copy of play-model's main in --auto
 * mode. A question the phone answers itself first (the battery, the time), then a call or
 * message to a person ("call my mother", "tell mum I'm late": found among the contacts, then
 * done by code), then Valet's router (one simple command, no model), then its skills, then the
 * model step by step. Every step goes to Valet in an envelope, so its checks, stop rules and the
 * person's Allow card ("ask": "phone") apply exactly as for the desktop test tool.
 *
 * [run] blocks for the whole task: run it on a background thread. [stop] asks it to end
 * after the step under way (the notice's Stop button ends Valet's side at once). [pause] is
 * the person taking over: nothing more is sent until [resume], and the screen is read again
 * then, since the person may have changed it.
 */
class TaskLoop(
    valet: Hands,
    private val brain: Brain,
    private val systemPrompt: String,
    private val events: Events,
    private val stepLimit: Int = DEFAULT_STEPS,
    /** For brains off the phone: hides private text before it's sent, and puts it back in replies. */
    private val redactor: Redactor? = null,
    /**
     * Called once, just before the model's first step: a quick task (routed, or a phone
     * question) starts without stepping aside or loading the brain, so that happens here if
     * the model is needed after all. True if it changed the screen (it pressed Home).
     */
    private val beforeModel: () -> Boolean = { false },
    /** The contacts and Valet's links to them, for calls and messages to a person; null: those go to the model. */
    private val people: People? = null,
    /**
     * Takes a shrunk screenshot of the screen as it is now, for brains that can look at one,
     * when [ScreenshotRule] says the text isn't enough. Null: never send screenshots.
     */
    private val screenshots: (() -> Screenshot?)? = null,
    /** Whether the phone has a working internet connection now: tells "offline" from "not responding" ([CloudFailure]). */
    private val online: () -> Boolean = { true },
    /**
     * Whether the phone is on a Wi-Fi Android hasn't validated (a local link, such as a
     * file-sharing app's hotspot): a cloud request is still sent, waited on only
     * [StepDeadline.UNVALIDATED_MS], and if it fails the person hears that the Wi-Fi has no
     * internet, not "not responding" (a Redmi on Xender's Wi-Fi). Never asked for the phone's
     * own model or the person's own server, which often sits on a local network with no internet.
     */
    private val wifiNoInternet: () -> Boolean = { false },
    /** Whether the phone shows the time in 24-hour form: for when a daily limit resets ([CloudFailure.capLine]). */
    private val is24Hour: () -> Boolean = { true },
    /** The battery and Valet's own counters, for the start and end records (data/BatteryLine.kt); null leaves it out. */
    private val battery: () -> JSONObject? = { null },
    /** Waits [Long] ms: before a route's second check ([ACTING_ROUTES]); tests don't wait. */
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    /**
     * Whether something is playing now (Android's AudioManager.isMusicActive); null when that
     * can't be told. A play goal is done only once it's playing ([PLAY_WAIT_MS]).
     */
    private val mediaPlaying: () -> Boolean? = { null },
    /**
     * The media sessions playing now, with their title, artist and album ([PlayCheck]); null when
     * Saidia can't read them (Notification access off). A play goal with a target is done only once
     * that target plays.
     */
    private val nowPlaying: () -> List<PlayCheck.NowPlaying>? = { null },
) {

    /** What the app hears while the task runs, on the loop's thread. */
    interface Events {
        /** A short line for the screen: "Step 3 of 15 · tap [4] item "Wi-Fi"". */
        fun status(line: String) {}
        /** One record for the run's log (start, step and end lines, as play-model's). */
        fun record(line: JSONObject) {}
        /** The model asked the person something (ask_user); their answer, or null if none came. */
        fun askPerson(question: String): String?
        /** Asks Android's own Allow/Deny for [access] in place, and waits: true once allowed. */
        fun askPermission(access: com.matthias.valet.people.NeededAccess): Boolean = false
        /**
         * The which-one question about a person ([PersonResolver.Choice]): its choices one line
         * each, for reading out or tapping (a tap answers with the choice's number), and whether
         * it's asked again. Without its own way, asked as any question.
         */
        fun askChoice(choice: com.matthias.valet.people.PersonResolver.Choice): String? = askPerson(choice.question)
        /** Keeps a screenshot sent with step [step] beside the log; its path for the step's line, or null. */
        fun saveScreenshot(step: Int, jpeg: ByteArray): String? = null
        /** The app's own traffic since the task started (sent, received), when Android counts it. */
        fun traffic(): Pair<Long, Long>? = null
        /** Step [step] began: [doing] in the person's words ("tapping “Search”"), or null while the brain thinks. */
        fun progress(step: Int, doing: String?) {}
        /** The task's result is known: called before the last look at the screen, so "done" can be timed and said at once. */
        fun finished(outcome: Outcome) {}
        /** A cloud step has taken [StepDeadline.SLOW_MS] so far: say "still trying". */
        fun slowCloud() {}
    }

    /**
     * How a task ended, with a line for the person; [action] is the routed command's, for the
     * spoken update; [data]: what it used (null: nothing went off the phone).
     */
    /**
     * [message]: the full line, as logged. [answer]: what the person asked to be told, when there
     * is one (the model's reason when the goal is met, a phone question's answer, the notification
     * summary): shown large where they look, never cut to the bubble's small line. [headline]:
     * the short line beside it ("Done in 3 steps."), so the answer isn't shown twice.
     */
    data class Outcome(val endedBy: String, val message: String, val steps: Int, val action: JSONObject? = null,
                       /** A cloud step failed in one of the PRD's three ways (offline, not responding, daily limit). */
                       val cloudFailure: CloudFailure? = null,
                       val data: DataUsed? = null, val answer: String? = null, val headline: String? = null,
                       /** Where a model's [answer] came from on the screen it last saw: the sender and the kind ([AnswerSource]). */
                       val source: AnswerSource.Source? = null,
                       /** A failed cloud answer's code ([CloudCode]), for the run log: "503 gemini UNAVAILABLE". */
                       val cloudCode: String? = null,
                       /** The app a run that didn't finish left in front ("Calendar"): said, so nothing half-done is left unsaid. */
                       val leftOpen: String? = null,
                       /** The model said done and Saidia's own check (the play check, a value read back) ran and passed. */
                       val verified: Boolean = false) {
        /**
         * Whether Saidia's own code checked a done run: a
         * route's or a skill's check, the play check, a value read back, an answer the phone gave. Not
         * the model's own claim ("done"), nor a step whose result can't be seen ([UNCHECKED], the Clock's
         * stop and snooze, which give nothing back).
         */
        val checked: Boolean get() = status == "done" && (endedBy != "done" || verified) && endedBy != UNCHECKED &&
            !(endedBy == "pattern" && action?.optString("name") == "clock" && action.optString("what") in UNSEEN_CLOCK)

        /**
         * The line to show beside [answer], or the ending in plain words when there's no answer. A
         * run's own [message] keeps what happened inside ("Gave up after 3 steps. The model says: …",
         * "The brain didn't answer in 120 s"), for the run log; the person sees [reason] instead:
         * to them Saidia and its model are one.
         */
        val shortLine: String get() = if (answer != null) headline ?: message else when (endedBy) {
            "done" -> if (verified) "Done." else NOT_CHECKED_LINE
            in PLAIN_ENDINGS -> reason
            else -> message
        }

        /**
         * Why it ended, said and shown: always a real reason in Valet's own words ("No contact is
         * called “Mom”, so nothing was done."), never only "the details are on screen".
         * Never the model's words either, which may quote the screen: where the
         * message carries them, a plain line of Valet's stands in (draft wording).
         */
        val reason: String get() = plainReason + (leftOpen?.takeIf { endedBy in LEFT_OPEN_ENDINGS }?.let { " " + leftOpenLine(it) } ?: "")

        private val plainReason: String get() = when (endedBy) {
            "done" -> if (verified) "Done." else NOT_CHECKED_LINE
            // Short and plain, never "the model". The run log keeps the message.
            "gave_up", "step_limit", "loop_stop", "error" -> COULDNT
            // Saidia's own check says why ("I couldn't finish: Wi-Fi is still off."); the stop rule's own message doesn't.
            "false_done" -> if (message.startsWith("Stopped:")) COULDNT else message
            "brain_offline" -> when (cloudFailure) {
                CloudFailure.DAILY_LIMIT, CloudFailure.EVERYONE_LIMIT -> message
                CloudFailure.OFFLINE -> "The phone is offline, so I couldn't do that."
                CloudFailure.NOT_RESPONDING -> "The cloud isn't answering, so I couldn't do that. Try again in a moment."
                else -> COULDNT
            }
            else -> message
        }

        /**
         * Every run ends one of three ways, for the bubble and the log: "done", "stopped" (by the
         * person: Stop, or "Don't" on the Allow card) or "failed".
         */
        val status get() = when (endedBy) {
            in DONE, UNCHECKED -> "done"
            "stopped", "declined", PRIVATE, TEST_STOP, PAYMENT -> "stopped"
            else -> "failed"
        }
    }

    /**
     * Valet's hands, keeping track of a private screen in front (hands/PrivateScreens.kt), whose
     * text Valet never sends. The task goes on while it needn't read or act in that screen ("turn
     * on the flashlight", "what's my battery", "call Mum"), and ends wherever it would:
     * when Valet refused a request, or the task needs the screen ([needScreen]).
     * The model is told nothing: the task just ends ([run]).
     */
    private val hands: Hands = Hands { request ->
        valet.send(request).also { lines ->
            cards += com.matthias.valet.hands.CardRecord.from(lines)
            val private = PrivateStop.from(lines)
            if (private != null) {
                privateFront = private
                if (private.refused) throw private
                if (seenPrivate.add(private.pkg)) events.record(privateNote(private))
            } else if (PrivateStop.hasScreen(lines)) {
                privateFront = null
            }
        }
    }

    /** Approval cards answered since the last step record: they go into the next one ([CardRecord]). */
    private val cards = mutableListOf<JSONObject>()

    /** The private screen in front at Valet's last answer; null once Valet sent a screen again. */
    private var privateFront: PrivateStop? = null
    /** The private apps already noted in the log, so each is noted once. */
    private val seenPrivate = mutableSetOf<String>()

    /** The task needs the screen in front, and it's private: the task ends there. */
    private fun needScreen(): Nothing = throw privateFront ?: IllegalStateException("no screen and no private screen")

    /** The log's line when the task stops at a private screen: only the app and why, never what's on it. */
    private fun privateRecord(p: PrivateStop) = JSONObject().put("type", "private").put("time", now())
        .put("step", steps).put("package", p.pkg).put("reason", p.reason)

    /** A private screen the task went past without reading it: a note, so "private" records stay the stops. */
    private fun privateNote(p: PrivateStop) = JSONObject().put("type", "note").put("time", now())
        .put("text", "a private screen was in front: Saidia didn't read it").put("package", p.pkg).put("reason", p.reason)

    @Volatile private var stopped = false
    @Volatile private var paused = false
    /** How many times the person took over, and how many of those the loop has caught up with. */
    @Volatile private var takeOvers = 0
    private var seenTakeOvers = 0
    private val handBack = Object()

    fun stop() {
        stopped = true
        synchronized(handBack) { handBack.notifyAll() }
    }

    /** The person takes the phone: takes effect before the next thing is sent to Valet. */
    fun pause() {
        takeOvers++
        paused = true
    }

    /** The person hands the phone back. */
    fun resume() {
        synchronized(handBack) {
            paused = false
            handBack.notifyAll()
        }
    }

    private val startedAt = System.currentTimeMillis()

    private val history = mutableListOf<String>()
    private var steps = 0

    // What the brain was sent and sent back: request and answer bodies, and screenshots.
    private var sentBytes = 0L
    private var receivedBytes = 0L
    private var shotsSent = 0
    private var shotBytes = 0L

    /** The goal of the task running, for the start envelopes. */
    private var taskGoal = ""

    /** The app in front when the run started ([appOf]), for [leftOpen]. */
    private var startApp: String? = null
    /** The run ended on a page Saidia opened itself and didn't read (decision 5): no last look at it. */
    private var unreadEnd = false
    /** Whether [failedCheck] found a check of Saidia's own that ran and passed. */
    private var checkRan = false

    fun run(goal: String): Outcome {
        taskGoal = goal
        events.record(startRecord(goal))
        wordChecks = GoalFromWords.checks(goal)
        playTarget = PlayCheck.target(goal)
        playGoal = playTarget != null
        playingAtStart = if (playGoal) runCatching(mediaPlaying).getOrNull() else null
        valuesBefore = if (wordChecks.isEmpty()) emptyMap() else readValues(wordChecks)
        failingAtStart = wordChecks.filter { !it.met(valuesBefore, valuesBefore) }.toSet()
        var outcome = try {
            runTask(goal).let { o ->
                // A routed task or a skill: no model to tell, so a failed check ends it at once.
                if (o.endedBy !in CHECKED_ENDINGS || o.message == PLAYING_LINE) o // that one is the play check's own
                else failedCheck(goal)?.let { Outcome("false_done", when (it) {
                    OTHER_PLAYING -> otherPlaying()
                    UNSURE_PLAYING -> unsurePlaying()
                    else -> couldntFinish(it)
                }, o.steps) } ?: o
            }
        } catch (e: CloudNotAgreed) {
            Outcome(CLOUD_NOT_AGREED, e.message.orEmpty(), steps)
        } catch (e: SignInNeeded) {
            Outcome(SIGN_IN_NEEDED, e.message.orEmpty(), steps)
        } catch (e: NoNetwork) {
            Outcome("brain_offline", "The phone is offline, so I couldn't do that.", steps, cloudFailure = CloudFailure.OFFLINE)
        } catch (e: ModelMissing) {
            Outcome(MODEL_MISSING, MODEL_MISSING_LINE, steps)
        } catch (e: BrainOffline) {
            // On a cloud failure too: a Wi-Fi with no internet is the likely reason.
            if (cloud && runCatching(wifiNoInternet).getOrDefault(false)) noInternet() else offline(e)
        } catch (e: PrivateStop) {
            // Only the app and why: no text from that screen goes in the log.
            events.record(privateRecord(e))
            Outcome(PRIVATE, e.line, steps)
        }
        if (cloud) deadline.close()
        // A run that didn't finish says what it left in front (a Calendar
        // draft was left open, unsaved, with no word about it). One look, only on those endings.
        // That look is the run's last one, kept as its final screen.
        // No last look at a private screen; and one that comes up only now isn't read either.
        // A private screen in front at the end sends no screen, so final_screen stays empty.
        fun lastLook() = try { ValetLines(hands.send(script(JSONArray()))).screen } catch (e: PrivateStop) { null }
        val early = outcome.endedBy in LEFT_OPEN_ENDINGS && !stopped
        val looked = if (early) lastLook() else null
        if (early) leftOpen(startApp, appOf(looked))?.let { outcome = outcome.copy(leftOpen = it) }
        events.finished(outcome)
        // Nor of a page Saidia opened itself and didn't read (decision 5): nothing of it is saved.
        val final = if (outcome.endedBy == PRIVATE || unreadEnd) null else if (early) looked else lastLook()
        val data = dataUsed()
        val end = endRecord(outcome, brain.label, startedAt).put("final_screen", final ?: JSONObject.NULL)
        data?.let { end.put("data", it.toJson()) }
        batteryNow()?.let { end.put("battery", it) }
        events.record(end)
        return outcome.copy(data = data)
    }

    /** The task's data: Android's count when it has one, else the bodies counted here; null for the phone's own brain. */
    private fun dataUsed(): DataUsed? {
        if (brain.where == Brain.Where.PHONE) return null
        val traffic = events.traffic()?.takeIf { (s, r) -> s + r > 0 }
        return if (traffic != null) DataUsed(traffic.first, traffic.second, shotsSent, shotBytes, measured = true)
        else if (sentBytes + receivedBytes > 0) DataUsed(sentBytes, receivedBytes, shotsSent, shotBytes, measured = false)
        else null // nothing was sent: a routed command or a phone question
    }

    private fun runTask(goal: String): Outcome {
        val start = ValetLines(hands.send(envelope(0, "model", "start", checks = JSONArray())))
        // Null: a private screen is in front, and Valet sent none of it (privateFront).
        var screen: String? = start.screen
        startApp = appOf(screen)
        if (screen == null && privateFront == null) return Outcome("valet_silent", "Saidia didn't answer: is its accessibility service on?", 0)
        if (stopped) return stoppedOutcome()

        // Level 0: a question the phone answers itself, with no model and no taps.
        PhoneQuestions.match(goal)?.let { return answer(goal, screen, it) }

        // "What does Jordan's last message say?": read and quoted, never the model (brief test 14).
        // A chat read from the private screen itself stops; one that opens its app first goes ahead.
        ChatRead.parse(goal)?.let { ask ->
            if (screen == null && ask.app == null) needScreen()
            chatRead(goal, ask, screen)?.let { return it }
        }
        if (stopped) return stoppedOutcome()

        // A call or a message to a person: never the model (PRD tasks 6 and 7).
        if (people != null) PersonRequest.parse(goal, tidy = people.tidyMessages)?.let { return personTask(goal, it, people, screen) }
        // Misheard words in front of a call ("Fias call Mum"): read past them, or ask when only Mum was clear.
        if (people != null) when (val heard = PersonRequest.fromSpeech(goal, tidy = people.tidyMessages)) {
            is PersonRequest.Heard.Clear -> {
                events.record(JSONObject().put("type", "note").put("time", now()).put("text", "read past misheard words: ${heard.text}"))
                return personTask(goal, heard.request, people, screen)
            }
            is PersonRequest.Heard.Guess -> {
                // Draft wording.
                val q = "Did you say \u201c${heard.text}\u201d?"
                events.status("Saidia asks you: $q")
                val said = events.askPerson(q)
                if (stopped) return stoppedOutcome()
                events.record(JSONObject().put("type", "note").put("time", now())
                    .put("text", "asked whether it was \u201c${heard.text}\u201d: " + if (PersonRequest.isYes(said)) "yes" else if (said == null) "no answer" else "no"))
                if (said == null) return Outcome("no_answer", "No answer, so nothing was done.", 0)
                val request = PersonRequest.parse(heard.text, tidy = people.tidyMessages)
                if (!PersonRequest.isYes(said) || request == null) return Outcome("declined", "Okay, I didn't do anything.", 0)
                return personTask(goal, request, people, screen)
            }
            null -> {}
        }

        // Level 1: one simple command Valet does itself.
        val route = ValetLines(hands.send(JSONObject().put("route", goal).toString())).route
        var note: String? = null
        if (route != null) {
            val action = route.getJSONObject("action")
            val checks = route.optJSONArray("checks") ?: JSONArray()
            events.status("${ModelView.describe(action)} (no model needed)")
            events.progress(1, StepWords.of(action, screen))
            val pattern = route.optString("pattern")
            // A page Saidia opens itself, checked only by the app in front: not read, no screenshot,
            // nothing saved. The screen was read just now, at
            // the start, so the checks and the command need no read of their own (the Redmi: 1.1-1.4 s a read of its Home screen).
            val unseenPage = unseenPage(pattern, checks)
            if (checks.length() > 0) hands.send(envelope(0, "valet", "start", checks = checks, modelLoop = false, lookBefore = false))
            // A launch whose page is read: wait for the app by its window, not by reads of the screen before it.
            val done = ValetLines(hands.send(envelope(1, "valet", "action", JSONArray().put(action), modelLoop = false,
                lookBefore = false, lookAfter = !unseenPage, waitApp = !unseenPage && pattern in LAUNCH_ROUTES)))
            var result = done.results.firstOrNull() ?: "failed: no result"
            var met: Boolean? = null
            val doneEnvelope = { envelope(1, "valet", "done", modelLoop = false, lookBefore = !unseenPage) }
            if (checks.length() > 0 && result.startsWith("ok")) {
                var verdict = ValetLines(hands.send(doneEnvelope()))
                if (!verdict.goalMet && pattern in ACTING_ROUTES) {
                    // The clock app may save it a moment later: one more look.
                    pause(RECHECK_MS)
                    verdict = ValetLines(hands.send(doneEnvelope()))
                }
                // An app the route opened may not be in front yet on a slow phone (Samsung, YouTube's search: checked at once,
// failed, and went to the model): look again until it's up.
                var waited = 0L
                // An unread page's look costs nothing (the window only): look more often.
                val poll = if (unseenPage) UNSEEN_POLL_MS else LAUNCH_POLL_MS
                while (!verdict.goalMet && pattern in LAUNCH_ROUTES && waited < LAUNCH_WAIT_MS && !stopped) {
                    pause(poll)
                    waited += poll
                    verdict = ValetLines(hands.send(doneEnvelope()))
                }
                met = verdict.goalMet
                if (!met && verdict.notDone != null) result += "; not done: ${verdict.notDone}"
            }
            history.add("${ModelView.describe(action)} -> $result")
            steps = 1
            events.record(stepRecord(goal, screen, action, result, "valet").put("pattern", route.optString("pattern")))
            if (result.startsWith(HELD_BACK)) return Outcome("held", "No answer on the card in time, so I didn't do it.", 1)
            if (pattern == "close_app") return closed(action, result)
            if (pattern in PLAY_ROUTES && result.startsWith("ok")) {
                // Played from the app's own search: done once what was asked for plays. YouTube's search
                // never plays by itself, and a miss goes on to the model, from the screen as it is now.
                var now = done.screen ?: screen
                var waited = 0L
                while (pattern == "play_search" && !stopped) {
                    if (playingEarly(now)) {
                        events.record(JSONObject().put("type", "note").put("time", now()).put("text", "playing: the app's own search played it"))
                        return Outcome("check_success", PLAYING_LINE, 1, action)
                    }
                    if (waited >= PLAY_ROUTE_WAIT_MS) break
                    pause(PLAY_POLL_MS)
                    waited += PLAY_POLL_MS
                    now = ValetLines(hands.send(script(JSONArray()))).screen ?: now
                }
                if (stopped) return stoppedOutcome()
                // The model goes on with none of the route's checks: Spotify being open isn't the goal
                // (Xiaomi tablet: the model's tap ended the run "goal met").
                screen = ValetLines(hands.send(envelope(0, "model", "start", checks = JSONArray()))).screen ?: now
                if (stopped) return stoppedOutcome()
            } else if (result.startsWith("ok") && met != false) {
                // The picker for two copies took the second, as asked: the ending says so.
                val ended = if (result.startsWith(com.matthias.valet.hands.DualApps.SECOND_RESULT)) JSONObject(action.toString()).put("copy", "second") else action
                return Outcome("pattern".also { unreadEnd = unseenPage && done.screen == null }, (StepWords.done(ended) ?: "Done: ${ModelView.describe(action)}") +
                    (route.optString("note").takeIf { it.isNotEmpty() }?.let { ". $it" } ?: ""), 1, ended)
            }
            // It ran, but its check can't see it: never the same goal to the model to do again
            // (the model then switched the person's own alarms on and off).
            else if (result.startsWith("ok") && pattern in ACTING_ROUTES) return Outcome(UNCHECKED, uncheckedLine(pattern, action), 1, action)
            // The model takes the original goal from here. A page that wasn't read is read now, with the
            // full private check, before the model sees any of it.
            if (pattern !in PLAY_ROUTES || !result.startsWith("ok")) screen = if (unseenPage && done.screen == null)
                ValetLines(hands.send(script(JSONArray()))).screen ?: screen else done.screen ?: screen
            unreadEnd = false
            if (stopped) return stoppedOutcome()
        } else {
            // Level 2: one of Valet's hand-written skills. A settings search that finds nothing
            // tries the setting's other names ("screen timeout" is "Sleep" on Xiaomi) first.
            events.progress(1, "checking Saidia's skills")
            var triedName: String? = null
            var skill = ValetLines(hands.send(JSONObject().put("skill", goal).toString()))
            if (skill.skillEnd != null && skill.skillEnd != "none") {
                val id = skill.skillStart?.optString("id") ?: "?"
                fun record(asked: String) {
                    skill.skillSteps.forEach { history.add(it) }
                    val handover = skill.skillHandover
                    val result = if (skill.skillEnd == "done") "ok" else "failed: ${handover?.optString("why") ?: "the skill stopped"}"
                    steps = 1
                    events.record(stepRecord(goal, screen, JSONObject().put("skill", id), result, "valet")
                        .put("skill", id).put("skill_steps", JSONArray(skill.skillSteps))
                        .apply { if (asked != goal) put("skill_asked", asked) })
                }
                record(goal)
                // A step that ran before its page was up (Settings' search page on a fast Pixel 7) gets one more try under the person's own words before
                // the other names, which would otherwise be tried in its place.
                if (id == SETTINGS_SEARCH && skill.skillEnd != "done" && Skills.tooEarly(skill.skillHandover?.optString("why"))) {
                    if (stopped) return stoppedOutcome()
                    val again = ValetLines(hands.send(JSONObject().put("skill", goal).toString()))
                    if (again.skillEnd != null && again.skillEnd != "none") { skill = again; record(goal) }
                }
                if (id == SETTINGS_SEARCH && skill.skillEnd != "done") {
                    for (other in SettingNames.alternatives(goal).take(MAX_OTHER_NAMES)) {
                        if (stopped) return stoppedOutcome()
                        events.progress(1, "trying \u201c${other.name}\u201d")
                        val again = ValetLines(hands.send(JSONObject().put("skill", other.goal).toString()))
                        if (again.skillEnd == null || again.skillEnd == "none") break
                        skill = again
                        triedName = other.name
                        record(other.goal)
                        if (skill.skillEnd == "done") break
                    }
                }
                if (skill.skillEnd == "done") return Outcome("skill",
                    // Which skill did it is in the run log ("skill_start"); the person sees what happened.
                    if (triedName == null) "Done."
                    else "Found it as \u201c${triedName.replaceFirstChar { it.uppercase() }}\u201d.", 1)
                val handover = skill.skillHandover
                val fresh = ValetLines(hands.send(envelope(0, "valet", "start", checks = handover?.optJSONArray("checks") ?: JSONArray())))
                screen = fresh.screen ?: skill.screen ?: screen
                note = handover?.optString("note")?.takeIf { it.isNotEmpty() }
                // The handover's new start clears Valet's own Stop flag: ours decides.
                if (stopped) return stoppedOutcome()
            } else {
                // "Order me food on chow deck": open the app it names first, then the model works inside it.
                namedAppFirst(goal, screen)?.let { screen = it }
                if (stopped) return stoppedOutcome()
            }
        }
        // The model needs the screen: a private one in front ends the task before anything is sent
        // (and before Gemma is loaded for it).
        if (privateFront != null) needScreen()
        if (beforeModel()) {
            val fresh = ValetLines(hands.send(envelope(0, "model", "start", checks = JSONArray())))
            screen = fresh.screen ?: screen
        }
        if (privateFront != null) needScreen()
        return loop(goal, screen ?: needScreen(), note)
    }

    /**
     * The app named at the end of [goal] ([Router.namedApp]), opened by its very name before the
     * model starts, so the model begins inside it. A food order: "Can you
     * order me food on chow deck" went to the model on Home, whose find_and_tap scrolled 8 times,
     * decided the app wasn't installed and offered to install it. Returns the screen after it
     * opened, or null when no app has that name (then nothing is said or logged as a step, and the
     * model has the request as it was).
     */
    private fun namedAppFirst(goal: String, screen: String?): String? {
        // A request the router has a pattern for ("Play Burna Boy on Spotify": play_search) is the pattern's.
        if (com.matthias.valet.hands.Router.route(goal) != null) return null
        val name = com.matthias.valet.hands.Router.namedApp(goal) ?: return null
        val action = JSONObject().put("action", "open_app").put("name", name).put("strict", true)
        val done = ValetLines(hands.send(envelope(1, "valet", "action", JSONArray().put(action), modelLoop = false)))
        val result = done.results.firstOrNull() ?: return null
        if (!result.startsWith("ok")) {
            events.record(JSONObject().put("type", "note").put("time", now()).put("text", "no app called that: the model starts where it is"))
            return null
        }
        events.status("${ModelView.describe(action)} (no model needed)")
        events.progress(1, StepWords.of(action, screen))
        history.add("${ModelView.describe(action)} -> $result")
        steps = 1
        events.record(stepRecord(goal, screen, action, result, "valet").put("pattern", NAMED_APP))
        return done.screen ?: screen
    }

    /**
     * "Call my mother", "tell my mother I'm running late": find the contact (asking the person
     * if the relation isn't linked yet, or if two contacts could match), then one trusted
     * script. A call goes through the person's OK on the card, then rings: by phone, or in
     * WhatsApp when the person named it ("call mum on WhatsApp"), checked first (installed,
     * Contacts allowed, the contact on WhatsApp). A call in any other app, or a video call with
     * no app, ends plainly before anything: never a phone call instead. A message opens
     * WhatsApp's chat with that number and the text in the box (WhatsApp's own link), then
     * send_message checks the chat, shows the exact read-back, sends only on the person's yes,
     * and checks the text shows in the chat. Whatever happens, the model never takes over.
     */
    private fun personTask(goal: String, request: PersonRequest, people: People, screen: String?): Outcome {
        events.record(JSONObject().put("type", "route").put("time", now()).put("to", "person")
            .put("kind", request.kind.name.lowercase()).put("app", request.app ?: JSONObject.NULL))
        fun ended(endedBy: String, why: String): Outcome {
            events.record(JSONObject().put("type", "note").put("time", now()).put("text", "person: $why"))
            return Outcome(endedBy, why, 0)
        }
        if (request.kind == PersonRequest.Kind.Call && !request.callable) {
            return ended("call_app_unsupported", if (request.app != null) "Saidia can call by phone or on WhatsApp. " +
                "It can't call on ${request.app} yet. Nothing was done."
            else "Saidia can make video calls on WhatsApp only: say \u201cvideo call ${request.splits.first().who} on WhatsApp\u201d. Nothing was done.")
        }
        // A tablet, or a phone with no SIM, can't make phone calls: say so before asking who.
        if (request.kind == PersonRequest.Kind.Call && request.app == null) {
            val line = people.phoneLine()
            PhoneCalls.cantCall(line, request.splits.first().who)?.let { return ended(PhoneCalls.endedBy(line), it) }
        }
        // The permission first, in place, then the relation question, then the card.
        if (PersonResolver.needsContacts(request, people.links) && !people.mayReadContacts) {
            val access = com.matthias.valet.people.NeededAccess.Contacts
            events.status(access.reason)
            val allowed = events.askPermission(access)
            if (stopped) return stoppedOutcome()
            if (!allowed || !people.mayReadContacts) return ended("no_contacts_access", access.refused)
        }
        // No contact of WhatsApp's own account here at all: said at once, before any which-one question.
        // It took two rounds and 53 s to end not_on_whatsapp (Xiaomi tablet).
        // Not set up, or a linked device of another phone (Xiaomi tablet): neither
        // puts WhatsApp's call rows in the phone's contacts, and Saidia can't tell which from here.
        // A message is unaffected: it opens the chat by its link.
        if (request.kind == PersonRequest.Kind.Call && request.app == PersonRequest.WHATSAPP && people.whatsAppSetUp() == false) {
            return ended(WHATSAPP_NO_CALLS_HERE, WHATSAPP_NOT_SET_UP)
        }
        events.status("Finding who you mean (no model needed)")
        events.progress(1, "finding who you mean")
        val found = PersonResolver(people, askChoice = { c -> events.status("Saidia asks you: ${c.question}"); events.askChoice(c) }) { q ->
            events.status("Saidia asks you: $q"); events.askPerson(q)
        }.resolve(request)
        if (stopped) return stoppedOutcome() // Stop while Valet was asking who
        if (found is PersonResolver.Result.Failed) {
            events.record(JSONObject().put("type", "note").put("time", now()).put("text", "person: ${found.why}"))
            return Outcome(found.endedBy, found.why, 0)
        }
        val contact = (found as PersonResolver.Result.Found).contact
        val calling = request.kind == PersonRequest.Kind.Call
        val inWhatsApp = calling && request.app == PersonRequest.WHATSAPP
        val actions = JSONArray()
        val checks = JSONArray()
        if (inWhatsApp) {
            val row = when (val check = people.whatsAppCall(contact, request.video)) {
                is WhatsAppCalls.Check.Ready -> check.row
                WhatsAppCalls.Check.NotInstalled -> return ended("whatsapp_not_installed",
                    "WhatsApp isn't installed on this phone. No call was made.")
                // Asked before the search: only taken away in the middle of the task gets here. Draft wording.
                WhatsAppCalls.Check.NoContactsAccess -> return ended("no_contacts_access",
                    "Saidia can't access your contacts, so it can't find ${contact.name} in WhatsApp. No call was made.")
                // The person as saved, and which number: several may share the name (draft wording).
                WhatsAppCalls.Check.NotOnWhatsApp -> return ended("not_on_whatsapp",
                    "I couldn't find ${contact.name} (${com.matthias.valet.people.ContactMatch.endingOf(contact.number)}) on WhatsApp, so no call was made.")
            }
            actions.put(JSONObject().put("action", "shortcut").put("name", "whatsapp_call").put("row", row)
                .put("contact", contact.name).put("video", request.video))
            // A call seen at all counts, though the person hung up at once ([CallWatch]); else WhatsApp in front.
            checks.put(JSONObject().put("kind", "call").put("expect", "^com\\.whatsapp$").put("says", "WhatsApp's call started"))
            events.status("Calling ${contact.name} on WhatsApp: waiting for your OK")
            events.progress(1, (if (request.video) "video calling " else "calling ") + "${contact.name} on WhatsApp")
        } else if (calling) {
            val call = JSONObject().put("action", "shortcut").put("name", "call").put("number", contact.number).put("contact", contact.name)
            // Two SIMs: the phone's default goes with the call and the card names it. With none, the
            // card offers each SIM and the person picks, never the model.
            when (val plan = people.callingSims()) {
                is PhoneCalls.SimPlan.Use -> call.put("sim", plan.sim.toJson())
                is PhoneCalls.SimPlan.Ask -> call.put("sims", JSONArray(plan.options.map { it.toJson() }))
                PhoneCalls.SimPlan.Phone -> {}
            }
            actions.put(call)
            // A call placed counts, though the person ended it at once; else the dialler open with the
            // number (the person taps Call). The dialler alone was the check: a call hung up straight
            // away ended "failed" (Xiaomi tablet).
            checks.put(JSONObject().put("kind", "call").put("expect", CALL_APPS).put("says", "the call was placed, or the dialler is open"))
            events.status("Calling ${contact.name}: waiting for your OK")
            events.progress(1, "calling ${contact.name}")
        } else {
            val text = found.split.text ?: return Outcome("error", "There was no message to send.", 0)
            // "by SMS": the messages app, filled in, for the person to send.
            if (request.sms) return textBySms(goal, screen, contact, found, text)
            // WhatsApp set up here, and its synced contacts have no row for this number: it isn't on
            // WhatsApp (or not synced yet). Said before anything opens: the chat link sent WhatsApp to
            // its contact picker instead (Xiaomi tablet). Calls check the same rows.
            // WhatsApp's own "Message" row for this contact: the chat opens by it, a first chat too.
            val chatRow = people.whatsAppChatRow(contact)
            // Not on WhatsApp, or no WhatsApp here: a text by SMS instead, filled in for the person to
            // send (SMS when they say so or the contact isn't on WhatsApp).
            val onWhatsApp = if (chatRow != null) null else people.whatsAppCall(contact, false)
            if (onWhatsApp == WhatsAppCalls.Check.NotInstalled) return textBySms(goal, screen, contact, found, text,
                instead = "WhatsApp isn't on this phone, so I wrote it as a text.")
            if (chatRow == null && people.whatsAppSetUp() == true && onWhatsApp == WhatsAppCalls.Check.NotOnWhatsApp) {
                return textBySms(goal, screen, contact, found, text, instead = "I couldn't find ${contact.name} " +
                    "(${com.matthias.valet.people.ContactMatch.endingOf(contact.number)}) on WhatsApp, so I wrote it as a text.")
            }
            val number = people.international(contact.number)
            if (number == null && chatRow == null) return Outcome("no_country",
                "${contact.name}'s number (${contact.number}) has no country code, and Saidia can't tell this phone's country. " +
                    "Save it with + and the country code, then try again.", 0)
            actions.put(JSONObject().put("action", "shortcut").put("name", "whatsapp_chat").put("text", text).apply {
                number?.let { put("number", it) }
                chatRow?.let { put("row", it) }
            })
            // The number too: WhatsApp may title the chat with it when it has no name for them (last nine digits match).
            actions.put(JSONObject().put("action", "send_message").put("name", contact.name).put("text", text)
                .put("number", number ?: contact.number.filter { it.isDigit() }))
            events.status("Opening WhatsApp with ${contact.name}: you'll see the message before it's sent")
            events.progress(1, "opening ${contact.name}'s chat in WhatsApp")
        }
        if (checks.length() > 0) hands.send(envelope(0, "valet", "start", checks = checks, modelLoop = false))
        if (stopped) return stoppedOutcome()
        var done = ValetLines(hands.send(envelope(1, "valet", "action", actions, modelLoop = false)))
        var result = done.results.firstOrNull { !it.startsWith("ok") } ?: done.results.lastOrNull() ?: "failed: no result"
        if (!calling && !whatsAppInFront(result, done.screen)) {
            // WhatsApp hadn't come up when the send began: open it once more (nothing was typed or sent).
            events.record(JSONObject().put("type", "note").put("time", now()).put("text", "WhatsApp wasn't in front: opening it again"))
            if (stopped) return stoppedOutcome()
            done = ValetLines(hands.send(envelope(1, "valet", "action", actions, modelLoop = false)))
            result = done.results.firstOrNull { !it.startsWith("ok") } ?: done.results.lastOrNull() ?: "failed: no result"
            if (!whatsAppInFront(result, done.screen)) {
                events.record(stepRecord(goal, screen, actions.getJSONObject(actions.length() - 1), result, "valet")
                    .put("pattern", "message_person").put("linked_now", found.linkedNow))
                steps = 1
                return Outcome(APP_NOT_OPEN, "WhatsApp didn't open, so nothing was sent.", 1) // draft wording
            }
        }
        var met: Boolean? = null
        if (checks.length() > 0 && result.startsWith("ok")) {
            val verdict = ValetLines(hands.send(envelope(1, "valet", "done", modelLoop = false)))
            met = verdict.goalMet
            if (!met && verdict.notDone != null) result += "; not done: ${verdict.notDone}"
        }
        val pattern = if (inWhatsApp) "call_person_whatsapp" else if (calling) "call_person" else "message_person"
        steps = 1
        history.add("$pattern ${contact.name} -> $result")
        events.record(stepRecord(goal, screen, actions.getJSONObject(actions.length() - 1), result, "valet").put("pattern", pattern)
            .put("linked_now", found.linkedNow))
        val nothing = if (calling) "No call was made." else "Nothing was sent."
        return when {
            "the person said no on the phone" in result -> Outcome("declined", "You said no. $nothing", 1)
            result.startsWith(HELD_BACK) && calling -> Outcome("held", "No answer on the card in time. $nothing", 1)
            result.startsWith(HELD_BACK) -> {
                // No answer on the card: take back the text in the box, as the model loop does.
                val send = actions.getJSONObject(actions.length() - 1)
                val cleared = ValetLines(hands.send(script(JSONArray().put(JSONObject(send.toString()).put("cancel", true)))))
                    .results.firstOrNull() ?: "failed: no result"
                events.record(JSONObject().put("type", "note").put("time", now()).put("text", "no answer on the card: $cleared"))
                Outcome("held", "No answer on the card in time. $nothing" +
                    if (cleared.startsWith("ok")) " The text is cleared from the box." else " The text may still be in WhatsApp's box.", 1)
            }
            // Before "done": WhatsApp's welcome screen is WhatsApp in front too.
            (!calling || inWhatsApp) && done.screen?.let { WhatsAppScreens.notSetUp(it) } == true ->
                Outcome("whatsapp_not_set_up", "WhatsApp isn't set up on this phone yet. Open it and sign in first. $nothing", 1)
            // "pattern", as the router's: the bubble and the log count it as done.
            // Android didn't show the call, so the dialler was left for the person to tap Call: that line
            // stands even when the check can't see the dialler any more (they called and hung up already, Redmi), never "I started the call".
            result.startsWith("ok") && (met != false || (calling && !inWhatsApp && PhoneCalls.onlyDialler(result))) -> Outcome("pattern",
                if (!calling) "Sent to ${contact.name} on WhatsApp: \u201c${found.split.text}\u201d. It shows in the chat."
                else if (inWhatsApp) (if (request.video) "Video calling" else "Calling") + " ${contact.name} on WhatsApp."
                else PhoneCalls.doneLine(result, contact.name, contact.number), 1,
                // Only the dialler open: the spoken line says to tap Call, not "Calling".
                // The SIM it went from, so the spoken ending names it too ("Calling Mum from Work").
                JSONObject(actions.getJSONObject(actions.length() - 1).toString()).apply {
                    if (PhoneCalls.onlyDialler(result)) put("dialler", true)
                    if (calling && !inWhatsApp) PhoneCalls.from(result, contact.name)?.let { put("from", it) }
                })
            // WhatsApp said so, or showed its picker instead of the chat: the link's number led to no chat
            // (Xiaomi tablet: the picker came up and the send looked for the chat on it).
            // Only the number's last four digits, as everywhere (draft wording).
            !calling && done.screen?.let { NOT_ON_WHATSAPP.containsMatchIn(it) } == true ->
                Outcome("not_on_whatsapp", "${contact.name} (${com.matthias.valet.people.ContactMatch.endingOf(contact.number)}) " +
                    "doesn't seem to be on WhatsApp with that number. $nothing", 1)
            !calling && result.startsWith("failed: no chat called") ->
                // Not "they aren't on WhatsApp": they may be, and the picker can come up all the same.
                Outcome(WHATSAPP_NO_CHAT, "WhatsApp didn't open a chat with ${contact.name} " +
                    "(${com.matthias.valet.people.ContactMatch.endingOf(contact.number)}). $nothing", 1)
            else -> Outcome("failed", personFailure(result, met, calling, inWhatsApp, contact.name), 1)
        }
    }

    /** Reads what the question needs from Android ([PhoneQuestions]) and answers it in one step. */
    /**
     * Opens the app (if named), taps [ChatRead.Ask.who]'s chat on its list, and quotes the newest
     * message on their side. Null when it can't (no such chat on screen, a chat it can't tell
     * apart, no message from them): the model then carries on from wherever this left the phone.
     */
    private fun chatRead(goal: String, ask: ChatRead.Ask, start: String?): Outcome? {
        var screen = start
        fun act(action: JSONObject): Boolean {
            events.status("${ModelView.describe(action)} (no model needed)")
            events.progress(steps + 1, StepWords.of(action, screen))
            val done = ValetLines(hands.send(envelope(steps + 1, "valet", "action", JSONArray().put(action), modelLoop = false)))
            val result = done.results.firstOrNull() ?: "failed: no result"
            steps++
            history.add("${ModelView.describe(action)} -> $result")
            events.record(stepRecord(goal, screen, action, result, "valet").put("pattern", "chat_read"))
            screen = done.screen ?: screen
            return result.startsWith("ok")
        }
        if (ask.app != null && !act(JSONObject().put("action", "open_app").put("name", ask.app))) return null
        if (stopped) return null
        val now = screen ?: needScreen() // the app it opened is private too
        if (!ChatRead.inChatWith(now, ask.who)) {
            val row = ChatRead.rowFor(now, ask.who) ?: return null
            if (!act(JSONObject().put("action", "tap").put("element", row))) return null
            if (stopped) return null
        }
        val messages = ValetLines(hands.send(JSONObject().put("chat_read", JSONObject()).toString())).chat ?: return null
        val text = ChatRead.lastFromThem(messages) ?: return null
        val who = ask.who.replaceFirstChar { it.uppercase() }
        return Outcome("chat_read", "Read $who\u2019s last message.", steps,
            answer = "$who\u2019s last message: \u201c$text\u201d", headline = "$who\u2019s last message")
    }

    private fun answer(goal: String, screen: String?, kind: PhoneQuestions.Kind): Outcome {
        val query = JSONObject().put("query", JSONArray(kind.needs))
        val values = if (kind.needs.isEmpty()) emptyMap() else PhoneQuestions.values(hands.send(query.toString()))
        val text = PhoneQuestions.answer(kind, values, java.time.LocalDateTime.now())
        if (text == PhoneQuestions.SHOW_ALARMS) return showAlarms(goal, screen, query)
        events.status(text)
        history.add("read ${kind.name.lowercase()} -> ok: $text")
        steps = 1
        events.record(stepRecord(goal, screen, query.put("question", kind.name.lowercase()), "ok: $text", "valet")
            .put("pattern", "phone_question"))
        return Outcome("answer", text, 1, answer = text, headline = "Answered on the phone.")
    }

    /**
     * "When's my next alarm?" on a phone whose next alarm is early (Xiaomi's Clock, [AlarmCheck.earlyOn]):
     * no time is said, since a wrong one could make someone late. The Clock's
     * alarm list opens instead, as "show my alarms" does.
     */
    private fun showAlarms(goal: String, screen: String?, query: JSONObject): Outcome {
        val action = JSONObject().put("action", "shortcut").put("name", "clock").put("what", com.matthias.valet.hands.ClockKind.SHOW_ALARMS.word)
        val done = ValetLines(hands.send(envelope(1, "valet", "action", JSONArray().put(action), modelLoop = false)))
        val result = done.results.firstOrNull() ?: "failed: no result"
        history.add("${ModelView.describe(action)} -> $result")
        steps = 1
        events.record(stepRecord(goal, screen, query.put("question", "next_alarm"), "ok: next alarm early on this phone; showing the alarms", "valet")
            .put("pattern", "phone_question"))
        events.record(stepRecord(goal, screen, action, result, "valet").put("pattern", "clock_show"))
        return if (result.startsWith("ok")) Outcome("pattern", ALARMS_SHOWN, 1, action)
            else Outcome("answer", ALARMS_NOT_SHOWN, 1, answer = ALARMS_NOT_SHOWN, headline = "Answered on the phone.")
    }

    /** The model's steps, as play-model's run_loop in --auto mode. */
    private fun loop(goal: String, firstScreen: String, firstNote: String?): Outcome {
        var screen = firstScreen
        var note = firstNote
        // After a routed step that didn't finish it, the model's steps go on from there (not "step 1" twice).
        var step = steps + 1
        // What the router decided, for reading a run back: no pattern, skill or person path took it.
        events.record(JSONObject().put("type", "route").put("time", now()).put("to", "model"))
        var lastAction: String? = null
        while (true) {
            if (stopped) return stoppedOutcome()
            when (waitForHandBack()) {
                HandBack.NotTaken -> {}
                HandBack.TimedOut -> return Outcome("taken_over", "Ended: you paused it and didn't tap Carry on within " +
                    "${TAKE_OVER_MAX_MS / 60_000} minutes.", steps)
                HandBack.Stopped -> return stoppedOutcome()
                HandBack.HandedBack -> {
                    // The person may have moved anywhere: read the screen again, and say so.
                    screen = ValetLines(hands.send(script(JSONArray()))).screen
                        ?: if (privateFront != null) needScreen() else return Outcome("valet_silent", "Saidia stopped answering.", steps)
                    note = HANDED_BACK_NOTE
                    lastAction = null
                }
            }
            val schema = ModelView.replySchemaFor(screen, lastAction)
            val userText = ModelView.view(goal, screen, history, step, stepLimit, note,
                allowed = ModelView.allowedActions(screen, lastAction))
            val shot = screenshotFor(step, screen, note)
            events.status("Step $step of $stepLimit · asking ${brain.label}" + if (shot.image != null) " (with a screenshot)" else "")
            events.progress(step, null)
            val turn = ask(userText, schema, shot)
            if (stopped) return stoppedOutcome()
            if (takeOvers != seenTakeOvers) {
                // The reply was chosen for a screen the person is now changing: set it aside and
                // ask again, on the screen they hand back.
                events.record(JSONObject().put("type", "note").put("time", now())
                    .put("text", "the person took over during step $step: the model's reply was set aside")
                    .put("model_output", turn.reply.text))
                continue
            }
            steps = step
            val (goalMet, reason) = ModelView.judgement(turn.reply.text)
            val (cleaned, error) = if (goalMet) JSONObject().put("action", "done") to null else ModelView.clean(turn.reply.text)
            val narrowed = mapOf("schema_actions" to JSONArray(ModelView.schemaActions(schema)),
                "schema_elements" to ModelView.schemaElements(schema).size)

            if (cleaned == null) {
                // The reply wasn't a usable action: a failed step the model sees next time.
                history.add("(invalid reply) -> failed: $error")
                events.record(stepRecord(goal, screen, null, "failed: $error", "model", turn, userText, narrowed))
                val verdict = ValetLines(hands.send(envelope(step, "model", "invalid")))
                verdict.stop?.let { return stopOutcome(it) }
                note = verdict.note
                step++
                continue
            }
            val action = restored(cleaned)
            val before = screen
            var result: String
            var verdict: ValetLines? = null
            when (action.getString("action")) {
                "ask_user" -> {
                    verdict = ValetLines(hands.send(envelope(step, "model", "ask_user", check = action)))
                    verdict.stop?.takeIf { it.first in STUCK }?.let { return stuck(goal, before, action, it, turn, userText, narrowed) }
                    events.status("Saidia asks you: ${action.optString("question")}")
                    events.progress(step, StepWords.of(action, before))
                    val answer = events.askPerson(action.optString("question"))
                    result = "answer: ${answer?.takeIf { it.isNotBlank() } ?: "(no answer)"}"
                    playAnswer(answer)
                    // The answer box took focus while the person typed: the app behind
                    // may have moved, so the next step reads the screen as it is now.
                    if (!stopped) ValetLines(hands.send(script(JSONArray()))).screen?.let { screen = it }
                }
                "done" -> result = "ok"
                else -> {
                    events.status("Step $step of $stepLimit · ${ModelView.explain(action, before)}")
                    events.progress(step, StepWords.of(action, before))
                    // "Latest" means the real top of the list: in such a goal
                    // the model's scroll up goes all the way, confirmed ([ScrollTop]).
                    val toTop = ScrollTop.wantsTop(goal) && action.optString("action") == "scroll" &&
                        action.optString("direction") == "up"
                    val sent = if (toTop) JSONObject().put("action", "scroll_to_top")
                        .apply { if (action.has("element")) put("element", action.get("element")) } else action
                    verdict = ValetLines(hands.send(envelope(step, "model", "action", JSONArray().put(sent))))
                    verdict.stop?.takeIf { it.first in STUCK }?.let { return stuck(goal, before, action, it, turn, userText, narrowed) }
                    result = verdict.results.firstOrNull() ?: "failed: no result"
                    if (toTop && result == ScrollTop.NOT_CONFIRMED) {
                        // Never read a guess: Valet's own line, and the model isn't asked again. Draft wording.
                        events.record(stepRecord(goal, before, action, result, "model", turn, userText, narrowed).put("ran", "scroll_to_top"))
                        return Outcome(NOT_AT_TOP, "I couldn't get to the top of the list, so I didn't read anything from it.", step)
                    }
                    if (toTop) narrowedRan = "scroll_to_top"
                    var after = verdict.screen
                    if (result.startsWith(HELD_BACK) && after != null && "the person said no on the phone" !in result &&
                        action.optString("action") == "send_message") {
                        // Nobody answered the card: take back the typed draft, as play-model's clear_draft.
                        val cleared = ValetLines(hands.send(script(JSONArray().put(JSONObject(action.toString()).put("cancel", true)))))
                        result = "$result; ${cleared.results.firstOrNull() ?: "failed: no result"}"
                        after = cleared.screen ?: after
                    }
                    if (after == null && !verdict.finished) return Outcome("valet_silent", "Saidia stopped answering.", steps)
                    result = ModelView.noteResult(action, result, before, after)
                    if (after != null) screen = after
                }
            }
            if (result.startsWith(com.matthias.valet.hands.PaymentStep.RESULT)) {
                // The next step would pay: Saidia stopped before it, and the screen stays for the person.
                events.record(stepRecord(goal, before, action, result, "model", turn, userText, narrowed))
                return Outcome(PAYMENT, com.matthias.valet.hands.PaymentStep.LINE, step)
            }
            verdict?.warn?.let { result += "; $it" }
            history.add("${ModelView.named(action, before)} -> $result")
            events.record(stepRecord(goal, before, action, result, "model", turn, userText, narrowed)
                .apply { narrowedRan?.let { put("ran", it) } })
            narrowedRan = null

            // A play goal is done once it plays, whether or not the model sees it (Xiaomi tablet): Saidia looks after every step and ends there, saying nothing.
            if (playGoal && action.getString("action") != "done" && playingEarly(screen)) {
                events.record(JSONObject().put("type", "note").put("time", now()).put("text", "playing: Saidia's own check ended the task"))
                return Outcome("check_success", PLAYING_LINE, step)
            }

            if (action.getString("action") == "done") {
                // A question the model ended with a note about it ("The user is asking what we can do"),
                // not an answer: never "Done", never that note.
                if (goalMet && com.matthias.valet.voice.Endings.kindOf(goal) == com.matthias.valet.voice.Endings.Kind.QUESTION &&
                    reason != null && NARRATION.containsMatchIn(reason)) {
                    return Outcome(UNANSWERED, UNANSWERED_LINE, step)
                }
                // Saidia's own check ("Play …" is done only once it plays, Wi-Fi on only once Android
                // says so): the model hears the fact, at most twice per check, then the run ends.
                checkRan = false
                if (goalMet) failedCheck(goal, screen)?.let { fact ->
                    // Something else plays: "Saidia checked: Essence is playing, not Burna Boy.". Without a title to name, the run ends plainly.
                    // No agreed words for the model here: the run ends plainly.
                    if (fact == UNSURE_PLAYING) return Outcome("false_done", unsurePlaying(), step)
                    val told = checkNotes.merge(fact, 1, Int::plus)!!
                    val said = if (fact == OTHER_PLAYING) otherFact() ?: return Outcome("false_done", otherPlaying(), step) else fact
                    if (told > MAX_CHECK_NOTES) return Outcome("false_done", when (fact) {
                        NOTHING_PLAYING -> NOT_PLAYING
                        OTHER_PLAYING -> otherPlaying()
                        else -> couldntFinish(fact)
                    }, step)
                    note = checkNote(said)
                    events.record(JSONObject().put("type", "note").put("time", now()).put("check_note", note).put("told", told))
                    if (!stopped) ValetLines(hands.send(script(JSONArray()))).screen?.let { screen = it }
                    step++
                    continue
                }
                // Chat: answered in the first reply, nothing opened (ChatAnswer): the answer, said in full.
                if (!checkRan && ChatAnswer.isChat(goal, firstReply = step == 1 && lastAction == null, goalMet = goalMet, reason = reason, screen = before)) {
                    return Outcome(CHAT, "Answered in 1 step. The model says: $reason", step, answer = reason, headline = ChatAnswer.HEADLINE)
                }
                // Saidia's own check ran and passed: checked, not only the model's word.
                return if (goalMet) Outcome("done", "Done in ${plural(step)}." + (reason?.let { " The model says: $it" } ?: ""), step,
                    answer = reason?.takeIf { it.isNotBlank() }, headline = "Done in ${plural(step)}.",
                    source = reason?.takeIf { it.isNotBlank() }?.let { AnswerSource.of(it, before) }, verified = checkRan)
                // The model gave up, but Android says it's done: Saidia's own check, which failed at the
                // start, is met now (the Samsung's auto-rotate was off, the model unsure).
                else checkedDone()?.let { Outcome(CHECKED, it, step) }
                    ?: Outcome("gave_up", "Gave up after ${plural(step)}." + (reason?.let { " The model says: $it" } ?: ""), step)
            }
            lastAction = action.getString("action")
            // A play goal is done only by the play check: a route's "the app is open" can't end it
            // (Xiaomi tablet: Spotify open, nothing playing, the run ended).
            if (verdict?.goalMet == true && !playGoal) return Outcome("check_success", "Done.", step)
            verdict?.stop?.let { return stopOutcome(it) }
            note = verdict?.note
            step++
        }
    }

    /** What Valet ran in place of the model's action this step, for its record ("scroll_to_top"). */
    private var narrowedRan: String? = null

    /** One ask: [sent] is the exact text the brain got (redacted when this run redacts), which the log keeps. */
    private class Turn(val reply: Reply, val retriedEmpty: Boolean, val shot: Shot = Shot(), val sent: String? = null)

    /** A step's screenshot: why one was wanted, the image, where it was saved, or why there's none. */
    private class Shot(val why: String? = null, val image: Screenshot? = null, val path: String? = null, val error: String? = null)

    /** A screenshot for this step if [ScreenshotRule] wants one and the brain can look at it. */
    private fun screenshotFor(step: Int, screen: String, note: String?): Shot {
        val take = screenshots ?: return Shot()
        if (!brain.takesScreenshots) return Shot()
        val why = ScreenshotRule.why(screen, history, note, shotsSent) ?: return Shot()
        val image = try { take() } catch (e: Exception) { null }
            ?: return Shot(why, error = "none sent: it couldn't be taken (Android 11 or later), or the screen forbids screenshots")
        shotsSent++
        shotBytes += image.jpeg.size
        return Shot(why, image, if (image.keep) events.saveScreenshot(step, image.saved ?: image.jpeg) else null)
    }

    private enum class HandBack { NotTaken, HandedBack, TimedOut, Stopped }

    /** If the person took over, waits until they hand back (or stop, or [TAKE_OVER_MAX_MS] passes). */
    private fun waitForHandBack(): HandBack {
        if (takeOvers == seenTakeOvers) return HandBack.NotTaken
        seenTakeOvers = takeOvers
        val since = System.currentTimeMillis()
        events.status("Paused: you have the phone")
        events.record(JSONObject().put("type", "note").put("time", now()).put("text", "the person took over"))
        synchronized(handBack) {
            while (paused && !stopped) {
                val left = TAKE_OVER_MAX_MS - (System.currentTimeMillis() - since)
                if (left <= 0) break
                handBack.wait(left)
            }
        }
        val seconds = (System.currentTimeMillis() - since) / 1000
        val how = when {
            stopped -> HandBack.Stopped
            paused -> HandBack.TimedOut
            else -> HandBack.HandedBack
        }
        events.record(JSONObject().put("type", "note").put("time", now()).put("text",
            when (how) {
                HandBack.HandedBack -> "the person handed back after $seconds s: the screen is read again"
                HandBack.Stopped -> "the person stopped the task while they had the phone"
                else -> "the person didn't hand back within $seconds s"
            }))
        return how
    }

    private fun stoppedOutcome() = Outcome("stopped", "Stopped by you.", steps)

    /**
     * A text to [contact] by SMS: the messages app opens with [text] filled in, and the person taps
     * Send. Saidia sends nothing, needs no SMS permission and shows no card; it
     * can't see whether it was sent. [instead]: why WhatsApp wasn't used, said first (draft wording).
     */
    private fun textBySms(goal: String, screen: String?, contact: com.matthias.valet.people.Contact,
                          found: PersonResolver.Result.Found, text: String, instead: String? = null): Outcome {
        val action = JSONObject().put("action", "shortcut").put("name", "sms").put("number", contact.number)
            .put("text", text).put("contact", contact.name).apply { if (instead != null) put("instead", true) }
        events.status("Writing your text to ${contact.name}: you'll tap Send")
        events.progress(1, "writing a text to ${contact.name}")
        if (stopped) return stoppedOutcome()
        val done = ValetLines(hands.send(envelope(1, "valet", "action", JSONArray().put(action), modelLoop = false)))
        val result = done.results.firstOrNull { !it.startsWith("ok") } ?: done.results.lastOrNull() ?: "failed: no result"
        steps = 1
        history.add("text_person_sms ${contact.name} -> $result")
        events.record(stepRecord(goal, screen, action, result, "valet").put("pattern", "text_person_sms").put("linked_now", found.linkedNow))
        val lead = instead?.let { "$it " } ?: ""
        if (result.startsWith("ok")) {
            // Read only: the compose box should show the text. Google Messages on a Redmi
            // showed no box with it in Saidia's last look: one more look, then
            // say plainly that it couldn't be seen, rather than "ready".
            var shown = done.screen
            if (!SmsCheck.filledIn(shown, text) && !stopped) ValetLines(hands.send(script(JSONArray()))).screen?.let { shown = it }
            val filled = SmsCheck.filledIn(shown, text)
            events.record(JSONObject().put("type", "note").put("time", now()).put("sms_filled_in", filled)
                .put("sms_screen", JSONArray(SmsCheck.elements(shown))))
            return if (filled) Outcome("pattern",
                lead + "Your text to ${contact.name} is ready in your messages app: \u201c$text\u201d. Tap Send when you're ready.", 1, action)
            else Outcome(UNCHECKED, lead + "I opened your messages app with a text to ${contact.name}, but couldn't see it filled in. " +
                "Check it before you tap Send.", 1, action)
        }
        return when {
            "no messages app" in result -> Outcome(NO_SMS_APP, (instead?.replace(", so I wrote it as a text.", ", and") ?: "") .let {
                if (it.isEmpty()) "This device can't send texts, so nothing was sent." else "$it this device can't send texts, so nothing was sent."
            }, 1)
            else -> Outcome("error", "Your messages app didn't open, so nothing was sent.", 1)
        }
    }

    /** "Saidia Cloud", "Gemini", or the brain's label: for the line when a cloud step runs out of time. */
    private fun serviceOf(label: String) = when {
        "Valet Cloud" in label -> "Saidia Cloud"
        label.startsWith("gemini") -> "Gemini"
        label.startsWith("claude") -> "Claude"
        else -> label
    }

    /** Asks the brain for one step; an empty reply is asked again once (as play-model's EMPTY_RETRIES). */
    private fun ask(userText: String, schema: JSONObject, shot: Shot = Shot()): Turn {
        val sent = redactor?.text(userText) ?: userText
        var reply = count(askOnce(sent, schema, shot.image))
        var retried = false
        if (reply.text.isBlank()) {
            reply = count(askOnce(sent, schema, shot.image))
            retried = true
        }
        return Turn(reply, retried, shot, sent)
    }

    /** A company's servers: the PRD's cloud time limits apply ([StepDeadline]). */
    private val cloud = brain.where == Brain.Where.CLOUD || brain.where == Brain.Where.CLAUDE
    private val deadline by lazy { StepDeadline() }
    private var saidSlow = false

    /** Whether a brain call is under way now: for the reason when nothing moves ([StallWatch]). */
    @Volatile var asking = false
        private set

    /**
     * Before a cloud request, how long to wait on it: the usual limit with a working internet; a
     * short one on a Wi-Fi Android hasn't validated (never blocked before trying: such a Wi-Fi
     * can still work). No network at all ends the task at once, offline ([NoNetwork]).
     */
    private fun checkNetwork(): Long = when {
        runCatching(online).getOrDefault(true) -> StepDeadline.LIMIT_MS
        runCatching(wifiNoInternet).getOrDefault(false) -> StepDeadline.UNVALIDATED_MS
        else -> throw NoNetwork()
    }

    /** No network at all before a cloud request: nothing was sent. */
    private class NoNetwork : BrainOffline("no network")

    /** A brain that couldn't answer: the PRD's cloud cases ([CloudFailure]), else its own line. */
    private fun offline(e: BrainOffline): Outcome {
        // A timeout already says it plainly: "The brain didn't answer in 120 s (host)."
        val failure = if (cloud) CloudFailure.of(e, runCatching(online).getOrDefault(true)) else null
        return Outcome("brain_offline", when {
            // When the cap resets, in the phone's own time: Valet Cloud's at midnight UTC, Gemini's at midnight Pacific.
            failure == CloudFailure.EVERYONE_LIMIT -> CloudFailure.everyoneLine(java.time.ZonedDateTime.now(), runCatching(is24Hour).getOrDefault(true))
            failure == CloudFailure.DAILY_LIMIT -> CloudFailure.capLine(java.time.ZonedDateTime.now(),
                runCatching(is24Hour).getOrDefault(true), gemini = "Valet Cloud" !in brain.label)
            e is BrainTimeout -> e.message.orEmpty()
            else -> "The brain couldn't answer: ${e.message}"
        }, steps, cloudFailure = failure,
            cloudCode = (e as? CloudProblem)?.code ?: (e as? HttpFailed)?.let { "${it.code}" })
    }

    /** A cloud request failed on a Wi-Fi Android hasn't validated: the phone is offered as for offline. */
    private fun noInternet() = Outcome(NO_INTERNET, WIFI_NO_INTERNET, steps, cloudFailure = CloudFailure.NO_INTERNET)

    /** Whether the goal asks for something to play, and whether something played before it started. */
    private var playGoal = false
    /** What the play goal asks for ([PlayCheck.target]); the person's answer can fill it in. */
    private var playTarget: PlayCheck.Target? = null
    private var playingAtStart: Boolean? = null

    /**
     * Whether something plays now: the player's own Pause control on [screen] ([PlayingScreen]), or
     * Android's isMusicActive. Null when neither can tell. [early]: Saidia ending the task by
     * itself, before the model's done; then sound that already played before the task proves nothing.
     */
    private fun playingNow(screen: String?, early: Boolean = false): Boolean? {
        val shown = PlayingScreen.of(screen)
        if (shown == true) return true
        val audio = runCatching(mediaPlaying).getOrNull()
        if (audio == true && !(early && playingAtStart == true)) return true
        return when {
            shown == false -> false
            audio == null -> null
            else -> false
        }
    }

    /** [GoalFromWords]' checks for the task's goal, and the values they read before it started. */
    private var wordChecks: List<GoalFromWords.Check> = emptyList()
    private var valuesBefore: Map<String, String?> = emptyMap()
    /** The checks that failed before the task began: only these can say it's done ([checkedDone]). */
    private var failingAtStart: Set<GoalFromWords.Check> = emptySet()

    /**
     * "Saidia checked: auto-rotate is off." when every one of the goal's checks failed at the start
     * and Android says plainly each is met now; else null. Never from a can't-tell value.
     */
    private fun checkedDone(): String? {
        if (wordChecks.isEmpty() || failingAtStart.size != wordChecks.size) return null
        val now = readValues(wordChecks)
        if (!wordChecks.all { it.confirmed(valuesBefore, now) }) return null
        return checkNote(wordChecks.mapNotNull { it.doneFact }.joinToString(" and "))
    }

    /** How often the model was told each failed check's fact. */
    private val checkNotes = mutableMapOf<String, Int>()

    private fun readValues(checks: List<GoalFromWords.Check>): Map<String, String?> = runCatching {
        PhoneQuestions.values(hands.send(JSONObject().put("query", JSONArray(checks.flatMap { it.names }.distinct())).toString()))
    }.getOrDefault(emptyMap())

    /**
     * The fact of the first check that fails now ("Wi-Fi is still off"), or null if every check
     * passes. A setting can take a moment to change: it looks again for up to [CHECK_WAIT_MS].
     */
    private fun failedCheck(goal: String, screen: String? = null): String? {
        if (playGoal) when (playingWithin(screen)) {
            PlayCheck.Verdict.NOT_PLAYING -> return NOTHING_PLAYING
            PlayCheck.Verdict.OTHER -> return OTHER_PLAYING
            // Sound, but nothing names it, and something already played before the run: it may be that
            // one still (Xiaomi tablet: another artist played on, and the run said done). Sound the run started
            // stands, as before.
            PlayCheck.Verdict.UNCONFIRMED -> if (playTarget?.anything == false && playingAtStart == true) return UNSURE_PLAYING
            PlayCheck.Verdict.MATCH -> checkRan = true
            else -> {}
        }
        if (wordChecks.isEmpty()) return null
        var waited = 0L
        while (true) {
            val after = readValues(wordChecks)
            val failed = wordChecks.firstOrNull { !it.met(valuesBefore, after) } ?: run { checkRan = true; return null }
            if (waited >= CHECK_WAIT_MS || stopped) return failed.fact
            pause(PLAY_POLL_MS)
            waited += PLAY_POLL_MS
        }
    }

    /**
     * The play check's verdict within [PLAY_WAIT_MS]: a video can take a moment to start, and a
     * session a moment to name its song. Waits while nothing plays or something else does;
     * "can't tell" stands at once, so the model's done stands as before.
     */
    private fun playingWithin(screen: String?): PlayCheck.Verdict {
        var waited = 0L
        while (true) {
            val now = playVerdict(screen)
            if (now != PlayCheck.Verdict.NOT_PLAYING && now != PlayCheck.Verdict.OTHER) return now
            if (waited >= PLAY_WAIT_MS || stopped) return now
            pause(PLAY_POLL_MS)
            waited += PLAY_POLL_MS
        }
    }

    /** What plays now, against the goal's target ([PlayCheck]). */
    private fun playVerdict(screen: String?): PlayCheck.Verdict {
        val target = playTarget ?: return PlayCheck.Verdict.MATCH
        return PlayCheck.verdict(target, runCatching(nowPlaying).getOrNull(), screen, runCatching(mediaPlaying).getOrNull())
    }

    /**
     * Saidia ends a play goal by itself, before the model's done, when what was asked for plays.
     * "Play music" or "play the current video" (no target): anything playing that the run started,
     * or a Pause control, as before. "Play Burna Boy on Spotify": only Burna Boy, so Spotify's
     * mini-player or a YouTube preview doesn't end it before the search.
     */
    private fun playingEarly(screen: String?): Boolean {
        val target = playTarget ?: return false
        if (target.anything) return playingNow(screen, early = true) == true
        return playVerdict(screen) == PlayCheck.Verdict.MATCH
    }

    /**
     * The person's answer to the model's question in a play goal. "Nothing" or "no": the play
     * check no longer applies (Xiaomi tablet: after "nothing" the model was told "nothing is playing" twice and gave
     * up). A short answer to a goal with no target ("Can you
     * play my", cut off by the recogniser) becomes what to play.
     */
    private fun playAnswer(answer: String?) {
        val target = playTarget ?: return
        if (!playGoal || answer.isNullOrBlank()) return
        if (PlayCheck.declines(answer)) {
            playGoal = false
            events.record(JSONObject().put("type", "note").put("time", now()).put("text", "play check off: the person said not to play anything"))
        } else if (target.anything) {
            val filled = PlayCheck.answered(target, answer)
            if (filled != target) {
                playTarget = filled
                events.record(JSONObject().put("type", "note").put("time", now()).put("text", "play check: what to play comes from the person's answer"))
            }
        }
    }

    /**
     * "Essence is playing, not Burna Boy", for the model's note: the title Android's media session
     * gives (else its artist), and the person's words. Null when either is missing.
     */
    private fun otherFact(): String? {
        val said = playTarget?.said ?: return null
        val now = runCatching(nowPlaying).getOrNull()?.firstOrNull() ?: return null
        val title = (now.title ?: now.artist)?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "${com.matthias.valet.hands.Clip.headTail(title, 60, 0)} is playing, not $said"
    }

    /** A play goal the model called done with sound Saidia can't name, playing since before the run. Draft wording. */
    private fun unsurePlaying(): String =
        playTarget?.said?.let { "Something is playing, but I couldn't tell it's $it." } ?: "Something is playing, but I couldn't tell what."

    /** A play goal the model called done while something else played. Draft wording. */
    private fun otherPlaying(): String =
        playTarget?.said?.let { "Something else is playing, not $it." } ?: "Something else is playing."

    /** One brain call; a cloud one says "still trying" once a run at 5 s and stops waiting at 15 s. */
    private fun askOnce(sent: String, schema: JSONObject, image: Screenshot?): Reply {
        val limit = if (cloud) checkNetwork() else StepDeadline.LIMIT_MS
        asking = true
        try {
            if (!cloud) return brain.ask(systemPrompt, sent, schema, image)
            return deadline.run(serviceOf(brain.label), onSlow = { if (!saidSlow) { saidSlow = true; events.slowCloud() } }, limit = limit) {
                brain.ask(systemPrompt, sent, schema, image)
            }
        } finally {
            asking = false
        }
    }

    private fun count(reply: Reply): Reply {
        sentBytes += reply.sentBytes ?: 0
        receivedBytes += reply.receivedBytes ?: 0
        return reply
    }

    /** The reply's stand-ins for private text put back, so Valet acts on the real words. */
    private fun restored(action: JSONObject): JSONObject = redactor?.let { JSONObject(it.restore(action.toString())) } ?: action

    private fun stuck(goal: String, before: String, action: JSONObject, stop: Pair<String, String>, turn: Turn, userText: String,
                      narrowed: Map<String, Any>): Outcome {
        history.add("${ModelView.named(action, before)} -> not run: stuck in a loop")
        events.record(stepRecord(goal, before, action, "not run: stuck in a loop", "model", turn, userText, narrowed))
        return Outcome("loop_stop", "Stopped: ${stop.second}", steps)
    }

    private fun stopOutcome(stop: Pair<String, String>) = when (stop.first) {
        "step_limit" -> Outcome("step_limit", "Stopped: ${stop.second}", steps)
        "person" -> Outcome("stopped", "Stopped: ${stop.second}", steps)
        "false_done" -> Outcome("false_done", "Stopped: ${stop.second}", steps)
        else -> Outcome("loop_stop", "Stopped: ${stop.second}", steps)
    }

    // ----- what goes to Valet -----

    /**
     * [lookBefore] false: Saidia's own step needs no read of the screen before it (the screen was
     * just read, or its actions don't use it). [lookAfter] false: no read of the page its command
     * opens. The service honours either only for Saidia's
     * own steps whose actions don't use the screen; everything else is read and checked as ever.
     */
    private fun envelope(n: Int, by: String, kind: String, actions: JSONArray = JSONArray(), check: JSONObject? = null,
                         checks: JSONArray? = null, modelLoop: Boolean = true, lookBefore: Boolean = true, lookAfter: Boolean = true,
                         waitApp: Boolean = false): String {
        val step = JSONObject().put("n", n).put("limit", stepLimit).put("by", by).put("kind", kind)
            .put("model_loop", modelLoop).put("ask", "phone")
        if (!lookBefore) step.put("look_before", false)
        if (!lookAfter) step.put("look_after", false)
        if (waitApp) step.put("wait_app", true)
        check?.let { step.put("check", it) }
        checks?.let { step.put("checks", it) }
        if (kind == "start") step.put("goal", taskGoal) // for Valet's SwitchGoal check
        return JSONObject().put("step", step).put("actions", actions).toString()
    }

    /** A plain script: Valet's own code only (a draft's cancel, a last look at the screen). */
    private fun script(actions: JSONArray) = actions.toString()

    // ----- the run's log, as play-model's session lines -----

    private fun batteryNow(): JSONObject? = runCatching(battery).getOrNull()

    private fun startRecord(goal: String) = JSONObject()
        .put("type", "start").put("time", now()).put("goal", goal).put("build", com.matthias.valet.AppVersion.label)
        .put("from", "app")
        .apply { batteryNow()?.let { put("battery", it) } }
        .put("brain", JSONObject().put("label", brain.label).put("where", brain.where.name.lowercase()))
        // Anthropic's usage policy: what Claude wrote must never become training data.
        .put("trainable", brain.where != Brain.Where.CLAUDE)
        .put("redacted", redactor != null)
        // Each step's user_text is the text as sent, after redaction (older logs kept it before).
        .put("stored", STORED_AS_SENT)
        .put("screenshots", if (screenshots != null && brain.takesScreenshots)
            JSONObject().put("when", "the text is nearly empty or the task is stuck (ScreenshotRule)")
                .put("max_side", com.matthias.valet.hands.ScreenCapture.MAX_SIDE).put("format", "jpeg")
                .put("quality", com.matthias.valet.hands.ScreenCapture.QUALITY).put("max_per_task", ScreenshotRule.MAX_PER_TASK)
        else JSONObject.NULL)
        .put("step_limit", stepLimit).put("history_shown", ModelView.HISTORY_SHOWN)
        .put("prompt_sha256", sha256(systemPrompt))
        .put("reply_schema", ModelView.replySchema())
        .put("model_view", "with a 'Step N of M' line; each step's user_text is the exact text sent")

    private fun stepRecord(goal: String, screen: String?, action: JSONObject?, result: String, by: String, turn: Turn? = null,
                           userText: String? = null, narrowed: Map<String, Any> = emptyMap()): JSONObject {
        val line = JSONObject().put("type", "step").put("time", now()).put("step", steps).put("goal", goal)
            .put("screen", screen ?: JSONObject.NULL)
            .put("history", JSONArray(history.dropLast(1).takeLast(ModelView.HISTORY_SHOWN)))
            .put("action", action ?: JSONObject.NULL).put("result", result).put("by", by)
        if (cards.isNotEmpty()) { line.put("cards", com.matthias.valet.hands.CardRecord.array(cards.toList())); cards.clear() }
        // Exactly what the model saw: the text as sent, redacted
        // when this run redacts; the screenshot is the sent JPEG's own bytes ([screenshotFor]).
        (turn?.sent ?: userText?.let { redactor?.text(it) ?: it })?.let { line.put("user_text", it) }
        turn?.let {
            val (goalMet, reason) = ModelView.judgement(it.reply.text)
            line.put("model", brain.label).put("model_output", it.reply.text).put("model_seconds", it.reply.seconds)
                .put("goal_met", goalMet).put("reason", reason ?: JSONObject.NULL)
                .put("prompt_tokens", it.reply.promptTokens ?: JSONObject.NULL)
                .put("output_tokens", it.reply.outputTokens ?: JSONObject.NULL)
                .put("retried_empty", it.retriedEmpty)
            it.reply.thoughtTokens?.let { t -> line.put("thought_tokens", t) }
            if (it.reply.sentBytes != null) line.put("sent_bytes", it.reply.sentBytes).put("received_bytes", it.reply.receivedBytes ?: 0)
            it.shot.why?.let { why ->
                // Only steps that sent one have a screenshot: the path is relative to sessions/, as play-model's.
                line.put("screenshot_why", why)
                it.shot.image?.let { img -> line.put("screenshot_sent", JSONObject().put("bytes", img.jpeg.size)
                    .put("width", img.width).put("height", img.height)) }
                it.shot.path?.let { p -> line.put("screenshot", p)
                    // The saved copy: the sent one, or with private boxes black ([com.matthias.valet.hands.ShotMask]).
                    val masked = it.shot.image?.masked ?: 0
                    line.put("screenshot_saved", if (masked > 0) "masked" else "as_sent")
                    if (masked > 0) line.put("masked_boxes", masked)
                    it.shot.image?.maskedKinds?.takeIf { k -> k.isNotEmpty() }?.let { k -> line.put("masked", JSONObject(k as Map<*, *>)) } }
                // No picture kept: Saidia couldn't find the private details on this screen.
                if (it.shot.image?.keep == false) line.put("screenshot_saved", "none").put("screenshot_not_saved", PICTURE_NOT_SAVED)
                it.shot.error?.let { e -> line.put("screenshot_error", e) }
            }
        }
        narrowed.forEach { (k, v) -> line.put(k, v) }
        return line
    }

    /**
     * The end of "close <app>" ([com.matthias.valet.hands.CloseApp]), never the model: closed, or it
     * wasn't open, both said plainly; a failure says it couldn't, and the phone is left at Home.
     */
    private fun closed(action: JSONObject, result: String): Outcome {
        val asked = action.optString("name")
        val name = Regex("^ok: (?:closed )?(.+?)(?: wasn't open| \\(by .*\\))?$").find(result)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: asked
        return when {
            result.startsWith("ok: ") && result.endsWith(" wasn't open") ->
                Outcome("pattern", "$name wasn't open.", 1, JSONObject(action.toString()).put("name", name).put("was_open", false))
            result.startsWith("ok") -> Outcome("pattern", "Closed $name.", 1, JSONObject(action.toString()).put("name", name).put("was_open", true))
            result.startsWith("failed: no app called") -> Outcome(NO_SUCH_APP, "There's no app called $asked on this phone.", 1)
            result == "failed: Saidia doesn't close itself" -> Outcome(CLOSE_FAILED, "I can't close Saidia while it's working for you.", 1)
            else -> Outcome(CLOSE_FAILED, "I couldn't close $asked.", 1)
        }
    }

    companion object {
        const val DEFAULT_STEPS = 15
        /** How runs that reached the goal end (the rest are "stopped" by the person, or failed). */
        // "answer": a phone question (PhoneQuestions); "notifications": the shade summed up (NotificationDigest).
        /** The skill that searches Settings; when it finds nothing, the setting's other names are tried. */
        const val SETTINGS_SEARCH = "settings_search"
        /** At most this many other names before the model takes over (each try is a few seconds). */
        const val MAX_OTHER_NAMES = 3

        // "chat_read": a chat's last message quoted (ChatRead).
        val DONE = setOf("done", "pattern", "skill", "check_success", "answer", "notifications", "chat_read", CHECKED, CHAT)

        /** Chat answered by the model in its first reply, nothing opened ([ChatAnswer]). */
        const val CHAT = "chat"
        /** The model gave up but Saidia's own check says it's done: "Saidia checked: <fact>." */
        const val CHECKED = "checked"
        /** Valet stopped at a private screen or a blocked app ([PrivateStop]): a "stopped" ending, with Valet's own line. */
        const val PRIVATE = "private"
        /** The next step would pay ([com.matthias.valet.hands.PaymentStep]): stopped before it, the screen left for the person. */
        const val PAYMENT = "payment"
        /**
         * The debug hook's STOP (debug/TestTasks.kt): a "stopped" ending of its own, so a test's stop
         * never reads as the person's. Debug builds only send it.
         */
        const val TEST_STOP = "test_stop"
        const val TEST_STOP_LINE = "Stopped by a test."
        /** A question the model ended without an answer ([UNANSWERED_LINE]). */
        const val UNANSWERED = "unanswered"
        /**
         * "On the phone" is picked and its model isn't downloaded: said at once, with a Download
         * button, and nothing is done on the phone.
         */
        const val MODEL_MISSING = "model_missing"
        const val MODEL_MISSING_LINE = "The phone's model isn't downloaded yet. Download it, or switch to Saidia Cloud in Brain."
        /** How long a play goal waits for sound once the model says done, and how often it looks. */
        const val PLAY_WAIT_MS = 6_000L
        const val PLAY_POLL_MS = 500L
        /** How long a setting check looks again before it fails. */
        const val CHECK_WAIT_MS = 3_000L
        /** How often the model is told the same failed check before the run ends. */
        const val MAX_CHECK_NOTES = 2
        /** The play check's fact. */
        const val NOTHING_PLAYING = "nothing is playing"
        /** Saidia's own marker for "something else plays": never told to the model. */
        const val OTHER_PLAYING = "something else is playing"
        /** Saidia's own marker for "sound, but Saidia can't tell what": never told to the model. */
        const val UNSURE_PLAYING = "something unnamed is playing"
        /** A play goal Saidia saw playing. Draft; never said (nothing is said over media). */
        const val PLAYING_LINE = "Done: it's playing."
        /** Endings with no model to tell: checked once, at the end. */
        val CHECKED_ENDINGS = setOf("pattern", "skill", "check_success")
        /** The note to the model, in the agreed form: a state, never an instruction. */
        fun checkNote(fact: String) = "Saidia checked: $fact."
        /** The person's line. */
        fun couldntFinish(fact: String) = "I couldn't finish: $fact."
        /** A run that couldn't be done, said and shown: short, and never about the model. */
        const val COULDNT = "I couldn't do that."
        /** Endings whose message is about Saidia's insides: the person sees [Outcome.reason]. */
        /** Draft wording: a done run only the model vouches for. */
        const val NOT_CHECKED_LINE = "Done, but I couldn't check it."
        /** Draft: the short status for a done run nobody checked, on the cards. */
        const val NOT_CHECKED_STATUS = "Done \u00b7 not checked"
        /** Draft: a failed run's last word about the app it left in front. */
        fun leftOpenLine(app: String) = "I left $app open where I stopped."
        /** Draft: the cards' short form. */
        fun leftOpenShort(app: String) = "$app left open"
        /** Endings that say what they left open: the run gave up or was stopped by Saidia's own rules. */
        val LEFT_OPEN_ENDINGS = setOf("gave_up", "step_limit", "loop_stop", "error", "false_done")
        /** The Clock's stop and snooze give nothing back to check. */
        val UNSEEN_CLOCK = setOf("stop_alarm", "snooze_alarm", "stop_timer")

        /**
         * A route whose page isn't read: it opens a page
         * itself and checks only that its app is in front. Not a play route: what plays is checked,
         * and a miss goes on to the model from the screen.
         */
        fun unseenPage(pattern: String, checks: JSONArray): Boolean = pattern !in PLAY_ROUTES && checks.length() > 0 &&
            (0 until checks.length()).all { checks.optJSONObject(it)?.optString("kind") == "foreground" }

        /** The app a screen shows, from its "App: …" line; null for none. */
        fun appOf(screen: String?): String? = screen?.lineSequence()?.firstOrNull { it.startsWith("App: ") }
            ?.removePrefix("App: ")?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * The app worth naming as left open: the one in front at the end, unless it's Home, Saidia
         * itself, or the app the run started in (nothing changed there that Saidia opened).
         */
        fun leftOpen(startApp: String?, endApp: String?): String? {
            val end = endApp ?: return null
            if (end == startApp || end.equals("Home screen", true) || end.startsWith("Saidia") || end.startsWith("Valet")) return null
            return end.substringBefore(" (").substringBefore(" \u00b7").trim().takeIf { it.isNotEmpty() }
        }

        val PLAIN_ENDINGS = setOf("gave_up", "step_limit", "loop_stop", "error", "false_done", "brain_offline")

        /**
         * A call or message to a person that didn't end well, in plain words: never the check's own
         * text ("Not done: ok: calling …, not done: "…" isn't true yet" was shown on a Xiaomi tablet). The raw result stays in the run log's step. [met]: false when it ran but
         * Saidia's check didn't pass. A short, plain reason ("this device can't make phone calls") is
         * kept; anything with a check's or a screen's wording is not. Draft wording.
         */
        fun personFailure(result: String, met: Boolean?, calling: Boolean, inWhatsApp: Boolean, name: String): String {
            val nothing = if (calling) "No call was made." else "Nothing was sent."
            if (result.startsWith("ok") && met == false) return when {
                inWhatsApp -> "I opened WhatsApp to call $name, but couldn't tell if the call started."
                calling -> "I started the call to $name, but couldn't tell if it went through. Your recent calls will show it."
                else -> "I opened WhatsApp for $name, but couldn't tell if the message was sent. Check the chat."
            }
            val reason = result.removePrefix("failed: ").trim()
            val plain = result.startsWith("failed: ") && reason.isNotEmpty() && reason.none { it == '"' || it == ';' || it == '\u201c' } &&
                !reason.contains("not done", ignoreCase = true) && !reason.startsWith("Android refused") && reason != "no result" && reason.length <= 80
            if (plain) return reason.replaceFirstChar { it.uppercase() } + ". $nothing"
            return when {
                inWhatsApp -> "I couldn't start the WhatsApp call to $name. $nothing"
                calling -> "I couldn't call $name. $nothing"
                else -> "I couldn't send it to $name on WhatsApp. $nothing"
            }
        }
        /** A play goal the model called done with nothing playing. Draft. */
        const val NOT_PLAYING = "The model said it was playing, but nothing is playing."
        /** Draft. */
        const val UNANSWERED_LINE = "I don't have an answer for that."
        /** The model talking about the request, not answering it: "The user is asking …", "User wants …". */
        val NARRATION = Regex("^(?:the )?user(?:'s| is| wants| asks| asked| has| had| requested| would like| seems)\\b", RegexOption.IGNORE_CASE)
        /** A WhatsApp call with WhatsApp not set up here. Draft. */
        const val WHATSAPP_NOT_SET_UP = "I can't call through WhatsApp here: it isn't set up on this device, or it's linked to another phone. No call was made."
        /** A WhatsApp call where WhatsApp has no contacts of its own: not set up, or a linked device. */
        const val WHATSAPP_NO_CALLS_HERE = "whatsapp_no_calls_here"
        /** close_app: no app by that name, or it couldn't be removed from Recents. */
        const val NO_SUCH_APP = "no_such_app"
        const val CLOSE_FAILED = "close_failed"
        /**
         * Endings where Valet itself said why nothing was done (a refusal, missing setup, the
         * brain out of reach): asking "Did that work?" after them makes no sense.
         */
        val EXPLAINED = setOf(
            "call_app_unsupported", "no_phone", "no_sim", "sim_locked", "no_contacts_access", "not_on_whatsapp",
            "whatsapp_not_installed", "whatsapp_not_set_up", WHATSAPP_NO_CALLS_HERE, "no_country", "needs_access", "brain_offline", "valet_silent",
            PRIVATE, CLOUD_NOT_AGREED, SIGN_IN_NEEDED, UNANSWERED, MODEL_MISSING, PAYMENT, NO_SUCH_APP, CLOSE_FAILED, NO_SMS_APP,
        )
        /** A text by SMS on a device with no messages app (a Wi-Fi-only tablet). */
        const val NO_SMS_APP = "no_sms_app"
        /** A cloud brain before the cloud agreement (ruling 1): stopped before anything was sent. */
        const val CLOUD_NOT_AGREED = "cloud_not_agreed"
        /** Saidia Cloud with nobody signed in, or a session that has ended ([CloudAccount]). */
        const val SIGN_IN_NEEDED = "sign_in_needed"
        /** Of [EXPLAINED], the ones where trying again later can work (the rest need the person to change something). */
        val RETRYABLE = setOf("brain_offline", "valet_silent", NO_INTERNET)
        /** How long Valet waits for the person to hand back before it ends the task. */
        const val TAKE_OVER_MAX_MS = 10 * 60_000L
        /** What the model is told after the person had the phone (wording to be approved by the person). */
        const val HANDED_BACK_NOTE = "Note: the person used the phone themselves and handed it back. This is the screen now."

        /**
         * The run's end line: how it ended (and in which of the three ways), the steps, the time
         * taken and the brain, so every log says clearly how its run finished.
         */
        fun endRecord(outcome: Outcome, model: String, startedAt: Long, now: Long = System.currentTimeMillis()): JSONObject =
            JSONObject().put("type", "end").put("time", now()).put("ended_by", outcome.endedBy).put("status", outcome.status)
                .put("steps", outcome.steps).put("seconds", (now - startedAt) / 1000.0).put("model", model)
                .put("message", outcome.message)
                // Item 1: whether Saidia's own code checked a done run, and what a failed one left open.
                .apply { if (outcome.status == "done") put("checked", outcome.checked) }
                .apply { outcome.leftOpen?.let { put("left_open", it) } }
                // Which of the PRD's cloud failures, for Home's history: the daily limit isn't "couldn't reach".
                .apply { outcome.cloudFailure?.let { put("cloud_failure", it.name.lowercase()) } }
                .apply { outcome.cloudCode?.let { put("cloud_code", it) } }

        /** The person's one-tap answer to "Did that work?", as the run log's feedback line (after the end line). */
        fun feedbackRecord(worked: Boolean, time: String = now()): JSONObject =
            JSONObject().put("type", "feedback").put("time", time).put("question", "Did that work?").put("worked", worked)
        /** Valet refused a risky action until the person OKs it. */
        const val HELD_BACK = "failed: not done:"
        /** Stops that end the step before it runs: the same action again, or waiting too long. */
        private val STUCK = setOf("repeat", "waits")

        /** The apps a call opens: the in-call screen, or the dialler (Xiaomi's is in Contacts). */
        private const val CALL_APPS = "incallui|dialer|telecom|phone|contacts|call"
        /** WhatsApp's dialog for a number without an account. */
        private val NOT_ON_WHATSAPP = Regex("(?i)(isn.t|is not|not) on WhatsApp|shared via url is invalid")
        /** WhatsApp came up from the chat link but no chat with the person opened (its picker, say). */
        const val WHATSAPP_NO_CHAT = "whatsapp_no_chat"

        /**
         * Routes that change something (an alarm set, a timer started, the torch on): once they
         * ran, the goal isn't handed to the model if the check can't see it.
         */
        val ACTING_ROUTES = Router.named(Router.Treat.ACTING)
        /** Routes that open an app and check it's in front: they wait for it to come up ([LAUNCH_WAIT_MS]). */
        val LAUNCH_ROUTES = Router.named(Router.Treat.LAUNCH)
        /** Routes that start a play goal and hand it to the model if it doesn't play ([PlayCheck]). */
        val PLAY_ROUTES = Router.named(Router.Treat.PLAY)
        /** How long a music app's own search gets to start playing what was asked for. */
        const val PLAY_ROUTE_WAIT_MS = 8_000L
        /** The run log's pattern for an app opened from the request's words before the model ([namedAppFirst]). */
        const val NAMED_APP = "named_app"
        /** The start record's "stored": its steps' user_text is what the model got, redacted if the run redacts. */
        const val STORED_AS_SENT = "as_sent"
        /** A step whose picture wasn't kept, for "See each step" (agreed wording: "Approve it"). */
        const val PICTURE_NOT_SAVED = "Picture not saved: Saidia couldn't check it for private details."
        const val LAUNCH_WAIT_MS = 5_000L
        const val LAUNCH_POLL_MS = 500L
        /** The same wait's look for a page that isn't read ([unseenPage]): only which window is in front. */
        const val UNSEEN_POLL_MS = 150L
        const val RECHECK_MS = 1_500L
        /** Draft wording: "When's my next alarm?" on a phone whose next alarm is early. */
        const val ALARMS_SHOWN = "Here are your alarms."
        const val ALARMS_NOT_SHOWN = "I can't tell your next alarm on this phone. Have a look in your Clock app."
        /** A route ran, and its check couldn't confirm it. */
        const val UNCHECKED = "unchecked"

        /**
         * The honest line (draft wording): "I set an alarm for 6:30, but couldn't check it. Have a
         * look in your Clock." The check reads Android's next alarm, which is an earlier one when
         * the person has alarms before it, so a right one can't always be seen.
         */
        fun uncheckedLine(pattern: String, action: JSONObject): String {
            val did = StepWords.done(action)?.replaceFirstChar { it.lowercase() } ?: return NOT_CHECKED_LINE
            return "I $did, but couldn't check it." + if (pattern == "alarm" || pattern == "timer" || pattern == "reminder") " Have a look in your Clock." else ""
        }

        /** A cloud brain, and the phone's Wi-Fi has no internet ([wifiNoInternet]). */
        const val NO_INTERNET = "no_internet"
        /** Draft wording. */
        const val WIFI_NO_INTERNET = "Your Wi-Fi has no internet. Switch Wi-Fi off or join another network, then try again."

        /** WhatsApp didn't come to the front for a message, twice: nothing was sent. */
        const val APP_NOT_OPEN = "app_not_open"

        /**
         * Whether a message's send ran with WhatsApp in front: false when it began on the home
         * screen, or claimed "no chat" on a screen that isn't WhatsApp's.
         */
        fun whatsAppInFront(result: String, screen: String?): Boolean {
            if (result.startsWith(com.matthias.valet.hands.MessageFlow.NOT_OPEN)) return false
            val app = screen?.lineSequence()?.firstOrNull { it.startsWith("App: ") }?.removePrefix("App: ")
            return !(result.startsWith("failed: no chat called") && app != null && !app.startsWith("WhatsApp"))
        }

        /** The list's top couldn't be confirmed for a "latest" goal: nothing was read ([ScrollTop]). */
        const val NOT_AT_TOP = "not_at_top"

        /** Whether [goal] runs with code only, never the model: a call or message to a person. */
        fun codeOnly(goal: String) = PersonRequest.parse(goal) != null || PersonRequest.fromSpeech(goal) != null

        private fun plural(n: Int) = "$n step" + if (n == 1) "" else "s"
        internal fun now() = java.time.LocalDateTime.now().withNano(0).toString()
        private fun sha256(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
