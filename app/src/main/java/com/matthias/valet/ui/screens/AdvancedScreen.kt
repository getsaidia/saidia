// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.brain.BrainOffline
import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.DataUsed
import com.matthias.valet.brain.ModelView
import com.matthias.valet.brain.PhoneBrain
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType
import com.matthias.valet.voice.Conversation
import com.matthias.valet.voice.VoiceTurns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Advanced screen (PRD "Simple settings, with an Advanced screen", track I): everything
 * technical, the way Android hides its developer options, reached by one plain row at the foot
 * of Settings. The developer brains with their addresses, model names and keys, Valet Cloud's
 * model list, the step limit, the made-up-screen test, the run logs, and in test builds the
 * test tools. An ordinary person never needs it.
 */
@Composable
fun AdvancedScreen(onBack: () -> Unit, onReplayFirstRun: (() -> Unit)? = null) {
    val c = Valet.colors
    val context = LocalContext.current
    val choice = rememberBrainChoice(context)
    val s = choice.s
    val kind = choice.kind
    val mode = choice.mode
    var test by remember { mutableStateOf<String?>(null) }
    choice.onPicked = { test = null }
    val bigPhone = remember { PhoneBrain.canRunOnPhone(context) && PhoneBrain.canRunE4B(context) }

    Column(
        Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp)) {
            Icon(painterResource(R.drawable.ic_chevron_right), "Back", tint = c.ink, modifier = Modifier.size(20.dp).rotate(180f))
            Text("Advanced", style = ValetType.title, color = c.ink, modifier = Modifier.padding(start = 6.dp))
        }
        Text(ADVANCED_NOTE, style = ValetType.body, color = c.muted)

        SectionLabel("Brain")
        CloudAgreementDialog(choice)
        DeveloperModeChoices(mode, showLarger = bigPhone, onPick = choice::pick)
        if (mode.forDevelopers && kind != BrainSettings.PHONE || kind == BrainSettings.VALET) ValetCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (kind) {
                    BrainSettings.OLLAMA -> {
                        Field("Server address", s.ollamaUrl, "http://<desktop's Tailscale name>:11434") { s.ollamaUrl = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChipButton("Laptop over USB (dev)", onClick = { s.ollamaUrl = BrainSettings.DEV_URL; test = DEV_HINT })
                        }
                        Field("Model", s.ollamaModel, "qwen2.5:14b") { s.ollamaModel = it }
                    }
                    BrainSettings.OPENAI -> {
                        Field("Server address", s.openAiUrl, "https://your-server/v1") { s.openAiUrl = it }
                        Field("Model", s.openAiModel, "the model's name on that server") { s.openAiModel = it }
                        KeyField("API key (if it needs one)", BrainSettings.OPENAI, s)
                        var cloud by remember { mutableStateOf(s.openAiIsCloud) }
                        Toggle("It's a company's server", "Not yours: hide private text, and say so", cloud) {
                            cloud = it; s.openAiIsCloud = it
                        }
                    }
                    BrainSettings.VALET -> ValetCloudModelList(choice.models, choice.valetModel) { id -> choice.chooseValetModel(id) }
                    BrainSettings.GEMINI -> GeminiSettings(s)
                    BrainSettings.CLAUDE -> {
                        KeyField("Anthropic API key", BrainSettings.CLAUDE, s)
                        Field("Model", s.claudeModel, "claude-opus-5-6") { s.claudeModel = it }
                        var effort by remember { mutableStateOf(s.claudeEffort) }
                        Text("Effort: more thinks longer per step", style = ValetType.caption, color = c.muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (e in listOf("low", "medium", "high")) ChipButton(e, onClick = { effort = e; s.claudeEffort = e }, selected = effort == e)
                        }
                    }
                }
            }
        }

        TesterIdRow(s)

        // Draft wording.
        ValetCard {
            var chip by remember { mutableStateOf(s.showChip) }
            Toggle(SHOW_CHIP, SHOW_CHIP_DETAIL, chip) { chip = it; s.showChip = it }
        }

        Field("Step limit", s.stepLimit.toString(), "15", keyboard = KeyboardType.Number) { v -> v.toIntOrNull()?.let { s.stepLimit = it.coerceIn(3, 60) } }

        test?.let { Text(it, style = ValetType.small, color = c.ink) }
        BigButton("Test with a made-up screen", onClick = {
            test = "Testing\u2026"
            Thread {
                test = try {
                    val brain = s.create()
                    if (brain is PhoneBrain) brain.load()
                    val prompt = ModelView.prompt(context.assets.open("prompt.md").bufferedReader().use { it.readText() })
                    val reply = brain.ask(prompt, ModelView.view("open the Clock app", SAMPLE, emptyList(), 1, 15), ModelView.replySchemaFor(SAMPLE))
                    brain.close()
                    val cost = listOfNotNull(
                        reply.promptTokens?.let { "$it tokens in" }, reply.outputTokens?.let { "$it out" },
                        reply.thoughtTokens?.takeIf { it > 0 }?.let { "($it thinking)" },
                        reply.sentBytes?.let { "${DataUsed.format(it + (reply.receivedBytes ?: 0))} of data" },
                    ).joinToString(" ")
                    "${brain.label} answered in ${"%.1f".format(reply.seconds)} s" + (if (cost.isNotEmpty()) " \u00b7 $cost" else "") + ":\n${reply.text}"
                } catch (e: BrainOffline) {
                    "Not working: ${e.message}" + modelsHint(s)
                } catch (e: Exception) {
                    "Not working: ${e.message ?: e.javaClass.simpleName}"
                }
            }.start()
        })

        // Ask first for everyone; Natural, the conversational way, for developers.
        SectionLabel("Answers aloud")
        ValetCard {
            var style by remember { mutableStateOf(com.matthias.valet.voice.Voice.answerStyle(context)) }
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.matthias.valet.voice.ReadAloud.Style.entries.forEach { st ->
                        ChipButton(st.label, selected = style == st, onClick = { com.matthias.valet.voice.Voice.setAnswerStyle(context, st); style = st })
                    }
                }
                
                Text(if (style == com.matthias.valet.voice.ReadAloud.Style.NATURAL)
                        "Chat and answers from Settings, the clock or the calculator are read in full. Answers from other apps still ask first."
                    else "Saidia says where an answer is from and asks before reading it. Battery, time and other answers Saidia works out itself are read straight away.",
                    style = ValetType.caption, color = c.muted)
            }
        }

        SectionLabel("Run logs")
        ValetCard {
            var logs by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) { logs = withContext(Dispatchers.IO) { runLogsLine(context) } }
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(logs ?: "Counting\u2026", style = ValetType.small, color = c.ink)
                Text("Kept on this phone only. From a computer: adb shell run-as ${context.packageName} ls files/sessions",
                    style = ValetType.caption, color = c.muted)
            }
        }

        if (onReplayFirstRun != null) {
            SectionLabel("Test builds")
            ValetCard {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onReplayFirstRun).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Replay the first run", style = ValetType.rowTitle, color = c.ink)
                        Text("See the welcome screens again. Nothing is wiped.", style = ValetType.caption, color = c.muted)
                    }
                    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
                // The one-off test build's recorder (src/debug, TestTakesActivity): not in other builds.
                val takes = remember {
                    android.content.Intent("com.matthias.valet.debug.TEST_TAKES").setPackage(context.packageName)
                        .takeIf { it.resolveActivity(context.packageManager) != null }
                }
                if (takes != null) {
                    RowDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { context.startActivity(takes) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Record test takes", style = ValetType.rowTitle, color = c.ink, modifier = Modifier.weight(1f))
                        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
                    }
                }
                // Track G's test (test plans): how long Keep talking listens after an answer. Test builds only.
                RowDivider()
                var window by remember { mutableLongStateOf(VoiceTurns.followUpMs(context)) }
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("After an answer, listen for", style = ValetType.rowTitle, color = c.ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Conversation.TEST_WINDOWS_MS.forEach { ms ->
                            ChipButton("${ms / 1000} s", selected = window == ms, onClick = { VoiceTurns.setTestWindow(context, ms); window = ms })
                        }
                    }
                }
            }
        }
    }
}

/** Advanced's switch for Home's brain chip. Drafts. */
const val SHOW_CHIP = "Show the brain on Home"
const val SHOW_CHIP_DETAIL = "A chip at the top of Home says where your screen goes. Tap it to change the brain."

/** The PRD's note, on Settings' row and at the top of the screen. */
const val ADVANCED_NOTE = "For developers. You don't need this."

/** "12 runs, 3.4 MB": the run logs on this phone (files/sessions), with their screenshots. */
private fun runLogsLine(context: android.content.Context): String {
    val dir = java.io.File(context.filesDir, "sessions")
    val runs = dir.listFiles { f -> f.name.endsWith(".jsonl") }?.size ?: 0
    val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    return "$runs run${if (runs == 1) "" else "s"}, ${DataUsed.format(bytes)}"
}
