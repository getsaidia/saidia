// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.matthias.valet.R
import com.matthias.valet.data.ValetChoiceStore
import com.matthias.valet.ui.LocalChosenValet
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.delay

/**
 * What the task side tells the bubble: the [Bubble.State] to show (null: no bubble), and
 * what its buttons do. The task side ([com.matthias.valet.brain.Tasks]) sets it; Valet's
 * accessibility service draws it ([BubbleOverlay]) while it's set.
 */
object BubbleBoard {
    /** The bubble's state; null hides it. */
    var state by mutableStateOf<Bubble.State?>(null)
        private set

    /** What the person said to start this task ([Bubble.heardLine]); null for a typed one. Set by Tasks at the start. */
    var heard by mutableStateOf<String?>(null)

    /** The Allow / Don't card's question while it's up, so the bubble points at it. Set by the service. */
    var card: String?
        get() = cardShown
        set(value) {
            // A new card needs the person: a hidden bubble comes back to point at it.
            if (value != null && value != cardShown) hidden = false
            cardShown = value
        }
    private var cardShown by mutableStateOf<String?>(null)

    /**
     * The person tapped the X while a task runs: the bubble shrinks to a dot out of the way, and
     * the task goes on. It comes back on a tap on the dot, or by itself when something needs the
     * person ([Bubble.bringsBack]).
     */
    var hidden by mutableStateOf(false)
        private set

    /**
     * The working pill tapped open: Take over (and Switch to cloud when offered) show under it.
     * It stays open through the run's steps ([Bubble.keepsOpen]) and closes for anything else.
     */
    var open by mutableStateOf(false)
        private set

    /** A tap on the working pill: open it out, or close it again. */
    fun toggleOpen() {
        open = !open
    }

    /** The X: hide, dismiss or cancel, by state ([Bubble.closeFor]). */
    fun close() {
        val s = state ?: return
        when (Bubble.closeFor(s)) {
            Bubble.Close.Hide -> { hidden = true; open = false }
            Bubble.Close.Dismiss -> onTap(Bubble.Button.Dismiss)
            Bubble.Close.Cancel -> onTap(Bubble.Button.Cancel)
        }
    }

    /** A tap on the dot: the whole bubble again (an answer docks again at the foot). */
    fun unhide() {
        hidden = false
        onChange?.invoke()
    }

    /** An ending nobody closed shrinks to the dot, off the foot of the screen ([Bubble.shrinkAfterMs]). */
    fun shrink() {
        if (state !is Bubble.Ended) return
        hidden = true; open = false
        onChange?.invoke()
    }

    /**
     * [ended] has been up its full time: it goes, unless something else shows by now. Not
     * [Bubble.Button.Dismiss], which is the person's X and stops the voice and the conversation.
     */
    fun timeUp(ended: Bubble.State) {
        if (state === ended) clear()
    }

    /** What a button does. Set by the task side. */
    @Volatile var onTap: (Bubble.Button) -> Unit = {}

    /** The service, to add or remove the window (posted to its main thread). */
    @Volatile var onChange: (() -> Unit)? = null

    /**
     * Valet's own screen is in front (MainActivity, resumed). The bubble then sits top right,
     * under the settings button, clear of the goal box's Start button. An ending isn't shown
     * there at all: Home's Last task card says the same, and on a phone the bubble covered the
     * goal box (Samsung A10s, 24 Dec).
     */
    @Volatile var valetInFront = false
        private set

    fun valetInFront(on: Boolean) {
        if (valetInFront == on) return
        valetInFront = on
        if (on && state is Bubble.Ended) { clear(); return }
        onChange?.invoke()
    }

    fun show(s: Bubble.State) {
        if (valetInFront && s is Bubble.Ended) { clear(); return }
        if (Bubble.bringsBack(state, s)) hidden = false
        if (!Bubble.keepsOpen(state, s)) open = false
        state = s
        onChange?.invoke()
    }

    fun clear() {
        state = null
        hidden = false
        open = false
        onChange?.invoke()
    }
}

/**
 * Valet's floating bubble: a small pill over every app while a task runs, drawn as the
 * accessibility service's own overlay window (no extra permission, like [AskCardOverlay]).
 *
 * It must never get in the way of the task:
 * - screen reads leave Valet's own overlays out (ScreenFilter.keepWindow), so the model
 *   never sees it and has no number to tap;
 * - while one of Valet's gestures runs (a tap by touch, a swipe) it lets touches through
 *   ([passThrough]), so a gesture under it reaches the app;
 * - it is small: while it works, one line with Stop and the X, and Take over behind a tap;
 *   over Valet's own screen it sits top right under the settings button, clear of Start;
 *   elsewhere it starts at the middle of the right edge (clear of most top bars and bottom
 *   Send buttons) and can be dragged anywhere;
 * - an answer docks at the foot of the screen, full width and at most three lines, so the
 *   rows it came from stay visible ([Bubble.docked]);
 * - when it's still in the way, its X hides it to a dot ([BubbleBoard.hidden]) while the task
 *   goes on; the dot says so for a moment, and a tap brings the bubble (and Stop) back.
 */
class BubbleOverlay(private val service: AccessibilityService) {

    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private val windows get() = service.getSystemService(WindowManager::class.java)

    val showing get() = view != null

    /** Shows or hides the window to match [BubbleBoard.state]. Main thread. */
    fun sync() {
        // While the answer box asks, it says everything the bubble would: the bubble steps aside.
        val boxUp = AskBoxBoard.ask != null && BubbleBoard.state is Bubble.Asking
        if (BubbleBoard.state != null && !boxUp) show() else hide()
        val v = view ?: return
        val p = params ?: return
        if (place(p)) runCatching { windows.updateViewLayout(v, p) }
    }

    /**
     * Puts the window where it belongs now: top right, under the settings button, while Valet
     * is in front; an answer at the foot of the screen, above the navigation bar; else where the
     * person last dragged it; else the right edge at [START_HEIGHT]. True if it moved.
     */
    private fun place(p: WindowManager.LayoutParams): Boolean {
        val screen = TreeCapture.screenBox(service)
        val (g, x, y) = when {
            BubbleBoard.valetInFront ->
                Triple(Gravity.TOP or Gravity.END, (screen.width * EDGE_MARGIN).toInt(), (screen.height * IN_VALET_HEIGHT).toInt())
            // Above the navigation bar, by its real height: with gesture navigation the Pixel 7 drew
            // its handle through the answer's bottom edge; an overlay
            // window doesn't keep clear of the gesture area by itself.
            docked() -> Triple(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, navBarHeight() + (screen.height * DOCK_MARGIN).toInt())
            else -> Triple(Gravity.TOP or Gravity.END, place?.first ?: (screen.width * EDGE_MARGIN).toInt(),
                place?.second ?: (screen.height * START_HEIGHT).toInt())
        }
        if (p.gravity == g && p.x == x && p.y == y) return false
        p.gravity = g; p.x = x; p.y = y
        return true
    }

    private fun show() {
        if (view != null) return
        val o = OverlayOwner().also { it.start() }
        val chosen = ValetChoiceStore(service).chosen
        val v = ComposeView(service).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            filterTouchesWhenObscured = true // no taps through another app's window on top
            setContent {
                ValetTheme {
                    CompositionLocalProvider(LocalChosenValet provides chosen) { Pill(::moveBy) }
                }
            }
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "Saidia bubble"
            // Placed from the screen's own edges on every phone. Android 11 on a Samsung A10s kept
            // the window above the 3-button bar by itself, so the docked answer cleared the bar
            // twice and covered the launcher's dock; Android 17 on a Pixel didn't.
            if (android.os.Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        place(p)
        // A service instance Android has already replaced has no window token any more: adding
        // the bubble then crashed Valet at the start of every task (cmp_play_35, Android 15, after the accessibility setting was rewritten while on).
        try {
            windows.addView(v, p)
        } catch (e: WindowManager.BadTokenException) {
            com.matthias.valet.Logs.warn("Valet", "bubble: no window for it (${com.matthias.valet.Logs.why(e)})")
            o.stop()
            return
        }
        view = v
        owner = o
        params = p
    }

    /**
     * Where the bubble is drawn now, from the view itself. Android's accessibility window list
     * kept the dot's old place after the person dragged it (Samsung A10s), so the private check, cutting Valet's own windows, would have sampled the moved dot.
     * Main thread only.
     */
    fun onScreen(): Box? {
        val v = view ?: return null
        if (!v.isAttachedToWindow || v.width <= 0 || v.height <= 0) return null
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        return Box(at[0], at[1], at[0] + v.width, at[1] + v.height)
    }

    fun hide() {
        view?.let { runCatching { windows.removeViewImmediate(it) } }
        owner?.stop()
        view = null
        owner = null
        params = null
    }

    /**
     * While [on], touches pass through the bubble to the app under it: for Valet's own
     * gestures, which Android delivers to whatever window is on top at that spot.
     */
    fun passThrough(on: Boolean) {
        val v = view ?: return
        val p = params ?: return
        val flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (flags == p.flags) return
        p.flags = flags
        runCatching { windows.updateViewLayout(v, p) }
    }

    /** The navigation bar's height (or the gesture handle's area), from the window insets on Android 11+. */
    private fun navBarHeight(): Int {
        if (android.os.Build.VERSION.SDK_INT < 30) return 0 // older Android places overlays above its buttons bar itself
        val insets = service.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
        // The larger of the two, not their sum: on 3-button navigation both are the bar, and adding
        // them put the answer a bar's height too high, over the launcher's dock (Samsung).
        return maxOf(insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom,
            insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.mandatorySystemGestures()).bottom)
    }

    private fun docked() = !BubbleBoard.hidden && BubbleBoard.state?.let(Bubble::docked) == true

    /** Dragged by ([dx], [dy]) pixels; kept on screen. The place is kept for the next task. */
    private fun moveBy(dx: Float, dy: Float) {
        val v = view ?: return
        val p = params ?: return
        if (BubbleBoard.valetInFront || docked()) return // over Valet's own screen, and docked, it keeps its place
        val screen = TreeCapture.screenBox(service)
        p.x = (p.x - dx.toInt()).coerceIn(0, (screen.width - v.width).coerceAtLeast(0)) // gravity END: x counts from the right
        p.y = (p.y + dy.toInt()).coerceIn(0, (screen.height - v.height).coerceAtLeast(0))
        place = p.x to p.y
        runCatching { windows.updateViewLayout(v, p) }
    }

    @OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun Pill(onDrag: (Float, Float) -> Unit) {
        val state = BubbleBoard.state ?: return
        val c = Valet.colors
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(TICK_MS)
                now = System.currentTimeMillis()
            }
        }
        // An ending nobody answers doesn't sit over the person's apps for ever.
        LaunchedEffect(state) {
            if (state is Bubble.Ended) {
                delay(if (state.answer != null) ANSWER_STAYS_MS else ENDED_STAYS_MS)
                Bubble.untilQuiet({ com.matthias.valet.voice.Voice.speakingNow }) { delay(it) }
                BubbleBoard.timeUp(state)
            }
        }
        // This answer being said, not any line of Saidia's, and not for ever if the engine never reports its end.
        val answering = com.matthias.valet.voice.Voice.answering
        val answeringSince = remember(state, answering) { System.currentTimeMillis() }
        val speaking = Bubble.waitsForVoice(answering, now - answeringSince)
        val face = Bubble.face(state, now, BubbleBoard.card, BubbleBoard.open, speaking)
        val edge = toneColor(face.tone)
        // A few seconds full size, then the dot, out of the way of the person's own buttons; again
        // after the dot brings it back. Not while Saidia is still saying it: the time starts once it's quiet.
        val hidden = BubbleBoard.hidden
        LaunchedEffect(state, hidden, speaking) {
            if (state is Bubble.Ended && !hidden && !speaking) {
                val reader = service.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
                val ms = Bubble.shrinkAfterMs(face.answer, reader, hasAction = face.buttons.any { it in Bubble.ACTIONS }) ?: return@LaunchedEffect
                delay(ms)
                if (BubbleBoard.state === state) BubbleBoard.shrink()
            }
        }
        if (BubbleBoard.hidden) {
            Dot(state, face, edge, onDrag)
            return
        }
        // The thumbs fade a few seconds after the ending appears and Saidia is quiet; no tap records nothing.
        val endedAt = remember(state, speaking) { System.currentTimeMillis() }
        val screenReader = remember(state) {
            service.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        }
        val thumbs = Bubble.thumbsShown(face, now - endedAt, screenReader, speaking)
        // Over Valet's own screen the answer is on Home already, and a tall bubble would cover the goal box.
        val locked = remember(now) { com.matthias.valet.voice.Voice.isLocked(service) }
        val answer = if (BubbleBoard.valetInFront) null else Bubble.answerShown(face, locked)
        if (answer != null) {
            AnswerDock(state, face, answer, thumbs, offerRead = face.offerRead && !locked, edge)
            return
        }
        val open = BubbleBoard.open
        Column(
            Modifier
                .padding(6.dp) // room for the shadow
                .widthIn(min = 180.dp, max = 260.dp)
                .shadow(6.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(c.surface)
                .border(1.5.dp, edge, RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onDrag(drag.x, drag.y)
                    }
                }
                // One tap opens the pill; two talk to Valet from this app.
                .combinedClickable(onClickLabel = if (face.opens) (if (open) "Show fewer buttons" else "Show Pause and Speak to Saidia") else null,
                    onDoubleClick = { BubbleBoard.onTap(Bubble.Button.Talk) },
                    onClick = { if (face.opens) BubbleBoard.toggleOpen() })
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Bubble.heardLine(state, BubbleBoard.heard, BubbleBoard.card)?.let {
                Text(it, style = ValetType.caption, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveMark(state, 22.dp)
                Spacer(Modifier.width(8.dp))
                if (face.opens) {
                    // The working pill's one line: what it's doing, then the step's state and the time so far.
                    Column(Modifier.weight(1f)) {
                        Text(face.title, style = ValetType.small.copy(fontWeight = ValetType.rowStrong.fontWeight), color = c.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(face.detail, face.clock).joinToString(" \u00b7 "), style = ValetType.caption, color = c.muted,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(6.dp))
                    if (Bubble.Button.Stop in face.buttons) StopSquare()
                } else {
                    Text(face.title, style = ValetType.small.copy(fontWeight = ValetType.rowStrong.fontWeight), color = c.ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    face.clock?.let {
                        Spacer(Modifier.width(8.dp))
                        Text(it, style = ValetType.caption, color = c.muted)
                    }
                    AnimatedVisibility(thumbs, exit = fadeOut()) { Row { Thumbs() } }
                }
                Spacer(Modifier.width(2.dp))
                CloseX(Bubble.closeFor(state))
            }
            if (!face.opens) face.detail?.let { Text(it, style = ValetType.caption, color = c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            if (face.tone == Bubble.Tone.Waiting && state is Bubble.Working) Dots(c.warnInk)
            // On the working pill Stop is the red square; the chips are what the tap opened.
            val chips = if (face.opens) face.buttons - Bubble.Button.Stop else face.buttons
            if (chips.isNotEmpty()) {
                // Wraps: two chips (Take over, Switch to cloud) may not fit one line of the small bubble.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    chips.forEach { b -> Chip(b, primary = !face.opens && b == chips.first()) { BubbleBoard.onTap(b) } }
                }
            }
        }
    }

    /**
     * An answer, docked at the foot of the screen, full width (a tablet keeps it card-sized), in
     * body text the person can read at arm's length. A short one is one row: a check, the answer,
     * the thumbs and the X. A long one shows [Bubble.ANSWER_LINES] lines, then Show all, which
     * opens Valet, where Home shows it in full and selectable; the bubble stays under a quarter
     * of the screen.
     */
    @Composable
    private fun AnswerDock(state: Bubble.State, face: Bubble.Face, text: String, thumbs: Boolean, offerRead: Boolean, edge: Color) {
        val c = Valet.colors
        val short = Bubble.shortAnswer(text, offerRead)
        var cut by remember(text) { mutableStateOf(false) }
        Column(
            Modifier
                .padding(6.dp) // room for the shadow
                .widthIn(max = DOCK_MAX_WIDTH_DP.dp)
                .fillMaxWidth()
                .shadow(6.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(c.surface)
                .border(1.5.dp, edge, RoundedCornerShape(18.dp))
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                // Valet's mark, so the answer plainly comes from Valet (alone, the card looked like it belonged to no app), with a
// small check for the "Done" title
                // the answer replaces; TalkBack says that title.
                if (face.title == Bubble.ANSWERING) Box(Modifier.padding(top = 2.dp).semantics { contentDescription = face.title }) { LiveMark(state, 22.dp) }
                else Box(Modifier.padding(top = 5.dp).size(28.dp).semantics { contentDescription = face.title }) {
                    ValetMark(24.dp, wave = (state as? Bubble.Ended)?.status == com.matthias.valet.data.RunStatus.Done)
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(13.dp).clip(CircleShape).background(c.surface),
                        contentAlignment = Alignment.Center,
                    ) { Icon(painterResource(R.drawable.ic_check), null, tint = c.accentInk, modifier = Modifier.size(11.dp)) }
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(top = 7.dp, bottom = 7.dp)) {
                    // While it's being said; the mark beside it already tells TalkBack.
                    if (face.title == Bubble.ANSWERING) Text(Bubble.ANSWERING, style = ValetType.caption, color = c.accentInk,
                        modifier = Modifier.clearAndSetSemantics {})
                    // A polite live region: with TalkBack on, TalkBack reads the answer in the person's own settings.
                    Text(text, style = ValetType.body, color = c.ink, maxLines = Bubble.ANSWER_LINES, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { cut = it.hasVisualOverflow },
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (short) AnimatedVisibility(thumbs, exit = fadeOut()) { Row { Thumbs() } }
                CloseX(Bubble.closeFor(state))
            }
            if (cut || offerRead || (!short && face.thumbs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(start = 36.dp)) {
                    if (cut) Link("Show all", "Show all, in Saidia") { BubbleBoard.onTap(Bubble.Button.Answer) }
                    if (offerRead) Link(Bubble.Button.ReadIt.label) { BubbleBoard.onTap(Bubble.Button.ReadIt) }
                    Spacer(Modifier.weight(1f))
                    if (!short) AnimatedVisibility(thumbs, exit = fadeOut()) { Row { Thumbs() } }
                }
            }
        }
    }

    /** A text button in the answer dock: Show all, Read it aloud. */
    @Composable
    private fun Link(label: String, spoken: String = label, onClick: () -> Unit) {
        Text(label, style = ValetType.small.copy(fontWeight = ValetType.rowStrong.fontWeight), color = Valet.colors.accentInk,
            maxLines = 1, modifier = Modifier.heightIn(min = CLOSE_DP.dp).clickable(onClick = onClick)
                .semantics { contentDescription = spoken }.padding(vertical = 9.dp))
    }

    /**
     * The optional thumbs up and down: a tap records what "Yes" or "No" to "Did that work?" did
     * (the run log's feedback line); they fade if nobody taps, which records nothing.
     */
    @Composable
    private fun Thumbs() {
        IconTap(R.drawable.ic_thumb_up, Bubble.Button.Worked.label) { BubbleBoard.onTap(Bubble.Button.Worked) }
        IconTap(R.drawable.ic_thumb_down, Bubble.Button.DidNotWork.label) { BubbleBoard.onTap(Bubble.Button.DidNotWork) }
    }

    @Composable
    private fun IconTap(icon: Int, label: String, onClick: () -> Unit) {
        Box(
            Modifier
                .size(CLOSE_DP.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, tint = Valet.colors.muted, modifier = Modifier.size(18.dp))
        }
    }

    /** The working pill's Stop: a red square, always in reach. */
    @Composable
    private fun StopSquare() {
        val c = Valet.colors
        Box(
            Modifier
                .size(CLOSE_DP.dp)
                .clickable { BubbleBoard.onTap(Bubble.Button.Stop) }
                .semantics { contentDescription = Bubble.Button.Stop.label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(c.stop), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_stop), null, tint = c.onStop, modifier = Modifier.size(18.dp))
            }
        }
    }

    @Composable
    private fun toneColor(tone: Bubble.Tone): Color {
        val c = Valet.colors
        return when (tone) {
            Bubble.Tone.Busy, Bubble.Tone.Good -> c.accent
            Bubble.Tone.Waiting, Bubble.Tone.NeedsYou -> c.warnBorder
            Bubble.Tone.Bad -> c.stop
        }
    }

    /** The X, top right: hides, dismisses or cancels ([Bubble.closeFor]); TalkBack says which. */
    @Composable
    private fun CloseX(close: Bubble.Close) {
        val c = Valet.colors
        val label = Bubble.closeLabel(close)
        Box(
            Modifier
                .size(CLOSE_DP.dp)
                .clip(CircleShape)
                .clickable { BubbleBoard.close() }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_close), null, tint = c.muted, modifier = Modifier.size(16.dp))
        }
    }

    /**
     * The hidden bubble: Valet's mark in a ring of the bubble's colour, still draggable. For
     * [HINT_MS] after the X it says that Valet is still working and where Stop is; then it shows
     * the busy dots, so it never looks stopped. A tap brings the whole bubble back.
     */
    @Composable
    private fun Dot(state: Bubble.State, face: Bubble.Face, edge: Color, onDrag: (Float, Float) -> Unit) {
        val c = Valet.colors
        var hint by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { delay(HINT_MS); hint = false }
        val label = Bubble.dotLabel(state, face)
        Row(
            Modifier
                .padding(6.dp) // room for the shadow
                .shadow(6.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .border(2.dp, edge, RoundedCornerShape(24.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onDrag(drag.x, drag.y)
                    }
                }
                .clickable { BubbleBoard.unhide() }
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    onClick(label = "Show the bubble") { BubbleBoard.unhide(); true }
                }
                .heightIn(min = DOT_DP.dp)
                .padding(horizontal = 9.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveMark(state, 26.dp)
            if (hint) {
                Spacer(Modifier.width(8.dp))
                Text(Bubble.hiddenLine(state, face, WorkingNotice.showing), style = ValetType.caption, color = c.ink,
                    maxLines = 2, modifier = Modifier.widthIn(max = 190.dp))
                Spacer(Modifier.width(4.dp))
            } else if (state !is Bubble.Paused && (face.tone == Bubble.Tone.Busy || face.tone == Bubble.Tone.Waiting)) {
                Spacer(Modifier.width(6.dp))
                Dots(if (face.tone == Bubble.Tone.Busy) c.accent else c.warnInk)
                Spacer(Modifier.width(2.dp))
            }
        }
    }

    /** Three dots, one lit in turn: it's still alive, even when no step has come for a while. */
    /**
     * Valet's mark, or in its place the same live mic picture as Home's, so outside the app the
     * bubble shows the same states (the PRD): the wave while a turn's mic is open (a follow-up,
     * a spoken yes), rings while Valet speaks, a slow pulse while it thinks about the next step.
     */
    @Composable
    private fun LiveMark(state: Bubble.State, size: androidx.compose.ui.unit.Dp) {
        val live = when {
            com.matthias.valet.voice.VoiceTurns.micOpen -> com.matthias.valet.ui.MicState.Listening
            com.matthias.valet.voice.Voice.speakingNow -> com.matthias.valet.ui.MicState.Speaking
            state is Bubble.Working && state.doing == null -> com.matthias.valet.ui.MicState.Thinking
            else -> null
        }
        if (live == null) ValetMark(size, wave = (state as? Bubble.Ended)?.status == com.matthias.valet.data.RunStatus.Done)
        else com.matthias.valet.ui.MicOrb(live, com.matthias.valet.voice.Mic.level, size * 1.5f, Modifier)
    }

    @Composable
    private fun Dots(color: Color) {
        var lit by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(400)
                lit = (lit + 1) % 3
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { i -> Box(Modifier.size(5.dp).clip(CircleShape).background(if (i == lit) color else color.copy(alpha = 0.3f))) }
        }
    }

    @Composable
    private fun Chip(b: Bubble.Button, primary: Boolean, onClick: () -> Unit) {
        val c = Valet.colors
        val stop = b == Bubble.Button.Stop
        Box(
            Modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (stop) c.stop else if (primary) c.accent else c.background)
                .border(1.dp, if (stop || primary) Color.Transparent else c.line, RoundedCornerShape(18.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val ink = if (stop) c.onStop else if (primary) c.onAccent else c.ink
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (b == Bubble.Button.Talk) {
                    Icon(painterResource(R.drawable.ic_mic), null, tint = ink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(b.label, style = ValetType.small.copy(fontWeight = ValetType.rowStrong.fontWeight), color = ink, maxLines = 1)
            }
        }
    }

    private companion object {
        /** Where the person last dragged it (x from the right edge, y from the top), for the next task. */
        var place: Pair<Int, Int>? = null
        const val EDGE_MARGIN = 0.02
        const val START_HEIGHT = 0.38
        /**
         * Over Valet's own screen: the top right, just under the settings button (clear of the
         * goal box's Start, and of the top centre where phones put their own banners: Xiaomi's timer).
         */
        const val IN_VALET_HEIGHT = 0.11
        const val TICK_MS = 1000L
        /** How long an ending with no answer stays when the person doesn't answer it: 2 min kept it on the launcher long after "Go home". */
        const val ENDED_STAYS_MS = 30_000L
        /** An answer stays longer: it's there to be read. */
        const val ANSWER_STAYS_MS = 5 * 60_000L
        /** A docked answer fills a phone's width; on a tablet it stays card-sized. */
        const val DOCK_MAX_WIDTH_DP = 520
        /** The docked answer's gap above the navigation bar, as a share of the screen's height. */
        const val DOCK_MARGIN = 0.01
        /** The X's touch area: as big as the bubble's chips, without making the small bubble tall. */
        const val CLOSE_DP = 36
        const val DOT_DP = 48
        /** How long the hidden bubble says "Still working" beside the dot. */
        const val HINT_MS = 4_000L
    }
}
