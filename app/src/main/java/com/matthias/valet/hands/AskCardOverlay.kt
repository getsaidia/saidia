// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Icon
import com.matthias.valet.R
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.matthias.valet.data.ValetChoiceStore
import com.matthias.valet.ui.LocalChosenValet
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.delay

/**
 * The Allow / Don't card ([AskPerson]), drawn over the app being worked in as the
 * accessibility service's own overlay window (no extra permission). Screen reads leave
 * Valet's own overlays out (ScreenFilter), so the model never sees it. Touches outside the
 * card go to the app underneath; the card ignores taps while another app's window covers it.
 * Its X closes it as Don't (the safe choice), for when it covers something the person needs to see.
 */
class AskCardOverlay(private val service: AccessibilityService) {

    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private val windows get() = service.getSystemService(WindowManager::class.java)

    val showing get() = view != null

    /**
     * Shows the card for [question]; [onTap] gets Allow, Don't, or Close (the X, which counts as
     * Don't). A question with choices (a call's SIMs on a phone set to "Ask every time") has a
     * button for each instead of Allow, named as the phone names the SIM: [onChoice] gets its
     * index.
     */
    fun show(question: AskPerson.Question, onChoice: (Int) -> Unit = {}, onTap: (AskPerson.Choice) -> Unit) {
        hide()
        val o = OverlayOwner().also { it.start() }
        val chosen = ValetChoiceStore(service).chosen
        val v = ComposeView(service).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            filterTouchesWhenObscured = true // no taps through another app's window on top
            setContent {
                ValetTheme {
                    CompositionLocalProvider(LocalChosenValet provides chosen) {
                        Card(question, onChoice, onTap)
                    }
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            title = "Saidia asks"
        }
        try {
            windows.addView(v, params)
        } catch (e: WindowManager.BadTokenException) {
            // A replaced service instance has no window token: see BubbleOverlay.show.
            com.matthias.valet.Logs.warn("Valet", "card: no window for it (${com.matthias.valet.Logs.why(e)})")
            o.stop()
            return
        }
        view = v
        owner = o
    }

    fun hide() {
        view?.let { runCatching { windows.removeViewImmediate(it) } }
        owner?.stop()
        view = null
        owner = null
    }

    @Composable
    private fun Card(q: AskPerson.Question, onChoice: (Int) -> Unit, onTap: (AskPerson.Choice) -> Unit) {
        val c = Valet.colors
        var armed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(AskPerson.ARM_MS); armed = true }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            ValetCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ValetMark(36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(q.title, style = ValetType.rowStrong, color = c.ink)
                            q.shownDetail?.let { Text(it, style = ValetType.small, color = c.muted) }
                        }
                        // Never armed like Allow: closing is Don't, which is always safe at once.
                        val closeLabel = AskPerson.closeLabel(q)
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable { onTap(AskPerson.Choice.Close) }
                                .semantics { contentDescription = closeLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.ic_close), null, tint = c.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    q.readBack?.let { ReadBackRows(it) }
                    // One button per SIM, armed like Allow, none filled: Valet never picks one for the person.
                    // Two sit side by side, as in the mockup; more go one under another.
                    if (q.choices.isNotEmpty()) {
                        val simButton: @Composable (Int, Modifier) -> Unit = { i, modifier ->
                            // TalkBack hears the whole action, "Call from Work", not the SIM's name alone.
                            val said = "${q.verb} from ${q.choices[i]}"
                            OutlinedButton(onClick = { onChoice(i) }, enabled = armed,
                                modifier = modifier.height(48.dp).semantics { contentDescription = said },
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = c.surface, contentColor = c.ink),
                            ) { Text(q.choices[i], style = ValetType.button, maxLines = 1) }
                        }
                        if (q.choices.size == 2) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            simButton(0, Modifier.weight(1f))
                            simButton(1, Modifier.weight(1f))
                        } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            q.choices.indices.forEach { simButton(it, Modifier.fillMaxWidth()) }
                        }
                        OutlinedButton(
                            onClick = { onTap(AskPerson.Choice.Deny) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = c.surface, contentColor = c.ink),
                        ) { Text(q.denyLabel, style = ValetType.button, maxLines = 1) }
                    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { onTap(AskPerson.Choice.Deny) },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = c.surface, contentColor = c.ink),
                        ) { Text(q.denyLabel, style = ValetType.button, maxLines = 1) }
                        Button(
                            onClick = { onTap(AskPerson.Choice.Allow) },
                            enabled = armed,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        ) { Text(q.allowLabel, style = ValetType.button, maxLines = 1) }
                    }
                }
            }
        }
    }

    /** Exactly who, where and what (PRD "exact read-back"): the message in full, scrolling if it's long. */
    @Composable
    private fun ReadBackRows(r: ReadBack) {
        val c = Valet.colors
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, value) in r.rows()) {
                if (label == "Message") {
                    Text(label, style = ValetType.small, color = c.muted)
                    Text(value, style = ValetType.rowTitle, color = c.ink,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()))
                } else Row {
                    Text(label, style = ValetType.small, color = c.muted, modifier = Modifier.width(64.dp))
                    Text(value, style = ValetType.rowStrong, color = c.ink)
                }
            }
        }
    }
}
