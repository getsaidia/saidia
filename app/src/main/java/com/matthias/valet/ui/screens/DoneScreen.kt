// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.Run
import com.matthias.valet.data.RunFeedback
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.matthias.valet.data.SampleRuns
import com.matthias.valet.data.Step
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.Pill
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/** The delete dialog's words: what goes, including the copy sent to the team when there is one. */
object DeleteRunWords {
    const val LOCAL = "Its log and screenshots are removed from this phone. This can't be undone."
    /** Draft: the consent sheet promises the sent copy goes too ([com.matthias.valet.data.RunSend.forget]). */
    const val SENT = "Its log and screenshots are removed from this phone, and the copy you sent to the Saidia team is deleted too. This can't be undone."
    fun text(sent: Boolean) = if (sent) SENT else LOCAL
}

/** Screen 6 on the canvas: a run's result, its step log, and "did it get it right?". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DoneScreen(
    run: Run,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onFeedback: (correct: Boolean) -> Unit,
    onNewTask: () -> Unit,
    onShare: ((RunFeedback?, Boolean) -> Unit)? = null, // the share sheet, with the row's thumbs and comment; null where there's no log (previews)
    teamSend: TeamSend? = null, // where Saidia Cloud takes this install's runs: Send to the Saidia team, beside Share
    onComment: (String) -> Unit = {}, // the comment box's text, kept in the run's log when it changed
    // "See each step": each step's screen text and screenshot, read from the phone when the list opens; null in previews.
    stepDetails: (suspend () -> List<com.matthias.valet.data.RunSteps.Detail>)? = null,
    loadShot: (suspend (String) -> ByteArray?)? = null,
    // A one-time suggestion this run calls for (MediaCheckSuggestion after a play request), above the thumbs.
    suggestion: (@Composable () -> Unit)? = null,
    /** The run was sent to the Saidia team: deleting it deletes that copy too, and the dialog says so. */
    sent: Boolean = false,
) {
    val c = Valet.colors
    // Shown as saved: a run opened again keeps its 👍 or 👎 and its comment (from its log).
    var feedback by rememberSaveable(run.id) { mutableStateOf(run.thumbs) }
    var comment by rememberSaveable(run.id) { mutableStateOf(run.comment.orEmpty()) }
    var savedComment by rememberSaveable(run.id) { mutableStateOf(run.comment.orEmpty()) }
    fun keepComment() { if (comment.trim() != savedComment.trim()) { onComment(comment); savedComment = comment } }
    fun given() = RunFeedback(feedback?.let { if (it) "up" else "down" }, comment).takeUnless { it.empty }
    // Leaving the page keeps a changed comment, as Share and Send do.
    androidx.compose.runtime.DisposableEffect(run.id) { onDispose { keepComment() } }
    var confirmTeam by rememberSaveable { mutableStateOf(false) }
    // "Include screenshots", on unless the person unticks it, in both dialogs.
    var withShots by rememberSaveable { mutableStateOf(com.matthias.valet.data.RunShare.SCREENSHOTS_DEFAULT) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmShare by rememberSaveable { mutableStateOf(false) }
    var showSent by rememberSaveable { mutableStateOf(false) }
    val approvals = run.steps.count { it.askedUser }
    val done = run.status == com.matthias.valet.data.RunStatus.Done

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this run?") },
            text = { Text(DeleteRunWords.text(sent)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
        )
    }

    // A tester install: one small line, Send or Cancel, and a quiet way to see exactly what goes
    // ("available but not obvious, nothing that feels forced").
    if (confirmTeam && teamSend != null) {
        AlertDialog(
            onDismissRequest = { confirmTeam = false },
            title = { Text(SHARE_TITLE) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(com.matthias.valet.data.RunSend.CONFIRM)
                    ScreenshotsTick(withShots) { withShots = it }
                    Text(com.matthias.valet.data.RunSend.SEE_WHATS_SENT, style = ValetType.small, color = c.muted,
                        modifier = Modifier.clickable { showSent = true })
                }
            },
            confirmButton = { TextButton(onClick = { confirmTeam = false; keepComment(); teamSend.onSend(given(), withShots) }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { confirmTeam = false }) { Text("Cancel") } },
        )
    }
    if (showSent && teamSend != null) WhatsSent(teamSend.preview) { showSent = false }

    // Never automatic: the person reads what's in it, then picks where it goes.
    if (confirmShare && onShare != null) {
        AlertDialog(
            onDismissRequest = { confirmShare = false },
            title = { Text(SHARE_TITLE) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(com.matthias.valet.data.RunShare.WARNING)
                    ScreenshotsTick(withShots) { withShots = it }
                }
            },
            confirmButton = { TextButton(onClick = { confirmShare = false; keepComment(); onShare(given(), withShots) }) { Text("Share") } },
            dismissButton = { TextButton(onClick = { confirmShare = false }) { Text("Cancel") } },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 0.dp)) {
                Icon(painterResource(R.drawable.ic_arrow_back), "Back to home", tint = c.ink, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { confirmDelete = true }) {
                Icon(painterResource(R.drawable.ic_delete), "Delete log from this phone", tint = c.ink, modifier = Modifier.size(20.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ValetMark(40.dp, wave = done)
            // The task is the headline, in the person's own words; the status is a small line under
            // it, and a run that didn't finish says why in plain text.
            Text(run.goal, style = ValetType.title, color = c.ink, maxLines = 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.matthias.valet.ui.StatusDot(run.status, run.checked)
                Text(run.statusLine, style = ValetType.small, color = c.muted)
            }
            Text(if (run.status == com.matthias.valet.data.RunStatus.Failed) run.reason ?: run.summary else run.summary,
                style = ValetType.body, color = c.ink)
            FlowRow(
                modifier = Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // No "0 steps" pill: the log below says "No steps" in words.
                if (run.steps.isNotEmpty()) Pill(if (run.steps.size == 1) "1 step" else "${run.steps.size} steps", c.surface, c.ink, border = c.line)
                Pill(run.duration, c.surface, c.ink, border = c.line)
                if (approvals > 0) {
                    Pill(
                        if (approvals == 1) "1 OK from you" else "$approvals OKs from you",
                        c.warnSoft, c.warnInk, border = c.warnBorder, icon = R.drawable.ic_shield,
                    )
                }
                Pill(if (run.usedModel) com.matthias.valet.data.RunLogs.brainName(run.model) else com.matthias.valet.data.RunLogs.NO_MODEL,
                    c.surface, c.ink, border = c.line)
            }
        }

        // "See each step": closed at first; open, each step's line,
        // its screenshot where one was sent, and a tap on the line shows what the model got.
        if (run.steps.isEmpty()) Text(if (run.status == com.matthias.valet.data.RunStatus.Done) "No steps: Saidia answered without touching the phone."
            else "No steps: it stopped before touching the phone.", style = ValetType.small, color = c.muted)
        else {
            var stepsOpen by rememberSaveable(run.id) { mutableStateOf(false) }
            val details by androidx.compose.runtime.produceState<List<com.matthias.valet.data.RunSteps.Detail>?>(null, stepsOpen, run.id) {
                if (stepsOpen && value == null && stepDetails != null)
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { stepDetails() }.getOrNull() }
            }
            ValetCard {
                Row(
                    Modifier.fillMaxWidth().clickable { stepsOpen = !stepsOpen }.heightIn(min = 56.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(SEE_EACH_STEP, style = ValetType.rowTitle, color = c.ink)
                        Text(STEPS_SAVED_HERE, style = ValetType.caption, color = c.muted)
                    }
                    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted,
                        modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (stepsOpen) 90f else 0f })
                }
                // The phone it ran on,
                // to reproduce a problem: one muted line; older logs have none.
                if (stepsOpen) run.phone?.let { phone ->
                    RowDivider()
                    Text(phone, style = ValetType.caption, color = c.muted,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp))
                }
                if (stepsOpen) run.steps.forEachIndexed { i, step ->
                    RowDivider()
                    StepEntry(i + 1, step, details?.getOrNull(i), loadShot)
                }
            }
        }

        suggestion?.invoke()

        // One row for what the person thinks of the run, and the two ways to pass it on under it.
        // Drafts: the labels and the comment box's words.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // No question over them ("keep optional thumbs, not 'Did that work?'").
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb("\uD83D\uDC4D", THUMBS_UP, feedback == true) { if (feedback != true) { feedback = true; onFeedback(true) } }
                Spacer(Modifier.width(8.dp))
                Thumb("\uD83D\uDC4E", THUMBS_DOWN, feedback == false) { if (feedback != false) { feedback = false; onFeedback(false) } }
            }
            androidx.compose.material3.OutlinedTextField(
                value = comment,
                onValueChange = { comment = it.take(COMMENT_MAX) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(COMMENT_HINT, color = c.muted) },
                minLines = 2, maxLines = 5,
                textStyle = ValetType.body.copy(color = c.ink),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            )
            if (onShare != null || teamSend != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onShare != null) androidx.compose.material3.OutlinedButton(
                    onClick = { confirmShare = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_share), null, tint = c.ink, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(SHARE_BUTTON, style = ValetType.chip.copy(fontWeight = FontWeight.SemiBold), color = c.ink)
                }
                if (teamSend != null) androidx.compose.material3.Button(
                    onClick = { confirmTeam = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                ) { Text(SEND_BUTTON, style = ValetType.chip.copy(fontWeight = FontWeight.SemiBold), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
            teamSend?.status?.let { Text(it, style = ValetType.small, color = c.muted) }
        }

        Spacer(Modifier.height(4.dp))
        BigButton("New task", onClick = onNewTask, container = c.strong, content = c.onStrong)
    }
}

/** The share dialog's title. */
const val SHARE_TITLE = "Share this run"

/** The run page's feedback row. */
const val SHARE_BUTTON = "Share\u2026"
const val SEND_BUTTON = "Send to the Saidia team"
const val THUMBS_UP = "Thumbs up"
const val THUMBS_DOWN = "Thumbs down"
const val COMMENT_HINT = "Add a comment (optional)"
const val COMMENT_MAX = 2000

/** The dialogs' "Include screenshots" tick and its caption: the whole line toggles it. */
@Composable
private fun ScreenshotsTick(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        // The label, and under it what unticking means.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(com.matthias.valet.data.RunShare.SCREENSHOTS_LABEL, style = ValetType.body)
            Text(com.matthias.valet.data.RunShare.SCREENSHOTS_CAPTION, style = ValetType.caption, color = Valet.colors.muted)
        }
    }
}

/** 👍 or 👎: a round button, filled when it's the answer given. */
@Composable
private fun Thumb(emoji: String, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Valet.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .background(if (selected) c.accentSoft else c.surface)
            .border(1.dp, if (selected) c.accent else c.line, CircleShape)
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = 22.sp) }
}

/** Sending a run to the Saidia team: where it stands ([com.matthias.valet.data.RunSend.status]), Send, and what would go. */
class TeamSend(val status: String?, val onSend: (RunFeedback?, screenshots: Boolean) -> Unit, val preview: () -> com.matthias.valet.data.RunSend.Preview?)

/**
 * "See what's sent": exactly what the zip holds: its size, the log's lines as they are (the
 * steps, what Saidia read on screen and did), and the screenshots.
 */
@Composable
private fun WhatsSent(preview: () -> com.matthias.valet.data.RunSend.Preview?, onClose: () -> Unit) {
    val c = Valet.colors
    val p = remember { preview() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(c.background).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(com.matthias.valet.data.RunSend.SEE_WHATS_SENT, style = ValetType.title, color = c.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            if (p == null) {
                Text("This run's log isn\u2019t on the phone any more.", style = ValetType.body, color = c.ink)
                return@Column
            }
            val shots = p.screenshots.size
            Text("${com.matthias.valet.data.RunSend.size(p.bytes)}: the run\u2019s log (${p.lines.size} lines)" +
                if (shots == 0) ", no screenshots" else if (shots == 1) " and 1 screenshot" else " and $shots screenshots",
                style = ValetType.small, color = c.muted)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(p.lines.size) { i ->
                    Text(p.lines[i], style = ValetType.small.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        color = c.ink, modifier = Modifier.fillMaxWidth().background(c.surface).padding(8.dp))
                }
                items(shots) { i ->
                    val bitmap = remember(i) { android.graphics.BitmapFactory.decodeFile(p.screenshots[i].path)?.asImageBitmap() }
                    if (bitmap != null) androidx.compose.foundation.Image(bitmap, p.screenshots[i].name, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** "See each step" and its words (drafts but the first). */
const val SEE_EACH_STEP = "See each step"
const val STEPS_SAVED_HERE = "Saved only on this phone"
const val MODEL_GOT = "What the model got at this step"
const val SAIDIA_READ = "The screen Saidia read. It went to no model."
const val SHOT_LABEL = "Screenshot sent at step"
const val CLOSE_SHOT = "Close screenshot"
const val SHOT_MASKED = "Private details blacked out in this saved copy."

/** One step: its line, the screenshot sent at it (a thumbnail; a tap shows it whole), and on a tap on the line, what the model got. */
@Composable
private fun StepEntry(number: Int, step: Step, detail: com.matthias.valet.data.RunSteps.Detail?, loadShot: (suspend (String) -> ByteArray?)?) {
    val c = Valet.colors
    var textOpen by rememberSaveable(number) { mutableStateOf(false) }
    val text = detail?.text
    Column {
        StepRow(number, step, open = if (text != null) textOpen else null, onClick = if (text != null) ({ textOpen = !textOpen }) else null)
        // The step's approval cards, as the person answered them.
        detail?.cards?.forEach { line ->
            Text(line, style = ValetType.caption, color = c.ink, modifier = Modifier.padding(start = 42.dp, end = 14.dp, bottom = 8.dp))
        }
        val path = detail?.screenshot
        if (path != null && loadShot != null) StepShot(number, path, loadShot, masked = detail.masked,
            maskedLine = com.matthias.valet.data.RunSteps.maskedLine(detail.maskedKinds))
        else if (detail?.pictureNotSaved == true) Text(com.matthias.valet.brain.TaskLoop.PICTURE_NOT_SAVED, style = ValetType.caption,
            color = c.muted, modifier = Modifier.padding(start = 42.dp, end = 14.dp, bottom = 8.dp))
        if (textOpen && text != null) Column(
            Modifier.fillMaxWidth().padding(start = 42.dp, end = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(if (detail.sentToModel) MODEL_GOT else SAIDIA_READ, style = ValetType.caption, color = c.muted)
            Box(
                Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .background(c.background).border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .verticalScroll(rememberScrollState()).padding(10.dp),
            ) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(text, style = ValetType.code, color = c.ink)
                }
            }
        }
    }
}

/** The screenshot sent at a step: a small picture, loaded when shown; a tap opens it whole. */
@Composable
private fun StepShot(number: Int, path: String, loadShot: suspend (String) -> ByteArray?, masked: Boolean = false, maskedLine: String? = null) {
    val c = Valet.colors
    var whole by remember(path) { mutableStateOf(false) }
    val bytes by androidx.compose.runtime.produceState<ByteArray?>(null, path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { loadShot(path) }.getOrNull() }
    }
    val small = remember(bytes) { bytes?.let { decodeShot(it, 480) } }
    if (small == null) return
    androidx.compose.foundation.Image(
        small, "$SHOT_LABEL $number",
        modifier = Modifier.padding(start = 42.dp, end = 14.dp, bottom = 10.dp).height(180.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).border(1.dp, c.line, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .clickable { whole = true },
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
    )
    // The saved copy, not what the model got (the model gets it whole).
    if (masked) Text(maskedLine ?: SHOT_MASKED, style = ValetType.caption, color = c.muted,
        modifier = Modifier.padding(start = 42.dp, end = 14.dp, bottom = 10.dp))
    if (whole) androidx.compose.ui.window.Dialog(onDismissRequest = { whole = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val big = remember(bytes) { bytes?.let { decodeShot(it, 2400) } }
        Box(Modifier.fillMaxSize().background(Color.Black).clickable { whole = false }, contentAlignment = Alignment.Center) {
            if (big != null) androidx.compose.foundation.Image(big, "$SHOT_LABEL $number", Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            // On a dark disc: a white cross alone vanished on a light screenshot (emulator).
            IconButton(onClick = { whole = false }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))) {
                Icon(painterResource(R.drawable.ic_close), CLOSE_SHOT, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** A JPEG made at most [maxSide] pixels on its longer side, halving as Android decodes it (no full-size copy for a thumbnail). */
private fun decodeShot(bytes: ByteArray, maxSide: Int): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

/** One line of the log. The step where Valet asked you is highlighted in amber. [open]: null for a line with nothing to show. */
@Composable
private fun StepRow(number: Int, step: Step, open: Boolean? = null, onClick: (() -> Unit)? = null) {
    val c = Valet.colors
    val ink = if (step.askedUser) c.warnInk else c.ink
    val faint = if (step.askedUser) c.warnInk else c.muted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (step.askedUser) c.warnRow else Color.Transparent)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = if (open == true) "Hide what the model got" else "Show what the model got", onClick = onClick) else Modifier)
            .heightIn(min = 44.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("$number", style = ValetType.caption.copy(fontWeight = FontWeight.SemiBold), color = faint, modifier = Modifier.width(18.dp))
        Text(
            step.label,
            style = ValetType.chip.copy(fontWeight = if (step.askedUser) FontWeight.SemiBold else FontWeight.Normal),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (open != null) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = faint,
            modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = if (open) 90f else 0f })
    }
}

@Preview(name = "Done, light", widthDp = 390, heightDp = 844)
@Composable
private fun DoneLightPreview() {
    ValetTheme(dark = false) { DoneScreen(SampleRuns.messageGift, {}, {}, {}, {}) }
}

@Preview(name = "Done, dark", widthDp = 390, heightDp = 844)
@Composable
private fun DoneDarkPreview() {
    ValetTheme(dark = true) { DoneScreen(SampleRuns.messageGift, {}, {}, {}, {}) }
}
