// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.brain.BrainOffline
import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.DataUsed
import com.matthias.valet.brain.MonthlyData
import com.matthias.valet.brain.ModelImport
import com.matthias.valet.brain.ModelView
import com.matthias.valet.brain.PhoneBrain
import com.matthias.valet.brain.Tasks
import com.matthias.valet.brain.ValetCloudModels
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SafetyNote
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Which brain picks Valet's actions. Ordinary people choose from three: on this phone, Valet Cloud (the
 * default) and Valet Cloud's careful model, each with a plain line on what leaves the phone, with
 * no keys to paste. The developer brains (E4B, Gemini with your key, your server, an
 * OpenAI-compatible server, Claude), Valet Cloud's model list, the step limit and the test are
 * on the Advanced screen (PRD track I). Every brain gets the same prompt and the same checks; what
 * differs is where the screen goes.
 * Under Saidia Cloud, who is signed in ([CloudAccountCard]), in builds with sign-in.
 */
@Composable
fun BrainScreen(onBack: () -> Unit) {
    val c = Valet.colors
    val context = LocalContext.current
    val choice = rememberBrainChoice(context)
    val s = choice.s
    val monthly = remember { MonthlyData(context) }
    val kind = choice.kind
    val phoneModel = choice.phoneModel
    val mode = choice.mode
    val phoneCanRun = remember { PhoneBrain.canRunOnPhone(context) }
    val cloudAgreed = choice.cloudAgreed
    fun pick(m: Mode) = choice.pick(m)

    Column(
        Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp)) {
            Icon(painterResource(R.drawable.ic_chevron_right), "Back", tint = c.ink,
                modifier = Modifier.size(20.dp).rotate(180f))
            Text("Brain", style = ValetType.title, color = c.ink, modifier = Modifier.padding(start = 6.dp))
        }
        Text("The model that picks each step. Your OK and Saidia's safety checks apply to every choice.",
            style = ValetType.body, color = c.muted)

        ModeChoices(mode, phoneCanRun = phoneCanRun, carefulReady = choice.carefulModel != null, onPick = ::pick)

        CloudAgreementDialog(choice)
        // A developer brain, chosen under Settings, Advanced: none of the three is ticked, so say which.
        if (mode.forDevelopers) Text("Saidia is using ${s.label(kind)}, chosen under Settings, Advanced.", style = ValetType.small, color = c.muted)

        val account = remember(com.matthias.valet.brain.CloudAccount.changes) { s.account.state }
        // What the chosen one needs from the person: the phone's model file, or nothing for Valet Cloud.
        when (kind) {
            BrainSettings.PHONE -> ValetCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { PhoneModel(context, phoneModel) }
            }
            BrainSettings.VALET -> {
                ValetCloudNote(s, signInNeeded = com.matthias.valet.brain.CloudAccount.problem(account) != null)
                if (s.problem(BrainSettings.VALET) == null) {
                    val context = LocalContext.current
                    AllowanceCard(remember { s.leftTodayLine(java.time.ZonedDateTime.now(),
                        android.text.format.DateFormat.is24HourFormat(context)) })
                }
            }
        }

        // Still shown with another brain chosen while someone is signed in, so they can sign out.
        if (account == com.matthias.valet.brain.CloudAccount.State.SIGNED_IN ||
            (kind == BrainSettings.VALET && account != com.matthias.valet.brain.CloudAccount.State.NOT_IN_BUILD)) CloudAccountCard()

        if (s.isCloud(kind)) {
            SafetyNote("With this brain, each step's screen text goes to ${if (kind == BrainSettings.CLAUDE) "Anthropic" else if (kind == BrainSettings.GEMINI) "Google" else if (kind == BrainSettings.VALET) "Google, through Saidia Cloud" else "that company"}" +
                (if (s.takesScreenshots(kind) && s.sendsScreenshots(kind)) ", and a screenshot when the text isn't enough." else ".") +
                (if (kind == BrainSettings.CLAUDE) " Runs made with Claude are never used to train a model." else ""))
        }

        // Kept in view for everyone until Settings has its own privacy and data rows (the mockup's
        // "History and data"): moving them under the developer switch would hide them from people.
        SectionLabel("Private text")
        ValetCard {
            // The PRD: a switch for the cloud agreement under privacy. Off: no cloud brain runs, whatever is picked.
            Toggle("Screen text may go to the cloud", "Needed for Saidia Cloud and the other cloud choices", cloudAgreed) { on ->
                if (on) choice.askCloud = mode else choice.agreeToCloud(false)
            }
            RowDivider()
            var redact by remember(kind) { mutableStateOf(s.redacts(kind)) }
            Toggle("Hide private text first", "Emails, links, phone numbers and long numbers, and the words below", redact) {
                redact = it; s.setRedacts(kind, it)
            }
            RowDivider()
            Column(Modifier.padding(14.dp)) {
                Field("Words to hide too (one per line)", s.privateWords, "names of people, places", singleLine = false) { s.privateWords = it }
            }
            if (s.takesScreenshots(kind)) {
                RowDivider()
                var shots by remember(kind) { mutableStateOf(s.sendsScreenshots(kind)) }
                Toggle("Send a screenshot when the text isn't enough",
                    "Only when the screen's text is nearly empty or Saidia is stuck, shrunk first. Private text can't be hidden in a screenshot.", shots) {
                    shots = it; s.setSendsScreenshots(kind, it)
                }
            }
        }

        if (kind != BrainSettings.PHONE) {
            SectionLabel("Mobile data")
            ValetCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var used by remember { mutableStateOf(monthly.line()) }
                    Text(used, style = ValetType.small, color = c.ink)
                    Text("After each task, Home shows the data it used. A step sends about 10 KB of text; a screenshot adds about 50-90 KB.",
                        style = ValetType.caption, color = c.muted)
                    Field("Monthly limit in MB (empty: none)", if (monthly.limitMb > 0) monthly.limitMb.toString() else "", "50",
                        keyboard = KeyboardType.Number) { v -> monthly.limitMb = v.trim().toIntOrNull() ?: 0; used = monthly.line() }
                    Text("For now Saidia warns when you pass it; it doesn't stop.", style = ValetType.caption, color = c.muted)
                }
            }
        }

    }
}

/** For a wrong model name: the names the server or key can use. */
internal fun modelsHint(s: BrainSettings): String = runCatching {
    val names = when (s.kind) {
        BrainSettings.OLLAMA -> com.matthias.valet.brain.OllamaBrain(s.ollamaUrl, s.ollamaModel).models()
        BrainSettings.OPENAI -> com.matthias.valet.brain.OpenAiCompatibleBrain(s.openAiUrl, s.openAiModel, s.key(BrainSettings.OPENAI),
            com.matthias.valet.brain.Brain.Where.OWN_SERVER).models()
        BrainSettings.GEMINI -> com.matthias.valet.brain.GeminiBrain(s.geminiModel, s.key(BrainSettings.GEMINI).orEmpty()).models()
        BrainSettings.VALET -> com.matthias.valet.brain.ValetCloudModels.list(s.valetModelsJson).map { it.id }
        else -> emptyList()
    }
    if (names.isEmpty()) "" else "\nModels there: " + names.take(30).joinToString(", ")
}.getOrDefault("")

@Composable
internal fun Field(label: String, value: String, hint: String, singleLine: Boolean = true,
                  keyboard: KeyboardType = KeyboardType.Uri, onChange: (String) -> Unit) {
    var text by remember(label) { mutableStateOf(value) }
    OutlinedTextField(
        value = text, onValueChange = { text = it; onChange(it) },
        label = { Text(label) }, placeholder = { Text(hint) }, singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** An API key: shown as dots, saved encrypted; an empty box keeps the saved key. */
@Composable
internal fun KeyField(label: String, kind: String, s: BrainSettings) {
    var text by remember(kind) { mutableStateOf("") }
    OutlinedTextField(
        value = text, onValueChange = { text = it; if (it.isNotBlank()) s.setKey(kind, it) },
        label = { Text(label) },
        placeholder = { Text(if (s.hasKey(kind)) "saved (type to replace)" else "paste your key") },
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun Toggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(detail, style = ValetType.caption, color = c.muted)
        }
        Switch(checked = on, onCheckedChange = onChange)
    }
}

/** Gemma's file: there, downloading, or a button to download it (2.4 or 3.5 GB, on Wi-Fi only). */
@Composable
private fun PhoneModel(context: Context, modelId: String) {
    val c = Valet.colors
    val model = PhoneBrain.model(modelId)
    val file = remember(modelId) { PhoneBrain.modelFile(context, modelId) }
    val downloadKey = PhoneDownload.key(modelId)
    val prefs = remember { context.getSharedPreferences("brain", Context.MODE_PRIVATE) }
    var progress by remember { mutableStateOf<String?>(null) }
    var present by remember(modelId) { mutableStateOf(PhoneBrain.looksComplete(file)) }
    LaunchedEffect(modelId) {
        val manager = context.getSystemService(DownloadManager::class.java)
        while (true) {
            val id = prefs.getLong(downloadKey, -1)
            // A copy pushed from a computer (any Gemma 4 E2B .litertlm) counts once it's whole;
            // while Valet's own download runs, the file grows in place, so its status decides.
            progress = if (id < 0) null else manager.query(DownloadManager.Query().setFilterById(id))?.use { cur ->
                if (!cur.moveToFirst()) null else {
                    val done = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    when (cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_SUCCESSFUL -> null
                        DownloadManager.STATUS_FAILED -> "The download failed: try again"
                        DownloadManager.STATUS_PAUSED -> "Waiting for Wi-Fi (${done * 100 / model.bytes}%)"
                        else -> "Downloading: ${done * 100 / model.bytes}% of ${model.sizeText}"
                    }
                }
            }
            present = progress == null && PhoneBrain.looksComplete(file)
            delay(1000)
        }
    }
    Text(if (modelId == PhoneBrain.E4B) "Gemma 4 E4B, running on this phone: nothing leaves it. About 27 s a step on the tablet's GPU, and it needs more memory."
        else "Gemma 4 E2B, running on this phone: nothing leaves it. About 10 s a step on the GPU.", style = ValetType.small, color = c.ink)
    // Import a model file the person already has (ModelImport): copied off the main thread, checked, then used.
    val scope = rememberCoroutineScope()
    var copying by remember { mutableStateOf<Long?>(null) } // percent, while a picked file is copied
    var importNote by remember { mutableStateOf<String?>(null) }
    val cancel = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.data ?: return@rememberLauncherForActivityResult
        cancel.set(false); copying = 0; importNote = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                ModelImport.import(context, uri, progress = { done, total ->
                    val pct = if (total > 0) done * 100 / total else 0
                    if (pct != copying) scope.launch { copying = pct }
                }, cancelled = { cancel.get() })
            }
            copying = null
            importNote = when (result) {
                is ModelImport.Result.Done -> { Tasks.unloadPhoneBrain(); ImportLines.done(ImportLines.name(result.id)) }
                ModelImport.Result.NotAModel -> ImportLines.NOT_A_MODEL
                is ModelImport.Result.NoSpace -> ImportLines.noSpace(result.needBytes)
                is ModelImport.Result.Failed -> if (cancel.get()) ImportLines.CANCELLED else ImportLines.failed(result.why)
            }
            present = PhoneBrain.looksComplete(file)
        }
    }
    when {
        copying != null -> {
            Text(ImportLines.copying(copying!!), style = ValetType.small, color = c.muted)
            ChipButton("Cancel", onClick = { cancel.set(true) })
        }
        present -> Text("The model is on this phone.", style = ValetType.small, color = c.muted)
        progress != null -> Text(progress!!, style = ValetType.small, color = c.muted)
        else -> {
            Text("The model file isn't here yet (${model.sizeText}).", style = ValetType.small, color = c.muted)
            ChipButton("Download on Wi-Fi", onClick = { PhoneDownload.start(context, modelId) })
            ChipButton(ImportLines.OFFER, onClick = { importNote = null; pick.launch(ModelImport.pickIntent()) })
            Text(ImportLines.HINT, style = ValetType.caption, color = c.muted)
            Text("Or from a computer: adb push ${model.fileName} ${file.path}", style = ValetType.caption, color = c.muted)
        }
    }
    importNote?.let { Text(it, style = ValetType.small, color = c.ink) }
    Spacer(Modifier.height(2.dp))
}


/** "Import a model file" on Brain › On the phone. Draft wording. */
internal object ImportLines {
    const val OFFER = "Import a model file"
    const val HINT = "Already have Google's Gemma 4 model file, from another app or a computer? Saidia copies it and checks it's Google's own."
    fun copying(percent: Long) = "Copying and checking the model: $percent%"
    fun done(name: String) = "$name is on this phone, copied and checked."
    const val NOT_A_MODEL = "That file isn't one of Google's Gemma 4 model files, so it wasn't used."
    fun noSpace(needBytes: Long) = "There isn't enough space for it: free up ${"%.1f".format(java.util.Locale.ROOT, needBytes / 1e9)} GB and try again."
    fun failed(why: String) = "The copy stopped: $why. Try again."
    const val CANCELLED = "Copy cancelled. Nothing was kept."
    fun name(id: String) = if (id == PhoneBrain.E4B) "Gemma 4 E4B" else "Gemma 4 E2B"
}

internal const val SAMPLE = "App: Home screen\n[1] button \"Chrome\"\n[2] button \"Clock\"\n[3] button \"Settings\""

internal const val DEV_HINT = "Dev route: on the laptop, run\n  adb reverse tcp:11435 tcp:11435\nand keep the SSH tunnel to the desktop's Ollama open on port 11435."
