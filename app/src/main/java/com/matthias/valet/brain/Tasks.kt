// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.RemoteInput
import com.matthias.valet.MainActivity
import com.matthias.valet.R
import com.matthias.valet.data.RunStatus
import com.matthias.valet.hands.AskBoxBoard
import com.matthias.valet.hands.Bubble
import com.matthias.valet.hands.BubbleBoard
import com.matthias.valet.hands.PhoneQuestions
import com.matthias.valet.hands.Router
import com.matthias.valet.hands.ValetAccessibilityService
import com.matthias.valet.voice.Conversation
import com.matthias.valet.voice.Endings
import com.matthias.valet.voice.ReadAloud
import com.matthias.valet.voice.SpeechInput
import com.matthias.valet.voice.TalkTurn
import com.matthias.valet.voice.Voice
import com.matthias.valet.voice.VoiceLines
import com.matthias.valet.voice.VoiceTurns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs the person's tasks from the app: one at a time, on a background thread, with the brain
 * chosen in [BrainSettings]. The screen shows [status] and the last [outcome]; while a task
 * runs, Valet's notice ("Saidia is working · Stop") is up, and the model's questions come as a
 * notification the person can answer without leaving the app Valet is working in.
 *
 * Each run is logged to the app's files (sessions/), in the desktop test tool's format, with which
 * brain made it and whether it may ever be used for training (never for Claude). Every log
 * ends with an end line saying how the run finished, and the person's "Did that work?"
 * answer is added after it as a feedback line.
 *
 * While a task runs, Valet's bubble ([BubbleBoard]) shows each step, and its Stop and
 * Take over buttons come here.
 */
/** Whether run [id] is the last task's, from its log's file name, and that task has ended ([Tasks.deleted]). Outside [Tasks], so a test needn't start it. */
internal fun isLastRun(logName: String?, id: String, running: Boolean) = !running && logName?.removeSuffix(".jsonl") == id

object Tasks {

    var running by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var outcome by mutableStateOf<TaskLoop.Outcome?>(null)
    /** The last answer may be read aloud on a tap (Read it aloud), by [ReadAloud]'s plan for it. */
    var offerRead by mutableStateOf(false)
        private set
    /** The apps whose screens this run read, for [ReadAloud.safeSource]. */
    private val seen: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    /** Which system panels the model opened this run ("open_quick_settings", "open_notifications"). */
    private val panels: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    /** The home app, whose screen at step 1 is Valet's own step aside, not something the model chose to read. */
    @Volatile private var homePackage: String? = null
    private var noteCount = 0
        private set
    /** The model's question waiting for the person, if any. */
    var question by mutableStateOf<String?>(null)
        private set
    /**
     * With [question], when it's the which-one question about a person: its choices, one line
     * each, to read out or show to tap (a tap answers with the choice's number: [answer]).
     * [askedAgain]: asked again after an answer that didn't pick one.
     */
    var choices by mutableStateOf<List<String>>(emptyList())
        private set
    var askedAgain by mutableStateOf(false)

    /** The which-one question asked after two answers Valet couldn't use: typing only, said once ([QuestionByVoice]). */
    @Volatile var askTypeOnly = false
        private set

    /** Why the task was stopped when nothing moved ([StallWatch]); null otherwise. */
    @Volatile private var stallReason: String? = null
    /** Stopped by the debug hook, not the person ([TaskLoop.TEST_STOP]). */
    @Volatile private var testStopped = false
    /** Whether a request to Valet's service is under way, and the phone's model is loading: for [StallWatch]. */
    @Volatile private var inValet = false
    @Volatile private var loading = false
    @Volatile private var watch: StallWatch? = null
    /** After a run with a brain off the phone: "Data used: 46 KB · This month: 3.2 MB of 50 MB". */
    var dataLine by mutableStateOf<String?>(null)
        private set
    /**
     * The goal of a run on the phone's model that got stuck or was stopped as too slow: Home
     * offers "Try with Gemini?" for it. Valet never switches by itself.
     */
    var cloudOffer by mutableStateOf<String?>(null)
        private set

    private var loop: TaskLoop? = null
    /** Kept loaded between tasks: loading Gemma takes 9-20 s. */
    private var phoneBrain: PhoneBrain? = null
    private val answer = AtomicReference<CountDownLatch?>(null)
    @Volatile private var answerText: String? = null

    // The run, for the bubble and "Did that work?".
    private var app: Context? = null
    private var lastGoal = ""
    /** The brain the last run used, for the bubble's Try again (the saved choice may differ: "Try with Gemini?"). */
    private var lastKind: String? = null
    /** A private run (the phone's model): "Still thinking" offers Switch to cloud. */
    @Volatile private var switchable = false
    /** The run's mark in [com.matthias.valet.hands.ActedForPerson]: a run that sent or called is never rerun. */
    @Volatile private var actedMark = 0
    private fun actedThisRun() = com.matthias.valet.hands.ActedForPerson.since(actedMark)
    /** How many times this task's goal has been run again (Try again, a switch of brain): at most once. */
    @Volatile private var reruns = 0
    private fun mayRerun() = com.matthias.valet.hands.ActedForPerson.mayRerun(actedThisRun(), reruns)
    /** "Switch to cloud" reruns the goal: not once something was sent or called. */
    private val canSwitch get() = switchable && mayRerun()

    /** MainActivity's extra: open the Brain screen (Switch to cloud with no Gemini key yet). */
    const val EXTRA_OPEN_BRAIN = "open_brain"
    /** Opens Saidia's sign-in screen: the bubble's Sign in. */
    const val EXTRA_SIGN_IN = "sign_in"
    /** How long Switch to cloud waits for the stopped run to end. */
    private const val SWITCH_WAIT_MS = 15_000L
    /** How long a double tap waits for Android to take or refuse the voice session. */
    private const val TALK_MIC_WAIT_MS = 1_000L
    private var lastLog: File? = null

    /**
     * Run [id] was deleted on the phone: if it's the last task's, Home's "Last task" card goes too
     * (Samsung A10s: the deleted run's answer stayed on Home).
     */
    fun deleted(id: String) {
        if (!isLastRun(lastLog?.name, id, running)) return
        outcome = null
        offerRead = false
        status = ""
    }

    /** The run whose log is being written now (its id), for [com.matthias.valet.data.RunCleanup]; null between runs. */
    val writing: String? get() = lastLog?.takeIf { running && !logClosed }?.name?.removeSuffix(".jsonl")
    @Volatile private var startedAt = 0L
    @Volatile private var lastStep = 0
    @Volatile private var lastDoing: String? = null
    /** The person pressed Stop: the bubble already says so, though the thread may still be finishing. */
    @Volatile private var stopping = false
    @Volatile private var paused = false
    /** The run's end line is written: feedback goes straight into the log. Before that, it waits in [worked]. */
    @Volatile private var logClosed = false
    @Volatile private var worked: Boolean? = null

    /**
     * Starts [goal]; false (and [status] says why) if one is already running or the brain isn't set up.
     * [heard]: the goal was spoken, with when the person stopped talking (for the 2 s target).
     *
     * A quick task (a question the phone answers, or a routed command: PRD tasks 1-5) starts at
     * once: no brain is made or loaded and Valet doesn't step aside first. If it turns out to
     * need the model after all, both happen then ([TaskLoop]'s beforeModel).
     *
     * [kind]: a brain for this run only (the person tapped "Try with Gemini?"); the saved choice
     * stays as it is. [brainForRun]: a ready-made brain for this run only (the debug test hook's
     * Ollama), never saved; pass its [kind] too, so redaction and labels match it.
     */
    fun start(context: Context, asked: String, heard: SpeechInput.Heard? = null, kind: String? = null,
              brainForRun: Brain? = null,
              /** The last goal run again (Try again, Try on the phone, a switch to the cloud): counted, at most once a task. */
              rerun: Boolean = false): Boolean {
        if (running) return false
        // "Hey Felix, call Mum" is "call Mum": the voice name off the front, before any routing.
        val goal = com.matthias.valet.voice.VoiceName.strip(asked, com.matthias.valet.voice.VoiceName.current(context))
        val startedMono = SystemClock.elapsedRealtime() // for the 2 s timing; startedAt is the bubble's wall clock
        val app = context.applicationContext
        val settings = BrainSettings(app)
        val runKind = kind ?: settings.kind
        // A call or message to a person ("call my mother") is quick too: code only, never the model.
        val quick = PhoneQuestions.match(goal) != null || Router.route(goal) != null || TaskLoop.codeOnly(goal)
        // Task 8, after the quick checks so a phone question or a person task is never taken for it.
        val digest = !quick && NotificationDigest.isAsk(goal)
        val later = { LaterBrain(settings.runLabel(runKind), whereOf(settings, runKind), takesScreenshots = settings.takesScreenshots(runKind)) {
            makeBrain(settings, runKind)
        } }
        // A brain that can't be made yet (no key) only matters once the model is needed: Valet's
        // skills may finish the task first. On a Samsung with Gemini chosen and no key yet, "Find
        // the screen timeout setting" was refused outright, though its skill needs no model.
        // The missing key then ends the run when the model is asked.
        val brain: Brain = brainForRun ?: if (quick) later() else try {
            makeBrain(settings, runKind)
        } catch (e: BrainOffline) {
            later()
        }
        // Which way it goes, never the words: "heard, then nothing" couldn't be told from the log (Xiaomi tablet).
        com.matthias.valet.Logs.status("Valet", "route: " + when {
            PhoneQuestions.match(goal) != null -> "a phone question"
            Router.route(goal) != null -> "a shortcut"
            quick -> "a call or message to a person"
            digest -> "the notifications"
            else -> "skills, then the model"
        } + if (heard != null) ", spoken" else ", typed")
        val monthly = MonthlyData(app)
        val prompt = ModelView.prompt(app.assets.open("prompt.md").bufferedReader().use { it.readText() })
        val log = File(app.filesDir, "sessions").apply { mkdirs() }
            .resolve(java.time.LocalDateTime.now().withNano(0).toString().replace(':', '-') + ".jsonl")
        running = true
        outcome = null
        dataLine = null
        cloudOffer = null
        status = (if (quick) "Working on it" else "Starting with ${com.matthias.valet.data.RunLogs.brainName(brain.label)}") +
            if (brain.where != Brain.Where.PHONE && monthly.over()) " (${monthly.line()})" else ""
        // The saved copy's black boxes follow the redaction rules for every brain ([com.matthias.valet.hands.ShotMask]).
        val hide = com.matthias.valet.hands.Redactor(settings.privateWords.lines().map { it.trim() }.filter { it.isNotEmpty() })
        // Built at the first screenshot: the people-apps lookup and the contacts' names, read on the phone only.
        val maskRules by lazy {
            com.matthias.valet.hands.ShotMask.Rules(com.matthias.valet.hands.PeopleApps.of(app),
                com.matthias.valet.hands.PeopleApps.contactNames(app)) { s -> hide.text(s) != s }
        }
        val shots = if (brain.takesScreenshots && settings.sendsScreenshots(runKind)) { { screenshot(maskRules) } } else null
        val uid = android.os.Process.myUid()
        val trafficAtStart = traffic(uid)
        val startedNs = System.nanoTime() // for the cloud offer: how long the run took
        this.app = app
        lastGoal = goal
        lastKind = runKind
        switchable = brain.where == Brain.Where.PHONE && !settings.isCloud(runKind)
        actedMark = com.matthias.valet.hands.ActedForPerson.mark()
        reruns = if (rerun) reruns + 1 else 0
        seen.clear()
        panels.clear()
        homePackage = runCatching {
            app.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        noteCount = 0
        offerRead = false
        main.post { talkingOver = null; VoiceTurns.cancel("a new task") } // a talk, a follow-up or read-it listen still open
        // The voice session for the whole task, typed or spoken, asked for while Saidia is usually
        // still in front: a double tap over another app can then listen.
        // The task's ending lets it go (followUp: idle, or endConversation).
        com.matthias.valet.voice.VoiceSession.start(app)
        // Asked aloud too: its approvals ([VoiceApproval]) and its ending's turns.
        VoiceTurns.spokenTask = heard != null || VoiceTurns.active
        VoiceTurns.heardRequest = goal.takeIf { heard != null }
        // A spoken OK counts only for a task started on an unlocked phone.
        VoiceTurns.startedUnlocked = !Voice.isLocked(app)
        VoiceTurns.onEnded = ::conversationEnded
        endedState = null
        lastLog = log
        startedAt = System.currentTimeMillis()
        lastStep = 0
        lastDoing = null
        stopping = false
        paused = false
        logClosed = false
        worked = null
        ValetAccessibilityService.onPersonStop = ::personStopped
        BubbleBoard.onTap = ::tap
        BubbleBoard.heard = heard?.text // "You said: …" on its asking and ending cards
        BubbleBoard.show(Bubble.Working(0, "starting", startedAt, startedAt))
        stallReason = null
        testStopped = false
        val stallWatch = StallWatch({ SystemClock.elapsedRealtime() }).also { watch = it }
        watchForStall(stallWatch, log, StallWatch.spokenName(brain.where, brain.label))
        Thread({
            var aside: JSONObject? = null // Valet's own step before the run, logged after its start line
            var started = false
            var ended = false
            var doneAt = 0L
            val events = object : TaskLoop.Events {
                override fun status(line: String) { stallWatch.moved(); status = line }
                override fun record(line: JSONObject) {
                    stallWatch.moved()
                    // Ended because nothing moved: the log says so, with the reason said.
                    if (line.optString("type") == "end") stallReason?.let { why ->
                        line.put("ended_by", STALLED).put("status", "failed").put("message", why)
                    }
                    if (line.optString("type") == "end" && testStopped && line.optString("ended_by") == "stopped")
                        line.put("ended_by", TaskLoop.TEST_STOP).put("message", TaskLoop.TEST_STOP_LINE)
                    when (line.optString("type")) {
                        // What was asked, and how: typed, or spoken (and what the recogniser heard).
                        // "spoken": whether a spoken OK can approve this run's held actions, so a test
                        // run can check none could ([VoiceTurns.spokenTask]).
                        "start" -> { started = true; line.put("input", if (heard != null) "voice" else "typed").put("heard", heard?.text ?: JSONObject.NULL)
                            .put("spoken", VoiceTurns.spokenTask).put("phone", phoneDetails(app)) }
                        "end" -> { ended = true; line.put("apps", appDetails(app)) }
                        "step" -> line.optJSONObject("action")?.optString("action")
                            ?.takeIf { it == "open_quick_settings" || it == "open_notifications" }?.let { panels.add(it) }
                    }
                    log.appendText(line.toString() + "\n")
                    if (line.optString("type") == "start") {
                        heard?.let { log.appendText(heardRecord(it).toString() + "\n") }
                        aside?.let { log.appendText(it.toString() + "\n"); aside = null }
                    }
                }
                override fun askPerson(question: String) = ask(app, question)
                override fun askChoice(choice: com.matthias.valet.people.PersonResolver.Choice): String? {
                    choices = choice.choices
                    askedAgain = choice.again
                    askTypeOnly = choice.typeOnly
                    return try { ask(app, choice.question) } finally { choices = emptyList(); askedAgain = false; askTypeOnly = false }
                }
                override fun askPermission(access: com.matthias.valet.people.NeededAccess) = askAccess(app, access)
                override fun saveScreenshot(step: Int, jpeg: ByteArray): String? = runCatching {
                    // Beside the log, as play-model's: sessions/<time>/screen-NNN.jpg, the path relative to sessions/.
                    val folder = File(log.parentFile, log.nameWithoutExtension).apply { mkdirs() }
                    val name = "screen-%03d.jpg".format(step)
                    File(folder, name).writeBytes(jpeg)
                    "${folder.name}/$name"
                }.getOrNull()
                override fun traffic(): Pair<Long, Long>? {
                    val now = traffic(uid) ?: return null
                    val start = trafficAtStart ?: return null
                    return (now.first - start.first) to (now.second - start.second)
                }
                override fun progress(step: Int, doing: String?) { stallWatch.moved(); stepped(step, doing) }
                // PRD "When the cloud fails": never silent while the cloud is slow.
                override fun slowCloud() { if (!Voice.isSilent(app)) Voice.say(app, CloudFailure.STILL_TRYING) } // chatter: muted by the setting in any task
                override fun finished(outcome: TaskLoop.Outcome) {
                    doneAt = SystemClock.elapsedRealtime()
                    if (stallReason != null) return // its reason was said when it stopped
                    // An action says its own status at once; a model's answer to a question is
                    // announced once the run's over ([announce]), by the read-aloud rule.
                    // A phone question's answer keeps the read-aloud rule's silent and TalkBack
                    // checks: with TalkBack on it was said twice, by Valet and by TalkBack from the
                    // bubble (Samsung A10s). Locked still speaks: these
                    // answers are Valet's own words (battery, time), never a screen's.
                    val quiet = outcome.endedBy == "answer" && (Voice.quiet(app) || Voice.talkBackOn(app))
                    // A cloud failure that offers the phone says its question later, with the ending ([offerPhone]).
                    val offers = phoneOffer(app, settings, runKind, outcome) != null
                    val saidAlready = com.matthias.valet.voice.ApprovalByVoice.takeSaidEnding() && outcome.endedBy in setOf("declined", "held")
                    if (!quiet && !offers && !saidAlready && !overMedia(app, goal, outcome))
                        endLine(goal, outcome, byVoice = heard != null)?.let { Voice.say(app, it) }
                }
            }
            // A quick task that needs the model after all: step aside and load the brain now.
            val beforeModel = {
                // No model on the phone: nothing is done, not even Home.
                if (runKind == BrainSettings.PHONE && !PhoneBrain.modelFile(app, settings.phoneModel).isFile) throw ModelMissing()
                // Nobody signed in to Saidia Cloud: the same. The agreement comes first, asked by the brain itself.
                if (runKind == BrainSettings.VALET && brainForRun == null && settings.cloudAgreed) settings.signInProblem()?.let { throw SignInNeeded("$it.") }
                val home = stepAside(app)
                if (home != null) log.appendText(home.toString() + "\n")
                if (brain is LaterBrain) {
                    if (runKind == BrainSettings.PHONE) {
                        status = "Getting ready on this phone…" // draft
                        stepped(0, "getting ready on this phone")
                    }
                    loading = true
                    try { (brain.get() as? PhoneBrain)?.load() } finally { loading = false; stallWatch.moved() }
                }
                home != null
            }
            com.matthias.valet.data.ClockWords.use(app) // times said and shown as the phone shows them
            val taskLoop = TaskLoop(::sendToValet, brain, prompt, events, settings.stepLimit, settings.redactorFor(runKind), online = { online(app) },
                wifiNoInternet = { wifiNoInternet(app) },
                is24Hour = { android.text.format.DateFormat.is24HourFormat(app) },
                battery = { com.matthias.valet.data.BatteryLine.read(app) },
                mediaPlaying = { mediaPlaying(app) },
                nowPlaying = { nowPlaying(app) },
                beforeModel = beforeModel, people = com.matthias.valet.people.PhonePeople(app), screenshots = shots).also { loop = it }
            var result = try {
                if (brain is PhoneBrain) {
                    status = "Getting ready on this phone…" // draft
                    stepped(0, "getting ready on this phone")
                    loading = true
                    try { brain.load() } finally { loading = false; stallWatch.moved() }
                }
                if (digest) notifications(app, goal, brain, settings.redactorFor(runKind), events, uid, trafficAtStart)
                else {
                    if (!quick) aside = stepAside(app)
                    taskLoop.run(goal).let { r -> if (r.endedBy == "valet_silent") r.copy(message = silentLine(app)) else r }
                }
            } catch (e: CloudNotAgreed) {
                TaskLoop.Outcome(TaskLoop.CLOUD_NOT_AGREED, e.message.orEmpty(), 0)
            } catch (e: SignInNeeded) {
                TaskLoop.Outcome(TaskLoop.SIGN_IN_NEEDED, e.message.orEmpty(), 0)
            } catch (e: ModelMissing) {
                TaskLoop.Outcome(TaskLoop.MODEL_MISSING, TaskLoop.MODEL_MISSING_LINE, 0)
            } catch (e: BrainOffline) {
                TaskLoop.Outcome("brain_offline", e.message.orEmpty(), 0)
            } catch (e: Exception) {
                TaskLoop.Outcome("error", "Something went wrong: ${e.message ?: e.javaClass.simpleName}", 0)
            } finally {
                val real = (brain as? LaterBrain)?.made ?: brain
                if (real !is PhoneBrain && real !is LaterBrain) real.close()
            }
            stallReason?.let { why -> result = TaskLoop.Outcome(STALLED, why, result.steps) }
            if (testStopped && result.endedBy == "stopped") result = result.copy(endedBy = TaskLoop.TEST_STOP, message = TaskLoop.TEST_STOP_LINE)
            if (doneAt == 0L) doneAt = SystemClock.elapsedRealtime()
            // Never a silent ending: a run that failed before (or while) the loop wrote its lines still gets them.
            if (!started) log.appendText(JSONObject().put("type", "start").put("time", java.time.LocalDateTime.now().withNano(0).toString())
                .put("goal", goal).put("from", "app").put("input", if (heard != null) "voice" else "typed")
                .put("heard", heard?.text ?: JSONObject.NULL).put("spoken", VoiceTurns.spokenTask).put("brain", JSONObject().put("label", brain.label))
                .put("phone", phoneDetails(app)).toString() + "\n")
            if (!ended) log.appendText(TaskLoop.endRecord(result, brain.label, startedAt).put("apps", appDetails(app)).toString() + "\n")
            val timing = Timing(startedMono, doneAt, heard)
            log.appendText(timing.record(quick).toString() + "\n")
            tidyUp(log)
            logClosed = true
            com.matthias.valet.data.RunCleanup.sweepSoon(app, busy = null) // old runs, after each run
            worked?.let { feedback(log, it) }
            loop = null
            result.data?.let { data ->
                monthly.add(data.total)
                dataLine = "${data.line()} \u00b7 ${monthly.line()}"
            }
            if (mayRerun() && CloudOffer.shouldOffer(brain.where, result.endedBy, result.steps, (System.nanoTime() - startedNs) / 1e9)) cloudOffer = goal
            val offer = phoneOffer(app, settings, runKind, result)
            if (offer != null) result = result.copy(message = offer)
            phoneOffered = offer != null
            outcome = result
            // No "26.7 s after you stopped talking" on Home: it was read out, and isn't needed. The timing stays in the run
// log's timing line.
            status = result.shortLine
            com.matthias.valet.Logs.status("Valet", "run ended: ${result.endedBy}, ${result.status}, ${result.steps} steps")
            ValetAccessibilityService.onPersonStop = null
            val asked = if (offer != null) offerPhone(app, offer, byVoice = heard != null) else announce(app, result, goal, byVoice = heard != null)
            showEnding(result)
            // The "Saidia is working" notice goes with the task, not 90 s later: it said "Step 1 of
            // 15 · looking at the screen" after a run had ended (Samsung).
            com.matthias.valet.hands.WorkingNotice.hide(app)
            running = false
            // Asked "Want me to read it?": its listen comes first, then the follow-up.
            // Stopped from Valet's notice: no follow-up after Stop either.
            if (result.endedBy == "stopped") VoiceTurns.endConversation(app, say = false)
            else if (!asked) afterEnding(app)
        }, "valet-task").start()
        return true
    }

    /**
     * Valet's service didn't answer. Switched on but not answering is Android's binding stuck:
     * on a Samsung A10s it stayed "binding" for about 2 minutes with the switch on, and the old
     * line blamed the switch. Off and on again binds it.
     */
    private fun silentLine(app: Context): String {
        val enabled = android.provider.Settings.Secure.getString(app.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any { it.startsWith("${app.packageName}/") }
        return if (enabled) "Saidia's accessibility service is on but isn't answering. Turn Saidia off and on again in Accessibility settings."
        else "Saidia can't see the screen: turn on its accessibility service."
    }

    // ----- when the cloud fails (PRD): "Shall I try it on the phone?" -----

    /** The last run ended with the phone offered ([phoneOffer]): the bubble's Try on the phone. */
    @Volatile private var phoneOffered = false

    /**
     * The PRD's line when a cloud run failed offline, not responding or on the daily limit, and the
     * phone's own model can take over: installed, able to run here, and the run sent or called
     * nothing (it's the whole goal again). Null otherwise: the cloud's own line stands.
     */
    private fun phoneOffer(app: Context, settings: BrainSettings, runKind: String, result: TaskLoop.Outcome): String? {
        val failure = result.cloudFailure ?: return null
        return CloudFailure.offerFor(failure, onPhone = runKind == BrainSettings.PHONE, mayRerun = mayRerun()) { phoneUsable(app, settings) }
    }

    private fun phoneUsable(app: Context, settings: BrainSettings) =
        PhoneBrain.canRunOnPhone(app) && PhoneBrain.looksComplete(PhoneBrain.modelFile(app, settings.phoneModel))

    /** Whether Android has a working internet connection (validated) now. */
    private fun online(app: Context): Boolean = runCatching {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    /**
     * No working internet, and the phone is on a Wi-Fi that hasn't got any (Android hasn't
     * validated it): a local link such as a file-sharing app's hotspot, or a captive portal.
     * Every network is looked at: a local-only Wi-Fi may not be the default one.
     */
    @Suppress("DEPRECATION") // allNetworks: still the way to see a Wi-Fi that isn't the default
    private fun wifiNoInternet(app: Context): Boolean = runCatching {
        if (online(app)) return@runCatching false
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        cm.allNetworks.any { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@any false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }.getOrDefault(false)

    /** Runs the last goal on the phone's model, once: the bubble's button or a spoken yes. */
    private fun tryOnPhone(app: Context) {
        if (running || !phoneOffered || !mayRerun()) return
        phoneOffered = false
        if (!start(app, lastGoal, kind = BrainSettings.PHONE, rerun = true)) BubbleBoard.show(
            Bubble.Ended(RunStatus.Failed, "Couldn't start on the phone: $status", 0, explained = true))
    }

    /** Says the offer; asked by voice, listens once for the yes. True when it will listen. */
    private fun offerPhone(app: Context, line: String, byVoice: Boolean): Boolean {
        if (byVoice && VoiceTurns.micReady(app, BubbleBoard.valetInFront) &&
            Voice.sayThen(app, line) { main.post { listenForPhoneYes(app) } }) return true
        Voice.say(app, line)
        return false
    }

    private fun listenForPhoneYes(app: Context) {
        if (running || !VoiceTurns.micReady(app, BubbleBoard.valetInFront)) { afterEnding(app); return }
        VoiceTurns.listen(app, Conversation.FOLLOW_UP_MS) { heard ->
            when (heard?.let { ReadAloud.yesOrNo(it.text) }) {
                true -> { main.post { tryOnPhone(app) }; return@listen }
                false -> Voice.say(app, "Okay")
                null -> {}
            }
            afterEnding(app)
        }
    }

    // ----- reading the answer aloud -----

    /**
     * The line said as soon as the run's result is known ([TaskLoop.Events.finished]), or null
     * when [announce] says it later (a model's answer to a question, the notification summary).
     * An action that ended done says its status from the request ([Endings.actionLine]), never
     * the model's words, so it needs no "Want me to read it?".
     */
    private fun endLine(goal: String, outcome: TaskLoop.Outcome, byVoice: Boolean): String? = when {
        outcome.status == "done" && outcome.endedBy in MODEL_DONE && Endings.kindOf(goal) == Endings.Kind.ACTION ->
            Endings.actionLine(goal, byVoice).let { line ->
                // Only the model's word for it: said so.
                if (outcome.checked) line else if (line == "Done") TaskLoop.NOT_CHECKED_LINE.removeSuffix(".") else "$line, but I couldn't check it"
            }
        // The daily limit: Valet's own line, with when it resets, not "I couldn't reach the model".
        CloudFailure.isLimit(outcome.cloudFailure) -> outcome.message
        outcome.endedBy == TaskLoop.NO_INTERNET -> outcome.message
        outcome.answer == null || outcome.endedBy == "answer" -> VoiceLines.forOutcome(outcome.endedBy, outcome.action, outcome.message,
            reason = outcome.reason.takeIf { outcome.status == "failed" }, checked = outcome.checked)
        else -> null
    }

    /**
     * A chat answer ([ChatAnswer]) from a run that read nothing but the home screen: said in full,
     * and not private on the bubble. Chat asked from inside another app keeps the usual rule.
     */
    private fun chatOnly(result: TaskLoop.Outcome): Boolean = result.endedBy == TaskLoop.CHAT && seen.isEmpty()

    /** Endings of a model run or skill, whose own words aren't Valet's ("pattern" has the routed command's line). */
    private val MODEL_DONE = setOf("done", "check_success", "skill")

    /**
     * Says what [ReadAloud] allows for the run's answer (a model's answer or the notification
     * summary), and sets [offerRead]. A phone question's answer is Valet's own words and was said
     * already ([VoiceLines.forOutcome]); so was an action's status ([endLine]): its answer stays
     * on screen, with Read it aloud when the rule allows a tap. True when it asked "Want me to
     * read it?" and will listen for the yes.
     */
    /**
     * The media sessions playing now, with their words ([com.matthias.valet.hands.PlayCheck]):
     * Android lists them only to an app with Notification access, so null without it. Nothing
     * from them is logged.
     */
    private fun nowPlaying(app: Context): List<com.matthias.valet.hands.PlayCheck.NowPlaying>? {
        if (!com.matthias.valet.hands.ValetNotificationListener.allowed(app)) return null
        val manager = app.getSystemService(android.media.session.MediaSessionManager::class.java) ?: return null
        val sessions = try {
            manager.getActiveSessions(android.content.ComponentName(app, com.matthias.valet.hands.ValetNotificationListener::class.java))
        } catch (e: SecurityException) {
            return null
        }
        val playing = setOf(android.media.session.PlaybackState.STATE_PLAYING, android.media.session.PlaybackState.STATE_BUFFERING)
        return sessions.filter { it.playbackState?.state in playing }.map { c ->
            val m = c.metadata
            fun text(key: String) = m?.getText(key)?.toString()?.takeIf { it.isNotBlank() }
            com.matthias.valet.hands.PlayCheck.NowPlaying(
                title = text(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: text(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                artist = listOfNotNull(text(android.media.MediaMetadata.METADATA_KEY_ARTIST), text(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                    text(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)).distinct().joinToString(" ").ifEmpty { null },
                album = text(android.media.MediaMetadata.METADATA_KEY_ALBUM),
                pkg = c.packageName,
            )
        }
    }

    /** Whether something plays now; null when Android won't say. */
    private fun mediaPlaying(app: Context): Boolean? =
        app.getSystemService(android.media.AudioManager::class.java)?.isMusicActive

    /**
     * A play goal that ended done with its media playing: nothing is said over it, the bubble
     * only ("the result is on the screen" over the video).
     */
    private fun overMedia(app: Context, goal: String, outcome: TaskLoop.Outcome): Boolean =
        // Done means it plays (TaskLoop checks): no need for isMusicActive here, which may not say.
        outcome.status == "done" && com.matthias.valet.voice.Endings.wantsPlayback(goal)

    private fun announce(app: Context, result: TaskLoop.Outcome, goal: String, byVoice: Boolean): Boolean {
        offerRead = false
        if (overMedia(app, goal, result)) return false // never over the video or song it started
        val answer = result.answer?.takeIf { result.status == "done" && result.endedBy != "answer" } ?: return false
        // No look at the screen now: a leftover panel was just closed (tidyUp), and what's behind it wasn't read.
        val notes = result.endedBy == "notifications"
        val safe = ReadAloud.safeSource(seen.toList(), shadeRead = notes || "open_notifications" in panels,
            quickSettings = "open_quick_settings" in panels)
        val style = Voice.answerStyle(app)
        val plan = ReadAloud.plan(answer, ReadAloud.Situation(
            silent = Voice.quiet(app), locked = Voice.isLocked(app), talkBack = Voice.talkBackOn(app),
            safeSource = safe, byVoice = byVoice, privateRoute = Voice.privateRoute(app), choice = Voice.readChoice(app),
            source = if (notes) null else result.source?.sender ?: placeName(style), style = style,
            chat = chatOnly(result),
            listRow = !notes && result.source?.kind == AnswerSource.Kind.LIST_ROW))
        // Why it was or wasn't read aloud: package names and the plan only, never the answer.
        lastLog?.let { log -> runCatching { log.appendText(JSONObject().put("type", "note")
            .put("time", java.time.LocalDateTime.now().withNano(0).toString()).put("read_aloud", plan.javaClass.simpleName).put("answer_style", style.key)
            .put("seen", org.json.JSONArray(seen.toList().sorted())).put("panels", org.json.JSONArray(panels.toList().sorted()))
            .put("safe_source", safe).toString() + "\n") } }
        val action = endLine(goal, result, byVoice) != null
        // A tap on Read it aloud: when the rule would ask, and for an action's answer the rule would have read.
        offerRead = plan is ReadAloud.Plan.Ask || (plan as? ReadAloud.Plan.Point)?.offerRead == true ||
            (action && plan is ReadAloud.Plan.Speak)
        if (action) return false // its status was said already, and that's all that's said
        val line = VoiceLines.forAnswer(plan, if (notes) VoiceLines.countLead(noteCount) else "Done", notes) ?: return false
        when (plan) {
            is ReadAloud.Plan.Speak -> Voice.readAnswer(app, line)
            // Asked by voice: after the question, listen once for a yes (on-device recogniser only). Typed: Read it aloud on screen is the yes.
            is ReadAloud.Plan.Ask -> if (!byVoice) Voice.say(app, line)
                else if (Voice.sayThen(app, line) { main.post { listenForYes(app) } }) return true
            else -> Voice.say(app, line)
        }
        return false
    }

    /**
     * Where an answer is from when no sender was matched: "your home screen", Quick Settings or your
     * notifications, from the packages Valet saw ([ReadAloud.sourceName]); never an app's name, which
     * isn't who it's from ("It's from TechCabal", not "It's from Gmail").
     */
    private fun placeName(style: ReadAloud.Style): String? =
        ReadAloud.sourceName(seen.toList(), style, quickSettings = "open_quick_settings" in panels) { null }

    /** Reads the last answer in full: the person tapped Read it aloud or said yes. */
    fun readAnswer(context: Context) {
        val answer = outcome?.answer ?: return
        if (!offerRead || running) return
        Voice.readAnswer(context.applicationContext, answer)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Android's own Allow/Deny for [access], in place, while the task waits:
     * Valet's see-through screen with the reason above the dialog, over whatever is in
     * front. True once allowed; a Deny, Back or no answer in time is false. Called off the main thread.
     */
    private fun askAccess(app: Context, access: com.matthias.valet.people.NeededAccess): Boolean {
        val permissions = when (access) {
            com.matthias.valet.people.NeededAccess.Contacts -> com.matthias.valet.hands.CallPermission.CONTACTS
        }
        if (permissions.all { app.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) return true
        val done = CountDownLatch(1)
        val allowed = java.util.concurrent.atomic.AtomicBoolean(false)
        main.post {
            com.matthias.valet.hands.CallPermission.request(app, access.reason, main, permissions) { answer ->
                allowed.set(answer == com.matthias.valet.hands.CallPermission.Answer.Allowed)
                done.countDown()
            }
        }
        // CallPermission always answers (its own waits, longer while the person is in Saidia's settings); this is a backstop.
        done.await(com.matthias.valet.hands.CallPermission.SETTINGS_WAIT_MS + com.matthias.valet.hands.CallPermission.WAIT_MS + 5_000,
            TimeUnit.MILLISECONDS)
        return allowed.get()
    }

    /**
     * One short listen for "yes" or "no" after "Want me to read it?" ([VoiceTurns]: on-device
     * recogniser only, nothing leaves the phone). Without the mic (another app in front and no
     * voice session), nothing happens and Read it aloud stays on screen. Then the follow-up.
     */
    private fun listenForYes(app: Context) {
        if (running || !VoiceTurns.micReady(app, BubbleBoard.valetInFront)) { afterEnding(app); return }
        VoiceTurns.listen(app, Conversation.FOLLOW_UP_MS) { heard ->
            when (heard?.let { ReadAloud.yesOrNo(it.text) }) {
                true -> readAnswer(app)
                false -> Voice.say(app, "Okay")
                null -> {}
            }
            afterEnding(app)
        }
    }

    // ----- conversation mode: listening again after the ending -----

    /** The bubble's ending, put back when a follow-up hears nothing or the conversation ends. */
    @Volatile private var endedState: Bubble.State? = null

    /**
     * Once Valet has finished speaking: listen for a follow-up if [Conversation.next] says so,
     * else end the conversation (music now playing: as Assistant and Alexa, no mic over media)
     * or let the mic session go.
     */
    private fun afterEnding(app: Context) {
        Voice.whenQuiet { main.post { followUp(app) } }
    }

    private fun followUp(app: Context) {
        if (running) return
        val music = app.getSystemService(android.media.AudioManager::class.java)?.isMusicActive == true
        val next = Conversation.next(on = VoiceTurns.active, byVoice = VoiceTurns.spokenTask, locked = Voice.isLocked(app),
            silent = Voice.quiet(app), talkBack = Voice.talkBackOn(app), mediaPlaying = music,
            micAllowed = VoiceTurns.micReady(app, BubbleBoard.valetInFront), finished = outcome?.status == "done")
        if (next == Conversation.Next.END) {
            if (VoiceTurns.active) VoiceTurns.endConversation(app, say = false) else VoiceTurns.idle(app)
            return
        }
        endedState = BubbleBoard.state
        BubbleBoard.show(Bubble.Listening("", followUp = true))
        // The window: 8 s, or in a test build the one picked for track G's test.
        com.matthias.valet.Logs.status("ValetVoice", "follow-up window ${VoiceTurns.followUpMs(app)} ms")
        VoiceTurns.listen(app, VoiceTurns.followUpMs(app), onPartial = { BubbleBoard.show(Bubble.Listening(it, followUp = true)) }) { heard ->
            when (val m = Conversation.meaning(heard?.text)) {
                Conversation.Heard.End -> VoiceTurns.endConversation(app, say = true)
                Conversation.Heard.Nothing -> VoiceTurns.endConversation(app, say = false)
                is Conversation.Heard.Goal -> if (!start(app, m.text, heard)) {
                    Voice.say(app, "I couldn't start that: I'm still on the last task") // start() refuses only then
                    VoiceTurns.endConversation(app, say = false)
                }
            }
        }
    }

    /** The conversation ended (End, "that's all", silence): the bubble shows the ending again. */
    private fun conversationEnded() {
        if ((BubbleBoard.state as? Bubble.Listening)?.followUp != true) return
        endedState?.let { BubbleBoard.show(it) } ?: BubbleBoard.clear()
        endedState = null
    }

    // ----- the bubble -----

    private fun now() = System.currentTimeMillis()

    /** The phone, for the run's start record ([com.matthias.valet.data.PhoneDetails]); never fails the run. */
    private fun phoneDetails(context: Context): Any = runCatching { com.matthias.valet.data.PhoneDetails.of(context) }.getOrElse { JSONObject.NULL }

    /** The versions of the apps this run was in (the end record's "apps"): Saidia itself and the home screen left out. */
    private fun appDetails(context: Context): Any = runCatching {
        com.matthias.valet.data.PhoneDetails.apps(context, seen.toList().filter { it != context.packageName && it != homePackage })
    }.getOrElse { JSONObject.NULL }

    /** A step began (or the brain started thinking): the bubble shows it, and the clock for "Still thinking" restarts. */
    private fun stepped(step: Int, doing: String?) {
        // The screen this step reads. At step 1 the home screen is where Valet stepped aside to, so it isn't counted.
        if (step >= 1) ValetAccessibilityService.instance?.frontPackage()
            ?.takeUnless { step == 1 && it == homePackage }?.let { seen.add(it) }
        lastStep = step
        if (doing != null) lastDoing = doing
        if (!stopping && !paused) BubbleBoard.show(Bubble.Working(step, doing, startedAt, now(), canSwitch))
    }

    private fun showEnding(result: TaskLoop.Outcome) {
        val how = Bubble.statusOf(result.status)
        // Stop already showed "Stopped": leave it (and any answer to it); a dismissed bubble stays gone.
        if (stopping && (how == RunStatus.Stopped || BubbleBoard.state == null)) return
        BubbleBoard.show(Bubble.Ended(how, endingText(result), (now() - startedAt) / 1000,
            answer = result.answer?.takeIf { how == RunStatus.Done }, private = result.endedBy != "answer" && !chatOnly(result),
            offerRead = offerRead,
                        // Not after the daily limit: it resets at midnight, so trying again now is a dead end.
            explained = result.endedBy in TaskLoop.EXPLAINED,
            retryable = result.endedBy in TaskLoop.RETRYABLE && mayRerun() && !CloudFailure.isLimit(result.cloudFailure),
            phoneOffer = phoneOffered,
            modelMissing = result.endedBy == TaskLoop.MODEL_MISSING, signIn = result.endedBy == TaskLoop.SIGN_IN_NEEDED,
            chat = result.endedBy == TaskLoop.CHAT))
    }

    /** What the bubble says at the end: what it did, or where it stopped and why. */
    private fun endingText(result: TaskLoop.Outcome): String = Bubble.endingText(
        Bubble.statusOf(result.status), result.shortLine,
        // Refused before anything ran (no cloud agreement, or the brain failed on its first step):
        // no "Stopped at step 1 (checking Saidia's skills)".
        if (result.endedBy == TaskLoop.CLOUD_NOT_AGREED || (result.endedBy == TaskLoop.SIGN_IN_NEEDED && result.steps == 0) || (result.endedBy == "brain_offline" && result.steps == 0)) 0 else lastStep, lastDoing)

    private fun tap(button: Bubble.Button) {
        when (button) {
            Bubble.Button.Stop -> stop()
            Bubble.Button.TakeOver -> takeOver()
            Bubble.Button.HandBack -> handBack()
            Bubble.Button.Worked, Bubble.Button.DidNotWork -> answerWorked(button == Bubble.Button.Worked)
            // The same brain as the run being retried: after "Try with Gemini?", that's Gemini, not the saved choice.
            Bubble.Button.TryAgain -> app?.let { if (!running && mayRerun()) start(it, lastGoal, kind = lastKind, rerun = true) }
            Bubble.Button.TryOnPhone -> app?.let { tryOnPhone(it) }
            // The phone's model isn't downloaded: Saidia's Brain screen, where its download is.
            Bubble.Button.Download -> app?.let {
                BubbleBoard.clear()
                it.startActivity(Intent(it, MainActivity::class.java).putExtra(EXTRA_OPEN_BRAIN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            Bubble.Button.SignIn -> app?.let {
                BubbleBoard.clear()
                it.startActivity(Intent(it, MainActivity::class.java).putExtra(EXTRA_SIGN_IN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            Bubble.Button.SwitchToCloud -> app?.let { switchToCloud(it) }
            // Opens the mic over the app the person is in: opening Valet from the background did nothing (Android blocks it).
            Bubble.Button.Answer -> app?.let { com.matthias.valet.voice.QuestionByVoice.listenNow(it) }
            Bubble.Button.ReadIt -> app?.let { readAnswer(it) }
            Bubble.Button.EndConversation -> app?.let { VoiceTurns.endConversation(it, say = false) }
            Bubble.Button.Talk -> app?.let { talk(it) }
            Bubble.Button.Cancel -> if (talkingOver != null) endTalk("Cancel on the bubble") else if (BubbleBoard.state is Bubble.Ended || !running) BubbleBoard.clear()
            Bubble.Button.Dismiss -> if (BubbleBoard.state is Bubble.Ended || !running) {
                BubbleBoard.clear()
                // Closed while Saidia is still saying it: the voice stops too, and no follow-up listen comes after.
                if (!running && Voice.speakingNow) {
                    Voice.stop()
                    app?.let { VoiceTurns.endConversation(it, say = false) }
                }
            }
        }
    }

    /**
     * Switch to cloud, from a slow private run's "Still thinking": stop it, and once it has ended,
     * run the same goal once in the cloud ([BrainSettings.cloudKind]: Valet Cloud, else Gemini with
     * a saved key; the saved choice stays). With neither, nothing stops: Valet's Brain screen
     * opens, as Home's "Try with Gemini?" does.
     */
    private fun switchToCloud(context: Context) {
        if (!running || stopping || !mayRerun()) return
        val cloud = BrainSettings(context).cloudKind()
        if (cloud == null) {
            context.startActivity(Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_BRAIN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            return
        }
        val goal = lastGoal
        stop()
        Thread({
            val until = SystemClock.elapsedRealtime() + SWITCH_WAIT_MS
            while (running && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!running && !start(context, goal, kind = cloud, rerun = true)) BubbleBoard.show(
                    Bubble.Ended(RunStatus.Failed, "Couldn't start in the cloud: $status", 0, explained = true))
            }
        }, "valet-switch").start()
    }

    /** While the person talks over the bubble ([talk]): the bubble to put back after. */
    @Volatile private var talkingOver: Bubble.State? = null

    /**
     * A double tap on the bubble (or its Talk, for TalkBack): talk to Valet from any app.
     * A running task pauses first; a question waiting is answered instead. A miss is
     * asked once more, as on Home ([TalkTurn], [com.matthias.valet.voice.SpeechChoice.afterMiss]).
     * [byName]: "Hey Felix" was heard, perhaps in people's talk, so a miss says nothing. [sound]:
     * they were still talking, so the words are heard from it first. [wake]: how sure the wake was; after a
     * weak one only a clear request is acted on ([com.matthias.valet.voice.OneBreathWords.clear]).
     */
    fun talk(context: Context, byName: Boolean = false, sound: com.matthias.valet.voice.SoundFeed? = null,
             wake: com.matthias.valet.voice.WakeSureness? = null) {
        val app = context.applicationContext
        if (talkingOver != null) {
            com.matthias.valet.Logs.status("ValetSpeech", "talk: already listening, this one is ignored")
            sound?.close(); return
        }
        talkByName = byName
        talkWeak = byName && wake?.strong == false
        if (BubbleBoard.state is Bubble.Asking) { sound?.close(); com.matthias.valet.voice.QuestionByVoice.listenNow(app); return }
        // The person is talking to Saidia now, so it speaks back to them, spoken updates or not
        // ("when you speak it should speak back").
        VoiceTurns.spokenTask = true
        talkPaused = running && !paused && !stopping
        if (talkPaused) takeOver()
        // A tap on Valet's own window: Android may let the voice session start now. Some phones won't.
        if (!VoiceTurns.micReady(app, BubbleBoard.valetInFront)) com.matthias.valet.voice.VoiceSession.start(app)
        whenMicReady(app, TALK_MIC_WAIT_MS) { ready ->
            if (!ready) {
                com.matthias.valet.Logs.status("ValetSpeech", "talk: no mic (Saidia in front: ${BubbleBoard.valetInFront}, voice session: " +
                    "${com.matthias.valet.voice.VoiceSession.running})")
                sound?.close()
                noMic(app)
                return@whenMicReady
            }
            com.matthias.valet.Logs.status("ValetSpeech", "talk: listening")
            talkingOver = BubbleBoard.state ?: Bubble.Listening("")
            talkListen(app, 0, sound)
        }
    }

    /** The talk began with "Hey Felix", not a tap ([TalkTurn.afterMiss]). */
    @Volatile private var talkByName = false

    /** ...and that wake was a weak one. */
    @Volatile private var talkWeak = false

    /** The task was paused by the double tap, so a talk that couldn't listen gives it back. */
    @Volatile private var talkPaused = false

    /** The voice session may take a moment to be taken or refused: [then] once it's known, or after [waitMs]. */
    private fun whenMicReady(app: Context, waitMs: Long, then: (Boolean) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val until = SystemClock.elapsedRealtime() + waitMs
        fun check() {
            val ready = VoiceTurns.micReady(app, BubbleBoard.valetInFront)
            if (ready || !com.matthias.valet.voice.VoiceSession.starting || SystemClock.elapsedRealtime() >= until) then(ready)
            else main.postDelayed(::check, 100)
        }
        check()
    }

    /** No mic over this app: said (never muted: the person asked to talk), and a task the tap paused carries on. */
    private fun noMic(app: Context) {
        if (talkPaused) { talkPaused = false; handBack() }
        Voice.say(app, TalkTurn.NO_MIC)
    }

    private fun talkListen(app: Context, misses: Int, sound: com.matthias.valet.voice.SoundFeed? = null) {
        Voice.stop()
        BubbleBoard.show(Bubble.Listening(""))
        VoiceTurns.listen(app, Conversation.FOLLOW_UP_MS, onPartial = { if (talkingOver != null) BubbleBoard.show(Bubble.Listening(it)) }, sound = sound) { all ->
            if (talkingOver == null) return@listen
            // In one breath: the request is what came with the name ([OneBreathWords]). Anything else:
            // the usual listen, with its start sound and no "didn't catch that" yet.
            val rest = if (sound == null) null else {
                val came = com.matthias.valet.voice.OneBreathWords.of(all?.text, com.matthias.valet.voice.WakeWordSetting.NAME, sound.wake)
                val case = if (VoiceTurns.lastEnd == VoiceTurns.NO_NAME) com.matthias.valet.voice.OneBreathWords.Case.WEAK else came.case
                com.matthias.valet.Logs.status("ValetSpeech", "one breath: ${case.label} (${sound.wake}; ${VoiceTurns.lastEnd})")
                came.request ?: run { talkListen(app, com.matthias.valet.voice.OneBreathWords.missesAfter(case)); return@listen }
            }
            val isApp = { n: String -> com.matthias.valet.hands.ValetAccessibilityService.instance?.isAppName(n) == true }
            rest?.let { com.matthias.valet.Logs.status("ValetSpeech", "one breath: ${com.matthias.valet.voice.OneBreathWords.shape(it)}") }
            val known = { r: String ->
                TalkTurn.meaning(r, paused) !is TalkTurn.Meant.Goal || TalkTurn.soundsLikeReply(r) || PhoneQuestions.match(r) != null ||
                    Router.route(r) != null || TaskLoop.codeOnly(r) || NotificationDigest.isAsk(r)
            }
            // The usual listen after a weak wake: only a clear request goes on, anything else is a miss.
            val clear = if (sound == null && talkWeak && all != null) com.matthias.valet.voice.OneBreathWords.clear(all.text,
                com.matthias.valet.voice.WakeWordSetting.NAME, known, isApp) else null
            val request = rest ?: clear
            val next = request?.let { com.matthias.valet.voice.OneBreathWords.next(it, known, isApp) }
            val unsure = next == com.matthias.valet.voice.OneBreathWords.Next.ASK
            if (unsure && !talkWeak) {
                com.matthias.valet.Logs.status("ValetSpeech", "one breath: not a clear request, asking")
                val on = { android.os.Handler(android.os.Looper.getMainLooper()).post { if (talkingOver != null) talkListen(app, 1) }; Unit }
                if (!Voice.askThen(app, com.matthias.valet.voice.OneBreathWords.ASK_LINE, on)) talkListen(app, 1)
                return@listen
            }
            val toOpen = if (next == com.matthias.valet.voice.OneBreathWords.Next.OPEN_APP) com.matthias.valet.voice.OneBreathWords.appToOpen(request, isApp) else null
            if (toOpen != null) com.matthias.valet.Logs.status("ValetSpeech", "one breath: an app's name, opening it")
            val dropped = talkWeak && (unsure || (request == null && !all?.text.isNullOrBlank()))
            if (dropped) com.matthias.valet.Logs.status("ValetSpeech", "talk: not a clear request after a weak wake")
            val heard = if (dropped) null else if (request != null) all?.copy(text = if (toOpen != null) "Open $toOpen" else request) else all
            // After "Hey Felix", another assistant's reply nearby counts as nothing heard.
            if (heard == null || heard.text.isBlank() || (talkByName && TalkTurn.soundsLikeReply(heard.text))) {
                // The mic never opened (the voice session was refused): say so, not "didn't catch that".
                if (!com.matthias.valet.voice.VoiceSession.running && !BubbleBoard.valetInFront) {
                    com.matthias.valet.Logs.status("ValetSpeech", "talk: the mic never opened (voice session: off)")
                    endTalk(); noMic(app); return@listen
                }
                com.matthias.valet.Logs.status("ValetSpeech", "talk: a miss (${VoiceTurns.lastEnd})")
                val (line, again) = TalkTurn.afterMiss(misses + 1, talkByName)
                if (again) {
                    if (line == null || !Voice.sayThen(app, line) { android.os.Handler(android.os.Looper.getMainLooper()).post { if (talkingOver != null) talkListen(app, misses + 1) } })
                        talkListen(app, misses + 1)
                } else {
                    endTalk()
                    if (line != null) Voice.say(app, line)
                    // Nobody was talking to Saidia, so a task it paused goes on.
                    else if (talkPaused) { talkPaused = false; handBack() }
                }
                return@listen
            }
            when (val m = TalkTurn.meaning(heard.text, paused)) {
                TalkTurn.Meant.Nothing -> endTalk()
                TalkTurn.Meant.Resume -> { endTalk(); handBack() }
                TalkTurn.Meant.StopTask -> { talkingOver = null; stop(spoken = true) }
                is TalkTurn.Meant.Goal -> { talkingOver = null; startInstead(app, m.text, heard) }
            }
        }
    }

    /** The talk is over with nothing new: the bubble as it was (a paused task stays paused). */
    private fun endTalk(why: String = "the talk ended") {
        val before = talkingOver ?: return
        talkingOver = null
        VoiceTurns.cancel(why)
        if (before is Bubble.Listening) BubbleBoard.clear() else BubbleBoard.show(before)
    }

    /** Home's mic was tapped: a talk still listening gives way, or every later "Hey Felix" would be ignored as "already listening". */
    fun giveWayToMic() { if (talkingOver != null) endTalk("Home's mic") else VoiceTurns.cancel("Home's mic") }

    /** A new task said over the bubble: the paused one stops first, then this one starts. */
    private fun startInstead(app: Context, goal: String, heard: SpeechInput.Heard) {
        if (running) stop()
        Thread({
            val until = SystemClock.elapsedRealtime() + SWITCH_WAIT_MS
            while (running && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!start(app, goal, heard)) Voice.say(app, "I couldn't start that: I'm still on the last task")
            }
        }, "valet-talk").start()
    }

    /** Take over: Valet pauses before its next step and the phone is the person's until they hand back. */
    fun takeOver() {
        if (!running || stopping) return
        paused = true
        loop?.pause()
        status = "Paused: you have the phone"
        BubbleBoard.show(Bubble.Paused(lastStep, startedAt))
    }

    fun handBack() {
        if (!paused) return
        paused = false
        loop?.resume()
        status = "Looking at the screen again"
        BubbleBoard.show(Bubble.Working(lastStep, "looking at the screen again", startedAt, now(), canSwitch))
    }

    /** "Did that work?": into the run's log after its end line (or once the run has written it). */
    private fun answerWorked(yes: Boolean) {
        val shown = BubbleBoard.state as? Bubble.Ended ?: return
        if (shown.answered) return
        val log = lastLog ?: return
        if (logClosed) feedback(log, yes) else worked = yes
        // A Done ending with an answer stays: the person may still be reading it (the answer docks at the foot of the screen since the redesign).
        if (shown.status == RunStatus.Done && shown.answer == null) BubbleBoard.clear() else BubbleBoard.show(shown.copy(answered = true))
    }

    private fun feedback(log: File, yes: Boolean) {
        log.appendText(TaskLoop.feedbackRecord(yes).toString() + "\n")
        worked = null
    }


    /** The brain the settings describe, Gemma kept loaded between tasks (loading takes 9-20 s). */
    /** The brain of [kind] (the saved choice, or one picked for this run); Gemma stays loaded while the same model is picked. */
    private fun makeBrain(settings: BrainSettings, kind: String = settings.kind): Brain =
        if (kind == BrainSettings.PHONE) phoneBrain?.takeIf { it.modelId == settings.phoneModel }
            ?: (settings.create(kind) as PhoneBrain).also { phoneBrain?.close(); phoneBrain = it }
        else settings.create(kind)

    /** Where a brain of [kind] runs, known without making it (for a quick task's start line). */
    private fun whereOf(settings: BrainSettings, kind: String = settings.kind): Brain.Where = when (kind) {
        BrainSettings.PHONE -> Brain.Where.PHONE
        BrainSettings.CLAUDE -> Brain.Where.CLAUDE
        else -> if (settings.isCloud(kind)) Brain.Where.CLOUD else Brain.Where.OWN_SERVER
    }

    /** The log line for a spoken goal: what Valet heard, with which recogniser, and how long the words took. */
    private fun heardRecord(h: SpeechInput.Heard) = JSONObject()
        .put("type", "voice").put("time", java.time.LocalDateTime.now().withNano(0).toString())
        .put("heard", h.text).put("recogniser", h.recogniser.name.lowercase()).put("language", h.language)
        .put("speech_end_to_words_ms", h.speechEndedAt?.let { h.finalAt - it } ?: JSONObject.NULL)

    /**
     * The PRD's measure for tasks 1-5: from the end of speech to done, under 2 s. "Done" is the
     * moment the result is known (TaskLoop's finished), before the run's last screen read.
     */
    private class Timing(val startedAt: Long, val doneAt: Long, val heard: SpeechInput.Heard?) {
        val fromSpeechEnd: Long? get() = heard?.let { doneAt - (it.speechEndedAt ?: it.finalAt) }

        fun record(quick: Boolean) = JSONObject()
            .put("type", "timing").put("time", java.time.LocalDateTime.now().withNano(0).toString())
            .put("quick", quick)
            .put("start_to_done_ms", doneAt - startedAt)
            .put("words_to_done_ms", heard?.let { doneAt - it.finalAt } ?: JSONObject.NULL)
            .put("speech_end_to_done_ms", fromSpeechEnd ?: JSONObject.NULL)
            .put("speech_end_known", heard?.speechEndedAt != null)
    }

    /**
     * When the task is started from Valet's own screen, Valet steps aside first: Home, as you
     * would before starting it yourself, so the model doesn't read Valet's buttons as part of the
     * task. Started from another app (later: a tile, a notification), the task begins there.
     */
    private fun stepAside(context: Context): JSONObject? {
        if (ValetAccessibilityService.instance?.frontPackage() != context.packageName) return null
        val lines = sendToValet("""[{"action":"home"}]""")
        return (JSONObject().put("type", "note").put("time", java.time.LocalDateTime.now().withNano(0).toString())
            .put("text", "Saidia was in front: pressed Home before step 1").put("result", ValetLines(lines).results.lastOrNull() ?: JSONObject.NULL))
    }

    /** After the task: a system panel it left open is closed, and the log says so (after its end line). */
    private fun tidyUp(log: java.io.File) {
        val service = ValetAccessibilityService.instance ?: return
        // The shade shows other people's notifications: it doesn't stay open over the person's phone
        // after Saidia opened it (Samsung A10s: it did).
        val how = runCatching { service.closeSystemPanelAndWait() }.getOrNull()
        val text = when {
            how == "closed" -> "the task ended in a system panel (Quick Settings or notifications): closed it"
            how != null -> "the task ended in a system panel (Quick Settings or notifications): it was still open after closing it"
            // Opened by the task and not found: what the windows looked like, so the next run says why (kinds and sizes only).
            panels.isNotEmpty() -> "the task opened ${panels.sorted().joinToString(" and ")}; no panel found open at the end (windows: ${service.describeWindows()})"
            else -> return
        }
        com.matthias.valet.Logs.content("Valet") { text }
        log.appendText(JSONObject().put("type", "note").put("time", java.time.LocalDateTime.now().withNano(0).toString())
            .put("text", text).toString() + "\n")
    }

    /**
     * Task 8: Valet's code reads the shade and the brain summarises it; no screen, no taps. Logged
     * as a run of its own kind (start, one "valet" step, end), in the desktop test tool's line format.
     */
    private fun notifications(app: Context, goal: String, brain: Brain, redactor: com.matthias.valet.hands.Redactor?,
                              events: TaskLoop.Events, uid: Int, trafficAtStart: Pair<Long, Long>?): TaskLoop.Outcome {
        val now = { java.time.LocalDateTime.now().withNano(0).toString() }
        events.record(JSONObject().put("type", "start").put("time", now()).put("goal", goal).put("from", "app").put("path", "notifications")
            .put("build", com.matthias.valet.AppVersion.label)
            .put("brain", JSONObject().put("label", brain.label).put("where", brain.where.name.lowercase()))
            .put("trainable", brain.where != Brain.Where.CLAUDE).put("redacted", redactor != null)
            .put("prompt", NotificationDigest.PROMPT))
        val listener = com.matthias.valet.hands.ValetNotificationListener.instance
        if (listener == null || !com.matthias.valet.hands.ValetNotificationListener.allowed(app)) {
            runCatching { app.startActivity(com.matthias.valet.hands.ValetNotificationListener.settingsIntent(app)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            val message = "Saidia can't read notifications yet: turn on Notification access for Saidia (the settings page is open), then ask again."
            Voice.say(app, VoiceLines.forOutcome("needs_access"))
            events.record(JSONObject().put("type", "end").put("time", now()).put("ended_by", "needs_access").put("steps", 0).put("message", message))
            return TaskLoop.Outcome("needs_access", message, 0)
        }
        val notes = listener.current()
        stepped(1, "reading your notifications")
        events.status("Read ${notes.size} notification${if (notes.size == 1) "" else "s"} · asking ${brain.label} to sum up")
        val result = NotificationDigest.summarise(brain, notes, System.currentTimeMillis(), redactor)
        val step = JSONObject().put("type", "step").put("time", now()).put("step", 1).put("goal", goal).put("by", "valet")
            .put("action", JSONObject().put("action", "read_notifications")).put("result", "ok: ${notes.size} read")
            .put("notifications", notes.size).put("apps", JSONArray(notes.map { it.app }.distinct()))
            .put("summary_by", if (result.byModel) "model" else "code").put("message", result.message)
        events.record(step)
        // The summary is a model request: its own step, "by" the model, as the task loop records them,
        // so a run reads as code only only when no model was asked.
        val asked = result.reply != null || result.error != null
        if (asked) {
            val m = JSONObject().put("type", "step").put("time", now()).put("step", 2).put("goal", goal).put("by", "model")
                .put("action", JSONObject().put("action", "summarise_notifications"))
                .put("result", if (result.byModel) "ok" else "failed: ${result.error ?: "no summary"}")
            result.reply?.let { r -> m.put("model", brain.label).put("model_output", r.text).put("model_seconds", r.seconds)
                .put("prompt_tokens", r.promptTokens ?: JSONObject.NULL).put("output_tokens", r.outputTokens ?: JSONObject.NULL)
                .apply { if (r.sentBytes != null) put("sent_bytes", r.sentBytes).put("received_bytes", r.receivedBytes ?: 0) } }
            result.error?.let { m.put("model_error", it) }
            events.record(m)
        }
        val steps = if (asked) 2 else 1
        // Only the count is said aloud: notification text is private (PRD "Voice out"); the summary stays on screen.
        noteCount = notes.size
        // No notifications: "No new notifications". Otherwise the summary is announced by the read-aloud rule ([announce]).
        if (notes.isEmpty()) Voice.say(app, VoiceLines.forNotifications(0))
        val data = if (brain.where == Brain.Where.PHONE) null else {
            val t = traffic(uid)?.let { n -> trafficAtStart?.let { s -> (n.first - s.first) to (n.second - s.second) } }
            if (t != null && t.first + t.second > 0) DataUsed(t.first, t.second, 0, 0, true)
            else DataUsed(result.reply?.sentBytes ?: 0, result.reply?.receivedBytes ?: 0, 0, 0, false)
        }
        val end = JSONObject().put("type", "end").put("time", now()).put("ended_by", "notifications").put("steps", steps).put("message", result.message)
        data?.let { end.put("data", it.toJson()) }
        events.record(end)
        return TaskLoop.Outcome("notifications", result.message, steps, data = data,
            answer = result.message.takeIf { notes.isNotEmpty() },
            headline = "Read ${notes.size} notification${if (notes.size == 1) "" else "s"}" +
                // Where it was summed up, said plainly: not the brain's technical label ("gemini … via Valet Cloud").
                (if (result.byModel) ", summed up ${if (brain.where == Brain.Where.PHONE) "on this phone" else "online"}." else "."))
    }

    /** The app's bytes sent and received so far, or null if Android doesn't count them on this phone. */
    private fun traffic(uid: Int): Pair<Long, Long>? {
        val tx = android.net.TrafficStats.getUidTxBytes(uid)
        val rx = android.net.TrafficStats.getUidRxBytes(uid)
        return if (tx == android.net.TrafficStats.UNSUPPORTED.toLong() || rx == android.net.TrafficStats.UNSUPPORTED.toLong()) null else tx to rx
    }

    /** A shrunk screenshot for a brain that can look at one; null if it couldn't be taken, or the screen forbids it. */
    private fun screenshot(rules: com.matthias.valet.hands.ShotMask.Rules): Screenshot? {
        val service = ValetAccessibilityService.instance ?: return null
        // The saved copy's plan: its black boxes, or no picture where
        // Saidia can't find the private details. Without a screen read to go by: no picture.
        val plan = service.saveDecision(rules) ?: com.matthias.valet.hands.ShotMask.Decision(false, emptyList())
        val shot = com.matthias.valet.hands.ScreenCapture.take(service, masks = if (plan.keep) plan.boxes.map { it.box } else emptyList()) ?: return null
        if (shot.blocked) return null // a banking or password screen: Android blacked it out, and it's never sent
        return Screenshot(shot.jpeg, shot.width, shot.height, shot.saved, shot.masked, keep = plan.keep, maskedKinds = plan.counts)
    }


    /**
     * Stop, from the app or the bubble: Valet's side ends at once (the action under way is cut
     * short and the model's next step refused), and the loop ends before its next action.
     * The bubble says "Stopped" straight away, though a brain still thinking finishes its reply
     * (it is thrown away) before the run's thread ends.
     */
    fun stop(spoken: Boolean = false, byTest: Boolean = false) {
        // Before the service's stop, which calls personStopped back: its lines must already say "a test".
        if (byTest && running && !stopping) testStopped = true
        val service = ValetAccessibilityService.instance
        if (service != null) service.stopNow(if (byTest) "a test's stop" else if (spoken) "a spoken stop" else "the Stop button") // calls personStopped back
        personStopped()
        Voice.stop()
        // Stop means stop: no follow-up after it, and the conversation is over.
        app?.let { VoiceTurns.endConversation(it, say = false) }
    }

    /**
     * Nothing moved for [StallWatch.LIMIT_MS] with nothing waiting on the person: the task stops,
     * and the reason is shown and said at once, even while a brain call is still out (it ends
     * when that call returns or times out, and the log gets the reason).
     */
    private fun watchForStall(stallWatch: StallWatch, log: File, model: String) {
        Thread({
            var modelSince = 0L
            while (true) {
                try { Thread.sleep(1000) } catch (e: InterruptedException) { return@Thread }
                if (!running || stopping || lastLog !== log || watch !== stallWatch) return@Thread
                stallWatch.on = if (inValet) StallWatch.On.SCREEN else StallWatch.On.NOTHING
                val now = SystemClock.elapsedRealtime()
                modelSince = if (loop?.asking == true) modelSince.takeIf { it > 0 } ?: now else 0L
                val waiting = question != null || BubbleBoard.card != null || com.matthias.valet.hands.CallPermission.waiting ||
                    paused || loading
                stallWatch.check(waiting, model, modelSince.takeIf { it > 0 }?.let { now - it })
                    ?.let { why -> main.post { stalled(why) }; return@Thread }
            }
        }, "valet-stall").start()
    }

    private fun stalled(why: String) {
        if (!running || stopping) return
        stallReason = why
        stopping = true
        paused = false
        loop?.stop()
        answer.get()?.countDown()
        status = why
        val result = TaskLoop.Outcome(STALLED, why, lastStep)
        BubbleBoard.show(Bubble.Ended(RunStatus.Failed, endingText(result), (now() - startedAt) / 1000))
        app?.let { Voice.say(it, why) }
    }

    /** The person pressed Stop (here, or in Valet's notice). */
    private fun personStopped() {
        if (!running || stopping) return
        stopping = true
        paused = false
        loop?.stop()
        answer.get()?.countDown() // a question waiting for them gets no answer
        status = if (testStopped) "Stopped by a test" else "Stopped by you"
        val result = if (testStopped) TaskLoop.Outcome(TaskLoop.TEST_STOP, TaskLoop.TEST_STOP_LINE, lastStep)
            else TaskLoop.Outcome("stopped", "Stopped by you.", lastStep)
        BubbleBoard.show(Bubble.Ended(RunStatus.Stopped, endingText(result), (now() - startedAt) / 1000))
    }

    /** Frees Gemma's memory (when the person picks another brain). */
    fun unloadPhoneBrain() {
        if (running) return
        phoneBrain?.close()
        phoneBrain = null
    }

    /** One request to Valet's service in this app, its lines back: as the desktop test tool's link, without adb. */
    private fun sendToValet(request: String): List<String> {
        val service = ValetAccessibilityService.instance ?: return emptyList()
        val lines = mutableListOf<String>()
        val done = CountDownLatch(1)
        inValet = true
        try {
            service.runForApp(request) { line ->
                watch?.moved()
                synchronized(lines) { lines.add(line) }
                if (line == "Script finished" || line == "Script stopped") done.countDown()
            }
            // A call's permission ask may send the person to Saidia's settings: wait for them while it's open.
            if (!done.await(VALET_WAIT_S, TimeUnit.SECONDS)) {
                val until = SystemClock.elapsedRealtime() + com.matthias.valet.hands.CallPermission.SETTINGS_WAIT_MS
                while (com.matthias.valet.hands.CallPermission.waiting && SystemClock.elapsedRealtime() < until &&
                    !done.await(1, TimeUnit.SECONDS)) Unit
            }
        } finally {
            inValet = false
        }
        return synchronized(lines) { lines.toList() }
    }

    // ----- the model's questions, answered from a notification -----

    private fun ask(context: Context, q: String): String? {
        val latch = CountDownLatch(1)
        answerText = null
        answer.set(latch)
        question = q
        if (!stopping) BubbleBoard.show(Bubble.Asking(q, startedAt))
        // Answered without leaving the app the person is in: the box over it, the question said aloud
        // in a spoken task, then the mic by itself. The notification
        // ([QuestionNotice]) stays as a backup, with its own reply field.
        val asked = choices
        QuestionNotice.show(context, q, asked)
        if (!stopping) {
            AskBoxBoard.onAnswer = { said -> if (question == q) answer(said) }
            AskBoxBoard.onTyping = { com.matthias.valet.voice.QuestionByVoice.typing() }
            AskBoxBoard.onMic = { com.matthias.valet.voice.QuestionByVoice.listenNow(context) }
            AskBoxBoard.onCancel = { stop() }
            AskBoxBoard.show(AskBoxBoard.Ask(q, asked, askedAgain))
            com.matthias.valet.voice.QuestionByVoice.offer(context, q, asked, typeOnly = askTypeOnly) { said ->
                if (question == q) answer(said)
            }
        }
        latch.await(ASK_WAIT_S, TimeUnit.SECONDS)
        com.matthias.valet.voice.QuestionByVoice.cancel()
        // Back only once the box's window is gone: the loop reads the screen next.
        AskBoxBoard.clearAndWait()
        QuestionNotice.clear(context)
        answer.set(null)
        question = null
        if (!stopping && !paused) BubbleBoard.show(Bubble.Working(lastStep, "carrying on", startedAt, now(), canSwitch))
        return answerText
    }

    /** The person's answer, from the notification or the app's own screen. */
    fun answer(text: String) {
        answerText = text
        answer.get()?.countDown()
    }

    class AnswerReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_ANSWER)?.let { answer(it.toString()) }
        }
    }

    /** How a task ends when nothing moved for 30 s ([StallWatch]). */
    const val STALLED = "stalled"
    internal const val KEY_ANSWER = "answer"
    /** How long one request to Valet may take: an action, its settle wait, and the 45 s Allow card. */
    private const val VALET_WAIT_S = 120L
    /** How long the model's question waits for the person. */
    /** How long a question waits: the box stays until the person answers or cancels, within reason. */
    private const val ASK_WAIT_S = 600L
}
