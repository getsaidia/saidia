// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.Run
import com.matthias.valet.data.RunStatus
import com.matthias.valet.data.SampleRuns
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SafetyNote
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.StatusCircle
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.LocalChosenValet
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/**
 * Home, mic first: the task
 * list is the main thing on the screen, and a dock at the bottom, in thumb reach, holds a large
 * mic, "Type" beside it, which opens the goal box, and conversation mode ([LISTEN_AGAIN]). The box is closed
 * until then: voice is the main way in, typing one tap away. The brain chip at the top says where
 * the screen goes; the Try chips show only while there are no tasks yet.
 *
 * @param ready true when the accessibility service is on, so Valet can act.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    ready: Boolean,
    recent: List<Run>,
    onStart: (goal: String) -> Unit,
    onSpeak: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRun: (Run) -> Unit,
    onSeeAll: () -> Unit = {}, // the full runs list
    onChooseValet: () -> Unit = {},
    pickerSkipped: Boolean = false, // the first-run picker was left without a pick: no prompt on Home
    task: TaskState = TaskState(), // the task the app's brain is running (brain/Tasks.kt)
    onStop: () -> Unit = {},
    onAnswer: (String) -> Unit = {},
    brainLabel: String? = null, // which brain picks the steps; tap the chip to change
    showChip: Boolean = true, // Advanced's "Show the brain on Home" (a developer option)
    brainWhere: String = "Cloud \u00b7 screen text leaves phone", // where the screen's text goes (BrainSettings.where)
    brainProblem: String? = null, // why the chosen brain can't run (BrainSettings.problem): then not "Ready"
    onOpenBrain: () -> Unit = {},
    voice: VoiceState = VoiceState(), // the mic: listening, the words so far, a line for the person
    silent: Boolean = false, // Valet's spoken updates are off
    onSilentChange: (Boolean) -> Unit = {},
    onSignIn: () -> Unit = {}, // Sign in, on a last task that needed Saidia Cloud
    onTryCloud: (goal: String) -> Unit = {}, // "Try with Gemini?" after a stuck run on the phone's model
    readChoice: String = "Ask first", // "Read private answers aloud": Never / Ask first / Without asking on headphones or Bluetooth
    onReadChoice: () -> Unit = {}, // tap: the next choice
    onReadAnswer: () -> Unit = {}, // Read it aloud, on the last task's answer
    conversation: Boolean = false, // conversation mode: Valet listens again after it speaks (voice/Conversation.kt)
    onConversationChange: (Boolean) -> Unit = {},
    conversationActive: Boolean = false, // a conversation is going on now
    onEndConversation: () -> Unit = {},
    // The first run's "Finish setup" row, while setup is unfinished: then it's the only note at the
    // top (no "Not ready" repeating it, no valet picker): three stacked cards were busy.
    setup: (@Composable () -> Unit)? = null,
    setupSaysBrain: Boolean = false, // that row is about the brain or signing in, so nothing below repeats it
) {
    val c = Valet.colors
    var goal by rememberSaveable { mutableStateOf("") }
    var typing by rememberSaveable { mutableStateOf(false) }
    // Spoken words replace the goal as they come, so mistakes show while the person talks.
    LaunchedEffect(voice.words) { if (voice.words.isNotEmpty()) goal = voice.words }
    val readyNow = ready && brainProblem == null

    Column(Modifier.fillMaxSize().background(c.background)) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top bar: mark, name, the brain chip, settings.
            Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                // The picture is where the valet is chosen: a separate "Choose your valet" card showed
                // the same picture again just below it, which was odd.
                val unchosen = LocalChosenValet.current == null
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(23.dp)).clickable(onClick = onChooseValet)
                        .semantics { contentDescription = if (unchosen) "Choose your Saidia" else "Your Saidia. Change" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        ValetMark(32.dp)
                        if (unchosen && !pickerSkipped) Box(
                            Modifier.align(Alignment.BottomEnd).size(18.dp).clip(CircleShape).background(c.surface)
                                .border(1.dp, c.line, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Icon(painterResource(R.drawable.ic_edit), null, tint = c.accentInk, modifier = Modifier.size(11.dp)) }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Saidia", style = ValetType.wordmark, color = c.ink)
                }
                if (showChip) BrainChip(brainWhere.substringBefore(" \u00b7 "), readyNow, brainLabel, onOpenBrain)
                IconButton(onClick = onOpenSettings) {
                    Icon(painterResource(R.drawable.ic_settings), "Settings and permissions", tint = c.ink, modifier = Modifier.size(22.dp))
                }
            }

            setup?.invoke()

            // Only when something's wrong: Valet can't act, or its brain can't run. Valet not being
            // able to act is already in the setup row, when there is one; and so is the brain, when
            // the row asks for it: a second line named another step.
            if (!readyNow && (setup == null || ready) && !setupSaysBrain) StatusLine(ready = ready, where = brainWhere, problem = brainProblem,
                onClick = if (ready && brainProblem != null) onOpenBrain else onOpenSettings)


            if (task.status.isNotEmpty()) TaskPanel(task, onAnswer, onTryCloud, onReadAnswer, onSignIn)

            if (recent.isEmpty()) {
                // Suggestions, the build plan's test tasks: only while there are no tasks yet (first run).
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Try")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SampleRuns.suggestions.forEach { s -> ChipButton(s, onClick = { goal = s; typing = true }) }
                    }
                }
            } else {
                // The task list, by day, each with how it went. 
                val today = remember { java.time.LocalDate.now() }
                for ((day, runs) in recent.groupBy { dayOf(it.id, today) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel(day)
                        ValetCard {
                            runs.forEachIndexed { i, run ->
                                if (i > 0) RowDivider()
                                RecentRow(run, onClick = { onOpenRun(run) })
                            }
                        }
                    }
                }
                // Every run, not only the newest few.
                ChipButton(SEE_ALL, onClick = onSeeAll)
            }

            // The voice settings moved to Settings > Voice: here they sat half under the dock.
            SafetyNote("Saidia asks before it sends, deletes or posts, and stops at payments.") // approved, decision 16
        }

        RowDivider() // the dock's top edge
        Dock(
            goal = goal, onGoalChange = { goal = it }, typing = typing, onTypingChange = { typing = it },
            ready = ready, task = task, voice = voice, onSpeak = onSpeak,
            onStart = { onStart(goal.trim()) }, onStop = onStop,
            conversation = conversation, onConversationChange = onConversationChange,
            conversationActive = conversationActive, onEndConversation = onEndConversation,
        )
    }
}

/**
 * The day heading a run sits under: "Today", "Yesterday" or "Earlier", from its log's name
 * (its start time, "2026-12-25T09-41-00"); "Recent" for a run without one (the previews' samples).
 */
internal fun dayOf(id: String?, today: java.time.LocalDate): String {
    val day = id?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return "Recent"
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> "Earlier"
    }
}

/** The brain chip: a dot (green when Valet is ready) and where the screen goes; tap to change the brain. */
@Composable
private fun BrainChip(where: String, readyNow: Boolean, label: String?, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .semantics { contentDescription = "Brain: ${label ?: where}. Change" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (readyNow) c.accent else c.warnInk))
        Text(where, style = ValetType.small, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp))
    }
}

/**
 * The dock at the bottom: the goal box when "Type" is on, the large mic (Stop while a task runs,
 * End while a conversation is open, as the mockup has it) with Type beside it, and conversation mode.
 */
@Composable
private fun Dock(
    goal: String, onGoalChange: (String) -> Unit, typing: Boolean, onTypingChange: (Boolean) -> Unit,
    ready: Boolean, task: TaskState, voice: VoiceState, onSpeak: () -> Unit, onStart: () -> Unit, onStop: () -> Unit,
    conversation: Boolean, onConversationChange: (Boolean) -> Unit, conversationActive: Boolean, onEndConversation: () -> Unit,
) {
    val c = Valet.colors
    Column(
        Modifier.fillMaxWidth().background(c.surface)
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (typing) GoalBox(goal, onGoalChange, enabled = ready && goal.isNotBlank() && !task.running, onStart)

        val stopping = task.running
        val ending = !stopping && conversationActive
        val listening = !stopping && !ending && voice.listening
        val speaking = com.matthias.valet.voice.Voice.speakingNow
        val state = com.matthias.valet.ui.micState(listening, voice.starting, voice.thinking, speaking)
        val describe = when {
            stopping -> "Stop the task"
            ending -> "End conversation"
            listening -> "Stop listening"
            else -> "Speak your goal"
        }
        // The mic in the middle, with typing beside it as a keyboard button (a "Type" switch under the mic was badly placed).
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (stopping || ending) {
                Box(
                    Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(if (stopping) c.warnSoft else c.accentSoft)
                        .padding(7.dp)
                        .clip(CircleShape)
                        .background(if (stopping) c.stop else c.accent)
                        .clickable(onClick = if (stopping) onStop else onEndConversation)
                        .semantics { contentDescription = describe },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_stop), null, tint = if (stopping) c.onStop else c.onAccent, modifier = Modifier.size(32.dp))
                }
            } else {
                // Ready, listening (a wave that follows the voice), thinking (a slow pulse) or
                // speaking (rings): the PRD's "Showing that it's listening".
                com.matthias.valet.ui.MicOrb(state, com.matthias.valet.voice.Mic.level, 104.dp,
                    button = Modifier.clickable(onClick = onSpeak).semantics { contentDescription = describe })
            }
            TypeButton(typing, onTypingChange, Modifier.align(Alignment.Center).offset(x = 104.dp))
        }
        Text(
            when {
                stopping -> "Stop"
                ending -> "End conversation"
                listening -> "Listening\u2026 tap when you're done"
                state == com.matthias.valet.ui.MicState.Starting -> "Getting ready\u2026"
                state == com.matthias.valet.ui.MicState.Thinking -> "Thinking\u2026"
                state == com.matthias.valet.ui.MicState.Speaking -> com.matthias.valet.voice.Voice.saying
                else -> "Tap and speak"
            },
            style = ValetType.rowTitle, color = if (listening) c.accentInk else c.ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        // What Valet heard, since the box is closed: the words stay to show what it's working on.
        if (!typing && voice.words.isNotEmpty()) {
            Text("\u201c${voice.words}\u201d", style = ValetType.small, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (voice.note.isNotEmpty()) Text(voice.note, style = ValetType.small, color = c.muted)
        DockSwitch(LISTEN_AGAIN, conversation, onConversationChange,
            "$LISTEN_AGAIN: Saidia listens again after it speaks, with no tap")
    }
}

/** Conversation mode, said as what it does ("Keep talking" meant nothing to people). Draft wording. */
const val LISTEN_AGAIN = "Listen again after each answer"

/** Opens or closes the typing box: a keyboard beside the mic. */
@Composable
private fun TypeButton(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier) {
    val c = Valet.colors
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).toggleable(value = on, role = Role.Button, onValueChange = onChange)
            .semantics(mergeDescendants = true) { contentDescription = if (on) "Close the typing box" else "Type instead of speaking" }
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (on) c.accentSoft else c.background).border(1.dp, c.line, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_keyboard), null, tint = if (on) c.accentInk else c.ink, modifier = Modifier.size(22.dp))
        }
        Text("Type", style = ValetType.caption, color = c.ink)
    }
}

/** A small labelled switch on the dock, at least 48 dp tall to tap. */
@Composable
private fun DockSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit, description: String) {
    val c = Valet.colors
    Row(
        Modifier.heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Switch(checked = on, onCheckedChange = null, modifier = Modifier.scale(0.75f))
        Text(label, style = ValetType.small, color = c.ink)
    }
}

/** The typed goal and Start, opened by "Type". The keyboard comes up with it. */
@Composable
private fun GoalBox(goal: String, onChange: (String) -> Unit, enabled: Boolean, onStart: () -> Unit) {
    val c = Valet.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(c.background)
            .border(1.5.dp, c.accent, RoundedCornerShape(20.dp))
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicTextField(
            value = goal,
            onValueChange = onChange,
            textStyle = ValetType.input.copy(color = c.ink),
            cursorBrush = SolidColor(c.accent),
            maxLines = 4,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).focusRequester(focus).semantics { contentDescription = "Goal" },
            decorationBox = { field ->
                Box {
                    if (goal.isEmpty()) {
                        Text("e.g. Open WhatsApp and message Gift \u201con my way\u201d", style = ValetType.input, color = c.muted)
                    }
                    field()
                }
            },
        )
        Button(
            onClick = onStart,
            enabled = enabled,
            modifier = Modifier.height(44.dp),
            shape = RoundedCornerShape(22.dp),
            contentPadding = PaddingValues(horizontal = 18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = c.accent,
                contentColor = c.onAccent,
                disabledContainerColor = c.neutralSoft,
                disabledContentColor = c.muted,
            ),
        ) {
            Text("Start", style = ValetType.button)
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_arrow_forward), null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun StatusLine(ready: Boolean, where: String, problem: String? = null, onClick: () -> Unit) {
    // Ready only when Valet can act and its brain can run: an empty relay address or a missing key isn't Ready.
    val readyNow = ready && problem == null
    val c = Valet.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (readyNow) c.accent else c.warnInk))
        Text(if (readyNow) "Ready" else "Not ready", style = ValetType.small.copy(fontWeight = ValetType.rowStrong.fontWeight), color = c.ink)
        Text(
            if (!ready) "\u00b7 turn on the accessibility service" else if (problem != null) "\u00b7 $problem" else "\u00b7 $where",
            style = ValetType.small,
            color = c.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun RecentRow(run: Run, onClick: () -> Unit) {
    val c = Valet.colors
    // A real run (with its log) opens its summary; the previews' samples don't.
    val canOpen = run.id != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .then(if (canOpen) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The task first; its status small, after a coloured dot.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // When it started, on every card.
            val started = startedLabel(run.id)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(run.goal, style = ValetType.rowTitle, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                if (started != null) Text(started, style = ValetType.small, color = c.muted, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                com.matthias.valet.ui.StatusDot(run.status, run.checked)
                Text(run.detail, style = ValetType.small, color = c.muted)
            }
        }
        if (canOpen) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

@Preview(name = "Home, light", widthDp = 390, heightDp = 844)
@Composable
private fun HomeLightPreview() {
    ValetTheme(dark = false) { HomeScreen(true, SampleRuns.recent, {}, {}, {}, {}) }
}

@Preview(name = "Home, dark", widthDp = 390, heightDp = 844)
@Composable
private fun HomeDarkPreview() {
    ValetTheme(dark = true) { HomeScreen(true, SampleRuns.recent, {}, {}, {}, {}) }
}


/**
 * The mic's state, passed in so previews don't need it: [listening] while the mic is open,
 * [words] heard so far (they fill the goal box), and [note], a line for the person ("I didn't
 * catch that", "This phone has no on-device speech recogniser").
 */
data class VoiceState(val listening: Boolean = false, val words: String = "", val note: String = "",
                      val starting: Boolean = false, val thinking: Boolean = false)

/**
 * What the app's brain is doing: [Tasks]' state, passed in so previews don't need it.
 * [dataLine]: the data the last run used; [cloudOffer]: a goal to offer again with Gemini.
 */
data class TaskState(val running: Boolean = false, val status: String = "", val question: String? = null,
                     val dataLine: String? = null, val cloudOffer: String? = null, val answer: String? = null,
                     val offerRead: Boolean = false,
                     val signIn: Boolean = false) // it needed Saidia Cloud, and nobody is signed in yet

/** The task's latest line, and the model's question with a box to answer it. */
@Composable
private fun TaskPanel(task: TaskState, onAnswer: (String) -> Unit, onTryCloud: (String) -> Unit = {}, onReadAnswer: () -> Unit = {},
                      onSignIn: () -> Unit = {}) {
    val c = Valet.colors
    var answer by remember(task.question) { mutableStateOf("") }
    com.matthias.valet.ui.ValetCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when { task.running && task.question != null -> com.matthias.valet.hands.Bubble.WAITING
                task.running -> "Working"; else -> "Last task" }, style = ValetType.rowStrong, color = c.ink)
            // The answer first, in full and in reading size: it's what the person asked for. Selectable, to copy.
            if (!task.running) task.answer?.let { a ->
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(a, style = ValetType.bodyLarge, color = c.ink,
                        modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
                }
                if (task.offerRead) com.matthias.valet.ui.ChipButton("Read it aloud", onClick = onReadAnswer)
            }
            Text(task.status, style = ValetType.small, color = c.muted)
            if (!task.running && task.signIn) com.matthias.valet.ui.ChipButton(com.matthias.valet.hands.Bubble.Button.SignIn.label, onClick = onSignIn)
            task.question?.let { q ->
                Text(q, style = ValetType.rowTitle, color = c.ink)
                androidx.compose.material3.OutlinedTextField(answer, { answer = it }, singleLine = true,
                    label = { Text("Your answer") }, modifier = Modifier.fillMaxWidth())
                com.matthias.valet.ui.ChipButton("Send answer", onClick = { onAnswer(answer.trim()) })
            }
            if (!task.running) task.dataLine?.let { Text(it, style = ValetType.caption, color = c.muted) }
            if (!task.running) task.cloudOffer?.let { offered ->
                // Valet never switches by itself: this runs the same goal once with Gemini, and the saved choice stays.
                Text("I couldn't do that on this phone. Gemini is smarter, but sends your screen online and uses data.",
                    style = ValetType.small, color = c.ink)
                com.matthias.valet.ui.ChipButton("Try with Gemini?", onClick = { onTryCloud(offered) })
            }
        }
    }
}
