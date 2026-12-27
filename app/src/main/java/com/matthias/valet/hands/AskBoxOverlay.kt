// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.matthias.valet.R
import com.matthias.valet.data.ValetChoiceStore
import com.matthias.valet.ui.LocalChosenValet
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.delay

/**
 * The answer box ([AskBoxBoard]), drawn over the app being worked in as the accessibility
 * service's own overlay window, at the top of the screen: the keyboard comes up from the
 * bottom, so it never covers the box, and the box never covers the field it types into.
 *
 * Android gives a window the keyboard only if it can take focus, and a focusable overlay takes
 * the keys and Back from the app under it. So the window starts as FLAG_NOT_FOCUSABLE, like the
 * bubble; a touch on the field makes it focusable, and sending (or the box going) puts the flag
 * back. Screen reads leave Valet's own overlays out (ScreenFilter), so the model never sees it.
 */
class AskBoxOverlay(private val service: AccessibilityService) {

    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private val windows get() = service.getSystemService(WindowManager::class.java)

    val showing get() = view != null

    /** Shows or hides the window to match [AskBoxBoard.ask]. Main thread. */
    fun sync() {
        if (AskBoxBoard.ask != null) show() else hide()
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
                    CompositionLocalProvider(LocalChosenValet provides chosen) { Box() }
                }
            }
        }
        val p = WindowManager.LayoutParams(
            boxWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            title = "Saidia asks"
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }
        try {
            windows.addView(v, p)
        } catch (e: WindowManager.BadTokenException) {
            // A replaced service instance has no window token: see BubbleOverlay.show.
            com.matthias.valet.Logs.warn("Valet", "answer box: no window for it (${com.matthias.valet.Logs.why(e)})")
            o.stop()
            AskBoxBoard.removed()
            return
        }
        view = v
        owner = o
        params = p
    }

    /** Full width on a phone, card-sized in the middle on a tablet or a phone on its side. */
    private fun boxWidth(): Int {
        val m = service.resources.displayMetrics
        val max = (MAX_WIDTH_DP * m.density).toInt()
        return if (TreeCapture.screenBox(service).width > max) max else WindowManager.LayoutParams.MATCH_PARENT
    }

    fun hide() {
        view?.let { runCatching { windows.removeViewImmediate(it) } }
        owner?.stop()
        view = null
        owner = null
        params = null
        AskBoxBoard.removed()
    }

    /** Lets the window take focus (the keyboard), or gives it back to the app under it. */
    private fun focusable(on: Boolean) {
        val v = view ?: return
        val p = params ?: return
        val flags = if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (flags == p.flags) return
        p.flags = flags
        runCatching { windows.updateViewLayout(v, p) }
    }

    @Composable
    private fun Box() {
        val ask = AskBoxBoard.ask ?: return
        val c = Valet.colors
        var typed by remember(ask) { mutableStateOf(TextFieldValue("")) }
        var typing by remember(ask) { mutableStateOf(false) }
        // Until the person types, the field shows what Saidia hears.
        val field = if (typing) typed else AskBoxBoard.heard.let { TextFieldValue(it, TextRange(it.length)) }
        val text = field.text
        fun startTyping() {
            if (typing) return
            typed = AskBoxBoard.heard.let { TextFieldValue(it, TextRange(it.length)) }
            typing = true
            focusable(true)
            AskBoxBoard.onTyping()
        }
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        fun send(answer: String) {
            keyboard?.hide()
            focusable(false) // the app under it gets its focus back before the task reads the screen again
            AskBoxBoard.onAnswer(answer)
        }
        // A tap on the field: the window may now take focus; once it has, the field asks for the keyboard.
        LaunchedEffect(typing) {
            if (!typing) return@LaunchedEffect
            delay(80)
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp)) {
            ValetCard {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ValetMark(22.dp)
                        Spacer(Modifier.width(8.dp))
                        // One small line: who asks, or what the mic is doing; Cancel at the end of it.
                        val state = AskBoxBoard.micLine(AskBoxBoard.mic)
                        Text(state ?: AskBoxBoard.TITLE, style = ValetType.small, color = if (state != null) c.warnInk else c.muted,
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        TextButton(onClick = { keyboard?.hide(); focusable(false); AskBoxBoard.onCancel() }) { Text(AskBoxBoard.CANCEL) }
                    }
                    // The question itself, large: not just "Needs you".
                    Text(AskBoxBoard.shown(ask), style = ValetType.bigTitle.copy(fontSize = 21.sp, lineHeight = 26.sp), color = c.ink)
                    if (ask.choices.isNotEmpty()) {
                        ValetCard {
                            ask.choices.forEachIndexed { i, line ->
                                if (i > 0) RowDivider()
                                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { send("${i + 1}") }
                                    .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${i + 1}", style = ValetType.rowStrong, color = c.muted, modifier = Modifier.width(26.dp))
                                    Text(line, style = ValetType.rowTitle, color = c.ink)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(field, { if (typing || it.text != text) { startTyping(); typed = it } }, maxLines = 3,
                            placeholder = { Text(AskBoxBoard.FIELD_HINT) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) send(text.trim()) }),
                            modifier = Modifier.weight(1f).focusRequester(focus)
                                // Seen on the way down, before the field: speech and mic stop at once.
                                .pointerInput(ask) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                            startTyping()
                                        }
                                    }
                                })
                        Box(Modifier.size(48.dp).clip(CircleShape).clickable { keyboard?.hide(); focusable(false); typing = false; AskBoxBoard.onMic() },
                            contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_mic), AskBoxBoard.MIC, tint = c.ink, modifier = Modifier.size(24.dp))
                        }
                        val ready = text.isNotBlank()
                        Box(Modifier.size(48.dp).clip(CircleShape).background(if (ready) c.accent else c.neutralSoft)
                            .clickable(enabled = ready) { send(text.trim()) }, contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_arrow_forward), AskBoxBoard.SEND, tint = if (ready) c.onAccent else c.muted,
                                modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val MAX_WIDTH_DP = 560
    }
}
