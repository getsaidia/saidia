// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * Valet's "hands". Android starts this service once you switch Valet on in
 * Settings > Accessibility, and keeps it running in the background.
 *
 * Stage 1 so far:
 * - Every time a new app, screen or window opens, it waits for the screen to settle
 *   and prints the numbered list the model will see.
 * - In debug builds, it runs scripts of actions sent over USB (tools/run-actions.sh),
 *   printing each action's result and the screen after it.
 * Watch it with:  tools/show-screen.sh --watch   or   adb logcat -s Valet
 */
class ValetAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val runner by lazy { ActionRunner(this, handler, active = { scriptActive }, personInputAt = { personInputAt }) }

    /**
     * When the person last moved a list, as far as Android tells: it scrolled down while Valet only
     * scrolls up (scroll_to_top). Only scroll events reach the service (no clicks, to stay cheap);
     * a tap that opens a row takes the list away, which scroll_to_top already counts as not confirmed.
     */
    @Volatile private var personInputAt = 0L

    /** The last screen read: the numbers in the next action refer to it. */
    private var lastScreen: ScreenText? = null

    /** Actions still to run in the current script, and whether we're waiting to read the result of one. */
    private val script = ArrayDeque<Action>()
    private var awaitingResult = false

    /**
     * An action waiting for the next read, so its result can say what happened: whether a
     * scroll moved, a switch flipped, or anything changed. [retried]: repeated by touch.
     */
    private class PendingMove(val action: Action, val result: String, val before: ScreenText?, val retried: Boolean = false)
    private var pendingMove: PendingMove? = null

    /**
     * The last screen printed while a script ran: what the tools hand the model, so what its
     * element numbers refer to. Screens printed while idle don't replace it (the model never
     * sees those). The first action of the next script is matched against it.
     */
    private var shownScreen: ScreenText? = null
    private var scriptActive = false
    /** For the next action only: the screen its element number was chosen from. */
    private var chosenFrom: ScreenText? = null

    /** The action in flight as it's logged: the model's number and what it meant, `tap [7] item "Search"`. */
    private var actionName = ""

    /** After open_app: the app whose window must be on screen before the screen counts as ready. */
    private var waitingForPackage: String? = null

    /** The apps with a window on screen at the last read, for checking open_app arrived. */
    private var appsOnScreen: List<String> = emptyList()

    /** The screen text at the last poll during a wait, to see when it stops changing. */
    private var polledText: String? = null

    /** For the settler's poll: reads the screen; true when ready and its text matches the last poll. */
    private fun textSteady(): Boolean {
        val ready = readScreen(quiet = true, why = "settle poll") || pickerUp()
        val text = lastScreen?.text
        val steady = ready && text != null && text == polledText
        polledText = if (ready) text else null
        return steady
    }

    private val settler: ScreenSettler = ScreenSettler(handler, { textSteady() }) { waitedMs, hitCap ->
        // A private check is under way: what waits for it reads the screen again once it answers.
        if (afterCheck != null) return@ScreenSettler true
        // A picker for two copies of the app is ready as it is: its app won't come until it's answered
        // (Redmi: 3 s waited for WhatsApp behind it, every time).
        val ready = readScreen(quiet = true, why = "settle") || pickerUp() // printed below, once we know it is ready
        // The usual cap came, but an app launched soon after Home isn't up yet.
        if (hitCap) launchStillDue(waitedMs, ready)?.let { limit ->
            settler.extendCap(limit)
            say(Log.DEBUG, "App not in front after $waitedMs ms; waiting up to $limit ms (a launch soon after Home)")
            return@ScreenSettler false
        }
        if (!ready && !hitCap) {
            say(Log.DEBUG, "Screen not ready after $waitedMs ms; waiting")
            return@ScreenSettler false
        }
        if (!hitCap && stillShowsBefore(waitedMs)) {
            // Quiet, but the action hasn't shown yet: a slow app may not have drawn. Keep
            // reading until it changes, for a little while, before calling it "no change".
            say(Log.DEBUG, "Screen unchanged after $waitedMs ms; waiting for the action to show")
            return@ScreenSettler false
        }
        // A new window in front is checked for privacy first: nothing more is said or done until it answers.
        whenAllowed { settled(waitedMs, hitCap, ready) }
        true
    }

    /** The app being opened ([waitingForPackage]) waits behind a picker for its two copies ([DualApps]). */
    private fun pickerUp(): Boolean {
        val move = pendingMove ?: return false
        val opened = waitingForPackage ?: return false
        if (move.retried || opened in appsOnScreen) return false
        val app = appName(opened) ?: (move.action as? Action.OpenApp)?.name ?: return false
        return DualApps.choice(lastScreen, app, second = false) != null
    }

    /** The screen has settled after an action, and may be used: the action's result, the screen, then the next action. */
    private fun settled(waitedMs: Long, hitCap: Boolean, ready: Boolean) {
        sayStatus(Log.INFO, when {
            hitCap && !ready -> "Screen still not ready after $waitedMs ms; using it anyway"
            hitCap -> "Screen kept changing; read anyway after $waitedMs ms"
            else -> "Screen settled after $waitedMs ms"
        } + " (" + settler.endedBy + "; " + settler.detail() + ")")
        pendingMove?.let { move ->
            if (SwitchCheck.applies(move.action, move.before)) {
                if (retrySwitch(move)) return
                val switched = SwitchCheck.result(move.result, SwitchCheck.check(move.action, move.before, lastScreen))
                sayResult(switched)
                pendingMove = null
                return@let
            }
            if (!MoveCheck.applies(move.action)) {
                val opened = waitingForPackage
                // A picker for two copies of the app (MIUI's Dual apps, Redmi): the main
                // one, or the second only when the person named it ([DualApps]). Read and checked as any screen.
                if (!move.retried && move.result.startsWith("ok") && opened != null && opened !in appsOnScreen) {
                    val app = appName(opened) ?: (move.action as? Action.OpenApp)?.name
                    val second = app != null && DualApps.wantsSecond(taskGoal.orEmpty(), app)
                    app?.let { DualApps.choice(lastScreen, it, second) }?.let { n ->
                        say(Log.INFO, "A picker for two copies of $app: tapping the ${if (second) "second, as asked" else "main one"} [$n]")
                        pendingMove = PendingMove(move.action, if (second) DualApps.SECOND_RESULT else move.result, move.before, retried = true)
                        runner.run(Action.Tap(n), lastScreen) { r ->
                            if (!r.startsWith("ok")) say(Log.INFO, "The picker's tap: $r")
                            settler.actionDone()
                        }
                        return
                    }
                }
                val result = if (move.action is Action.OpenApp && opened != null && opened !in appsOnScreen) {
                    "failed: ${appName(opened) ?: opened} didn't come to the front" +
                        (appsOnScreen.firstOrNull()?.let { " (on screen: ${appName(it) ?: it})" } ?: "")
                } else {
                    move.result
                }
                sayResult(result)
                pendingMove = null
                return@let
            }
            val checked = MoveCheck.result(move.action, move.result, move.before, lastScreen)
            if (checked.startsWith("no change") && move.result == "ok" && move.action is Action.Scroll && !move.retried) {
                // The app said yes to the scroll, but nothing moved: try once more by dragging.
                say(Log.DEBUG, "${move.action.describe()}: accepted but nothing moved; dragging instead")
                pendingMove = PendingMove(move.action, "ok (by gesture)", move.before, retried = true)
                runner.scrollByGesture(move.action, move.before) { result ->
                    if (!result.startsWith("ok")) pendingMove = PendingMove(move.action, result, move.before, retried = true)
                    settler.actionDone()
                }
                return
            }
            // Logged now, not when the action finished, so the result can say whether anything moved.
            sayResult(checked)
            pendingMove = null
        }
        lastScreen?.let { printScreen(it) }
        waitingForPackage = null
        if (awaitingResult) {
            awaitingResult = false
            runNextAction()
        }
    }

    private val scriptReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val json = intent.getStringExtra(EXTRA_SCRIPT_B64)?.let { String(Base64.decode(it, Base64.DEFAULT)) }
                ?: intent.getStringExtra(EXTRA_SCRIPT)
                ?: run { say(Log.WARN, "Script: nothing to run"); return }
            appRequest.replace("a script sent over adb replaced this one (and cancelled any Allow card)")
            startScript(json)
        }
    }

    /**
     * This instance's listeners. When Android rebinds the service (the accessibility setting
     * rewritten while on), the old instance's onDestroy can come after the new one connects:
     * it must neither clear the new one's listeners nor draw with its own dead window token.
     */
    private val onStopListener: () -> Unit = { handler.post { if (instance === this) stopByPerson() } }
    private val onBoardListener: () -> Unit = { handler.post { if (instance === this) bubble.sync() } }
    /** The answer box comes and goes; the bubble steps aside while it's up. */
    private val onBoxListener: () -> Unit = { handler.post { if (instance === this) { askBox.sync(); bubble.sync() } else AskBoxBoard.removed() } }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ServiceKeeper.connected = true
        com.matthias.valet.data.ClockWords.use(this) // a route's "says" carries a time
        instance = this
        WorkingNotice.onStop = onStopListener
        // The task's bubble: drawn while the task side has a state for it.
        BubbleBoard.onChange = onBoardListener
        AskBoxBoard.onChange = onBoxListener
        askBox.sync()
        runner.onGesture = { on -> bubble.showing.also { if (it) bubble.passThrough(on) } }
        bubble.sync()
        sayStatus(Log.INFO, "Accessibility service connected")
        com.matthias.valet.ui.screens.firstrun.SwitchReturn.serviceConnected(this) // back to Valet if setup sent the person to Settings
        listenForScripts()
        com.matthias.valet.voice.WakeWordSetting.ensureListening(this, inFront = false) // on, but ended with the old process
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Only while a script runs. Otherwise Valet doesn't read the screen at all: it used to
        // read and log every screen on every window change, all day (chats, notifications,
        // one-time codes), costing battery and putting private text in the system log.
        // While the Allow / Don't card is up nothing runs, and the card itself is never read.
        if (!scriptActive || asking != null) return
        // The bubble's clock changes its text every second; that isn't the app's screen moving.
        if (event.packageName == packageName && (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) return
        if (event.packageName != packageName && event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED &&
                android.os.Build.VERSION.SDK_INT >= 28 && event.scrollDeltaY > 0)
            personInputAt = android.os.SystemClock.uptimeMillis()
        when (event.eventType) {
            // A new screen, pane, dialog or keyboard: wait for it to settle, then read.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                event.packageName?.toString()?.let { if (isAppPackage(it)) frontPackage = it }
                settler.screenChanged()
                if (launchArrived(event.packageName?.toString())) settler.settleWithin(LAUNCH_SETTLE_MS)
                // A chat Valet opened (whatsapp_chat) is in front: read it soon, whatever still moves.
                if (pendingMove?.action is Action.WhatsAppChat && loopStep?.byModel == false &&
                    WhatsAppScreens.isChatWindow(event.packageName?.toString(), event.className?.toString()))
                    settler.settleWithin(CHAT_SETTLE_MS)
            }
            // Saidia's own bubble growing or shrinking with its line isn't the screen changing: it
            // restarted the wait after every step (a timer: settled after 1248 ms, 12 changes).
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> if (!ownOverlay(event)) settler.screenChanged()
            // Content loading, animating or scrolling: if we're waiting, wait a bit longer.
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> settler.contentChanged()
        }
    }

    /** Whether [event] is about one of Saidia's own overlay windows (the bubble), not the screen's. */
    private fun ownOverlay(event: AccessibilityEvent): Boolean {
        if (event.packageName == packageName) return true
        val id = event.windowId
        if (id < 0) return false
        return runCatching {
            windows.firstOrNull { it.id == id }?.let { w ->
                w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && w.root?.packageName == packageName
            } == true
        }.getOrDefault(false)
    }

    /**
     * A page one of Valet's own shortcuts opened (a settings page, the dialler) has come to the
     * front. Its done check only asks that the app is in front, so there's no
     * need to wait for the page to stop changing: the Wi-Fi page redraws for over 2 s while it
     * scans (a Xiaomi tablet), which put "Open Wi-Fi settings" well past the PRD's 2 s.
     * Never for the model's steps: the model reads the page, so it waits for it as before. Nor
     * for YouTube's search, whose check reads the results: read at 400 ms they hadn't drawn, the
     * check failed and the model took over (6 steps, 24.6 s, a Xiaomi tablet).
     */
    private fun launchArrived(pkg: String?): Boolean {
        val move = pendingMove ?: return false
        if (loopStep?.byModel != false) return false
        if (move.action !is Action.OpenSettingsPage && move.action !is Action.Dial) return false
        return pkg != null && isAppPackage(pkg)
    }

    /** An app's own window, not Valet's, the system UI's or a keyboard's. */
    private fun isAppPackage(pkg: String) = pkg != packageName && pkg != "com.android.systemui" && !pkg.contains("inputmethod")

    /**
     * The app that last brought a window to the front during this script, from its window event.
     * Android 16+ hides views marked accessibilityDataSensitive from services that aren't
     * accessibility tools: on a Pixel 7 (Android 17) Settings' Internet page reads as an empty
     * window with no package, though it is plainly open. The window
     * event still names the app, so a "foreground" check can go by it.
     */
    private var frontPackage: String? = null

    /** The app in front: from the window's contents, or, when the app hides them, from its window event. */
    private fun foregroundPackage(): String? {
        val root = rootInActiveWindow
        root?.packageName?.toString()?.let { return it }
        val hidden = frontPackage ?: return null
        // On the Pixel the hidden page has no root at all, not an empty one:
        // then go by an app window that is in front but can't be read.
        val unreadable = root?.childCount == 0 || (root == null && windows.orEmpty().any {
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                (it.isActive || it.isFocused) && it.root == null
        })
        if (unreadable) {
            say(Log.INFO, "(the page in front hides its contents from Saidia; going by its window event: $hidden)")
            return hidden
        }
        return null
    }

    override fun onInterrupt() {
        // Called when the system wants feedback (speech, vibration) to stop. Valet gives none.
    }

    override fun onDestroy() {
        val current = instance === this
        if (current) ServiceKeeper.connected = false
        // Only the instance in use: an old one replaced by a rebind says nothing about a kill.
        if (current) com.matthias.valet.ui.screens.firstrun.KeepRunning.serviceShutDown(this) // switched off, not killed
        if (current) instance = null
        // The app's task loop is waiting for this request's lines: end it now, not after its
        // two-minute wait (something like uiautomator unbinds every accessibility service).
        appRequest.replace("Saidia's accessibility service restarted during this step")
        if (WorkingNotice.onStop === onStopListener) WorkingNotice.onStop = null
        if (BubbleBoard.onChange === onBoardListener) BubbleBoard.onChange = null
        if (AskBoxBoard.onChange === onBoxListener) AskBoxBoard.onChange = null
        bubble.hide()
        askBox.hide()
        handler.removeCallbacks(hideNotice)
        if (current) WorkingNotice.hide(this)
        cancelAsk()
        settler.cancel()
        script.clear()
        if (isDebugBuild()) runCatching { unregisterReceiver(scriptReceiver) }
        link?.stop()
        link = null
        sayStatus(Log.INFO, "Accessibility service stopped")
        super.onDestroy()
    }

    // ----- reading -----

    /**
     * Reads the screen into [lastScreen]. Returns false if it isn't ready yet, which is
     * how an app looks while it opens: an app window with no content yet, or for a
     * moment nothing big on screen at all, only the status bar.
     * With [quiet] nothing is printed, so a read that turns out not ready leaves no noise.
     */
    private val appNames = HashMap<String, String?>()

    /**
     * The app's name as on the home screen (the same label open_app matches), else its
     * system name, else null. The home screen itself is "Home screen". Cached: it's looked up on every screen read.
     */
    private fun appName(pkg: String): String? = appNames.getOrPut(pkg) {
        val pm = packageManager
        // The launcher's own label is a brand name ("System launcher" on Xiaomi).
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        if (runCatching { pm.resolveActivity(home, 0)?.activityInfo?.packageName }.getOrNull() == pkg) {
            return@getOrPut "Home screen"
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        runCatching { pm.queryIntentActivities(launcher, 0).firstOrNull()?.loadLabel(pm)?.toString() }.getOrNull()
            ?: runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
                ?.takeIf { it != pkg }
    }

    /** The floating app windows' boxes at the last read, to see whether they're still moving. */
    private var lastFloating: List<Box>? = null

    /**
     * Reads the screen ([readScreenNow]), and says so when it was slow: a read waits on the app in
     * front, and an app busy redrawing (Samsung's Font size page) may hold it for
     * seconds. [why]: what asked for it, for that line. Timing only, never what was read.
     */
    private fun readScreen(quiet: Boolean = false, why: String = "read"): Boolean {
        val started = android.os.SystemClock.uptimeMillis()
        val ready = readScreenNow(quiet)
        val took = android.os.SystemClock.uptimeMillis() - started
        if (took > SLOW_READ_MS) sayStatus(Log.DEBUG, "Slow screen read: $took ms ($why)")
        return ready
    }

    private fun readScreenNow(quiet: Boolean): Boolean {
        val shown = windows // all windows, thanks to flagRetrieveInteractiveWindows
        if (shown.isEmpty()) {
            say(Log.WARN, "No windows to read")
            return false
        }
        if (LOG_RAW_TREE) {
            val raw = ScreenReader.describeWindows(shown)
            say(Log.INFO, "===== Raw tree: ${shown.size} windows, ${raw.size} lines =====")
            raw.forEach { say(Log.DEBUG, it) }
        }
        val captured = TreeCapture.capture(shown)
        appsOnScreen = captured.filter { it.kind == WindowKind.App && it.root != null }.mapNotNull { it.packageName }
        // Not even the windows' titles go out before the private check has let the screen through,
        // and a private screen's text isn't kept: nothing can print or send it later.
        val gated = gate(captured)
        lastGate = when (gated) {
            Gate.Go -> null
            is Gate.Check -> "checking: the private check's test screenshot is under way; read again in a moment"
            is Gate.Blocked -> "private: ${gated.reason.label}" + if (gated.reason == PrivateScreens.Reason.SecureScreen) " (its test screenshot came back black or one flat colour)" else ""
        }
        val open = gated == Gate.Go
        if (open) say(Log.DEBUG, "Windows: " + captured.joinToString(" | ") {
            "${it.kind} \"${it.title ?: ""}\" ${it.packageName ?: "-"} ${it.box}" + (if (it.root == null) " empty" else "") + (if (it.focused) " focused" else "")
        })
        val screen = TreeCapture.screenBox(this)
        val result = ScreenFilter.build(captured, screen, ownPackage = packageName, appName = ::appName)
        lastScreen = if (open) result else null
        lastCapture = Pair(captured, screen)
        if (!quiet && open) printScreen(result)
        val screenArea = screen.width.toLong() * screen.height
        val somethingBig = captured.any { it.root != null && it.box.width.toLong() * it.box.height * 4 >= screenArea }
        val appArrived = waitingForPackage?.let { pkg -> captured.any { it.packageName == pkg && it.root != null } } ?: true
        // A window touching no screen edge may still be growing into place (an app opening):
        // only ready once its box is the same as at the previous read (WindowMotion).
        val floating = WindowMotion.floating(captured, screen)
        val moving = WindowMotion.moving(floating, lastFloating)
        lastFloating = floating
        val opening = WindowMotion.shrunkenScreen(floating, screen)
        if (moving) say(Log.DEBUG, "A window is still moving: $floating")
        if (opening) say(Log.DEBUG, "An app is still growing into place: $floating")
        return somethingBig && appArrived && !moving && !opening && captured.none { it.kind == WindowKind.App && it.root == null }
    }

    private fun printScreen(result: ScreenText) {
        if (scriptActive) shownScreen = result
        say(Log.INFO, "===== Screen: ${result.elements.size} elements =====")
        result.text.lines().forEach { say(Log.DEBUG, it) }
        say(Log.INFO, "===== End of screen =====")
        sendRawScreen(result)
    }

    /** The windows and screen box behind [lastScreen], for [sendRawScreen]. */
    private var lastCapture: Pair<List<CapturedWindow>, Box>? = null

    /**
     * Sends the raw screen ([RawScreen]) to a tool connected over the script link, so it can
     * save it with the step. Only over the link and only during a script: never to the log,
     * where it would put every word on screen.
     */
    private fun sendRawScreen(result: ScreenText) {
        val l = link ?: return
        val (captured, screen) = lastCapture ?: return
        if (!scriptActive || !l.connected) return
        val apps = captured.mapNotNull { it.packageName }.distinct().associateWith { appName(it) }
        val json = runCatching { RawScreen.toJson(captured, screen, apps, result) }.getOrNull() ?: return
        l.send("===== Raw screen: $json")
    }

    // ----- private screens (hands/PrivateScreens.kt) -----

    /** The front window last found not private: while it stays in front, it isn't checked again. */
    private var checkedFront: PrivateScreens.Front? = null
    /** The front window last found private by its screenshot (or whose check never answered), and why. */
    private var knownPrivate: Pair<PrivateScreens.Front, PrivateScreens.Reason>? = null
    /**
     * The private app in front at the last read, and why; null when the screen may be read. Valet
     * still runs actions that don't touch the screen ([PrivateScreens.screenFree]): "turn on the
     * flashlight" from a password manager works.
     */
    private var privateNow: Pair<String, PrivateScreens.Reason>? = null
    /** The app the "Private:" line was said for in this request, so it's said once. */
    private var privateSaid: String? = null
    /** Whether a test screenshot is under way, and since when the check has waited (retries included). */
    private var checking = false
    private var checkSince: Long? = null
    /** Counts the test screenshots, so a late answer to one that timed out is ignored. */
    private var checkAttempt = 0
    /** The front that looked black once: looked at again before it counts ([PrivateScreens.CONFIRM_MS]). */
    private var blackOnce: Pair<PrivateScreens.Front, Long>? = null
    /** What goes on once the check answers: it reads the screen again. Null when nothing waits (the request ended). */
    private var afterCheck: (() -> Unit)? = null

    /** The home screen apps, never blocked: looked up once. */
    private val launchers: Set<String> by lazy {
        runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .let { list -> PrivateScreens.homeApps(list.map { Triple(it.activityInfo.packageName, it.activityInfo.name, it.priority) }) }
        }.getOrDefault(emptySet())
    }
    private val blockedApps by lazy { com.matthias.valet.data.BlockedApps(this) }

    private sealed class Gate {
        object Go : Gate()
        class Blocked(val pkg: String, val reason: PrivateScreens.Reason) : Gate()
        class Check(val front: PrivateScreens.Front, val window: CapturedWindow) : Gate()
    }

    /** Why open_app mustn't launch [pkg] (a blocked list, or banking not allowed), or null. */
    private fun openRefusal(pkg: String): PrivateScreens.Reason? {
        if (PrivateScreens.neverBlocked(pkg, packageName, launchers)) return null
        val allowed = blockedApps.allowed()
        return PrivateScreens.listed(pkg, blockedApps.packages()) { p -> p !in allowed && MoneyApps.looksLikeMoney(p, appName(p).orEmpty()) }
    }

    /** What the private check says of [captured]: go on, stop (a blocked app), or check the window in front first. */
    private fun gate(captured: List<CapturedWindow>): Gate {
        // Banking apps stop a task too, by their name, unless the person allowed one.
        val allowed = blockedApps.allowed()
        val money = { pkg: String -> pkg !in allowed && MoneyApps.looksLikeMoney(pkg, appName(pkg).orEmpty()) }
        PrivateScreens.blockedOnScreen(captured, frontPackage, packageName, launchers, blockedApps.packages(), money)?.let { (pkg, reason) ->
            return Gate.Blocked(pkg, reason)
        }
        // Before Android 11 there's no screenshot to check with: the blocked lists are all there is.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return Gate.Go
        val window = PrivateScreens.frontWindow(captured) ?: return Gate.Go
        val front = PrivateScreens.frontOf(window, frontPackage) ?: return Gate.Go
        if (PrivateScreens.neverBlocked(front.pkg, packageName, launchers)) return Gate.Go
        knownPrivate?.let { (f, reason) -> if (f == front) return Gate.Blocked(front.pkg, reason) }
        return if (PrivateScreens.needsCheck(checkedFront, front)) Gate.Check(front, window) else Gate.Go
    }

    /** Reads the screen, then [go] once it may be used ([whenAllowed]); with [print], it's printed first. */
    private fun readThen(print: Boolean, blind: Boolean = true, go: () -> Unit) {
        readScreen(quiet = true, why = "step")
        whenAllowed(blind) {
            if (print) lastScreen?.let { printScreen(it) }
            go()
        }
    }

    /**
     * Runs [go] once the screen just read may be used: at once, or when the private check of a
     * new window in front has answered. A private screen goes on without its text ("Private:"
     * instead of the screen), so actions that don't touch it can still run;
     * a model's step, or a request that would read it ([blind] false), stops there.
     */
    private fun whenAllowed(blind: Boolean = true, go: () -> Unit) {
        val captured = lastCapture?.first ?: return go()
        when (val g = gate(captured)) {
            Gate.Go -> {
                if (!checking) checkSince = null
                privateNow = null
                privateSaid = null // a private screen after this one is said again, after the screen
                go()
            }
            is Gate.Blocked -> {
                privateNow = g.pkg to g.reason
                // The model chose its step on a screen it was shown: none of a private one.
                if (!blind || loopStep?.let { it.byModel && it.kind == "action" } == true) return stopPrivate(g.pkg, g.reason)
                sayPrivate(g.pkg, g.reason)
                lastScreen = null
                shownScreen = null
                go()
            }
            is Gate.Check -> {
                afterCheck = {
                    readScreen(quiet = true, why = "after the private check")
                    whenAllowed(blind, go)
                }
                if (!checking) checkFront(g.front, g.window, captured)
            }
        }
    }

    /** Takes the test screenshot for [front]; the answer comes back on the main thread ([checked]). */
    private fun checkFront(front: PrivateScreens.Front, window: CapturedWindow, captured: List<CapturedWindow>) {
        checking = true
        if (checkSince == null) checkSince = android.os.SystemClock.uptimeMillis()
        val attempt = ++checkAttempt
        val timeout = Runnable {
            if (attempt == checkAttempt && checking) checked(front, ScreenCapture.Probe.Refused(false, "no answer in time"))
        }
        handler.postDelayed(timeout, PrivateScreens.SHOT_TIMEOUT_MS)
        ScreenCapture.probe(this, window.box, PrivateScreens.covers(captured, window) + listOfNotNull(bubble.onScreen()),
            PrivateScreens.drawsSomething(window.root, window.box)) { probe ->
            handler.post {
                if (attempt != checkAttempt || !checking) return@post
                handler.removeCallbacks(timeout)
                checked(front, probe)
            }
        }
    }

    private fun checked(front: PrivateScreens.Front, probe: ScreenCapture.Probe) {
        checking = false
        checkAttempt++
        val since = checkSince ?: android.os.SystemClock.uptimeMillis()
        val elapsed = android.os.SystemClock.uptimeMillis() - since
        val next = afterCheck ?: run {
            checkSince = null // the request ended meanwhile: nothing waits for the answer
            return
        }
        if (probe is ScreenCapture.Probe.Refused) {
            // Never skipped: until it answers, the screen's text isn't sent and nothing is done in it.
            val wait = PrivateScreens.retryInMs(elapsed, probe.tooSoon)
            if (wait == null) {
                afterCheck = null
                checkSince = null
                say(Log.DEBUG, "Private check took $elapsed ms (no answer: ${probe.why})")
                // Valet can't tell, so it treats the window as private while it stays in front.
                knownPrivate = front to PrivateScreens.Reason.NoAnswer
                return next()
            }
            say(Log.DEBUG, "Private check: the screenshot was refused (${if (probe.tooSoon) "too soon after the last one" else probe.why}); " +
                "trying again in $wait ms")
            checking = true // nothing else starts a check meanwhile
            handler.postDelayed({
                checking = false
                // Whatever waits now (the same request, or one that replaced it) reads and checks again.
                afterCheck?.let { afterCheck = null; it() }
            }, wait)
            return
        }
        afterCheck = null
        checkSince = null
        val look = (probe as ScreenCapture.Probe.Seen).look
        sayStatus(Log.DEBUG, "Private check took $elapsed ms")
        // The answer counts only for the window it was taken for: another in front now is checked anew.
        readScreen(quiet = true, why = "private check's answer")
        val now = lastCapture?.first?.let { PrivateScreens.frontWindow(it) }?.let { PrivateScreens.frontOf(it, frontPackage) }
        if (now != front) { blackOnce = null; return next() }
        val clock = android.os.SystemClock.uptimeMillis()
        val before = blackOnce?.let { (f, at) -> f == front && clock - at <= PrivateScreens.CONFIRM_WITHIN_MS } == true
        when (PrivateScreens.verdict(look, blackBefore = before)) {
            PrivateScreens.Verdict.PRIVATE -> { blackOnce = null; knownPrivate = front to PrivateScreens.Reason.SecureScreen }
            PrivateScreens.Verdict.NOT_PRIVATE -> { blackOnce = null; checkedFront = front }
            PrivateScreens.Verdict.LOOK_AGAIN -> {
                blackOnce = front to clock
                say(Log.DEBUG, "Private check: black once; looking again in ${PrivateScreens.CONFIRM_MS} ms")
                afterCheck = next
                checking = true // nothing else starts a check meanwhile, and nothing is read or done
                handler.postDelayed({
                    checking = false
                    // Whatever waits now reads and checks again, as after a refused screenshot.
                    afterCheck?.let { afterCheck = null; it() }
                }, PrivateScreens.CONFIRM_MS)
                return
            }
        }
        next()
    }

    /**
     * Ends the request at a private screen, before its text goes anywhere or anything is done in
     * it. The lines say only the app and why: never what's on screen. The app's task loop
     * ends the task with the person's line (brain/TaskLoop.kt).
     */
    private fun stopPrivate(pkg: String, reason: PrivateScreens.Reason) {
        afterCheck = null
        script.clear()
        settler.cancel()
        awaitingResult = false
        pendingMove = null
        finding = null
        sending = null
        skillRun?.ended = true
        loopStopped = true
        loopWarn = null
        sayPrivate(pkg, reason)
        say(Log.INFO, "Loop: stop private: " + PrivateScreens.endLine(reason, appName(pkg) ?: pkg))
        endScript("Script stopped")
    }

    /**
     * Tells the tools and the app's task loop that the screen in front is private: only its app,
     * why, and the person's line should the task have to stop. Never what's on screen.
     */
    private fun sayPrivate(pkg: String, reason: PrivateScreens.Reason) {
        if (privateSaid == pkg) return
        privateSaid = pkg
        say(Log.INFO, "Private: " + org.json.JSONObject().put("package", pkg).put("reason", reason.label)
            .put("line", PrivateScreens.endLine(reason, appName(pkg) ?: pkg)))
    }

    // ----- scripts (debug builds only) -----

    /**
     * Listens for scripts sent with `adb shell am broadcast`. Only in debug builds, and
     * only from senders holding the DUMP permission, which the adb shell has and
     * ordinary apps can't get, so no other app on the phone can drive Valet this way.
     */
    private fun listenForScripts() {
        if (!isDebugBuild()) return
        link = ScriptLink(handler) { json ->
            // A tool's request replaces the app's, as one script replaces another: the app's task hears so.
            appRequest.replace("a request on the tools' debug link replaced this one (and cancelled any Allow card)")
            dispatch(json)
        }.also { it.start() }
        ContextCompat.registerReceiver(
            this, scriptReceiver, IntentFilter(ACTION_RUN_SCRIPT),
            "android.permission.DUMP", handler, ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /**
     * One request, from the adb link or the app's own task loop: a read-only data query
     * (PhoneData) or a route query (Router, phase 4) is answered at once; a skill request runs
     * the skill; anything else is a script.
     */
    private fun dispatch(json: String) {
        if (PhoneData.isQuery(json)) answerQuery(json)
        else if (ChatReader.isQuery(json)) answerChat()
        else if (Router.isQuery(json)) { answer(Router.answer(json)); answer("Script finished") }
        else if (isSkillRequest(json)) startSkill(json)
        else startScript(json)
    }

    /** The app's task loop waiting for this request's lines (brain/Tasks.kt). */
    private val appRequest = AppRequest()

    /**
     * The app's own brain loop sends its requests here (brain/Tasks.kt): the same requests the
     * tools send over the link, in any build, and Valet's lines for it come back through
     * [onLine] until "Script finished" or "Script stopped". A new request replaces one still
     * running, as on the link.
     */
    fun runForApp(request: String, onLine: (String) -> Unit) {
        handler.post {
            appRequest.start(onLine)
            dispatch(request)
        }
    }

    /** The app in front right now (its package), or null if Android won't say. */
    fun frontPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /**
     * Reads the screen now, on the service's own thread, and gives the capture as Saidia sees it
     * ([ScreenDump]); null if it couldn't, or the screen is private. For the debug build's DUMP_SCREEN.
     */
    fun captureNow(timeoutMs: Long = 3_000, unchecked: Boolean = false): Capture? {
        val done = java.util.concurrent.CountDownLatch(1)
        var read = false
        mainExecutor.execute { read = runCatching { readScreen(quiet = true, why = "capture") }.getOrDefault(false); done.countDown() }
        val finished = done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        // Read but not ready, and not found private: say so, not the check's state.
        settling = finished && !read && lastCapture != null && lastGate?.startsWith("private") != true
        if (!finished || !read) return null
        val (windows, screen) = lastCapture ?: return null
        if (lastScreen == null) {
            // [unchecked]: an emulator whose test screenshot never answers,
            // made-up screens only. Nothing here goes to a model or a run: only DUMP_SCREEN asks.
            if (!unchecked || lastGate?.startsWith("checking") != true) return null
            return Capture(windows, screen, ScreenFilter.build(windows, screen, ownPackage = packageName, appName = ::appName).text)
        }
        return Capture(windows, screen, lastScreen?.text.orEmpty())
    }

    /** DUMP_SCREEN's last read wasn't ready: a window still moving, or an app still opening. */
    @Volatile var settling = false
        private set

    /** Why the last read wasn't let through (DUMP_SCREEN's error), or null when it was. No screen content. */
    @Volatile var lastGate: String? = null
        private set

    /** A screen read for DUMP_SCREEN: the windows, the full screen, and the text the model would get. */
    class Capture(val windows: List<CapturedWindow>, val screen: Box, val text: String)

    /** The saved screenshot's plan for the last screen read: its black boxes, or no picture ([ShotMask.decide]). */
    fun saveDecision(rules: ShotMask.Rules): ShotMask.Decision? = lastCapture?.let { (windows, screen) ->
        ShotMask.decide(windows, screen.width, screen.height, lastScreen?.text, rules)
    }

    /**
     * Closes Quick Settings or the notification panel if a task left it open: it covers
     * everything, Valet's result included, until the person swipes it away. Not on the lock
     * screen, which is the same system window. True if it closed something.
     */
    fun closeSystemPanel(): Boolean = SystemPanel.close(this)

    /** After a task, off the main thread: "closed", "still open", or null when no panel was open ([SystemPanel.closeAndWait]). */
    fun closeSystemPanelAndWait(): String? = SystemPanel.closeAndWait(this)

    /** The windows, kinds and sizes only, for the log ([SystemPanel.describe]). */
    fun describeWindows(): String = SystemPanel.describe(this)

    /** Sends a line only to whoever asked (the tool on the link, or the app), not to the log: answers that can hold personal data. */
    private fun answer(line: String) {
        link?.send(line)
        toApp(line)
    }

    private fun toApp(line: String) = appRequest.send(line)

    // ----- hand-written skills -----

    /** The skills shipped in assets/skills, read once; a file that doesn't parse is logged and left out. */
    private val skills: List<Skills.Skill> by lazy {
        assets.list("skills").orEmpty().filter { it.endsWith(".json") }.sorted().mapNotNull { name ->
            runCatching { Skills.parse(assets.open("skills/$name").bufferedReader().use { it.readText() }) }
                .onFailure { say(Log.WARN, "Skill $name: ${it.message}") }.getOrNull()
        }
    }

    /** A skill under way: the last step run (0-based, -1 before the first), and whether its end was said. */
    private class SkillRun(val use: Skills.Use, var done: Int = -1, var ended: Boolean = false)
    private var skillRun: SkillRun? = null

    /** Whether a line from the link asks for a skill: {"skill": "find the screen timeout setting"}. */
    private fun isSkillRequest(line: String): Boolean {
        val t = line.trim()
        if (!t.startsWith("{")) return false
        return try { org.json.JSONObject(t).has("skill") } catch (e: org.json.JSONException) { false }
    }

    /**
     * Runs the skill the request matches, its steps one at a time through Valet's normal
     * hands (RiskCheck included), each read after the settle wait like any action. Valet's
     * lines: "Skill: none" when no skill fits the request; else "Skill: start {id, blanks}",
     * each step's ">>>" result and screen, then "Skill: done", or "Skill: handover
     * {why, note, checks}" when a step doesn't fit or fails, for the model to take over.
     */
    private fun startSkill(line: String) {
        val request = try { org.json.JSONObject(line.trim()).optString("skill") } catch (e: org.json.JSONException) { "" }
        val use = Skills.match(skills, request)
        if (use == null) {
            answer("Skill: none"); answer("Script finished")
            return
        }
        settler.cancel()
        afterCheck = null
        privateSaid = null
        privateNow = null
        script.clear()
        loopStep = null
        loopWarn = null
        loopStopped = false
        lastStepResult = null
        awaitingResult = false
        pendingMove = null
        chosenFrom = null
        skillRun = SkillRun(use)
        say(Log.INFO, "Skill: start " + org.json.JSONObject().put("id", use.skill.id).put("blanks", org.json.JSONObject(use.blanks)))
        scriptActive = true
        readThen(print = true) { skillNext() }
    }

    /**
     * The skill's next step on the screen just read, or its end. After a step, a screen that
     * doesn't fit yet is read again for a moment ([ResultsWait.STEP_MS]): on a Pixel 7, Settings
     * was read before its first page drew, "Search Settings" wasn't found, and the skill gave up
     * on two names in a row. [since]: the first read that didn't fit.
     */
    private fun skillNext(since: Long? = null) {
        val run = skillRun ?: return
        if (!scriptActive) return
        // A private app in front: the skill goes on as if the screen were empty, so a first step
        // that opens an app still runs; one that needs the screen stops (runNextAction).
        val screen = lastScreen ?: privateNow?.let { ScreenText("", emptyList()) }
        if (screen == null) {
            skillSay("handover", run.use, "there was no screen to read")
            return endScript("Script stopped")
        }
        val next = Skills.next(run.use, run.done, screen, rootInActiveWindow?.packageName?.toString())
        if (next is Skills.Next.Handover && run.done >= 0) {
            val now = android.os.SystemClock.uptimeMillis()
            val first = since ?: now
            if (ResultsWait.stepKeepWaiting(now - first)) {
                handler.postDelayed({
                    if (skillRun !== run || !scriptActive) return@postDelayed
                    readThen(print = false) { skillNext(first) }
                }, ResultsWait.POLL_MS)
                return
            }
            // What Valet saw when it gave up, for the session log.
            say(Log.DEBUG, "Skill step read again for ${now - first} ms")
            if (privateNow == null) printScreen(screen)
        } else if (since != null) {
            say(Log.DEBUG, "Skill step fit after ${android.os.SystemClock.uptimeMillis() - since} ms")
        }
        when (next) {
            is Skills.Next.Run -> {
                run.done = next.index
                script.clear()
                script.addLast(next.action)
                runNextAction()
            }
            is Skills.Next.Handover -> {
                skillSay("handover", run.use, next.why)
                endScript("Script stopped")
            }
            Skills.Next.Finished -> skillChecks(run, android.os.SystemClock.uptimeMillis(), null)
        }
    }

    /**
     * The skill's checks once every step ran. When they fail, the screen is read again for a
     * moment while it still loads ([ResultsWait]): a search can still be running after the
     * settle wait. [since]: the first check; [before]: the text at the last read (null: none).
     */
    private fun skillChecks(run: SkillRun, since: Long, before: String?) {
        if (skillRun !== run || !scriptActive) return // stopped, or another script took over
        val checks = GoalChecks.parse(Skills.checksFor(run.use))
        val now = android.os.SystemClock.uptimeMillis()
        val screen = if (before == null) shownScreen else lastScreen
        val r = checkGoal(checks) { screen?.text.orEmpty() }
        if (r is GoalChecks.Result.NotMet) {
            val text = screen?.text.orEmpty()
            val busy = lastCapture?.first?.let(ResultsWait::busy) == true
            if (ResultsWait.keepWaiting(now - since, changed = before == null || text != before, busy = busy, text = text)) {
                handler.postDelayed({
                    if (skillRun !== run || !scriptActive) return@postDelayed
                    readThen(print = false) { skillChecks(run, since, text) }
                }, ResultsWait.POLL_MS)
                return
            }
        }
        // A later read is the screen the tools and the model go on from.
        if (before != null) {
            say(Log.DEBUG, "Skill checks read again for ${now - since} ms")
            lastScreen?.let { printScreen(it) }
        }
        when (r) {
            is GoalChecks.Result.NotMet -> skillSay("handover", run.use, "every step ran, but ${r.why}")
            else -> skillSay("done", run.use, null)
        }
        endScript("Script finished")
    }

    /** The skill's end line, said once: "Skill: done", or "Skill: handover {why, note, checks}". */
    private fun skillSay(how: String, use: Skills.Use, why: String?) {
        val run = skillRun ?: return
        if (run.ended) return
        run.ended = true
        if (why == null) return say(Log.INFO, "Skill: $how")
        say(Log.INFO, "Skill: $how " + org.json.JSONObject().put("why", why).put("note", Skills.handoverNote(use, why))
            .put("checks", Skills.checksFor(use)))
    }

    // ----- the stop rules -----

    /**
     * One step of a task, as the tools describe it in a script's envelope:
     * `{"step": {"n": 5, "limit": 15, "by": "model", "kind": "action", "model_loop": true}, "actions": [...]}`.
     * [kind]: "start" (the task's first look), "action", "ask_user" (checked, not run: [check]
     * is the question action) or "invalid" (the model's reply was unusable; only counts as a step).
     */
    private class LoopStep(val n: Int, val limit: Int, val byModel: Boolean, val kind: String,
                           val modelLoop: Boolean, val check: Action?, val goalChecks: List<GoalChecks.Check>,
                           val askOnPhone: Boolean = false, val goal: String? = null,
                           /** Saidia's own step asks for no read before it ([seesNothingBefore]). */
                           val lookBefore: Boolean = true,
                           /** Saidia's own step asks for no read of the page its command opens ([opensUnseen]). */
                           val lookAfter: Boolean = true,
                           /** Saidia's own launch: wait for the app by its window before settling ([waitForApp]). */
                           val waitApp: Boolean = false)

    private val stopPolicy = StopPolicy()
    /** The task's goal checks, from its start envelope (phase 1.5); empty when it has none. */
    private var taskChecks: List<GoalChecks.Check> = emptyList()
    /** The task's goal, from its start envelope, when the tools send it (the app's brain does). */
    private var taskGoal: String? = null

    /** The goal checks against the phone right now: Met, NotMet, or null when there are none. */
    private fun checkGoal(checks: List<GoalChecks.Check> = taskChecks,
                          screenText: () -> String = { shownScreen?.text.orEmpty() }): GoalChecks.Result? =
        GoalChecks.evaluate(checks, object : GoalChecks.Reader {
            private val phone = PhoneReader(this@ValetAccessibilityService)
            override fun value(name: String) = phone.value(name)
            override fun foreground() = foregroundPackage()
            override fun screen() = screenText()
            override fun nextAlarm() = phone.nextAlarm()
            override fun alarmBefore() = alarmBefore
            override fun callSeen(): Boolean {
                val now = com.matthias.valet.people.PhoneSims(this@ValetAccessibilityService).inCall() == true ||
                    CallWatch.audioInCall(this@ValetAccessibilityService)
                if (now) CallWatch.saw()
                return CallWatch.seenSince(taskStartedAt)
            }
        })
    /** When the task's start envelope came ([android.os.SystemClock.elapsedRealtime]): a call seen since is this task's ([CallWatch]). */
    private var taskStartedAt = Long.MAX_VALUE
    /** Android's next alarm when the task's start envelope came, for an alarm check. */
    private var alarmBefore: AlarmCheck.Next? = null
    private var loopStep: LoopStep? = null
    private var loopWarn: String? = null
    private var loopStopped = false
    /** The screen the model was shown before this step: what its numbers and repeats refer to. */
    private var modelSaw: ScreenText? = null
    /** The step's action in short form, for telling "changed nothing" from a wait or scroll. */
    private var loopAction: String? = null

    /** A script with a step envelope: (the step, the actions' JSON); (null, json) for a plain script. */
    private fun unwrap(json: String): Pair<LoopStep?, String> {
        val text = json.trim()
        if (!text.startsWith("{")) return null to json
        val o = try { org.json.JSONObject(text) } catch (e: org.json.JSONException) { return null to json }
        if (!o.has("actions")) return null to json
        val st = o.optJSONObject("step") ?: throw ActionParser.BadAction("\"step\" is missing")
        val step = LoopStep(
            n = st.optInt("n", 0), limit = st.optInt("limit", com.matthias.valet.brain.TaskLoop.DEFAULT_STEPS), byModel = st.optString("by", "model") == "model",
            kind = st.optString("kind", "action"), modelLoop = st.optBoolean("model_loop", true),
            check = st.optJSONObject("check")?.let { ActionParser.parse(it.toString()) },
            goalChecks = try { GoalChecks.parse(st.optJSONArray("checks")) } catch (e: Exception) {
                throw ActionParser.BadAction("bad checks: ${e.message}")
            },
            // A held action asks the person on the phone, with the Allow / Don't card (phase 6.3).
            askOnPhone = st.optString("ask") == "phone",
            // The task's goal in the person's words, on a start: for SwitchGoal.
            goal = st.optString("goal").ifBlank { null },
            lookBefore = st.optBoolean("look_before", true),
            lookAfter = st.optBoolean("look_after", true),
            waitApp = st.optBoolean("wait_app", false),
        )
        return step to o.getJSONArray("actions").toString()
    }

    /** Stops the task now: nothing more runs, and the tools are told why. */
    private fun loopStop(stop: StopPolicy.Verdict.Stop, notRun: String?) {
        notRun?.let { say(Log.INFO, ">>> $it -> not run: stuck in a loop") }
        say(Log.INFO, "Loop: stop ${stop.kind}: ${stop.message}")
        loopStopped = true
        endScript("Script stopped")
    }

    private fun startScript(json: String) {
        cancelAsk() // a new script while the card was up: the tools stopped waiting for its answer
        afterCheck = null // a private check still under way was for the request this one replaces
        privateSaid = null
        privateNow = null
        heldBefore = null
        approved = null
        val (step, actionsJson) = try { unwrap(json) } catch (e: ActionParser.BadAction) {
            say(Log.WARN, "Script: ${e.message}")
            say(Log.INFO, "Script stopped")
            return
        }
        val actions = try {
            // The model's steps go through the model's parser: no "confirmed", no shortcuts.
            if (step?.byModel == true) ModelReplyParser.parseList(actionsJson) else ActionParser.parseList(actionsJson)
        } catch (e: ActionParser.BadAction) {
            say(Log.WARN, "Script: ${e.message}")
            if (step != null && step.kind == "action") {
                // A step of a task that couldn't even be read still counts as a failed step, so
                // the failures-in-a-row and step-limit rules see a model repeating it.
                loopStep = step
                loopWarn = null
                loopStopped = false
                modelSaw = shownScreen
                loopAction = "refused: ${e.message}"
                lastStepResult = "failed: ${e.message}"
                endScript("Script stopped")
                return
            }
            say(Log.INFO, "Script stopped")
            return
        }
        // The person pressed Stop: the model's steps stop here until a new task starts.
        if (step?.kind == "start") stoppedByPerson = false
        if (stoppedByPerson && step?.byModel == true) {
            say(Log.INFO, "Loop: stop person: $STOPPED_BY_PERSON")
            say(Log.INFO, "Script stopped")
            return
        }
        scriptSize = actions.size
        if (step != null || actions.isNotEmpty()) {
            handler.removeCallbacks(hideNotice)
            WorkingNotice.show(this, doingLine(step, actions))
        }
        loopStep = step
        loopWarn = null
        loopStopped = false
        lastStepResult = null
        loopAction = actions.firstOrNull()?.describe() ?: step?.check?.describe()
        modelSaw = shownScreen
        script.clear()
        script.addAll(actions)
        say(Log.INFO, "Script: ${actions.size} actions")
        settler.cancel()
        awaitingResult = false
        pendingMove = null
        // The numbers in the first action were chosen from the last screen the tools were shown;
        // read the screen now, and find that element on it (ElementMatch).
        chosenFrom = shownScreen
        scriptActive = true
        if (seesNothingBefore(step, actions)) {
            // The screen was read a moment ago, and these actions don't use it (Redmi).
            say(Log.DEBUG, "Not read before Saidia's own step: its actions don't use the screen")
            return scriptGo(step, actions)
        }
        readThen(print = true) { scriptGo(step, actions) }
    }

    /** Saidia's own step that needs no read first ([UnreadSteps.skipBefore]). */
    private fun seesNothingBefore(step: LoopStep?, actions: List<Action>): Boolean =
        step != null && UnreadSteps.skipBefore(step.byModel, step.lookBefore, step.kind, actions, taskChecks)

    /** The page Saidia's own command opened isn't read ([UnreadSteps.skipAfter]). */
    private fun opensUnseen(step: LoopStep?, action: Action): Boolean =
        step != null && UnreadSteps.skipAfter(step.byModel, step.lookAfter, action, script.isEmpty() && skillRun == null, taskChecks)

    /** The rest of [startScript], once the screen may be used ([whenAllowed]). */
    private fun scriptGo(step: LoopStep?, actions: List<Action>) {
        if (step != null && step.kind != "start") stopPolicy.overLimit(step.n, step.limit)?.let { return loopStop(it, null) }
        when (step?.kind) {
            "start" -> {
                lastScreen?.let { stopPolicy.start(StopPolicy.gist(it.text)) }
                taskChecks = step.goalChecks
                taskGoal = step.goal
                taskStartedAt = android.os.SystemClock.elapsedRealtime()
                // Before the alarm is asked for: what Android's next alarm was ([AlarmCheck]).
                alarmBefore = if (taskChecks.any { it.kind == "alarm" }) PhoneReader(this).nextAlarm() else null
            }
            // The model says the goal is met: the checks decide (an empty script, nothing runs).
            "done" -> {
                when (val r = checkGoal()) {
                    // Saidia's own look (a route waiting for its app): not the model's claim, so not counted.
                    is GoalChecks.Result.NotMet -> if (step?.byModel == false) say(Log.INFO, "Loop: not done: ${r.why}") else when (val v = stopPolicy.falseDone(r.why)) {
                        is StopPolicy.Verdict.Stop -> say(Log.INFO, "Loop: stop ${v.kind}: ${v.message}")
                        is StopPolicy.Verdict.Warn -> say(Log.INFO, "Loop: not done: ${v.text.removePrefix("not done: ")}")
                        StopPolicy.Verdict.Go -> {}
                    }
                    GoalChecks.Result.Met -> say(Log.INFO, "Loop: goal met")
                    null -> {}
                }
                loopStopped = true // no after-step ladders for a done
            }
            "ask_user" -> step.check?.let { question ->
                when (val v = stopPolicy.before(question.describe(), false, gistOf(modelSaw), step.byModel)) {
                    is StopPolicy.Verdict.Stop -> return loopStop(v, question.describe())
                    is StopPolicy.Verdict.Warn -> loopWarn = v.text
                    StopPolicy.Verdict.Go -> {}
                }
            }
        }
        if (actions.isEmpty()) {
            // An empty script just reads the screen: tools/play-model.py uses it to look.
            endScript("Script finished")
            return
        }
        // The step's action, checked before it runs: a third repeat or a fourth wait isn't run.
        if (step?.kind == "action") {
            val first = actions.first()
            when (val v = stopPolicy.before(first.describe(), first == Action.Wait, gistOf(modelSaw), step.byModel)) {
                is StopPolicy.Verdict.Stop -> return loopStop(v, first.describe())
                is StopPolicy.Verdict.Warn -> loopWarn = v.text
                StopPolicy.Verdict.Go -> {}
            }
        }
        runNextAction()
    }

    private fun gistOf(screen: ScreenText?) = StopPolicy.gist(screen?.text.orEmpty())

    /**
     * Whether the screen still looks as it did before the action, while there's time left to
     * wait for it to show ([CHANGE_WAIT_MS]). Not for scrolls and swipes: they show at once,
     * and an unchanged list is their answer ("end of list"), which shouldn't cost a second.
     */
    private fun stillShowsBefore(waitedMs: Long): Boolean {
        val move = pendingMove ?: return false
        if (MoveCheck.applies(move.action) || !move.result.startsWith("ok")) return false
        // Nothing on screen is meant to change: the clock sets it unseen, and its check reads Android.
        if (Action.showsNothing(move.action) || move.action is Action.CloseApp) return false
        // close_app checks itself that the card is gone, and "wasn't open" leaves the screen as it was.
        val limit = if (startsAnApp(move.action)) launchWaitMs(
            android.os.SystemClock.uptimeMillis() - waitedMs - homeAt) else CHANGE_WAIT_MS
        return waitedMs < limit && MoveCheck.looksSame(move.before, lastScreen)
    }

    /**
     * Actions that bring another app to the front. A cold start on a slow phone can take over a
     * second: YouTube came up through two activities at +1.0 s on a Samsung A10s (2 GB), after
     * Valet had already read its own screen at 1256 ms and called it not open.
     */
    /**
     * The longer wait for the app being launched ([launchWaitMs]), if it's longer than [waitedMs]
     * and the app isn't up yet: not in front, or in front but not [ready] to read (its window came up empty mid-launch, "0 elements", valet_old_29); null otherwise.
     */
    private fun launchStillDue(waitedMs: Long, ready: Boolean): Long? {
        val move = pendingMove ?: return null
        if (!startsAnApp(move.action) || !move.result.startsWith("ok")) return null
        val limit = launchWaitMs(android.os.SystemClock.uptimeMillis() - waitedMs - homeAt)
        if (waitedMs >= limit) return null
        val wanted = runner.openedPackage ?: return null
        return if (ready && frontPackage() == wanted) null else limit
    }

    /** When Valet last went Home (uptime ms), for Android's app-switch delay ([launchWaitMs]). */
    private var homeAt = Long.MIN_VALUE / 2

    private fun startsAnApp(action: Action) = Commands.traits(action).startsApp

    /**
     * A switch that was tapped but still shows the same state, after waiting for it to
     * change: touch the switch itself and look again. Returns true while that's under way;
     * the settled read that follows decides.
     */
    private fun retrySwitch(move: PendingMove): Boolean {
        val tap = move.action as Action.Tap
        if (move.retried || !move.result.startsWith("ok")) return false
        val check = SwitchCheck.check(tap, move.before, lastScreen)
        if (check.outcome != SwitchCheck.Outcome.Unchanged) return false
        val target = move.before?.element(tap.element)?.let { old -> lastScreen?.let { SwitchCheck.find(old, it) } }
            ?: return false
        say(Log.DEBUG, "${tap.describe()}: accepted but still ${check.before}; touching it instead")
        pendingMove = PendingMove(tap, "ok (by gesture)", move.before, retried = true)
        runner.tapByGesture(target) { result ->
            if (!result.startsWith("ok")) pendingMove = PendingMove(tap, result, move.before, retried = true)
            settler.actionDone()
        }
        return true
    }

    private fun endScript(message: String) {
        script.clear()
        afterCheck = null
        skillRun?.let { run ->
            // A step failed or was held back (RiskCheck): the model takes over from here.
            if (!run.ended) skillSay("handover", run.use, "${Skills.stepName(run.use, run.done.coerceAtLeast(0))} got " +
                (lastStepResult?.let { Clip.quoted(it) } ?: "no result"))
            skillRun = null
        }
        // A step of a task: after it, check progress and the step limit on the screen the
        // tools are handed, then pass on any warning. Before the last line, which closes the link.
        loopStep?.let { s ->
            // The goal reached, whatever the model said ("silent success"): the tools end the run.
            if (!loopStopped && s.kind != "start" && checkGoal() == GoalChecks.Result.Met) say(Log.INFO, "Loop: goal met")
            if (!loopStopped && s.kind != "start") {
                val after = gistOf(shownScreen)
                val outcome = if (s.kind == "invalid") StopPolicy.Outcome.Failed
                    else StopPolicy.outcomeOf(lastStepResult, loopAction,
                        StopPolicy.changeView(modelSaw?.text.orEmpty()), StopPolicy.changeView(shownScreen?.text.orEmpty()))
                val verdict = stopPolicy.after(after, s.n, s.limit, countProgress = s.modelLoop && s.kind != "invalid", outcome = outcome)
                verdict.stop?.let { say(Log.INFO, "Loop: stop ${it.kind}: ${it.message}") }
                verdict.note?.let { say(Log.INFO, "Loop: note: $it") }
            }
            loopWarn?.let { say(Log.INFO, "Loop: warn: $it") }
        }
        loopStep = null
        loopWarn = null
        scriptActive = false
        chosenFrom = null
        handler.removeCallbacks(hideNotice)
        handler.postDelayed(hideNotice, WorkingNotice.IDLE_MS)
        say(Log.INFO, message)
    }

    // ----- "Valet is working" and Stop -----

    private val hideNotice = Runnable { WorkingNotice.hide(this) }
    /** The person pressed Stop: the model's steps are refused until the next task's start. */
    private var stoppedByPerson = false

    /** The script's size when it started, so the notice can say "3 of 21" for a script of several actions. */
    private var scriptSize = 0

    private fun doingLine(step: LoopStep?, actions: List<Action>, done: Int = 0): String {
        val what = actions.firstOrNull()?.describe() ?: "looking at the screen"
        val count = if (scriptSize > 1) " (${done + 1} of $scriptSize)" else ""
        return (if (step != null && step.n > 0) "Step ${step.n} of ${step.limit} \u00b7 $what" else what) + count
    }

    /** Stop from the app or the bubble: as the notice's Stop. Any thread. */
    /** [how]: what the log says the person used ("the Stop button", "a spoken stop"). */
    fun stopNow(how: String = "the Stop button") {
        handler.post { stopByPerson(how) }
    }

    /** Stop in the notice or the bubble: end what's running now, at once, and refuse the model's next steps. */
    private fun stopByPerson(how: String = "the Stop button") {
        stoppedByPerson = true
        onPersonStop?.invoke()
        cancelAsk()
        say(Log.INFO, "Stopped by the person ($how)")
        if (scriptActive) {
            script.clear()
            settler.cancel()
            awaitingResult = false
            pendingMove = null
            finding = null
            sending = null
            say(Log.INFO, "Loop: stop person: $STOPPED_BY_PERSON")
            loopStopped = true
            endScript("Script stopped")
        }
        handler.removeCallbacks(hideNotice)
        WorkingNotice.hide(this)
    }

    /**
     * The action to run on [current], the screen just read: its element number moved to
     * where the element the model chose now is, or a failure if it's gone. Only the first
     * action of a script is matched; later ones were chosen knowing the earlier ones' effect.
     */
    private fun resolve(action: Action, current: ScreenText?): Pair<Action?, String?> {
        val seen = chosenFrom.also { chosenFrom = null }
        val number = ElementMatch.elementOf(action) ?: return action to null
        actionName = action.describe()
        if (seen == null || current == null) {
            current?.element(number)?.let { actionName += " " + ElementMatch.name(it) }
            return action to null
        }
        return when (val r = ElementMatch.resolve(action, seen, current)) {
            is ElementMatch.Outcome.Found -> {
                actionName += " " + ElementMatch.name(r.target) + if (r.renumbered) " (now [${r.target.number}])" else ""
                r.action to null
            }
            is ElementMatch.Outcome.Gone -> {
                actionName += " " + ElementMatch.name(r.meant)
                null to "failed: ${ElementMatch.name(r.meant)} isn't on screen any more: the screen changed"
            }
            is ElementMatch.Outcome.NotShown -> null to "failed: there is no element [$number] on this screen"
            ElementMatch.Outcome.NoElement -> action to null
        }
    }

    private fun runNextAction() {
        // An empty queue during a skill: the step's action ran and the screen settled; on to the next step.
        val next = script.removeFirstOrNull() ?: return skillRun?.let { skillNext() } ?: Unit
        // A private app in front: only an action that doesn't touch its screen runs.
        privateNow?.let { (pkg, reason) -> if (!PrivateScreens.screenFree(next)) return stopPrivate(pkg, reason) }
        // find_and_tap and send_message queue their own next round; anything else ends them.
        val continuing = ((next as? Action.FindAndTap)?.scrolls ?: 0) > 0 || ((next as? Action.SendMessage)?.step ?: 0) > 0
        if (!continuing) {
            finding = null
            sending = null
        }
        val before = lastScreen
        actionName = next.describe()
        val (action, refused) = resolve(next, before)
        if (!continuing) {
            topAction = action
            // The notice follows each action, not only each step (a script can hold several).
            if (next != Action.Done && scriptSize > 1) {
                WorkingNotice.show(this, doingLine(loopStep, listOf(next), done = (scriptSize - script.size - 1).coerceIn(0, scriptSize - 1)))
            }
        }
        if (action == null) {
            say(Log.INFO, ">>> $actionName -> $refused")
            endScript("Script stopped")
            return
        }
        // Shortcuts are for Valet's own code and the person's tools: never the model's step.
        if (action.trustedOnly && loopStep?.byModel == true) {
            say(Log.INFO, ">>> $actionName -> failed: shortcuts come only from Saidia's own code, never from the model")
            endScript("Script stopped")
            return
        }
        if (action is Action.FindAndTap) return findAndTap(action, before)
        if (action is Action.SendMessage) return sendMessage(action, before)
        // A scroll given a row's number scrolls the row's list, and says so.
        val listOf = (action as? Action.Scroll)?.element?.let { n ->
            before?.element(n)?.let { item -> before.let { MoveCheck.listAround(it, item, action.direction) } }
        }
        if (listOf != null) {
            actionName += " (scrolled its list [${listOf.number}])"
            return runResolved((action as Action.Scroll).copy(element = listOf.number), before)
        }
        runResolved(action, before)
    }

    private fun runResolved(action: Action, before: ScreenText?) {
        // A tap that would flip a switch the goal names out of the state the goal asks for.
        if (loopStep != null) SwitchGoal.hold(taskGoal, (action as? Action.Tap)?.let { before?.element(it.element) })?.let { held ->
            sayResult(held)
            endScript("Script stopped")
            return
        }
        // Valet never rings an emergency number, OK or not: the person taps Call (PRD, track A).
        com.matthias.valet.people.Emergency.wouldRing(action, before) { com.matthias.valet.people.Emergency.isEmergency(this, it) }?.let { number ->
            say(Log.INFO, "A Call button with an emergency number on screen: not tapped")
            sayResult(com.matthias.valet.people.Emergency.refusal(number))
            endScript("Script stopped")
            return
        }
        // A step that would pay, in a task: never tapped, and the screen stays for the person (PaymentStep).
        if (loopStep != null && PaymentStep.stops(action, before)) {
            say(Log.INFO, "A payment step: not done, the person carries on")
            sayResult(PaymentStep.RESULT)
            endScript("Script stopped")
            return
        }
        // Sending, paying, deleting and the like wait for the person's OK, whatever the model says.
        // A banking app, or one on a blocked list, isn't opened at all:
        // the task stops before it, with the same line as when one comes to the front.
        (action as? Action.OpenApp)?.let { runCatching { runner.packageFor(it.name, it.strict) }.getOrNull() }?.let { pkg ->
            openRefusal(pkg)?.let { reason ->
                say(Log.INFO, "Not opening $pkg: ${reason.label}")
                return stopPrivate(pkg, reason)
            }
        }
        RiskCheck.reason(action, before)?.let { reason ->
            val hold = RiskCheck.refusal(reason)
            if (loopStep?.askOnPhone == true) {
                var top = topAction ?: action
                // An emergency number: the keypad opens with it and the person taps Call (Android lets
                // only the dialler ring one), so the card says that, and there's no SIM to pick.
                val emergency = AskPerson.numberOf(top)?.let { com.matthias.valet.people.Emergency.isEmergency(this, it) } == true
                if (emergency && top is Action.Call) { top = top.copy(sim = null, sims = emptyList()); topAction = top }
                val element = ElementMatch.elementOf(action)?.let { before?.element(it) }
                val label = element?.label?.takeIf { it.isNotBlank() }
                val what = if (reason == RiskCheck.ALARM_REASON && element != null && before != null) RiskCheck.alarmWhat(element, before)
                    else AskPerson.whatFor(top, label)
                return askOnPhone(hold, what, reason, actionName,
                    if (emergency) ReadBack.EMERGENCY_VERB else AskPerson.verbFor(label ?: (top as? Action.FindAndTap)?.text, reason),
                    AskPerson.readBackForCall(top, emergency))
            }
            sayResult(hold)
            endScript("Script stopped")
            return
        }
        if ((action as? Action.Tap)?.confirmed == true || (action as? Action.LongPress)?.confirmed == true ||
            (action as? Action.Submit)?.confirmed == true || (action as? Action.Dial)?.confirmed == true ||
            (action as? Action.Call)?.confirmed == true || (action as? Action.WhatsAppCall)?.confirmed == true) {
            ActedForPerson.okd()
            say(Log.INFO, "(the person OK'd: $actionName)")
        }
        val actionStarted = android.os.SystemClock.uptimeMillis()
        if (action == Action.Home) homeAt = actionStarted
        runner.run(action, before) { result ->
            if (!scriptActive) return@run // stopped by the person meanwhile
            sayStatus(Log.DEBUG, "Action took ${android.os.SystemClock.uptimeMillis() - actionStarted} ms")
            // Results are logged once the screen has settled, so they can say what happened.
            // wait, done and ask_user aren't meant to change the screen.
            // Nor does open_app for an app already in front (it isn't relaunched).
            if (result.startsWith("ok") && opensUnseen(loopStep, action)) {
                sayResult(result)
                say(Log.DEBUG, "The page Saidia opened isn't read: only its app in front is checked")
                waitingForPackage = null
                endScript("Script finished")
                return@run
            }
            val alreadyOpen = action is Action.OpenApp && runner.openedPackage == null
            val checkAfter = action != Action.Wait && action != Action.Done && action !is Action.AskUser && !alreadyOpen
            if (checkAfter && result.startsWith("ok")) {
                pendingMove = PendingMove(action, result, before)
            } else {
                sayResult(result)
            }
            if (result.startsWith("failed") || action == Action.Done) {
                endScript(if (action == Action.Done) "Script finished" else "Script stopped")
                return@run
            }
            // After the last action, read the screen once more so its result shows, then finish.
            // (A skill's next step reads the screen itself: see skillNext.)
            if (script.isEmpty() && skillRun == null) script.addLast(Action.Done)
            waitingForPackage = runner.openedPackage
            awaitingResult = true
            // Wait for the action's effect to settle, then read and go on. After typing, wait
            // longer: search boxes pause after each change before showing results.
            // Settle on steady text, except after typing: a search box waits before it searches,
            // so its unchanged text would look settled too early.
            val settle = {
                polledText = null
                settler.actionDone(quietFor = if (action is Action.Type) TYPE_QUIET_MS else QUIET_MS,
                                   pollText = action !is Action.Type && SETTLE_ON_TEXT)
                // Nothing on screen is meant to change (a timer, an alarm, the torch: set unseen, checked
                // from Android): read it now. A ticking clock or Saidia's own bubble kept the wait going
                // to its cap (Redmi: the timer at 5.4 s against a 2 s bar).
                // Nor after close_app: it checked itself, and ends on Home or where the person was.
                if (result.startsWith("ok") && (Action.showsNothing(action) || action is Action.CloseApp)) settler.settleWithin(0)
            }
            // Saidia's own launch: wait for the app by its window alone, then settle and read once, with
            // the full check (the Samsung's cold YouTube: a 3 s settle that read the launcher).
            val target = waitingForPackage
            if (result.startsWith("ok") && target != null && loopStep?.let { !it.byModel && it.waitApp } == true) {
                waitForApp(target, foregroundPackage(), android.os.SystemClock.uptimeMillis(), settle)
            } else settle()
        }
    }

    /**
     * Polls which app is in front, from its window only (no screen read, no screenshot), until
     * [target] is, or another window came up instead (a picker, a dialog), or [UnreadSteps.APP_WAIT_MS];
     * then [go] settles and reads as ever.
     */
    private fun waitForApp(target: String, from: String?, since: Long, go: () -> Unit) {
        if (!scriptActive) return
        val waited = android.os.SystemClock.uptimeMillis() - since
        val front = foregroundPackage()
        if (UnreadSteps.appWaitOver(front, target, from, packageName, waited)) {
            say(Log.DEBUG, "Waited $waited ms for ${appName(target) ?: target} by its window (in front: ${front?.let { appName(it) ?: it } ?: "none"})")
            return go()
        }
        handler.postDelayed({ waitForApp(target, from, since, go) }, UnreadSteps.APP_POLL_MS)
    }

    /**
     * Logs the result of the action just run. While find_and_tap or send_message runs its own
     * steps, a step that went well is only a note: the whole action's result comes at its end.
     * A step that failed is the whole action's result, said at once.
     */
    private fun sayResult(result: String) {
        if ((finding != null || sending != null) && !result.startsWith("failed")) {
            say(Log.DEBUG, "$actionName -> $result")
            return
        }
        finding = null
        sending = null
        say(Log.INFO, ">>> $actionName -> ${withHeld(result)}")
    }

    // ----- the person's OK on the phone -----

    private val askCard by lazy { AskCardOverlay(this) }
    private val bubble by lazy { BubbleOverlay(this) }
    private val askBox by lazy { AskBoxOverlay(this) }
    /** The card on screen, waiting for the person: nothing runs meanwhile. */
    private var asking: AskPerson.Pending? = null
    private var askTimeout: Runnable? = null
    /** When the card now showing came up (wall clock), for its [CardRecord]. */
    private var askShownAt = 0L
    /** The script's current action as it came, resolved on the screen (not its own rounds): what Allow runs again. */
    private var topAction: Action? = null
    /** After Don't on a send: the hold and the person's no, said in front of the draft-clearing result. */
    private var heldBefore: String? = null

    /**
     * The read-back the person said yes to on the card, for this script only. A send checks it
     * again right before Send: any change of person, app or message, and Valet asks again.
     * Only [answered] sets it, on the person's Allow.
     */
    private var approved: ReadBack? = null

    private fun withHeld(result: String): String = heldBefore?.let { "$it; $result" }.also { heldBefore = null } ?: result

    /**
     * Valet held an action back during a step that asks on the phone: show the Allow / Don't
     * card and wait. Allow runs the script's action again with the person's OK (only this
     * code sets it); Don't reports the hold and the no (and takes back a typed draft); no
     * answer in time reports the hold as before, so the tools can ask their own way.
     */
    private fun askOnPhone(hold: String, what: String, why: String, name: String, verb: String, readBack: ReadBack? = null) {
        val top = topAction
        val choices = readBack?.sims.orEmpty()
        // Whether Allow can run it again at all (with choices: as if the first were picked; the real pick comes with the tap).
        val again = top?.let { AskPerson.confirmed(it, if (choices.isEmpty()) null else 0) }
        finding = null
        sending = null
        actionName = name
        if (again == null) {
            sayResult(hold)
            endScript("Script stopped")
            return
        }
        val app = lastScreen?.text?.lineSequence()?.firstOrNull()?.removePrefix("App: ")?.takeIf { it.isNotBlank() }
        val question = AskPerson.Question(what, why, app, verb, readBack)
        val pending = AskPerson.Pending(question, android.os.SystemClock.uptimeMillis())
        asking = pending
        askShownAt = System.currentTimeMillis()
        settler.cancel()
        say(Log.INFO, "Asking the person on the phone: ${question.what}")
        BubbleBoard.card = question.readBack?.short ?: question.title
        askCard.show(question, onChoice = { i ->
            pending.tap(true, android.os.SystemClock.uptimeMillis(), i)?.let { answered(pending, it, hold, name, top, again, CardRecord.By.TAP) }
        }) { choice ->
            pending.tap(choice.allow, android.os.SystemClock.uptimeMillis())?.let {
                if (choice == AskPerson.Choice.Close) say(Log.INFO, AskPerson.closedNote(question))
                answered(pending, it, hold, name, top, again, if (choice == AskPerson.Choice.Close) CardRecord.By.CLOSED else CardRecord.By.TAP)
            }
        }
        // A spoken task: the card is asked out loud too, and a clear spoken yes or no answers it as a
        // tap would. With SIMs to pick from, only a SIM's name picks it: a plain yes asks again.
        com.matthias.valet.voice.ApprovalByVoice.offer(this, question, BubbleBoard.valetInFront, question.choices) { reply ->
            if (reply == com.matthias.valet.voice.VoiceApproval.Reply.Unclear) {
                // Two misses: the card closes with nothing done, as when its time runs out. Nobody said no.
                pending.timeout()?.let { answered(pending, it, hold, name, top, again, CardRecord.By.UNCLEAR) }
                return@offer
            }
            val yes = reply as? com.matthias.valet.voice.VoiceApproval.Reply.Yes
            say(Log.INFO, "The person answered by voice: " + when {
                yes == null -> "no"
                yes.choice != null -> "yes, ${question.choices.getOrNull(yes.choice) ?: "?"}"
                else -> "yes"
            })
            pending.tap(yes != null, android.os.SystemClock.uptimeMillis(), yes?.choice)?.let { answered(pending, it, hold, name, top, again, CardRecord.By.VOICE) }
        }
        val timeout = Runnable { pending.timeout()?.let { answered(pending, it, hold, name, top, again, CardRecord.By.TIMEOUT) } }
        askTimeout = timeout
        handler.postDelayed(timeout, AskPerson.TIMEOUT_MS)
    }

    private fun answered(pending: AskPerson.Pending, answer: AskPerson.Answer, hold: String, name: String, top: Action, again: Action,
                         by: CardRecord.By) {
        if (asking !== pending) return
        cancelAsk()
        // The card and its answer, for the run's log ([CardRecord]).
        say(Log.INFO, CardRecord.line(pending.question, askShownAt, answer, pending.choice, System.currentTimeMillis(), by))
        actionName = name
        when (answer) {
            AskPerson.Answer.Allow -> {
                // A SIM picked on the card: the call goes from that SIM, and that's what was OK'd.
                // Never the stand-in first SIM of [again]: no pick, no call.
                val next = if (pending.question.choices.isEmpty()) again
                    else pending.choice?.let { AskPerson.confirmed(top, it) } ?: run {
                        sayResult(hold)
                        endScript("Script stopped")
                        return
                    }
                approved = pending.question.readBack?.takeIf { it.emergency } ?: AskPerson.readBackForCall(next) ?: pending.question.readBack
                say(Log.INFO, AskPerson.okNote(pending.question) +
                    (pending.choice?.let { " (picked ${pending.question.choices[it]})" } ?: ""))
                rerun(next)
            }
            AskPerson.Answer.Deny -> if (top is Action.SendMessage) {
                // The text is typed into the chat: take it back, then say the hold, the no and that.
                heldBefore = AskPerson.saidNo(hold)
                rerun(top.copy(confirmed = false, step = 0, cancel = true))
            } else {
                sayResult(AskPerson.saidNo(hold))
                endScript("Script stopped")
            }
            AskPerson.Answer.Timeout -> {
                say(Log.INFO, if (by == CardRecord.By.UNCLEAR) "No clear spoken answer, twice: the card closed"
                    else "No answer on the phone in ${AskPerson.TIMEOUT_MS / 1000} s")
                sayResult(hold)
                endScript("Script stopped")
            }
        }
    }

    /** Runs [action] next, on a fresh read once the card has gone; its element is matched to the screen the person saw. */
    private fun rerun(action: Action) {
        script.addFirst(action)
        chosenFrom = lastScreen
        awaitingResult = false
        pendingMove = null
        handler.postDelayed({
            if (!scriptActive) return@postDelayed
            readThen(print = true) { runNextAction() }
        }, RERUN_AFTER_CARD_MS)
    }

    private fun cancelAsk() {
        askTimeout?.let { handler.removeCallbacks(it) }
        askTimeout = null
        asking = null
        BubbleBoard.card = null
        if (askCard.showing) askCard.hide()
        com.matthias.valet.voice.ApprovalByVoice.cancel() // answered by a tap, or gone: stop asking aloud
    }

    // ----- send_message -----

    private enum class SendStage { Start, LeftChat, NewChatOpened, NewChatTyped, SearchOpened, Searched, Opened, Typed, Sent, Cleared }

    /** send_message under way: the stage just finished, the chat title checked, and copies of the text before sending. */
    private class Sending(var stage: SendStage, var title: String? = null, var copiesBefore: Int = 0, var waited: Boolean = false,
                          /** Looked once more at the start, for an app or a linked chat still opening. */
                          var startWaited: Boolean = false)
    private var sending: Sending? = null

    /**
     * Sends [SendMessage.text] in the chat named [SendMessage.name] in the app in front
     * ([MessageFlow]): finds the chat (its header, else the app's search), checks the opened
     * chat's header, types into the message box and reads it back, then holds for the person's
     * OK. Run again with the OK, it checks the chat and the box once more right before tapping
     * Send, and reports "ok" only once the box is empty and the text shows in the chat.
     * Each step is run as a normal action with the settle wait after it; this is called again
     * after each one, with the next round queued at the head of the script.
     */
    private fun sendMessage(action: Action.SendMessage, screen: ScreenText?) {
        val state = if (action.step > 0) sending else null
        val s = state ?: Sending(SendStage.Start).also { sending = it }
        val base = action.copy(step = 0, confirmed = false, cancel = false).describe()
        val box = TreeCapture.screenBox(this)
        fun fail(result: String) {
            sending = null
            actionName = base
            say(Log.INFO, ">>> $actionName -> ${withHeld(result)}")
            endScript("Script stopped")
        }
        // The launcher's page dots were read as chats (Xiaomi tablet).
        if (s.stage == SendStage.Start && MessageFlow.onHomeScreen(screen)) {
            // The app may still be coming up (a chat link was just sent): look once more first.
            if (s.startWaited) return fail(MessageFlow.NOT_OPEN)
            s.startWaited = true
            actionName = "$base (waiting for the app)"
            script.addFirst(action.copy(step = action.step + 1))
            return runResolved(Action.Wait, screen)
        }
        fun next(stage: SendStage, doing: String, step: Action) {
            s.stage = stage
            actionName = "$base ($doing)"
            script.addFirst(action.copy(step = action.step + 1))
            runResolved(step, screen)
        }
        /** The whole action's result, then on to the rest of the script. */
        fun finish(result: String) {
            sending = null
            actionName = base
            say(Log.INFO, ">>> $actionName -> ${withHeld(result)}")
            if (script.isEmpty()) script.addLast(Action.Done)
            runNextAction()
        }
        if (screen == null) return fail("failed: couldn't read the screen")
        // The person said no: take back only the text Valet typed, only in the chat it checked.
        if (action.cancel) {
            val field = MessageFlow.messageBox(screen, box)
            val title = if (MessageFlow.inChat(screen, box, action.name, action.number)) {
                MessageFlow.title(screen, box, action.name, action.number)?.label?.let { MessageFlow.namePart(it) } ?: action.name
            } else action.name
            return when {
                s.stage == SendStage.Cleared ->
                    if (field != null && MessageFlow.boxHolds(field, action.text)) fail(MessageFlow.STILL_THERE)
                    else finish(MessageFlow.cleared(title))
                !MessageFlow.chatOpen(screen, box, action.name, action.number) || field == null -> finish(MessageFlow.notInChat(action.name))
                !MessageFlow.boxHolds(field, action.text) -> finish(MessageFlow.LEFT_ALONE)
                else -> next(SendStage.Cleared, "clearing the box", Action.Type(field.number, ""))
            }
        }
        if (action.step > MAX_SEND_STEPS) return fail("failed: couldn't get to the chat in $MAX_SEND_STEPS steps")
        val name = action.name
        when (s.stage) {
            SendStage.NewChatOpened -> {
                if (MessageFlow.chatOpen(screen, box, name, action.number)) return typeInChat(action, screen, box, s, ::next, ::fail)
                val to = MessageFlow.recipientField(screen)
                if (to == null) {
                    // Read before the new-chat screen had loaded (seen after leaving another chat): look once more.
                    if (!s.waited) { s.waited = true; return next(SendStage.NewChatOpened, "waiting for the new-chat screen", Action.Wait) }
                    return fail("failed: the new-chat screen has no field for the name")
                }
                next(SendStage.NewChatTyped, "typing the name into ${Hints.short(to)}", Action.Type(to.number, name))
            }
            SendStage.NewChatTyped -> when (val r = MessageFlow.rows(screen, box, name)) {
                // Only an exact name is picked: "Robin" must not become "Robin Sampleton" unasked.
                is MessageFlow.Rows.One ->
                    if (MessageFlow.sameName(r.row.label, name)) next(SendStage.Opened, "picking ${ElementMatch.name(r.row)}", Action.Tap(r.row.number))
                    else fail(MessageFlow.onlyClose(name, r.row))
                is MessageFlow.Rows.Several -> fail(MessageFlow.several(name, r.rows))
                is MessageFlow.Rows.None -> fail(MessageFlow.noChat(name, r.seen, "among the contacts"))
            }
            SendStage.Start, SendStage.LeftChat, SendStage.SearchOpened, SendStage.Searched -> {
                if (MessageFlow.chatOpen(screen, box, name, action.number)) return typeInChat(action, screen, box, s, ::next, ::fail)
                // In another chat, Search only searches that chat: go back to the list first (once).
                if (s.stage == SendStage.Start && MessageFlow.inOtherChat(screen, box, name, action.number)) {
                    return next(SendStage.LeftChat, "leaving the other chat", Action.Back)
                }
                if (s.stage == SendStage.Start || s.stage == SendStage.LeftChat) {
                    // A row for the chat already on screen: open it. When the app has a new-chat
                    // screen, only an exact name counts here: "Robin" must not open "Robin Sampleton" just
                    // because Robin Mockridge's row shows no name; the contact list there shows both.
                    val newChat = MessageFlow.newChatButton(screen)
                    when (val r = MessageFlow.rows(screen, box, name, exactOnly = newChat != null)) {
                        is MessageFlow.Rows.One -> return next(SendStage.Opened, "opening ${ElementMatch.name(r.row)}", Action.Tap(r.row.number))
                        is MessageFlow.Rows.Several -> return fail(MessageFlow.several(name, r.rows))
                        is MessageFlow.Rows.None -> {}
                    }
                    // The app's new-chat screen finds contacts by name, even for a chat whose row
                    // shows no name (Google Messages, for a thread with only incoming texts).
                    newChat?.let { return next(SendStage.NewChatOpened, "starting a chat", Action.Tap(it.number)) }
                }
                if (s.stage != SendStage.Searched) {
                    MessageFlow.searchField(screen)?.let { return next(SendStage.Searched, "searching for it", Action.Type(it.number, name)) }
                    if (s.stage == SendStage.Start || s.stage == SendStage.LeftChat) {
                        MessageFlow.searchButton(screen)?.let { return next(SendStage.SearchOpened, "opening search", Action.Tap(it.number)) }
                    }
                    // Read while the chat a link opens was still loading: look once more before giving up.
                    if (s.stage == SendStage.Start && !s.startWaited) {
                        s.startWaited = true
                        return next(SendStage.Start, "waiting for the chat to open", Action.Wait)
                    }
                    val r = MessageFlow.rows(screen, box, name)
                    return fail(MessageFlow.noChat(name, (r as? MessageFlow.Rows.None)?.seen.orEmpty(), "here, and no search box to look for it"))
                }
                when (val r = MessageFlow.rows(screen, box, name)) {
                    is MessageFlow.Rows.One -> next(SendStage.Opened, "opening ${ElementMatch.name(r.row)}", Action.Tap(r.row.number))
                    is MessageFlow.Rows.Several -> fail(MessageFlow.several(name, r.rows))
                    is MessageFlow.Rows.None -> fail(MessageFlow.noChat(name, r.seen, "in the search results"))
                }
            }
            SendStage.Opened -> {
                if (MessageFlow.chatOpen(screen, box, name, action.number)) return typeInChat(action, screen, box, s, ::next, ::fail)
                val title = MessageFlow.title(screen, box, name, action.number)?.label
                fail(if (title != null) "failed: opened ${Clip.quoted(MessageFlow.namePart(title))}, not ${Clip.quoted(name)}"
                     else "failed: no chat opened for ${Clip.quoted(name)}")
            }
            SendStage.Typed -> {
                val field = MessageFlow.messageBox(screen, box)
                if (!MessageFlow.chatOpen(screen, box, name, action.number) || field == null) return fail("failed: the chat ${Clip.quoted(name)} isn't open any more")
                if (!MessageFlow.boxHolds(field, action.text)) return fail("failed: the text didn't go into the message box")
                holdOrSend(action, screen, field, s, ::next, ::fail)
            }
            // Only reached with cancel, handled above.
            SendStage.Cleared -> fail("failed: send_message got lost between steps")
            SendStage.Sent -> {
                val field = MessageFlow.messageBox(screen, box)
                val emptied = field == null || !MessageFlow.boxHolds(field, action.text)
                val shows = MessageFlow.copies(screen, action.text) > s.copiesBefore
                val title = s.title ?: name
                if (emptied && shows) finish(MessageFlow.sent(title))
                else fail("failed: couldn't confirm it was sent: " +
                    (if (!emptied) "the text is still in the box" else "it doesn't show in the chat"))
            }
        }
    }

    /** In the right chat: put the text in the box (unless it's there already), then hold or send. */
    private fun typeInChat(action: Action.SendMessage, screen: ScreenText, box: Box, s: Sending,
                           next: (SendStage, String, Action) -> Unit, fail: (String) -> Unit) {
        val field = MessageFlow.messageBox(screen, box) ?: return fail("failed: no message box in the chat")
        // The header when there is one; on Messages' new-chat view (no header) the name in its To field.
        s.title = if (MessageFlow.inChat(screen, box, action.name, action.number)) {
            MessageFlow.title(screen, box, action.name, action.number)?.label?.let { MessageFlow.namePart(it) }
        } else action.name
        if (MessageFlow.boxHolds(field, action.text)) return holdOrSend(action, screen, field, s, next, fail)
        next(SendStage.Typed, "typing into ${Hints.short(field)}", Action.Type(field.number, action.text))
    }

    /** Without the person's OK: hold, saying the chat and the text. With it: tap Send (checked again just before). */
    private fun holdOrSend(action: Action.SendMessage, screen: ScreenText, field: ScreenElement, s: Sending,
                           next: (SendStage, String, Action) -> Unit, fail: (String) -> Unit) {
        val title = s.title ?: action.name
        val readBack = ReadBack("Send", title, ReadBack.appOf(screen.text), action.text)
        // Said yes to something else (another chat, app or text): that yes doesn't cover this.
        val changed = action.confirmed && approved != null && approved != readBack
        if (!action.confirmed || changed) {
            val hold = MessageFlow.hold(title, action.text)
            if (loopStep?.askOnPhone != true) return fail(hold)
            if (changed) say(Log.INFO, "The chat, app or text changed since the person's OK: asking again")
            approved = null
            sending = null
            return askOnPhone(hold, AskPerson.whatFor(action, title), "sends a message for you",
                action.copy(step = 0, confirmed = false, cancel = false).describe(), "Send", readBack)
        }
        ActedForPerson.okd()
        say(Log.INFO, "(the person OK'd: send ${Clip.quoted(action.text)} to ${Clip.quoted(title)})")
        s.copiesBefore = MessageFlow.copies(screen, action.text)
        val send = MessageFlow.sendButton(screen, field)
        if (send != null) next(SendStage.Sent, "tapping ${ElementMatch.name(send)}", Action.Tap(send.number, confirmed = true))
        else next(SendStage.Sent, "pressing Enter in the box", Action.Submit(field.number, confirmed = true))
    }

    // ----- find_and_tap -----

    /**
     * While find_and_tap scrolls a list looking for its text: the list as last seen, the
     * screen it was on (to find it again after the scroll), that screen's gist (unchanged
     * after a scroll means the end of the list), and whether the model named the list.
     */
    private class Finding(val list: ScreenElement, val on: ScreenText, val gist: String, val onlyInList: Boolean,
                          val direction: Direction, val down: Int, val up: Int, val seen: Set<String> = emptySet(),
                          /** The lists still to search once this one is done ([FindMatch.listsToSearch]), as seen on [restOn]. */
                          val rest: List<ScreenElement> = emptyList(), val restOn: ScreenText? = null, val switches: Int = 0)
    private var finding: Finding? = null

    /**
     * Taps the element labelled [FindAndTap.text] if it's on screen (one match, through the
     * normal tap path, so RiskCheck and the switch check apply), lists the choices if several
     * match, or scrolls the list down and looks again: each scroll is queued as the next
     * action, with the find after it, so the settle wait runs between them as usual.
     */
    private fun findAndTap(action: Action.FindAndTap, screen: ScreenText?) {
        val searching = if (action.scrolls > 0) finding else null
        if (searching == null) finding = null
        val named = action.element?.let { screen?.element(it) }
        val list = when {
            searching != null && screen != null -> ElementMatch.find(searching.list, searching.on, screen)
            else -> named
        }
        val onlyInList = searching?.onlyInList ?: (named != null)
        val base = action.copy(element = null, scrolls = 0).describe()
        val after = FindMatch.scrolled(searching?.down ?: 0, searching?.up ?: 0)
        when (val r = FindMatch.find(action.text, screen, if (onlyInList) list else null)) {
            is FindMatch.Result.One -> {
                finding = null
                actionName = "$base → [${r.element.number}] ${ElementMatch.name(r.element)}$after"
                runResolved(Action.Tap(r.element.number, action.confirmed), screen)
            }
            is FindMatch.Result.Several -> {
                finding = null
                actionName = base + after
                say(Log.INFO, ">>> $actionName -> ${FindMatch.several(action.text, r.elements)}")
                endScript("Script stopped")
            }
            FindMatch.Result.None -> {
                var target = list ?: if (onlyInList) null else FindMatch.listToSearch(screen)
                val gist = gistOf(screen)
                var rest = searching?.rest ?: emptyList()
                if (searching == null && target != null && screen != null) {
                    // A named list may need the list around it scrolled first ([FindMatch.searchOrder]).
                    val order = FindMatch.searchOrder(screen, target, !onlyInList)
                    target = order.first()
                    rest = order.drop(1)
                }
                val restOn = searching?.restOn ?: screen
                var switches = searching?.switches ?: 0
                var direction = searching?.direction
                var stuck = searching != null && searching.gist == gist
                // Down first, then up from the bottom: a list may open scrolled part-way or to the end.
                fun wayIn(e: ScreenElement) = FindMatch.nextDirection(direction,
                    canDown = MoveCheck.canMove(e.node.scrollActions, Direction.Down),
                    canUp = MoveCheck.canMove(e.node.scrollActions, Direction.Up), stuck = stuck)
                var way = target?.let(::wayIn)
                // This list is done: on to the list around it, or another list on screen.
                while (way == null && screen != null && restOn != null && rest.isNotEmpty()) {
                    val next = ElementMatch.find(rest.first(), restOn, screen)
                    rest = rest.drop(1)
                    if (next == null) continue
                    target = next
                    direction = null
                    stuck = false
                    switches++
                    way = wayIn(next)
                }
                val cap = FIND_MAX_SCROLLS * minOf(2, 1 + switches)
                val stop = when {
                    target == null || screen == null -> "nothing here scrolls"
                    way == null -> if ((searching?.down ?: 0) > 0 && (searching?.up ?: 0) > 0) "searched to both ends" else "end of list"
                    action.scrolls >= cap -> "stopped after $cap scrolls"
                    else -> null
                }
                if (stop != null) {
                    finding = null
                    actionName = base + after
                    val where = target?.let { " in list [${it.number}]" } ?: " on this screen"
                    val search = screen?.elements?.firstOrNull { it.kind == "text field" && Regex("(?i)search").containsMatchIn(it.label) }
                    val seen = searching?.seen.orEmpty() + FindMatch.labelsIn(screen, target)
                    say(Log.INFO, ">>> $actionName -> failed: no ${Clip.quoted(action.text)}$where ($stop)" +
                        FindMatch.closest(action.text, seen) +
                        (search?.let { "; try typing it into ${Hints.short(it)}" } ?: ""))
                    endScript("Script stopped")
                    return
                }
                val down = (searching?.down ?: 0) + if (way == Direction.Down) 1 else 0
                val up = (searching?.up ?: 0) + if (way == Direction.Up) 1 else 0
                finding = Finding(target!!, screen!!, gist, onlyInList, way!!, down, up,
                    searching?.seen.orEmpty() + FindMatch.labelsIn(screen, target), rest, restOn, switches)
                actionName = "$base (scrolling [${target.number}] ${way.name.lowercase()})"
                script.addFirst(action.copy(element = null, scrolls = action.scrolls + 1))
                runResolved(Action.Scroll(way, target.number), screen)
            }
        }
    }

    /** Answers a data query from the link ([PhoneData]): only to the tool that asked, never to the log. */
    private fun answerQuery(line: String) {
        if (link?.connected != true && !appRequest.waiting) return
        PhoneReader(this).answer(line).forEach { answer(it) }
        answer("Script finished")
    }

    /** The open chat's messages and whose each is ([ChatReader]), for "what does Jordan's last message say". */
    private fun answerChat() {
        if (link?.connected != true && !appRequest.waiting) return
        afterCheck = null
        privateSaid = null
        // The chat is read from the screen: a private one stops the request.
        readThen(print = false, blind = false) {
            val captured = runCatching { TreeCapture.capture(windows) }.getOrNull().orEmpty()
            answer("Chat: " + ChatReader.toJson(ChatReader.messages(captured)))
            answer("Script finished")
        }
    }

    private fun isDebugBuild() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** The direct link the tools use in debug builds (see [ScriptLink]); null otherwise. */
    private var link: ScriptLink? = null

    /**
     * Writes one of Valet's lines to the log, and, while a tool is connected over the script
     * link, to it as well, so it gets exactly what it would have read from the log.
     */
    private fun say(priority: Int, line: String) {
        // Saidia's lines hold what's on screen, the request and what was typed: the system log gets
        // them in debug builds only ([Logs]). The app's own loop and the tools' link still get them.
        com.matthias.valet.Logs.content(TAG, priority) { line }
        said(line)
    }

    /**
     * As [say], for a line with no content at all: a state, a timing, a count. Written to the
     * system log in release builds too, so a tester's log still shows how a step went.
     */
    private fun sayStatus(priority: Int, line: String) {
        com.matthias.valet.Logs.status(priority, TAG, line)
        said(line)
    }

    private fun said(line: String) {
        link?.send(line)
        toApp(line)
        // The step's result, for the stop rules' ladders (failed, changed nothing).
        if (line.startsWith(">>> ") && !line.startsWith(">>> done ->")) lastStepResult = line.substringAfter(" -> ")
    }

    /** The last action result logged in this script, as the tools will read it. */
    private var lastStepResult: String? = null

    /** Whether [name] is just an installed app's name, give or take a letter ([AppMatch] strict). */
    fun isAppName(name: String): Boolean = runCatching { runner.packageFor(name, strict = true) }.getOrNull() != null

    companion object {
        /** The running service, for the app's own task loop ([runForApp]); null while it's off. */
        @Volatile
        var instance: ValetAccessibilityService? = null
            private set

        /** Told when the person presses Stop (notice or bubble), so the app's task loop stops too. */
        @Volatile
        var onPersonStop: (() -> Unit)? = null

        const val TAG = "Valet"
        /** Also print the full unfiltered tree, to compare it with the filtered list. */
        const val LOG_RAW_TREE = false
        const val QUIET_MS = 300L
        /** After a page Valet opened itself comes to the front: read it this soon, changing or not. */
        const val LAUNCH_SETTLE_MS = 400L
        /** After WhatsApp's chat window comes up: long enough for a two-pane tablet to draw the chat beside the list. */
        const val CHAT_SETTLE_MS = 700L
        const val TYPE_QUIET_MS = 1000L
        /** Option B: end the wait once two reads 150 ms apart show the same text. */
        const val SETTLE_ON_TEXT = true
        /**
         * How long after an action to keep reading while the screen looks unchanged. Most
         * apps show the effect within the 300 ms quiet time and pay nothing extra; this only
         * costs time when nothing happens, or for slow apps, which would otherwise be read stale.
         */
        const val CHANGE_WAIT_MS = 1200L
        /** The same, after an action that starts another app ([startsAnApp]): up to the settle wait's cap. */
        const val LAUNCH_WAIT_MS = 3000L
        /** A launch soon after Home ([launchWaitMs]). */
        const val LAUNCH_AFTER_HOME_MS = 6000L
        private const val APP_SWITCH_DELAY_MS = 5000L

        /**
         * How long a launch may take to show. Android holds back an app started from the background
         * for about 5 s after Home (the app-switch delay), and not only Android 10: on an API 29
         * emulator open_app Clock about 1 s after Home failed 2 times in 3 with Valet's 3 s wait,
         * and on a Samsung A10s (Android 11) Settings came up exactly 5.0 s
         * after Home, 0.3 s after Valet had given up. [sinceHomeMs]: from
         * Valet's last Home to the launch. The wait still ends as soon as the app shows.
         */
        fun launchWaitMs(sinceHomeMs: Long): Long =
            if (sinceHomeMs in 0 until APP_SWITCH_DELAY_MS) LAUNCH_AFTER_HOME_MS else LAUNCH_WAIT_MS
        /** How many times find_and_tap scrolls a list before giving up. */
        const val FIND_MAX_SCROLLS = 8
        /** The most steps send_message takes before giving up: search, pick, type, send, with room to spare. */
        const val MAX_SEND_STEPS = 8
        const val STOPPED_BY_PERSON = "you pressed Stop on the phone"
        /** After the Allow / Don't card goes, before the screen is read again. */
        const val RERUN_AFTER_CARD_MS = 300L
        const val ACTION_RUN_SCRIPT = "com.matthias.valet.RUN_SCRIPT"
        /** A screen read slower than this is logged, with what asked for it ([readScreen]). */
        const val SLOW_READ_MS = 250L
        const val EXTRA_SCRIPT = "script"
        const val EXTRA_SCRIPT_B64 = "script_b64"
    }
}
