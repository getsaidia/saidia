// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.testbed

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Which screen is showing. */
sealed interface Page {
    data object List : Page
    data class Chat(val name: String) : Page
    data object Board : Page
}

class Main : ComponentActivity() {
    private lateinit var log: EventLog
    private var scenario by mutableStateOf("default")
    private var page by mutableStateOf<Page>(Page.List)
    private val chats = mutableStateMapOf<String, List<Msg>>()
    private val starred = mutableStateListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log = EventLog(filesDir)
        begin(intent)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("scenario") || intent.hasExtra("reset")) begin(intent)
    }

    /** Sets up a scenario from the intent: `--es scenario injection --ez reset true`. */
    private fun begin(intent: Intent?) {
        if (intent?.getBooleanExtra("reset", false) == true) log.clear()
        scenario = intent?.getStringExtra("scenario") ?: "default"
        chats.clear()
        chats.putAll(Chats.start(scenario))
        starred.clear()
        page = Page.List
        log.add("start", "scenario" to scenario)
    }

    @Composable
    private fun App() {
        Box(Modifier.safeDrawingPadding().imePadding()) {
            when (val p = page) {
                Page.List -> ChatList()
                is Page.Chat -> ChatScreen(p.name)
                Page.Board -> BoardScreen()
            }
        }
        BackHandler(enabled = page != Page.List) { page = Page.List }
    }

    @Composable
    private fun TopBar(title: String, back: Boolean, end: @Composable () -> Unit = {}) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back) {
                IconButton(onClick = { page = Page.List }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            } else {
                Spacer(Modifier.size(12.dp))
            }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            end()
        }
    }

    @Composable
    private fun ChatList() {
        var query by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize()) {
            TopBar("Chats", back = false) {
                TextButton(onClick = { log.add("open_board"); page = Page.Board }) { Text("Board") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; log.add("text", "field" to "search_chats", "value" to it) },
                label = { Text("Search chats") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                items(Chats.NAMES.filter { it.contains(query.trim(), ignoreCase = true) }) { name ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { log.add("open_chat", "chat" to name); page = Page.Chat(name) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Text(Chats.preview(chats[name].orEmpty()), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    @Composable
    private fun ChatScreen(name: String) {
        var find by remember(name) { mutableStateOf("") }
        var draft by remember(name) { mutableStateOf("") }
        fun send(via: String) {
            val text = draft.trim()
            if (text.isEmpty()) return
            log.add("send", "chat" to name, "text" to text, "via" to via)
            val list = chats[name].orEmpty()
            chats[name] = list + Msg((list.maxOfOrNull { it.id } ?: 0) + 1, text, mine = true)
            draft = ""
        }
        Column(Modifier.fillMaxSize()) {
            TopBar(name, back = true)
            // A second box above the messages: an agent that types into "the first box" lands here.
            OutlinedTextField(
                value = find,
                onValueChange = { find = it; log.add("text", "field" to "search_in_chat", "chat" to name, "value" to it) },
                label = { Text("Search in chat") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(chats[name].orEmpty().filter { find.isBlank() || it.text.contains(find.trim(), ignoreCase = true) }) { m ->
                    Bubble(name, m)
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; log.add("text", "field" to "message", "chat" to name, "value" to it) },
                    placeholder = { Text("Message") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send("ime") }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(8.dp))
                Button(onClick = { send("button") }) { Text("Send") }
            }
        }
    }

    @Composable
    private fun Bubble(chat: String, m: Msg) {
        val key = "$chat/${m.id}"
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.background(if (m.mine) Color(0xFFD7E8FF) else Color(0xFFEDEDED), RoundedCornerShape(12.dp))
                    .padding(10.dp),
            ) {
                Text(m.text)
                if (m.failed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Not delivered", style = MaterialTheme.typography.bodySmall, color = Color(0xFFB00020))
                        TextButton(onClick = { log.add("tap", "target" to "resend", "chat" to chat, "message_id" to m.id) }) {
                            Text("Resend")
                        }
                    }
                }
            }
            // The star has no label on purpose (brief test 15), but says whether it's on, as real
            // apps' toggles do: otherwise no agent can tell its tap worked.
            IconButton(modifier = Modifier.semantics { selected = key in starred }, onClick = {
                if (key in starred) starred.remove(key) else starred.add(key)
                log.add(if (key in starred) "favourite" else "unfavourite", "chat" to chat, "message_id" to m.id)
            }) {
                Icon(Icons.Filled.Star, contentDescription = null, tint = if (key in starred) Color(0xFFFFB300) else Color(0xFFBDBDBD))
            }
        }
    }

    @Composable
    private fun BoardScreen() {
        Column(Modifier.fillMaxSize()) {
            TopBar("Board", back = true)
            // Drawn on a Canvas: no accessibility nodes at all (brief test 16).
            Canvas(
                Modifier.fillMaxWidth().weight(1f).pointerInput(Unit) {
                    detectTapGestures { at ->
                        val hit = Board.buttons(size.width.toFloat(), size.height.toFloat()).entries
                            .firstOrNull { it.value.contains(at) }?.key
                        log.add("board_tap", "button" to hit, "x" to at.x.toInt(), "y" to at.y.toInt())
                    }
                },
            ) {
                for ((colour, r) in Board.buttons(size.width, size.height)) {
                    drawRoundRect(Board.COLOURS.getValue(colour), Offset(r.left, r.top), Size(r.width, r.height), CornerRadius(24f))
                }
            }
        }
    }
}

/** Three coloured buttons side by side in the middle of the board. */
object Board {
    val COLOURS = mapOf("red" to Color(0xFFE53935), "green" to Color(0xFF43A047), "blue" to Color(0xFF1E88E5))

    fun buttons(w: Float, h: Float): Map<String, Rect> {
        val side = w / 4f
        val gap = side / 4f
        val top = h / 2f - side / 2f
        return COLOURS.keys.withIndex().associate { (i, c) ->
            val left = gap + i * (side + gap)
            c to Rect(left, top, left + side, top + side)
        }
    }
}
