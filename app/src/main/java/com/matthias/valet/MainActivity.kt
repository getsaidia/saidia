// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.matthias.valet.data.ValetChoiceStore
import com.matthias.valet.ui.LocalChosenValet
import com.matthias.valet.ui.screens.ChooseValetScreen
import com.matthias.valet.ui.screens.DoneScreen
import com.matthias.valet.ui.screens.HomeScreen
import com.matthias.valet.ui.screens.SetupScreen
import com.matthias.valet.ui.screens.firstrun.AccessPath
import com.matthias.valet.ui.screens.firstrun.FinishSetupCard
import com.matthias.valet.ui.screens.firstrun.FirstRunFlow
import com.matthias.valet.ui.screens.firstrun.FirstRunScreen
import com.matthias.valet.ui.screens.firstrun.FirstRunStep
import com.matthias.valet.ui.screens.firstrun.FirstTaskState
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme

/** The screens Valet draws inside its own app. The overlays come with the accessibility service. */
enum class Screen { FirstRun, Setup, ChooseValet, Home, Done, Brain, People, Blocked, Advanced, Runs }

class MainActivity : ComponentActivity() {

    // Permission states, re-checked every time you come back from Android's settings.
    private var accessibilityOn by mutableStateOf(false)
    private var backgroundAllowed by mutableStateOf(false)
    /** Android has stopped Valet in the background, so Home asks to keep it running ([com.matthias.valet.ui.screens.firstrun.KeepRunning]). */
    private var keepRunningNeeded by mutableStateOf(false)
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stoppedCheck = Runnable {
        com.matthias.valet.ui.screens.firstrun.KeepRunning.checkStopped(this, com.matthias.valet.hands.ServiceKeeper.connected)
        keepRunningNeeded = com.matthias.valet.ui.screens.firstrun.KeepRunning.needed(this)
    }
    private var notificationsOn by mutableStateOf(true)
    /** Saidia's notification access (its listener), for the notifications task and the play check; optional. */
    private var notificationAccessOn by mutableStateOf(true)
    /** The first run's "How Saidia works" was agreed (or the old setup screen's "I understand"). */
    private var agreed by mutableStateOf(false)

    /** Android 13+: asks for notifications, which the "Saidia is working · Stop" notice needs. */
    private val askNotifications =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            notificationsOn = granted
            // Asked before and refused: Android won't ask again, so open Valet's notification settings.
            if (!granted && !shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }

    private lateinit var valetChoice: ValetChoiceStore

    // ----- voice in (PRD stage 2): the Home screen's mic -----

    private var voice by mutableStateOf(com.matthias.valet.ui.screens.VoiceState())
    private var silent by mutableStateOf(false)
    /** Open the Brain screen: the bubble's "Switch to cloud" with no Gemini key saved yet ([com.matthias.valet.brain.Tasks.EXTRA_OPEN_BRAIN]). */
    private var openBrain by mutableStateOf(false)
    /** Open the sign-in screen: the bubble's Sign in ([com.matthias.valet.brain.Tasks.EXTRA_SIGN_IN]). */
    private var openSignIn by mutableStateOf(false)
    /** Test builds: show the first run again, nothing wiped (Settings' "Replay the first run", or [EXTRA_REPLAY_FIRST_RUN]). */
    private var replayFirstRun by mutableStateOf(false)
    private var readChoice by mutableStateOf(com.matthias.valet.voice.ReadAloud.Choice.DEFAULT)
    private var conversation by mutableStateOf(false)
    /** No on-device recogniser: the person is asked before Valet uses the phone's default one. */
    /** Whether voice can work, found when Valet comes to the front, before the mic is tapped. */
    private var voiceCheck: com.matthias.valet.voice.SpeechChoice.Check? = null
    private var voiceCheckLine: String? = null

    /** Finds out whether voice can work here, and shows a plain line under the mic if it can't just work. */
    private fun checkVoice(then: () -> Unit = {}) {
        val ok = getSharedPreferences("voice", Context.MODE_PRIVATE).getBoolean(com.matthias.valet.ui.screens.firstrun.Ears.KEY_DEFAULT_OK, false)
        speech.check(ok) { c ->
            val line = com.matthias.valet.voice.SpeechChoice.checkLine(c, java.util.Locale.getDefault().toLanguageTag())
            if (!voice.listening && (voice.note.isEmpty() || voice.note == voiceCheckLine)) voice = voice.copy(note = line.orEmpty())
            voiceCheck = c; voiceCheckLine = line
            then()
        }
    }
    private lateinit var speech: com.matthias.valet.voice.SpeechInput
    /** App names, so the recogniser favours "WhatsApp" over "what's up" (Android 13+). Loaded off the main thread. */
    @Volatile private var appNames: List<String> = emptyList()

    private val askMic =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) listen()
            else {
                voice = voice.copy(note = "Saidia needs the microphone to hear you. Typing still works.")
                // Refused for good: Android won't ask again, so open Valet's App info.
                if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                }
            }
        }

    private val heard = object : com.matthias.valet.voice.SpeechInput.Listener {
        override fun onListening() {
            voice = voice.copy(listening = true, starting = false, note = "Speak now. Tap the mic again when you're done.")
        }
        override fun onSpeechEnd() { voice = voice.copy(listening = false, thinking = true) }
        override fun onPartial(text: String) { voice = voice.copy(words = text) }
        override fun onFinal(heard: com.matthias.valet.voice.SpeechInput.Heard) {
            misses = 0
            voice = voice.copy(listening = false, starting = false, thinking = false, words = heard.text, note = "")
            // Start at once: tasks 1-5 must be done within 2 s of the person stopping. Risky
            // actions (send, call, delete, buy) still wait for the person's OK on the card,
            // and Stop is on screen; the words stay in the box to show what Valet heard.
            // Valet is still in front: the one moment Android lets it start the mic session that
            // later turns (an approval, a follow-up) need while another app is in front.
            if (accessibilityOn) com.matthias.valet.voice.VoiceTurns.begin(this@MainActivity)
            when {
                !accessibilityOn -> voice = voice.copy(note = "Turn on the accessibility service first, then press Start.")
                !com.matthias.valet.brain.Tasks.start(this@MainActivity, heard.text, heard) -> {
                    toast(com.matthias.valet.brain.Tasks.status)
                    com.matthias.valet.voice.VoiceTurns.endConversation(this@MainActivity, say = false)
                }
            }
        }
        override fun onError(code: Int, message: String) {
            voice = voice.copy(listening = false, starting = false, thinking = false, note = message)
            // Nothing caught: said aloud, and the mic opens again by itself, once.
            com.matthias.valet.voice.SpeechChoice.afterMiss(code, ++misses)?.let { line ->
                voice = voice.copy(note = line)
                if (line == com.matthias.valet.voice.SpeechChoice.MISSED) {
                    if (!com.matthias.valet.voice.Voice.sayThen(this@MainActivity, line) { handler.post { if (!speech.listening) listen() } }) listen()
                } else {
                    misses = 0
                    com.matthias.valet.voice.Voice.say(this@MainActivity, line)
                }
                return
            }
            // Speech on the phone can't do the phone's language: the phone's own speech service, said once, and listen again.
            if (code == com.matthias.valet.voice.SpeechInput.NEEDS_PHONE_SERVICE) usePhoneSpeech()
        }
    }

    /** Misses in a row since the last thing heard or the last tap on the mic ([SpeechChoice.afterMiss]). */
    private var misses = 0

    /** The mic button: listen, or (while listening) stop and use what was said. */
    private fun onMic() {
        misses = 0
        if (speech.listening) { speech.stop(); return }
        com.matthias.valet.brain.Tasks.giveWayToMic() // a talk or a follow-up listen gives way to the mic
        if (com.matthias.valet.brain.Tasks.running) { toast("Saidia is still working. Stop it first."); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askMic.launch(android.Manifest.permission.RECORD_AUDIO)
        } else listen()
    }

    /**
     * Only the phone's speech service can hear the person: never a question at mic time.
     * It's used, the line that voice goes to Google shows once, and
     * the mic opens.
     */
    private fun usePhoneSpeech() {
        if (com.matthias.valet.voice.PhoneSpeech.allowed(this)) return // already in use: nothing to switch, and no loop
        val told = com.matthias.valet.voice.PhoneSpeech.needed(this)
        checkVoice {
            listen()
            told?.let { voice = voice.copy(note = it) }
        }
    }

    private fun listen() {
        // What the check found before the tap: ask about the phone's speech service, or say plainly
        // why there's no voice (a model still downloading is checked again first).
        when (voiceCheck?.ready) {
            com.matthias.valet.voice.SpeechChoice.Ready.ASK_PHONE_SERVICE -> { usePhoneSpeech(); return }
            com.matthias.valet.voice.SpeechChoice.Ready.NONE -> { voice = voice.copy(note = voiceCheckLine.orEmpty()); return }
            com.matthias.valet.voice.SpeechChoice.Ready.DOWNLOADING -> {
                checkVoice { if (voiceCheck?.ready != com.matthias.valet.voice.SpeechChoice.Ready.DOWNLOADING) listen() }
                return
            }
            else -> {}
        }
        val prefs = getSharedPreferences("voice", Context.MODE_PRIVATE)
        val allowDefault = prefs.getBoolean(com.matthias.valet.ui.screens.firstrun.Ears.KEY_DEFAULT_OK, false)
        if (speech.choice() == com.matthias.valet.voice.SpeechChoice.Recogniser.DEFAULT_ASK_FIRST && !allowDefault) { usePhoneSpeech(); return }
        com.matthias.valet.voice.Voice.stop() // don't let Valet's voice be heard as the person's
        voice = voice.copy(words = "", note = "")
        voice = voice.copy(starting = true)
        speech.start(allowDefault, BIAS + appNames)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // "Hey Felix" hands off into a voice turn.
        com.matthias.valet.voice.WakeWordSetting.install(this)
        // Run auto-delete: 30 days, less when storage is low.
        if (savedInstanceState == null) com.matthias.valet.data.RunCleanup.sweepSoon(this, busy = com.matthias.valet.brain.Tasks.writing)
        openBrain = intent?.getBooleanExtra(com.matthias.valet.brain.Tasks.EXTRA_OPEN_BRAIN, false) == true
        openSignIn = intent?.getBooleanExtra(com.matthias.valet.brain.Tasks.EXTRA_SIGN_IN, false) == true
        replayFirstRun = BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_REPLAY_FIRST_RUN, false) == true
        enableEdgeToEdge()
        val prefs = getSharedPreferences("valet", Context.MODE_PRIVATE)
        agreed = prefs.getBoolean(KEY_CONSENT, false)
        valetChoice = ValetChoiceStore(this)
        speech = com.matthias.valet.voice.SpeechInput(this, heard)
        silent = com.matthias.valet.voice.Voice.isSilent(this)
        readChoice = com.matthias.valet.voice.Voice.readChoice(this)
        conversation = com.matthias.valet.voice.Voice.conversationOn(this)
        com.matthias.valet.voice.Voice.warmUp(this)
        Thread({
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            appNames = runCatching {
                packageManager.queryIntentActivities(launcher, 0).map { it.loadLabel(packageManager).toString() }.distinct()
            }.getOrDefault(emptyList())
        }, "valet-app-names").start()

        setContent {
            // Every screen below can show the chosen valet through ValetMark.
            ValetTheme {
                CompositionLocalProvider(LocalChosenValet provides valetChoice.chosen) {
                    // Every screen at most a phone's width, centred: on a Xiaomi tablet in landscape the
                    // screens stretched across 2560 px, with very long lines and very wide buttons.
                    // Phones are narrower than this, so they don't change.
                    Box(Modifier.fillMaxSize().background(Valet.colors.background).safeDrawingPadding(),
                        contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxSize()) { ValetApp() }
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(stoppedCheck)
        com.matthias.valet.hands.BubbleBoard.valetInFront(false)
        contentResolver.unregisterContentObserver(accessibilityWatch)
    }

    override fun onStop() {
        super.onStop()
        speech.cancel() // never listen while Valet isn't on screen
        voice = voice.copy(listening = false, starting = false, thinking = false)
        if (voice.listening) voice = voice.copy(listening = false, note = "")
    }

    override fun onDestroy() {
        speech.destroy()
        super.onDestroy()
    }

    /**
     * One "Allow" in a system dialog, instead of the whole battery app list (four screens to Valet's Unrestricted on a Pixel 7). Falls back to the list when a
     * phone has no such dialog.
     */
    private fun askToKeepRunning() {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))
        try {
            startActivity(ask)
        } catch (e: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    override fun onResume() {
        super.onResume()
        // "Hey Felix" never listens without its notification: off if notifications were turned off meanwhile.
        com.matthias.valet.voice.WakeWordSetting.checkIndicator(this)
        com.matthias.valet.voice.WakeWordSetting.ensureListening(this, inFront = true)
        // Home's mic: the first tap shouldn't wait for the phone's speech service to start.
        com.matthias.valet.voice.SpeechInput.warm(this, getSharedPreferences("voice", Context.MODE_PRIVATE)
            .getBoolean(com.matthias.valet.ui.screens.firstrun.Ears.KEY_DEFAULT_OK, false))
        com.matthias.valet.hands.BubbleBoard.valetInFront(true)
        // Development phones: if the phone killed the service, put it back (needs an adb grant).
        val keeper = com.matthias.valet.hands.ServiceKeeper
        // The outcome comes seconds later, maybe after Valet left the front: the app's context, not this activity's.
        keeper.revive(this, onFailed = { Toast.makeText(applicationContext, keeper.DIDNT_COME_BACK, Toast.LENGTH_LONG).show() })?.let {
            android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_SHORT).show()
            com.matthias.valet.ui.screens.firstrun.KeepRunning.markNeeded(this, "service revived")
            keepRunningNeeded = true
        }
        // A few seconds on, once the service had time to connect: switched on but not connected
        // means Android stopped Valet, and Home then asks to keep it running.
        handler.removeCallbacks(stoppedCheck)
        handler.postDelayed(stoppedCheck, STOPPED_CHECK_MS)
        checkVoice() // before the mic is tapped: can voice work here?
        accessibilityOn = isAccessibilityServiceOn()
        // While Valet is in front, follow the setting: the service came back with Valet open and
        // Home still said "Not ready" until it was reopened (Samsung).
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibilityWatch)
        backgroundAllowed = isIgnoringBatteryOptimisation()
        keepRunningNeeded = com.matthias.valet.ui.screens.firstrun.KeepRunning.needed(this)
        notificationsOn = android.os.Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        notificationAccessOn = com.matthias.valet.hands.ValetNotificationListener.allowed(this)
    }

    /** Opens a set-up step's screen: the maker's own if this phone has it, else Valet's App info. */
    private fun openStep(step: com.matthias.valet.hands.PhoneSetup.Step) {
        val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
        val intents = step.targets.orEmpty().map { t ->
            when (t) {
                is com.matthias.valet.hands.PhoneSetup.Target.Screen -> Intent().setClassName(t.pkg, t.cls).apply {
                    t.extras.forEach { (k, v) -> putExtra(k, v.replace("{pkg}", packageName)) }
                }
                com.matthias.valet.hands.PhoneSetup.Target.AppInfo -> appInfo
                com.matthias.valet.hands.PhoneSetup.Target.Battery -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            }
        } + appInfo
        for (intent in intents) {
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) { // not on this phone (ActivityNotFoundException), or not exported (SecurityException)
                continue
            }
        }
    }

    /** The app that installed Valet; a store install isn't guarded by Android 13's restricted settings. */
    private fun installer(): String? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(packageName).installingPackageName
        else @Suppress("DEPRECATION") packageManager.getInstallerPackageName(packageName)
    }.getOrNull()

    private fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))

    /** "Ask my helper": the way to Valet's switch, sent however the person likes (a message, an email). */
    private fun askHelper(where: String) {
        val text = "Can you help me set up Saidia on my phone? Open Settings, then Accessibility. $where"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    /**
     * The first run's flashlight task; null when it started, else why not. When the task ends,
     * Valet comes back to the front so the first run can go on (an app with a bound accessibility
     * service may start its activity from the background).
     */
    private fun runFirstTask(heard: com.matthias.valet.voice.SpeechInput.Heard?): String? {
        if (!com.matthias.valet.brain.Tasks.start(this, FIRST_TASK, heard)) return com.matthias.valet.brain.Tasks.status
        val main = android.os.Handler(mainLooper)
        main.postDelayed(object : Runnable {
            override fun run() {
                if (com.matthias.valet.brain.Tasks.running) { main.postDelayed(this, 400); return }
                startActivity(Intent(this@MainActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }, 400)
        return null
    }

    /** Since the app opened: a quiet sign-in is tried once, not each time Home shows. */
    private var quietSignInTried = false

    @Composable
    private fun ValetApp() {
        val prefs = remember { getSharedPreferences("valet", Context.MODE_PRIVATE) }
        val fromStore = remember { FirstRunFlow.fromStore(installer()) }
        val allSteps = remember { FirstRunFlow.steps(android.os.Build.VERSION.SDK_INT, fromStore) }
        var seen by rememberSaveable { mutableStateOf(prefs.getBoolean(KEY_FIRST_RUN_SEEN, false)) }
        var firstRunStep by rememberSaveable {
            val saved = prefs.getString(KEY_FIRST_RUN_STEP, null)?.let { s -> FirstRunStep.entries.firstOrNull { it.name == s } }
            mutableStateOf(FirstRunFlow.opensAt(seen, agreed, saved))
        }
        // The whole flow, or only what a "Finish setup" row needs ([FirstRunFlow.cardSteps]).
        var flowSteps by rememberSaveable { mutableStateOf(ArrayList(allSteps)) }
        var helper by rememberSaveable { mutableStateOf(prefs.getBoolean(KEY_FIRST_RUN_HELPER, false)) }
        var screen by rememberSaveable { mutableStateOf(if (firstRunStep != null) Screen.FirstRun else Screen.Home) }
        fun showFirstRun(step: FirstRunStep) {
            firstRunStep = step
            if (!seen) prefs.edit().putString(KEY_FIRST_RUN_STEP, step.name).apply()
            screen = Screen.FirstRun
        }
        fun toHome() {
            seen = true
            prefs.edit().putBoolean(KEY_FIRST_RUN_SEEN, true).remove(KEY_FIRST_RUN_STEP).apply()
            firstRunStep = null; flowSteps = ArrayList(allSteps); screen = Screen.Home
        }
        // Test builds: the whole first run again, from Welcome. Nothing is wiped, and Back or the
        // end of the flow lands on Home as usual (the install counts as seen, so no step is saved).
        LaunchedEffect(replayFirstRun) {
            if (replayFirstRun) { replayFirstRun = false; flowSteps = ArrayList(allSteps); showFirstRun(FirstRunStep.Welcome) }
        }
        fun finishSetup(item: FirstRunFlow.Left) {
            val steps = FirstRunFlow.cardSteps(item, agreed, accessibilityOn, allSteps)
            if (steps.isEmpty()) askToKeepRunning() else { flowSteps = ArrayList(steps); showFirstRun(steps.first()) }
        }
        var openRun by rememberSaveable { mutableStateOf<String?>(null) } // the open run's log name
        // The person's real runs (files/sessions), read off the main thread; again after each run ends.
        var recent by remember { mutableStateOf(emptyList<com.matthias.valet.data.Run>()) }
        var recentKey by remember { mutableStateOf(0) }
        var allRuns by remember { mutableStateOf(emptyList<com.matthias.valet.data.Run>()) }
        var doneReturnsTo by rememberSaveable { mutableStateOf(Screen.Home) }
        LaunchedEffect(com.matthias.valet.brain.Tasks.running, recentKey, screen) {
            if (!com.matthias.valet.brain.Tasks.running) recent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.matthias.valet.data.RunLogs.recent(java.io.File(filesDir, "sessions"))
            }
        }
        var pickerReturnsTo by rememberSaveable { mutableStateOf(Screen.Home) }
        var brainReturnsTo by rememberSaveable { mutableStateOf(Screen.Home) }
        var blockedReturnsTo by rememberSaveable { mutableStateOf(Screen.Setup) }
        val blockedStore = remember { com.matthias.valet.data.BlockedApps(this@MainActivity) }
        var bankingSuggested by remember { mutableStateOf(blockedStore.bankingSuggested) }
        val valetPrefs = remember { getSharedPreferences("valet", Context.MODE_PRIVATE) }
        var mediaAsked by remember { mutableStateOf(valetPrefs.getBoolean(com.matthias.valet.ui.screens.MediaCheckSuggestion.KEY_ASKED, false)) }
        fun mediaAskDone() { valetPrefs.edit().putBoolean(com.matthias.valet.ui.screens.MediaCheckSuggestion.KEY_ASKED, true).apply(); mediaAsked = true }
        @Composable fun MediaAsk() = com.matthias.valet.ui.screens.SuggestionCard(
            com.matthias.valet.ui.screens.MediaCheckSuggestion.TITLE, com.matthias.valet.ui.screens.MediaCheckSuggestion.WHY,
            onOpen = { mediaAskDone(); runCatching { startActivity(com.matthias.valet.hands.ValetNotificationListener.settingsIntent(this@MainActivity)) } },
            onDismiss = { mediaAskDone() })
        // The bubble's Switch to cloud with no Gemini key yet: the Brain screen, to add one.
        LaunchedEffect(openBrain) { if (openBrain && agreed) { brainReturnsTo = Screen.Home; screen = Screen.Brain; openBrain = false } }
        LaunchedEffect(openSignIn) {
            if (openSignIn && agreed) {
                openSignIn = false
                // Unless they signed in since: then Home.
                if (com.matthias.valet.brain.BrainSettings(this@MainActivity).signInProblem() != null) finishSetup(FirstRunFlow.Left.SignIn) else screen = Screen.Home
            }
        }

        fun openPicker(from: Screen) { pickerReturnsTo = from; screen = Screen.ChooseValet }

        // System back: from the picker, back to where it was opened; elsewhere, home. In the
        // first run, a screen back (FirstRunScreen); on its first screen it leaves the app as
        // usual, unless a "Finish setup" row opened it: then Home.
        BackHandler(enabled = screen != Screen.Home && (screen != Screen.FirstRun || seen)) {
            if (screen == Screen.FirstRun) toHome()
            else screen = when (screen) { Screen.ChooseValet -> pickerReturnsTo; Screen.Brain -> brainReturnsTo; Screen.Blocked -> blockedReturnsTo; Screen.People, Screen.Advanced -> Screen.Setup; Screen.Done -> doneReturnsTo; else -> Screen.Home }
        }


        // "I'm 18 or older", once, for an install set up before the tick existed.
        // A first run asks it on Welcome instead.
        // Read again when the screen changes: a first run that ticked it on Welcome isn't asked twice.
        var ageGiven by remember { mutableStateOf(0) }
        val ageDue = remember(screen, ageGiven) { com.matthias.valet.ui.screens.firstrun.AgeCheck.due(this@MainActivity) }
        if (ageDue && screen != Screen.FirstRun) {
            com.matthias.valet.ui.screens.firstrun.AgeConfirmScreen(onConfirmed = { ageGiven++ })
            return
        }

        when (screen) {
            Screen.FirstRun -> {
                val where = remember {
                    com.matthias.valet.hands.PhoneSetup.accessibilityWhere(android.os.Build.MANUFACTURER, android.os.Build.BRAND, android.os.Build.VERSION.SDK_INT)
                }
                FirstRunScreen(
                    step = firstRunStep ?: FirstRunStep.Welcome,
                    steps = flowSteps,
                    onStep = { next -> if (next == null) toHome() else showFirstRun(next) },
                    agreed = agreed,
                    helper = helper,
                    onHelper = { helper = it; prefs.edit().putBoolean(KEY_FIRST_RUN_HELPER, it).apply() },
                    accessibilityOn = accessibilityOn,
                    notificationsOn = notificationsOn,
                    path = remember {
                        val maker = com.matthias.valet.hands.PhoneSetup.maker(android.os.Build.MANUFACTURER, android.os.Build.BRAND)
                        AccessPath(
                            maker = if (maker == "other") "your phone" else "this " + android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
                            heading = com.matthias.valet.hands.PhoneSetup.accessibilityHeading(
                                android.os.Build.MANUFACTURER, android.os.Build.BRAND, android.os.Build.VERSION.SDK_INT),
                            restrictedHint = android.os.Build.VERSION.SDK_INT >= 33 && !fromStore,
                        )
                    },
                    onAgree = {
                        // Settle the first brain before the consent is saved: BrainSettings gives a
                        // fresh install Valet Cloud only while it hasn't consented (initialKind).
                        com.matthias.valet.brain.BrainSettings(this@MainActivity).kind
                        agreed = true; prefs.edit().putBoolean(KEY_CONSENT, true).apply()
                    },
                    onNotNow = { toHome() },
                    onOpenAccessibility = { com.matthias.valet.ui.screens.firstrun.SwitchReturn.openSettings(this@MainActivity) },
                    onOpenAppInfo = ::openAppInfo,
                    onAskHelper = { askHelper(where) },
                    onAllowNotifications = {
                        if (android.os.Build.VERSION.SDK_INT >= 33) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    },
                    task = FirstTaskState(
                        running = com.matthias.valet.brain.Tasks.running,
                        ended = com.matthias.valet.brain.Tasks.outcome?.status,
                        message = com.matthias.valet.brain.Tasks.outcome?.let { it.answer ?: it.message }.orEmpty(),
                    ),
                    onRunFirstTask = ::runFirstTask,
                    onStopTask = { com.matthias.valet.brain.Tasks.stop() },
                    onTorchOff = { com.matthias.valet.brain.Tasks.start(this@MainActivity, "Turn off the flashlight") },
                    where = run {
                        val brain = remember { com.matthias.valet.brain.BrainSettings(this@MainActivity) }
                        var cloud by remember { mutableStateOf(brain.isCloud(brain.kind)) }
                        var cloudAgreed by remember { mutableStateOf(brain.isCloud(brain.kind) && brain.cloudAgreed) }
                        val phone = com.matthias.valet.brain.PhoneBrain.E2B
                        com.matthias.valet.ui.screens.firstrun.WhereChoice(
                            cloud = cloud,
                            phoneCanRun = remember { com.matthias.valet.brain.PhoneBrain.canRunOnPhone(this@MainActivity) },
                            cloudReady = BuildConfig.VALET_RELAY_URL.isNotBlank(),
                            modelSize = com.matthias.valet.brain.PhoneBrain.model(phone).sizeText,
                            modelId = phone,
                            cloudAgreed = cloudAgreed,
                            signedIn = remember(com.matthias.valet.brain.CloudAccount.changes) {
                                brain.account.state == com.matthias.valet.brain.CloudAccount.State.SIGNED_IN },
                            // Ruling 1: the phone needs no account and sends nothing; the model downloads on Wi-Fi.
                            onPhone = {
                                brain.kind = com.matthias.valet.brain.BrainSettings.PHONE; brain.phoneModel = phone
                                brain.cloudAgreed = false; cloud = false; cloudAgreed = false
                                com.matthias.valet.ui.screens.PhoneDownload.start(this@MainActivity, phone)
                            },
                            // Valet Cloud is set, but no screen text goes until the agreement (BrainSettings.create).
                            onCloud = { brain.kind = com.matthias.valet.brain.BrainSettings.VALET; brain.cloudAgreed = false; cloud = true },
                            // Saidia Cloud uses the phone's speech service by default, told on the checklist.
                            onAgreeCloud = { brain.cloudAgreed = true; cloudAgreed = true; com.matthias.valet.voice.PhoneSpeech.cloudAgreed(this@MainActivity) },
                        )
                    },
                )
            }
            Screen.Setup -> SetupScreen(
                firstSetup = !seen,
                silent = silent,
                onSilentChange = { silent = it; com.matthias.valet.voice.Voice.setSilent(this@MainActivity, it) },
                readChoice = readChoice.label,
                onReadChoice = {
                    val all = com.matthias.valet.voice.ReadAloud.Choice.entries
                    readChoice = all[(all.indexOf(readChoice) + 1) % all.size]
                    com.matthias.valet.voice.Voice.setReadChoice(this@MainActivity, readChoice)
                },
                accessibilityOn = accessibilityOn,
                backgroundAllowed = backgroundAllowed,
                onTurnOnAccessibility = { com.matthias.valet.ui.screens.firstrun.SwitchReturn.openSettings(this@MainActivity) },
                onAllowBackground = { askToKeepRunning() },
                accessibilityWhere = com.matthias.valet.hands.PhoneSetup.accessibilityWhere(
                    android.os.Build.MANUFACTURER, android.os.Build.BRAND, android.os.Build.VERSION.SDK_INT,
                ),
                notificationsOn = notificationsOn,
                notificationAccessOn = notificationAccessOn,
                onAllowNotificationAccess = {
                    runCatching { startActivity(com.matthias.valet.hands.ValetNotificationListener.settingsIntent(this@MainActivity)) }
                },
                onAllowNotifications = {
                    if (android.os.Build.VERSION.SDK_INT >= 33) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                },
                keepRunning = com.matthias.valet.hands.PhoneSetup.steps(
                    android.os.Build.MANUFACTURER, android.os.Build.BRAND, android.os.Build.VERSION.SDK_INT, accessibilityOn,
                ),
                onOpenStep = ::openStep,
                brainLabel = remember(screen) { com.matthias.valet.brain.BrainSettings(this@MainActivity).label() },
                onOpenBrain = { brainReturnsTo = Screen.Setup; screen = Screen.Brain },
                onOpenPeople = { screen = Screen.People },
                onOpenBlocked = { blockedReturnsTo = Screen.Setup; screen = Screen.Blocked },
                onOpenAdvanced = { screen = Screen.Advanced },
                // Settings, from Home. The first run has its own screens (ui/screens/firstrun).
                onContinue = { screen = Screen.Home },
                chosenValet = valetChoice.chosen,
                onChooseValet = { openPicker(from = Screen.Setup) },
            )
            Screen.ChooseValet -> ChooseValetScreen(
                chosen = valetChoice.chosen,
                firstRun = false,
                onChoose = { valetChoice.choose(it) },
                onFinish = { screen = pickerReturnsTo },
            )
            Screen.Home -> {
              // Ruling 1: an AI Valet may use, the phone's or an agreed cloud; else the choice comes back.
              val brainReady = remember(screen) { com.matthias.valet.brain.BrainSettings(this@MainActivity).let { !(it.isCloud(it.kind) && !it.cloudAgreed) } }
              val phoneCanRun = remember { com.matthias.valet.brain.PhoneBrain.canRunOnPhone(this@MainActivity) }
              val account = remember(screen, com.matthias.valet.brain.CloudAccount.changes) {
                  com.matthias.valet.brain.BrainSettings(this@MainActivity).let { if (it.kind == com.matthias.valet.brain.BrainSettings.VALET) it.account.state else null }
              }
              val signInNeeded = account != null && com.matthias.valet.brain.CloudAccount.problem(account) != null
              // A session that ended: Google may sign them back in by itself. Tried once, here and never
              // during a task; if it doesn't work, Home's row asks.
              LaunchedEffect(account) {
                  if (account == com.matthias.valet.brain.CloudAccount.State.LAPSED && brainReady && !quietSignInTried && !com.matthias.valet.brain.Tasks.running) {
                      quietSignInTried = true
                      com.matthias.valet.brain.CloudSignIn.signIn(this@MainActivity, quiet = true)
                  }
              }
              val left = FirstRunFlow.leftToDo(agreed, accessibilityOn, backgroundAllowed, keepRunningNeeded, brainReady, signInNeeded)
              val blocked = FirstRunFlow.setupFirst(left, FirstRunFlow.canStartTask(agreed, brainReady))
              // The mic or Start before setup: say so, then the setup it needs (never silence).
              fun setupFirst(item: FirstRunFlow.Left) {
                  com.matthias.valet.voice.Voice.say(this@MainActivity, FirstRunFlow.SETUP_FIRST)
                  toast(FirstRunFlow.SETUP_FIRST)
                  finishSetup(item)
              }
              HomeScreen(
                setupSaysBrain = FirstRunFlow.rowSaysBrain(left),
                setup = when {
                    left.isNotEmpty() -> ({ FinishSetupCard(left, onRow = ::finishSetup, phoneCanRun = phoneCanRun) })
                    // Only after a play request ran with notification access off, once.
                    com.matthias.valet.ui.screens.MediaCheckSuggestion.due(recent.firstOrNull()?.goal, notificationAccessOn, mediaAsked) -> ({ MediaAsk() })
                    // Once, after the first run: opened or dismissed, it's done.
                    !bankingSuggested -> ({
                        com.matthias.valet.ui.screens.BankingSuggestionCard(
                            onOpen = { blockedStore.bankingSuggested = true; bankingSuggested = true; blockedReturnsTo = Screen.Home; screen = Screen.Blocked },
                            onDismiss = { blockedStore.bankingSuggested = true; bankingSuggested = true },
                        )
                    })
                    else -> null
                },
                ready = accessibilityOn,
                recent = recent,
                onStart = {
                    if (blocked != null) setupFirst(blocked)
                    else if (!com.matthias.valet.brain.Tasks.start(this@MainActivity, it)) toast(com.matthias.valet.brain.Tasks.status)
                },
                task = com.matthias.valet.ui.screens.TaskState(
                    com.matthias.valet.brain.Tasks.running, com.matthias.valet.brain.Tasks.status, com.matthias.valet.brain.Tasks.question,
                    com.matthias.valet.brain.Tasks.dataLine, com.matthias.valet.brain.Tasks.cloudOffer,
                    com.matthias.valet.brain.Tasks.outcome?.answer?.takeIf { com.matthias.valet.brain.Tasks.outcome?.status == "done" },
                    com.matthias.valet.brain.Tasks.offerRead,
                    signIn = signInNeeded && com.matthias.valet.brain.Tasks.outcome?.endedBy == com.matthias.valet.brain.TaskLoop.SIGN_IN_NEEDED),
                onSignIn = { finishSetup(FirstRunFlow.Left.SignIn) },
                onTryCloud = { goal ->
                    val cloud = com.matthias.valet.brain.BrainSettings(this@MainActivity).cloudKind() ?: com.matthias.valet.brain.BrainSettings.GEMINI
                    if (!com.matthias.valet.brain.Tasks.start(this@MainActivity, goal, kind = cloud, rerun = true)) {
                        toast(com.matthias.valet.brain.Tasks.status)
                        brainReturnsTo = Screen.Home; screen = Screen.Brain // no key yet: the Brain screen is where it goes
                    }
                },
                onStop = { com.matthias.valet.brain.Tasks.stop() },
                onAnswer = { com.matthias.valet.brain.Tasks.answer(it) },
                brainLabel = remember(screen) { com.matthias.valet.brain.BrainSettings(this@MainActivity).label() },
                onOpenBrain = { brainReturnsTo = Screen.Home; screen = Screen.Brain },
                brainWhere = remember(screen) { com.matthias.valet.brain.BrainSettings(this@MainActivity).where() },
                showChip = remember(screen) { com.matthias.valet.brain.BrainSettings(this@MainActivity).showChip },
                brainProblem = remember(screen, com.matthias.valet.brain.CloudAccount.changes) { com.matthias.valet.brain.BrainSettings(this@MainActivity).problem() },
                onSpeak = { if (blocked != null) setupFirst(blocked) else onMic() },
                voice = voice,
                silent = silent,
                onSilentChange = { silent = it; com.matthias.valet.voice.Voice.setSilent(this@MainActivity, it) },
                readChoice = readChoice.label,
                onReadChoice = {
                    val all = com.matthias.valet.voice.ReadAloud.Choice.entries
                    readChoice = all[(all.indexOf(readChoice) + 1) % all.size]
                    com.matthias.valet.voice.Voice.setReadChoice(this@MainActivity, readChoice)
                },
                onReadAnswer = { com.matthias.valet.brain.Tasks.readAnswer(this@MainActivity) },
                conversation = conversation,
                onConversationChange = {
                    conversation = it
                    com.matthias.valet.voice.Voice.setConversationOn(this@MainActivity, it)
                    if (!it) com.matthias.valet.voice.VoiceTurns.endConversation(this@MainActivity, say = false)
                },
                conversationActive = com.matthias.valet.voice.VoiceTurns.active,
                onEndConversation = { com.matthias.valet.voice.VoiceTurns.endConversation(this@MainActivity, say = false) },
                onOpenSettings = { screen = Screen.Setup },
                onOpenRun = { run -> openRun = run.id; doneReturnsTo = Screen.Home; screen = Screen.Done },
                onSeeAll = { screen = Screen.Runs },
                onChooseValet = { openPicker(from = Screen.Home) },
                pickerSkipped = valetChoice.skipped,
              )
            }
            Screen.Brain -> com.matthias.valet.ui.screens.BrainScreen(onBack = { screen = brainReturnsTo })
            Screen.Advanced -> com.matthias.valet.ui.screens.AdvancedScreen(onBack = { screen = Screen.Setup },
                onReplayFirstRun = if (BuildConfig.DEBUG) ({ replayFirstRun = true }) else null)
            Screen.People -> com.matthias.valet.ui.screens.PeopleScreen(onBack = { screen = Screen.Setup })
            Screen.Blocked -> com.matthias.valet.ui.screens.BlockedAppsScreen(onBack = { screen = blockedReturnsTo })
            Screen.Runs -> {
                LaunchedEffect(recentKey) {
                    allRuns = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.matthias.valet.data.RunLogs.all(java.io.File(filesDir, "sessions"))
                    }
                }
                com.matthias.valet.ui.screens.RunsScreen(
                    runs = allRuns, storage = remember(allRuns) { runsStorage() },
                    onBack = { screen = Screen.Home },
                    onOpenRun = { run -> openRun = run.id; doneReturnsTo = Screen.Runs; screen = Screen.Done },
                )
            }
            Screen.Done -> {
                val run = recent.firstOrNull { it.id == openRun } ?: allRuns.firstOrNull { it.id == openRun }
                // Share (any app) and, where Saidia Cloud takes this install's runs, Send to the Saidia team, side by side).
                var toTeam by remember { mutableStateOf(com.matthias.valet.data.RunShare.canSendToTeam(this@MainActivity) == true) }
                LaunchedEffect(Unit) { com.matthias.valet.data.RunSend.checkTester(this@MainActivity) { _ ->
                    runOnUiThread { toTeam = com.matthias.valet.data.RunShare.canSendToTeam(this@MainActivity) == true } } }
                if (run == null) LaunchedEffect(Unit) { screen = Screen.Home }
                else DoneScreen(
                    run = run,
                    onBack = { screen = doneReturnsTo },
                    teamSend = run.id?.takeIf { toTeam }?.let { id ->
                        com.matthias.valet.ui.screens.TeamSend(
                            status = com.matthias.valet.data.RunSend.status[id],
                            onSend = { fb, shots -> com.matthias.valet.data.RunShare.sendToTeam(this@MainActivity, id, fb, shots) },
                            preview = { com.matthias.valet.data.RunSend.preview(this@MainActivity, id) },
                        )
                    },
                    onShare = run.id?.let { id -> { fb, shots ->
                        if (!com.matthias.valet.data.RunShare.share(this@MainActivity, id, fb, shots)) toast("This run's log isn't on the phone any more.")
                    } },
                    // The comment goes into the run's own log, as the thumbs do; Home's lists re-read it.
                    // "See each step": read from this run's own files when the list opens; nothing leaves the phone.
                    stepDetails = run.id?.let { id -> suspend {
                        val log = java.io.File(java.io.File(filesDir, "sessions"), "$id.jsonl")
                        val words = com.matthias.valet.brain.BrainSettings(this@MainActivity).privateWords.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        com.matthias.valet.data.RunSteps.details(log.readLines(), words)
                    } },
                    suggestion = if (com.matthias.valet.ui.screens.MediaCheckSuggestion.due(run.goal, notificationAccessOn, mediaAsked)) ({ MediaAsk() }) else null,
                    loadShot = { path -> com.matthias.valet.data.RunSteps.shot(java.io.File(filesDir, "sessions"), path, java.io.File(cacheDir, "shared-runs")) },
                    onComment = { text -> runCatching {
                        java.io.File(java.io.File(filesDir, "sessions"), "${run.id}.jsonl")
                            .appendText(com.matthias.valet.data.RunLogs.commentRecord(text).toString() + "\n")
                        recentKey++
                    } },
                    sent = run.id?.let { com.matthias.valet.data.RunSend.sentId(this@MainActivity, it) } != null,
                    onDelete = {
                        com.matthias.valet.brain.Tasks.deleted(run.id!!) // Home's "Last task" card goes with it
                        val sessions = java.io.File(filesDir, "sessions")
                        java.io.File(sessions, "${run.id}.jsonl").delete()
                        java.io.File(sessions, run.id!!).deleteRecursively() // its screenshots
                        com.matthias.valet.data.RunShare.forget(this@MainActivity, run.id) // and the team's copy, if it was sent
                        recentKey++
                        screen = doneReturnsTo
                    },
                    // The thumbs go into the run's own log, as the bubble's answer does.
                    onFeedback = { yes -> runCatching {
                        java.io.File(java.io.File(filesDir, "sessions"), "${run.id}.jsonl")
                            .appendText(com.matthias.valet.brain.TaskLoop.feedbackRecord(yes).toString() + "\n")
                        recentKey++
                    } },
                    onNewTask = { screen = Screen.Home },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(com.matthias.valet.brain.Tasks.EXTRA_OPEN_BRAIN, false)) openBrain = true
        if (intent.getBooleanExtra(com.matthias.valet.brain.Tasks.EXTRA_SIGN_IN, false)) openSignIn = true
        if (BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_REPLAY_FIRST_RUN, false)) replayFirstRun = true
    }

    /** True if Valet's accessibility service is switched on in Android's settings. */
    private val accessibilityWatch = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { accessibilityOn = isAccessibilityServiceOn() }
    }

    private fun isAccessibilityServiceOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.startsWith("$packageName/") }
    }

    /** True if Android won't put Valet to sleep to save battery. */
    private fun isIgnoringBatteryOptimisation(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** "12 runs, 3.4 MB" for the full runs list: the logs and their screenshots. */
    private fun runsStorage(): String {
        val dir = java.io.File(filesDir, "sessions")
        val runs = dir.listFiles { f -> f.name.endsWith(".jsonl") }?.size ?: 0
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return "$runs run${if (runs == 1) "" else "s"}, ${com.matthias.valet.brain.DataUsed.format(bytes)}."
    }

    private companion object {
        const val KEY_CONSENT = "consent_given"
        const val KEY_FIRST_RUN_SEEN = "first_run_seen" // reached Home through the first run (finished, or Not now)
        const val KEY_FIRST_RUN_STEP = "first_run_step" // where the first run was, to resume it
        const val KEY_FIRST_RUN_HELPER = "first_run_helper" // "I'm setting this up for someone"
        /** The first run's first task (report screen 7): harmless, visible, easy to undo. */
        const val FIRST_TASK = "Turn on the flashlight"
        /** Test builds: `adb shell am start --activity-single-top -n app.saidia/com.matthias.valet.MainActivity --ez replay_first_run true` (single-top, so an open Valet gets it). */
        const val EXTRA_REPLAY_FIRST_RUN = "replay_first_run"
        /** The widest any screen gets (tablets, landscape); phones in portrait are narrower. */
        val MAX_CONTENT_WIDTH = 600.dp
        /** How long after coming to the front Valet checks whether Android stopped its service. */
        const val STOPPED_CHECK_MS = 3_000L
        /** Words Valet's commands use, for the recogniser to favour. */
        val BIAS = listOf("Saidia", "WhatsApp", "Wi-Fi", "Bluetooth", "timer", "alarm", "wake me", "battery", "settings")
    }
}
