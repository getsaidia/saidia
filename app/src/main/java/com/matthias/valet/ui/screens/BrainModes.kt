// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.GeminiBrain
import com.matthias.valet.brain.PhoneBrain
import com.matthias.valet.brain.ValetCloudModels
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType

/**
 * The Brain screen's choices. Ordinary people get three, in the mockup's words:
 * on this phone, Valet Cloud (the default) and Valet Cloud's larger "careful"
 * model. The rest (E4B, Gemini with your own key, your server, an OpenAI-compatible server,
 * Claude) are for developers, under "More (for developers)", so nothing is lost for them.
 * [model] is the second line a developer choice shows.
 */
enum class Mode(val title: String, val model: String, val copy: String, val kind: String, val phoneModel: String? = null,
                val forDevelopers: Boolean = false, val careful: Boolean = false) {
    PHONE("On this phone", "Gemma 4 E2B on this phone", "Nothing leaves your phone. Slow, simple tasks only. No data used.",
        BrainSettings.PHONE, PhoneBrain.E2B),
    VALET_CLOUD("Saidia Cloud", "Gemini Flash-Lite, through Saidia",
        // PRIVACY. The middle sentence is agreed wording: don't change it without asking the maintainers.
        "Gemini Flash-Lite. Smarter, good at messages and settings. " +
            "Sends your screen's text through Saidia's server to Google, with phone numbers, emails, links and long numbers removed. " +
            "About 100 KB a task.",
        BrainSettings.VALET),
    VALET_CAREFUL("Saidia Cloud, careful", "A larger Gemini, through Saidia", "A larger Gemini for long tasks. Slower, uses more of your allowance.",
        BrainSettings.VALET, careful = true),
    PHONE_LARGER("On this phone, larger", "Gemma 4 E4B on this phone", "Nothing leaves your phone. Better, but slower and needs more memory.",
        BrainSettings.PHONE, PhoneBrain.E4B, forDevelopers = true),
    CLOUD("Gemini, your key", "Google's API, with a key you paste", "Sends your screen to Google under your own key and its terms.",
        BrainSettings.GEMINI, forDevelopers = true),
    OLLAMA("Your server", "Ollama on a computer you run", "Screen text goes to your server.", BrainSettings.OLLAMA, forDevelopers = true),
    OPENAI("OpenAI-compatible server", "llama.cpp, vLLM, LM Studio or a provider", "Screen text goes to that server.",
        BrainSettings.OPENAI, forDevelopers = true),
    CLAUDE("Claude", "Anthropic's API, with your key", "Screen text goes to Anthropic. Never used for training.",
        BrainSettings.CLAUDE, forDevelopers = true);

    companion object {
        /**
         * The choice the saved settings make. An install upgraded in place keeps its saved kind
         * and shows it here; [careful] is whether Valet Cloud's saved model is the careful one.
         */
        fun of(kind: String, phoneModel: String, careful: Boolean = false): Mode = when (kind) {
            BrainSettings.PHONE -> if (phoneModel == PhoneBrain.E4B) PHONE_LARGER else PHONE
            BrainSettings.VALET -> if (careful) VALET_CAREFUL else VALET_CLOUD
            BrainSettings.GEMINI -> CLOUD
            BrainSettings.OPENAI -> OPENAI
            BrainSettings.CLAUDE -> CLAUDE
            else -> OLLAMA
        }

        /**
         * Valet Cloud's model for [mode]: the careful one, or an everyday one; null for a mode
         * that isn't Valet Cloud, or for "careful" while no model is marked careful.
         */
        fun valetModelFor(mode: Mode, models: List<ValetCloudModels.Model>, current: String): String? = when {
            mode.kind != BrainSettings.VALET -> null
            mode.careful -> ValetCloudModels.careful(models)?.id
            else -> ValetCloudModels.everyday(models, current)
        }

        /** Valet Cloud's daily allowance, as the relay counts it. */
        const val DAILY_REQUESTS = 100
    }
}

/**
 * The three choices as radio rows, as the mockup draws them. "On this phone" is offered only where
 * the phone can run the model ([phoneCanRun]), and says why not elsewhere; "careful" says "Not
 * available yet" while Valet Cloud has no careful model ([carefulReady]). A saved choice stays
 * pickable either way, so an upgraded install never loses what it had.
 */
@Composable
internal fun ModeChoices(mode: Mode, phoneCanRun: Boolean, carefulReady: Boolean, onPick: (Mode) -> Unit) {
    ValetCard {
        val shown = Mode.entries.filter { !it.forDevelopers }
        shown.forEachIndexed { i, m ->
            if (i > 0) RowDivider()
            val blocked = when (m) {
                Mode.PHONE -> if (phoneCanRun || mode == m) null else PHONE_CANT_RUN
                Mode.VALET_CAREFUL -> if (carefulReady || mode == m) null else NOT_AVAILABLE_YET
                else -> null
            }
            ModeRow(m, chosen = m == mode, blocked = blocked, showModel = false) { onPick(m) }
        }
    }
}

/** The developer choices, as radio rows with each one's model line. */
@Composable
internal fun DeveloperModeChoices(mode: Mode, showLarger: Boolean, onPick: (Mode) -> Unit) {
    ValetCard {
        val shown = Mode.entries.filter { it.forDevelopers && (it != Mode.PHONE_LARGER || showLarger || mode == it) }
        shown.forEachIndexed { i, m ->
            if (i > 0) RowDivider()
            ModeRow(m, chosen = m == mode, blocked = null, showModel = true) { onPick(m) }
        }
    }
}

/** One choice: a radio, the bold name, its line, and why it can't be picked here ([blocked]). */
@Composable
private fun ModeRow(m: Mode, chosen: Boolean, blocked: String?, showModel: Boolean, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = chosen, enabled = blocked == null, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 6.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = chosen, onClick = null, enabled = blocked == null, modifier = Modifier.padding(horizontal = 6.dp))
        Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(m.title, style = ValetType.rowStrong, color = if (blocked == null) c.ink else c.muted)
            if (showModel) Text(m.model, style = ValetType.small, color = c.ink)
            Text(m.copy, style = ValetType.small, color = c.muted)
            if (blocked != null) Text(blocked, style = ValetType.small, color = c.warnInk)
        }
    }
}

/**
 * Valet Cloud's allowance, in the mockup's words. The relay doesn't yet say how many requests
 * are left, so this gives the daily number rather than a made-up count or meter.
 */
@Composable
internal fun AllowanceCard(left: String? = null) {
    val c = Valet.colors
    ValetCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Free today", style = ValetType.rowStrong, color = c.ink)
            Text("${Mode.DAILY_REQUESTS} requests a day for your account", style = ValetType.small, color = c.ink)
            // From Saidia Cloud's last answer; nothing before the first request.
            if (left != null) Text(left, style = ValetType.small, color = c.ink)
            Text("A simple task uses a few requests.", style = ValetType.small, color = c.muted)
        }
    }
}

/** Why "On this phone" can't be picked: LiteRT-LM needs 64-bit ARM and E2B about 4 GB of memory ([PhoneBrain.canRunOnPhone]). */
internal const val PHONE_CANT_RUN = "This phone can't run it: it needs a 64-bit phone with 4 GB of memory or more."
internal const val NOT_AVAILABLE_YET = "Not available yet."

/** Valet Cloud's one line for ordinary people: nothing to set up, or why this build can't use it. */
internal fun valetCloudLine(problem: String?, signInNeeded: Boolean): String = when {
    problem != null -> "$problem. Choose another brain for now, or use a build made with Saidia Cloud's address."
    // Signing in is something to set up, and the card below asks for it.
    signInNeeded -> "Saidia provides the model, up to a daily limit for your account."
    else -> "Nothing to set up: Saidia provides the model, up to a daily limit for your account."
}

@Composable
internal fun ValetCloudNote(s: BrainSettings, signInNeeded: Boolean) {
    val c = Valet.colors
    // Not signing in, which its own card says ([CloudAccountCard]).
    val problem = BrainSettings.relayProblem(s.relayUrl)
    Text(valetCloudLine(problem, signInNeeded), style = ValetType.small, color = c.ink)
}

/**
 * Valet Cloud's model list, for developers: every model the relay offers, careful ones too,
 * with each one's plain line. Picking one here can change which of the three choices shows.
 */
@Composable
internal fun ValetCloudModelList(models: List<ValetCloudModels.Model>, chosen: String, onPick: (String) -> Unit) {
    val c = Valet.colors
    Text("Saidia Cloud's model", style = ValetType.caption, color = c.muted)
    for (m in models) {
        Column(Modifier.fillMaxWidth().clickable { onPick(m.id) }.padding(vertical = 4.dp)) {
            Text((if (m.id == chosen) "\u2713 " else "") + m.title + (if (m.careful) " (careful)" else ""), style = ValetType.rowTitle, color = c.ink)
            if (m.line.isNotBlank()) Text(m.line, style = ValetType.caption, color = c.muted)
        }
    }
}

/**
 * Gemini with your own key, for developers: the key (pasted here, stored encrypted; Valet never
 * shows it again), the model, and what Google's free tier means for privacy. The screenshot
 * switch is under "Private text", with Valet Cloud's.
 */
@Composable
internal fun GeminiSettings(s: BrainSettings) {
    val c = Valet.colors
    val context = LocalContext.current
    Text("Get a free API key in Google AI Studio, then paste it here. It's stored encrypted on this phone.",
        style = ValetType.small, color = c.ink)
    ChipButton("Open AI Studio (API keys)", onClick = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AI_STUDIO_KEYS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    })
    KeyField("Gemini API key", BrainSettings.GEMINI, s)

    var model by remember { mutableStateOf(s.geminiModel) }
    Text("Model", style = ValetType.caption, color = c.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChipButton("3.5 Flash-Lite", onClick = { model = GeminiBrain.DEFAULT_MODEL; s.geminiModel = model }, selected = model == GeminiBrain.DEFAULT_MODEL)
        ChipButton("3.1 Flash-Lite (cheaper)", onClick = { model = GeminiBrain.CHEAPER_MODEL; s.geminiModel = model },
            selected = model == GeminiBrain.CHEAPER_MODEL)
    }
    var other by remember { mutableStateOf(model != GeminiBrain.DEFAULT_MODEL && model != GeminiBrain.CHEAPER_MODEL) }
    if (other) Field("Other model", model, GeminiBrain.DEFAULT_MODEL) { model = it.ifBlank { GeminiBrain.DEFAULT_MODEL }; s.geminiModel = it }
    else Text("Another model\u2026", style = ValetType.caption, color = c.accent, modifier = Modifier.clickable { other = true })
    Text("Paid tier: about 1 US cent for a 10-step task on 3.5 Flash-Lite. Thinking is kept to Google's minimum.",
        style = ValetType.caption, color = c.muted)

    Text("Free tier: Google may use what you send to improve its products, and people may read it. Use it on test accounts, " +
        "not private chats; on the paid tier Google says it doesn't.", style = ValetType.caption, color = c.muted)
}

private const val AI_STUDIO_KEYS = "https://aistudio.google.com/apikey"

/** Settings › Advanced: this phone's Tester ID ([BrainSettings.testerId]) with a copy button; never the token. */
@Composable
internal fun TesterIdRow(s: BrainSettings) {
    val c = Valet.colors
    val context = LocalContext.current
    val id = androidx.compose.runtime.remember(com.matthias.valet.brain.CloudAccount.changes) { s.testerId() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Tester ID: $id", style = ValetType.rowTitle, color = c.ink)
            Text(com.matthias.valet.brain.TesterId.CAPTION, style = ValetType.caption, color = c.muted)
        }
        ChipButton("Copy", onClick = {
            val clip = context.getSystemService(android.content.ClipboardManager::class.java)
            clip?.setPrimaryClip(android.content.ClipData.newPlainText("Tester ID", id))
        })
    }
}

