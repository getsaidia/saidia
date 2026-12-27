// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.debug

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import com.matthias.valet.voice.WakeWord
import org.json.JSONObject
import java.io.File

/** The test takes screen ([TestTake]): record, play, delete. For one test build; plain on purpose. */
class TestTakesActivity : ComponentActivity() {

    private var player: MediaPlayer? = null
    private var playing by mutableStateOf<String?>(null)
    private var startNow: (() -> Unit)? = null
    private var micRefused by mutableStateOf(false)
    private var resumed by mutableStateOf(0)
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        micRefused = !ok
        if (ok) startNow?.invoke()
        startNow = null
    }

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        setContent { ValetTheme { Screen() } }
    }

    override fun onResume() { super.onResume(); resumed++ }

    override fun onStop() { stopPlaying(); super.onStop() }

    private fun play(file: File) {
        stopPlaying()
        WakeWord.testHold = true // a played "Hey Felix" mustn't wake Saidia
        try {
            player = MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { stopPlaying() }
                setOnErrorListener { _, _, _ -> stopPlaying(); true }
                prepare(); start()
            }
            playing = file.name
        } catch (e: Exception) { stopPlaying() }
    }

    private fun stopPlaying() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playing = null
        WakeWord.testHold = false
    }

    private data class Take(val file: File, val name: String, val note: String, val line: String,
        val said: TestTake.Said?, val count: Int?)

    private fun takes(): List<Take> = TestTake.list(this).map { f ->
        val o = runCatching { JSONObject(TestTake.jsonOf(f).readText()) }.getOrNull()
        val s = (f.length() - WavFile.HEADER).coerceAtLeast(0) / 32_000
        val at = f.name.take(15).let { if (it.length == 15) "${it.substring(9, 11)}:${it.substring(11, 13)}" else "" }
        val n = o?.optJSONArray("catches_s")?.length() ?: 0
        Take(f, o?.optString("name").orEmpty().ifEmpty { f.name }, o?.optString("note").orEmpty(),
            listOf(at, clock(s), if (n == 1) "Saidia heard it once" else "Saidia heard it $n times")
                .filter { it.isNotBlank() }.joinToString(" \u00b7 "),
            TestTake.Said.of(o?.optString("said_hey_felix")), o?.optInt("said_count")?.takeIf { it > 0 })
    }

    private fun clock(s: Long) = "%d:%02d".format(s / 60, s % 60)

    @Composable
    private fun Screen() {
        val c = Valet.colors
        val now by TestTake.now.collectAsState()
        var name by rememberSaveable { mutableStateOf("") }
        var note by rememberSaveable { mutableStateOf("") }
        var editing by remember { mutableStateOf<Take?>(null) }
        var justEnded by remember { mutableStateOf(false) } // asked by itself after a take: the question alone
        var deleting by remember { mutableStateOf<Take?>(null) }
        var changed by remember { mutableStateOf(0) }
        val list = remember(now.recording, changed) { if (now.recording) emptyList() else takes() }
        // Asked once a take ends, while it's fresh; "Later" leaves it on the take's row.
        var recorded by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(now.recording) {
            if (now.recording) recorded = now.title.isNotEmpty()
            else if (recorded) { recorded = false; editing = list.firstOrNull()?.takeIf { it.said == null && now.message.orEmpty().startsWith("Saved") }; justEnded = true }
        }

        DisposableEffect(now.recording) {
            if (now.recording) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }

        Box(Modifier.fillMaxSize().background(c.background).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.clickable { finish() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_chevron_right), "Back", tint = c.ink, modifier = Modifier.size(20.dp).rotate(180f))
                    Text("Record test takes", style = ValetType.title, color = c.ink, modifier = Modifier.padding(start = 6.dp))
                }
                Text("For testing only. Recordings stay on this tablet until the team copies them for testing. " +
                    "Other people's voices may be picked up.", style = ValetType.body, color = c.muted)

                if (!now.recording) {
                    Names(name, { name = it }, note, { note = it })
                } else {
                    Text(now.title, style = ValetType.rowTitle, color = c.ink)
                }

                // Read again as a take starts and ends, and on coming back to the screen.
                val model = remember(now.recording, now.seconds == 0.0, resumed) { runCatching { Model.now(this@TestTakesActivity) }.getOrNull() }
                Text(model?.let { "Hey Felix model: ${it.line}" } ?: "The Hey Felix model isn't on this device.", style = ValetType.small, color = c.ink)

                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(clock(now.seconds.toLong()), style = ValetType.bigTitle, color = c.ink)
                    Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(c.neutralSoft)) {
                        Box(Modifier.fillMaxWidth(now.level).height(12.dp).background(c.accent))
                    }
                    Box(Modifier.size(132.dp).clip(CircleShape).background(if (now.recording) STOP_RED else c.accent).clickable {
                        if (now.recording) TestTake.stop() else {
                            stopPlaying()
                            val go = { TestTake.start(this@TestTakesActivity, name, note); name = "" }
                            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) go()
                            else { startNow = go; askMic.launch(Manifest.permission.RECORD_AUDIO) }
                        }
                    }, contentAlignment = Alignment.Center) {
                        Text(if (now.recording) "Stop" else "Start", style = ValetType.title, color = Color.White)
                    }
                    val line = when {
                        micRefused -> "Saidia needs the microphone to record."
                        now.recording && now.seconds == 0.0 -> "Starting the microphone\u2026"
                        now.recording -> "Heard \u201cHey Felix\u201d: ${now.catches}" + if (now.listenerWasOn) ""
                            else "\nHey Felix is off in Settings. It's listening for this take only."
                        else -> now.message ?: "A take can run up to 30 minutes. You can leave this screen or lock the tablet."
                    }
                    Text(line, style = ValetType.small, color = c.muted)
                }

                if (list.isNotEmpty()) {
                    SectionLabel("Takes")
                    ValetCard {
                        list.forEachIndexed { i, t ->
                            if (i > 0) RowDivider()
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(t.name, style = ValetType.rowTitle, color = c.ink)
                                    if (t.note.isNotBlank()) Text(t.note, style = ValetType.small, color = c.ink)
                                    Text(TestTake.saidLine(t.said, t.count), style = ValetType.small, color = if (t.said == null) c.warnInk else c.ink)
                                    Text(t.line, style = ValetType.caption, color = c.muted)
                                }
                                TextButton(onClick = { if (playing == t.file.name) stopPlaying() else play(t.file) }) {
                                    Text(if (playing == t.file.name) "Stop" else "Play")
                                }
                                TextButton(onClick = { stopPlaying(); justEnded = false; editing = t }) { Text("Edit") }
                                TextButton(onClick = { deleting = t }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }

        editing?.let { t ->
            var newName by remember(t) { mutableStateOf(t.name) }
            var newNote by remember(t) { mutableStateOf(t.note) }
            var said by remember(t) { mutableStateOf(t.said) }
            var count by remember(t) { mutableStateOf(t.count?.toString().orEmpty()) }
            val fine = said == null && t.said == null || TestTake.answered(said, count.toIntOrNull())
            val save = { if (fine) { TestTake.edit(t.file, newName, newNote, said, count.toIntOrNull()); editing = null; changed++ } }
            // Short, with the keyboard's own Done saving too: on a tablet on its side the keyboard covered Save (emulator).
            AlertDialog(onDismissRequest = { editing = null }, title = { Text(TestTake.ASK) },
                text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TestTake.Said.entries.forEach { a -> ChipButton(a.text, onClick = { said = a }, selected = said == a) }
                    }
                    if (said == TestTake.Said.Yes) OutlinedTextField(count, { v -> count = v.filter { it.isDigit() }.take(3) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), label = { Text(TestTake.ASK_COUNT) },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }))
                    if (!justEnded) Names(newName, { newName = it }, newNote, { newNote = it })
                } },
                confirmButton = { TextButton(enabled = fine, onClick = save) { Text("Save") } },
                dismissButton = { TextButton(onClick = { editing = null }) { Text(if (t.said == null) "Later" else "Cancel") } })
        }
        deleting?.let { t ->
            AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this take?") }, text = { Text("${t.name}\n${t.line}") },
                confirmButton = { TextButton(onClick = {
                    if (playing == t.file.name) stopPlaying()
                    t.file.delete(); TestTake.jsonOf(t.file).delete()
                    deleting = null; changed++
                }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } })
        }
    }

    @Composable
    private fun Names(name: String, onName: (String) -> Unit, note: String, onNote: (String) -> Unit) {
        OutlinedTextField(name, { onName(it.take(40)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Name") }, placeholder = { Text("Market, morning") })
        OutlinedTextField(note, { onNote(it.take(200)) }, maxLines = 3, modifier = Modifier.fillMaxWidth(),
            label = { Text("Note") }, placeholder = { Text("street, car, kitchen with TV") })
    }

    private companion object { val STOP_RED = Color(0xFFC62828) }
}
