// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.OllamaBrain
import com.matthias.valet.brain.Tasks
import com.matthias.valet.people.Contact
import com.matthias.valet.people.ContactLinks
import com.matthias.valet.people.PhonePeople
import org.json.JSONObject

/**
 * Debug and bench builds only (see src/debug/AndroidManifest.xml; bench shares this folder): the comparison runner's way into the
 * app's own task path ([Tasks]), which Home uses, so a run goes through the notification reader,
 * the app's model view and its read-aloud rule rather than the laptop's loop. adb only:
 *
 *   am broadcast -a com.matthias.valet.debug.RUN -n app.saidia/com.matthias.valet.debug.TestTasks \
 *       --es goal "Summarise my notifications" [--es ollama_url http://10.0.2.2:11434 --es ollama_model qwen2.5:14b]
 *       [--es valet_model gemini-2.5-flash-lite]   a Saidia Cloud model for this run only; the reply
 *                                            and each step's "model" name the model used
 *   ... .debug.ANSWER --es text "Yes"        the model's question, answered as from the notification
 *   ... .debug.STOP                          stops as the Stop button does, but ends "Stopped by a test."
 *   ... .debug.STATUS                        the result data is the task's state, as JSON
 *   ... .debug.LINK_TEST --es name "Valet Test Mum" --es number "+1 555 0100"
 *                                            backs up the person's links inside the app, then links
 *                                            "mother" to the test contact
 *   ... .debug.LINK_RESTORE                  puts the backed-up links back exactly
 *   ... .debug.LINK_CHECK                    whether "mother" is linked, is the test contact, and a backup waits
 *   ... .debug.TEST_NOTES                    clears the test notifications adb posted ("Valet Test…"
 *                                            from the shell), and counts the others, never reading them out
 *   ... .debug.VOLUME [--ei set 1]           the media volume, set first if asked: {"before","now","max"}
 *   ... .debug.WAKE [--ez on true|false]     the "Hey Felix" switch, set first if asked: {"enabled","state"}
 *   ... .debug.WAKE_RECORD --ei seconds 20   with the person's yes only: saves the next N seconds (at most 30) the
 *                                            listening wake word gets, as files/wake/real/capture-<time>.wav, to
 *                                            check the audio chain; "Hey Felix" must be on and listening. Pull it
 *                                            over USB, then delete it from the phone (WAKE_RECORD --ez delete true)
 *   ... .debug.WAKE_FILE --es name clip.wav [--es runtime cpu|xnnpack] [--ez gate true] [--es format other.json]  scores a 16 kHz mono 16-bit WAV in files/wake/check/ through a
 *                                            fresh copy of the phone's pipeline (no mic): {"frames","peak",
 *                                            "peak_frame","scores"}, numbers only
 *
 *   ... .debug.DUMP_SCREEN --es name chat-01    MADE-UP TEST SCREENS ONLY (an emulator with made-up data, never a
 *                                            real person's phone): writes the screen as Saidia captures it to
 *                                            files/dumps/<name>.json (ScreenDump) and the shrunk screenshot, as sent
 *                                            but lossless, to files/dumps/<name>.png; answers {"nodes","width","height"},
 *                                            numbers only, or {"error"}. A private screen isn't dumped. Pull with
 *                                            adb exec-out run-as app.saidia cat files/dumps/<name>.json > <name>.json
 *   (DUMP_SCREEN --ez unchecked true: on an emulator whose private check never answers, the screen
 *    without its check or picture, "private_check": "unknown"; take the picture with screencap)
 *   ... .debug.OPT_IN [--ez on true|false]   Settings' "Send runs to the Saidia team", set first if asked; then asks
 *                                            Saidia Cloud again: {"opted_in","access","can_send"}
 *   ... .debug.SEND_RUN --es id <run id> [--ez screenshots false]   sends that run to the team as Send does (the
 *                                            person's own tap, for a MADE-UP test run only); answers at once, then
 *                                            STATUS-like {"status","relay_id"} with --ez check true
 *   ... .debug.FORGET_RUN --es id <run id>   deletes the team's copy, as deleting the run on the phone does
 *   ... .debug.SHOW --es what ask|words|notice|box|working|paused|chat|clear [--es text "…"] [--es heard "…"]
 *                                            draws the question's notification and box, or the bubble, with
 *                                            made-up words, for screenshots; no task runs
 *
 * The link actions answer with true/false only: the person's own links (a real mother's name and
 * number) never leave the app, not even into adb's output.
 *
 * VOLUME is for quiet test runs on phones whose shell can't set it (Android 11 on a Samsung
 * A10s: no `media` command, and `cmd media_session volume` answers nothing): AudioManager's own.
 *
 * Nothing here can OK a held action: the Allow / Don't card only takes the person's tap.
 *
 * On a real phone the background broadcast queue can be stuck behind other apps' broadcasts (a
 * VPN app queued about 2,900 widget updates at unlock on a Samsung A10s, and RUN waited minutes):
 * send with `am broadcast --receiver-foreground`.
 
 */
class TestTasks : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            ACTION_RUN -> {
                // An Ollama for this run only: the phone's saved brain is never changed. Debug
                // builds are the ones on the person's own phones, so saving it would silently
                // replace their chosen brain.
                val ollama = intent.getStringExtra("ollama_url")?.let { url ->
                    OllamaBrain(url, intent.getStringExtra("ollama_model") ?: BrainSettings(app).ollamaModel)
                }
                // A Saidia Cloud model for this run only, to compare models: the same relay, sign-in and agreement as the saved
// choice, which stays as it is.
                val cloudModel = intent.getStringExtra("valet_model")?.trim()?.takeIf { it.isNotEmpty() }
                val cloud = if (ollama == null && cloudModel != null) try {
                    BrainSettings(app).create(BrainSettings.VALET, cloudModel = cloudModel)
                } catch (e: Exception) {
                    resultData = JSONObject().put("started", false).put("error", e.message ?: e.javaClass.simpleName).toString()
                    return
                } else null
                val goal = intent.getStringExtra("goal").orEmpty()
                val kind = when {
                    ollama != null -> BrainSettings.OLLAMA
                    cloud != null -> BrainSettings.VALET
                    else -> intent.getStringExtra("kind")
                }
                val forRun = ollama ?: cloud
                val started = goal.isNotBlank() && Tasks.start(app, goal, kind = kind, brainForRun = forRun)
                resultData = JSONObject().put("started", started).put("status", Tasks.status)
                    .apply { forRun?.let { put("model", it.label) } }.toString()
            }
            ACTION_SHOW -> show(app, intent)
            ACTION_ANSWER -> Tasks.answer(intent.getStringExtra("text").orEmpty())
            ACTION_STOP -> Tasks.stop(byTest = true)
            ACTION_STATUS -> resultData = state().toString()
            ACTION_LINK_TEST -> resultData = linkTest(app, intent.getStringExtra("name").orEmpty(), intent.getStringExtra("number").orEmpty()).toString()
            ACTION_LINK_RESTORE -> resultData = linkRestore(app).toString()
            ACTION_LINK_CHECK -> resultData = linkCheck(app).toString()
            ACTION_TEST_NOTES -> resultData = testNotes().toString()
            ACTION_VOLUME -> resultData = volume(app, if (intent.hasExtra("set")) intent.getIntExtra("set", -1) else null).toString()
            ACTION_WAKE_FILE -> {
                val pending = goAsync()
                Thread {
                    pending.resultData = runCatching { wakeFile(app, intent.getStringExtra("name").orEmpty(), intent.getStringExtra("runtime"),
                        if (intent.hasExtra("gate")) intent.getBooleanExtra("gate", false) else null,
                        intent.getStringExtra("format") ?: "format.json") }
                        .getOrElse { JSONObject().put("error", it.javaClass.simpleName) }.toString()
                    pending.finish()
                }.start()
            }
            ACTION_DUMP_SCREEN -> {
                val pending = goAsync()
                Thread {
                    pending.resultData = runCatching { dumpScreen(app, intent.getStringExtra("name").orEmpty(), intent.getBooleanExtra("unchecked", false)) }
                        .getOrElse { JSONObject().put("error", it.javaClass.simpleName) }.toString()
                    pending.finish()
                }.start()
            }
            ACTION_OPT_IN -> {
                // The switch as asked, else as it was: forgetTester clears it too (a new person), and a
                // look without --ez on mustn't turn the person's switch off.
                val on = if (intent.hasExtra("on")) intent.getBooleanExtra("on", false) else com.matthias.valet.data.RunSend.optedIn(app)
                com.matthias.valet.data.RunSend.forgetTester(app)
                com.matthias.valet.data.RunSend.setOptedIn(app, on)
                val pending = goAsync()
                com.matthias.valet.data.RunSend.checkTester(app) { can ->
                    pending.resultData = JSONObject().put("opted_in", com.matthias.valet.data.RunSend.optedIn(app))
                        .put("access", com.matthias.valet.data.RunSend.knownAccess(app)?.name ?: JSONObject.NULL)
                        .put("can_send", can ?: JSONObject.NULL).toString()
                    pending.finish()
                }
            }
            ACTION_SEND_RUN -> {
                val id = intent.getStringExtra("id").orEmpty()
                if (intent.getBooleanExtra("check", false)) {
                    resultData = JSONObject().put("status", com.matthias.valet.data.RunSend.status[id] ?: JSONObject.NULL)
                        .put("relay_id", com.matthias.valet.data.RunSend.sentId(app, id) ?: JSONObject.NULL).toString()
                } else {
                    com.matthias.valet.data.RunSend.send(app, id, null, intent.getBooleanExtra("screenshots", true))
                    resultData = JSONObject().put("sending", id).toString()
                }
            }
            ACTION_FORGET_RUN -> {
                val id = intent.getStringExtra("id").orEmpty()
                val had = com.matthias.valet.data.RunSend.sentId(app, id)
                com.matthias.valet.data.RunSend.forget(app, id)
                resultData = JSONObject().put("relay_id", had ?: JSONObject.NULL).toString()
            }
            ACTION_WAKE_RECORD -> resultData = wakeRecord(app, intent.getIntExtra("seconds", 20),
                intent.getBooleanExtra("delete", false)).toString()
            ACTION_WAKE -> {
                if (intent.hasExtra("on")) com.matthias.valet.voice.WakeWord.setEnabled(app, intent.getBooleanExtra("on", false))
                resultData = JSONObject().put("enabled", com.matthias.valet.voice.WakeWord.enabled(app))
                    .put("state", com.matthias.valet.voice.WakeWord.state.value.toString()).toString()
            }
        }
    }

    /** DUMP_SCREEN: the screen and its shrunk screenshot, for the saved-screenshot blackout's test screens. */
    private fun dumpScreen(app: Context, name: String, unchecked: Boolean = false): JSONObject {
        if (!Regex("[A-Za-z0-9_-]{1,60}").matches(name)) return JSONObject().put("error", "name: letters, digits, - and _ only")
        val service = com.matthias.valet.hands.ValetAccessibilityService.instance ?: return JSONObject().put("error", "service off")
        val capture = service.captureNow(unchecked = unchecked) ?: return JSONObject().put("error",
            if (service.settling) "not ready: a window is still moving or an app still opening; try again in a moment"
            else service.lastGate ?: "no screen yet (an app still opening?)")
        val (windows, screen) = capture.windows to capture.screen
        val dir = java.io.File(app.filesDir, "dumps").apply { mkdirs() }
        // Unchecked: the private check never answered, so no picture from Saidia; the tester's own
        // full-size `adb exec-out screencap -p` stands in (the fixtures runner scales to its size).
        val shot = if (service.lastGate == null) {
            com.matthias.valet.hands.ScreenCapture.take(service, png = true) ?: return JSONObject().put("error", "no screenshot")
        } else null
        if (shot?.blocked == true) return JSONObject().put("error", "the screen forbids screenshots")
        if (shot == null) {
            val thin = com.matthias.valet.brain.ScreenshotRule.why(capture.text, emptyList(), null, 0)
            java.io.File(dir, "$name.png").delete()
            java.io.File(dir, "$name.json").writeText(com.matthias.valet.hands.ScreenDump.toJson(windows, screen)
                .put("private_check", "unknown").put("thin", thin != null).put("thin_why", thin ?: JSONObject.NULL)
                .put("text", capture.text).toString())
            return JSONObject().put("private_check", "unknown").put("thin", thin != null)
                .put("screen_width", screen.width).put("screen_height", screen.height)
                .put("picture", "none: take it with adb exec-out screencap -p")
        }
        // Whether Saidia would call this screen thin (ScreenshotRule, on the screen's text alone): the
        // test screens' checker goes by Saidia's own decision.
        val thin = com.matthias.valet.brain.ScreenshotRule.why(capture.text, emptyList(), null, 0)
        java.io.File(dir, "$name.json").writeText(com.matthias.valet.hands.ScreenDump.toJson(windows, screen)
            .put("shot", JSONObject().put("width", shot.width).put("height", shot.height))
            .put("thin", thin != null).put("thin_why", thin ?: JSONObject.NULL)
            // The text the model would get (made-up screens only), for ShotMask's own thin check.
            .put("text", capture.text).toString())
        java.io.File(dir, "$name.png").writeBytes(shot.png ?: shot.jpeg)
        fun count(n: com.matthias.valet.hands.ScreenNode?): Int = if (n == null) 0 else 1 + n.children.sumOf { count(it) }
        return JSONObject().put("nodes", windows.sumOf { count(it.root) }).put("width", shot.width).put("height", shot.height)
            .put("thin", thin != null)
            .put("screen_width", screen.width).put("screen_height", screen.height)
    }

    private fun show(app: Context, intent: Intent) {
        val box = com.matthias.valet.hands.AskBoxBoard
        val bubble = com.matthias.valet.hands.BubbleBoard
        val text = intent.getStringExtra("text") ?: "What time should I set it for?"
        val now = System.currentTimeMillis()
        when (intent.getStringExtra("what")) {
            "ask" -> { box.show(com.matthias.valet.hands.AskBoxBoard.Ask(text)); com.matthias.valet.brain.QuestionNotice.show(app, text, emptyList()); box.mic = com.matthias.valet.hands.AskBoxBoard.Mic.Listening }
            "notice" -> { com.matthias.valet.brain.QuestionNotice.show(app, text, emptyList()); box.mic = com.matthias.valet.hands.AskBoxBoard.Mic.Listening }
            "words" -> box.heard = intent.getStringExtra("heard").orEmpty()
            "working" -> bubble.show(com.matthias.valet.hands.Bubble.Working(2, "opening Clock", now, now, false))
            // A chat answer, said aloud as a real one is.
            "chat" -> {
                val words = intent.getStringExtra("text") ?: "About 384,400 kilometres, on average. It moves a little closer and farther each month."
                com.matthias.valet.voice.Voice.readAnswer(app, words)
                bubble.show(com.matthias.valet.hands.Bubble.Ended(com.matthias.valet.data.RunStatus.Done, "Answered.", 2, answer = words, private = false, chat = true))
            }
            "paused" -> bubble.show(com.matthias.valet.hands.Bubble.Paused(2, now))
            "clear" -> { com.matthias.valet.brain.QuestionNotice.clear(app); box.mic = com.matthias.valet.hands.AskBoxBoard.Mic.Off; Thread { box.clearAndWait() }.start(); bubble.clear() }
        }
    }

    /**
     * Links "mother" to a made-up test contact for a run. The person's links are backed up first,
     * once: a backup still waiting (a run that stopped before its restore) is never overwritten.
     * Refuses a name that doesn't say it's a test.
     */
    private fun linkTest(app: Context, name: String, number: String): JSONObject {
        val out = JSONObject()
        if (!name.contains("Valet Test", ignoreCase = true)) return out.put("linked", false).put("why", "the name must say Valet Test")
        val people = PhonePeople(app)
        val backups = app.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE)
        val hadBackup = backups.getBoolean(KEY_HAS_BACKUP, false)
        if (!hadBackup) {
            val ok = backups.edit().putString(KEY_BACKUP, people.storedLinks).putBoolean(KEY_HAS_BACKUP, true).commit()
            if (!ok) return out.put("linked", false).put("why", "couldn't back up")
        }
        val linked = runCatching { people.links.set("mother", Contact(name, number)) }.isSuccess
        return out.put("linked", linked).put("backup_was_waiting", hadBackup)
            .put("had_mother_before", ContactLinks(memory(backups.getString(KEY_BACKUP, null))).get("mother") != null)
    }

    /** Puts the backed-up links back exactly, and says whether they now match it. */
    private fun linkRestore(app: Context): JSONObject {
        val people = PhonePeople(app)
        val backups = app.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE)
        if (!backups.getBoolean(KEY_HAS_BACKUP, false)) return JSONObject().put("restored", false).put("why", "no backup waiting")
        val saved = backups.getString(KEY_BACKUP, null)
        people.storedLinks = saved
        val same = people.storedLinks == saved
        if (same) backups.edit().clear().commit()
        return JSONObject().put("restored", same).put("mother_is_test", isTest(people))
    }

    private fun linkCheck(app: Context): JSONObject {
        val backups = app.getSharedPreferences(BACKUP_PREFS, Context.MODE_PRIVATE)
        val people = PhonePeople(app)
        // has_mother: whether any mother link exists, yes or no only (the runner's precheck; never who).
        return JSONObject().put("mother_is_test", isTest(people)).put("has_mother", people.links.get("mother") != null)
            .put("backup_waiting", backups.getBoolean(KEY_HAS_BACKUP, false))
    }

    /** Clears adb's test notifications through Valet's listener; counts only, nothing from them. */
    private fun testNotes(): JSONObject {
        val listener = com.matthias.valet.hands.ValetNotificationListener.instance
            ?: return JSONObject().put("listening", false)
        val shown = runCatching { listener.activeNotifications.toList() }.getOrDefault(emptyList())
        val test = shown.filter {
            it.packageName == "com.android.shell" &&
                it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.startsWith("Valet Test") == true
        }
        test.forEach { runCatching { listener.cancelNotification(it.key) } }
        // Counted as the digest counts (Notifications.worthTelling): ongoing ones (USB debugging, Saidia's
        // own), group summaries and empty ones aren't "others".
        val others = (shown - test.toSet()).count {
            com.matthias.valet.hands.Notifications.worthTelling(listener.note(it), listener.packageName)
        }
        return JSONObject().put("listening", true).put("cleared", test.size).put("others", others)
            .put("shown", shown.size - test.size)
    }

    private fun isTest(people: PhonePeople) = people.links.get("mother")?.name?.contains("Valet Test", ignoreCase = true) == true

    private fun memory(json: String?) = object : ContactLinks.Storage {
        override fun read(): String? = json
        override fun write(json: String) {}
    }

    private fun volume(app: Context, set: Int?): JSONObject {
        val audio = app.getSystemService(android.media.AudioManager::class.java)
        val stream = android.media.AudioManager.STREAM_MUSIC
        val before = audio.getStreamVolume(stream)
        val max = audio.getStreamMaxVolume(stream)
        val error = if (set != null && set in 0..max) runCatching { audio.setStreamVolume(stream, set, 0) }.exceptionOrNull() else null
        return JSONObject().put("before", before).put("now", audio.getStreamVolume(stream)).put("max", max)
            .apply { error?.let { put("error", it.javaClass.simpleName) } }
    }

    /**
     * Copies the next [seconds] of the wake word's own frames to a WAV (or deletes the saved ones). It
     * returns at once; the file is written when the time is up ("wake capture saved" in the log).
     */
    private fun wakeRecord(app: Context, seconds: Int, delete: Boolean): JSONObject {
        val dir = java.io.File(com.matthias.valet.voice.WakeWord.modelDir(app), "real")
        if (delete) {
            val n = dir.listFiles()?.count { it.delete() } ?: 0
            return JSONObject().put("deleted", n)
        }
        val state = com.matthias.valet.voice.WakeWord.state.value
        if (state != com.matthias.valet.voice.WakeWord.State.Listening) return JSONObject().put("error", "not listening: $state")
        if (com.matthias.valet.voice.WakeWord.debugCapture != null) return JSONObject().put("error", "already recording")
        val want = seconds.coerceIn(1, 30) * com.matthias.valet.voice.WakeWord.RATE
        val pcm = ShortArray(want)
        var got = 0
        val file = java.io.File(dir, "capture-${java.time.LocalTime.now().withNano(0).toString().replace(":", "")}.wav")
        com.matthias.valet.voice.WakeWord.debugCapture = { frame ->
            val n = minOf(frame.size, want - got)
            frame.copyInto(pcm, got, 0, n)
            got += n
            if (got >= want) {
                com.matthias.valet.voice.WakeWord.debugCapture = null
                dir.mkdirs()
                file.writeBytes(wav16(pcm))
                pcm.fill(0)
                android.util.Log.i("ValetWake", "wake capture saved: ${file.name}, ${want / com.matthias.valet.voice.WakeWord.RATE} s")
            }
        }
        return JSONObject().put("recording", seconds.coerceIn(1, 30)).put("file", file.name)
    }

    /** 16 kHz mono 16-bit PCM as a WAV file. */
    private fun wav16(pcm: ShortArray): ByteArray {
        val data = pcm.size * 2
        val b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (v in pcm) b.putShort(v)
        return b.array()
    }

    /** One WAV through a fresh scorer, 80 ms at a time, as the mic would give it. */
    private fun wakeFile(app: Context, name: String, runtime: String?, gate: Boolean?, formatFile: String): JSONObject {
        require(Regex("^[A-Za-z0-9_.-]+\\.wav$").matches(name)) { "name" }
        require(Regex("^[A-Za-z0-9_.-]+\\.json$").matches(formatFile)) { "format" }
        val dir = com.matthias.valet.voice.WakeWord.modelDir(app)
        val bytes = java.io.File(java.io.File(dir, "check"), name).readBytes()
        val pcm = wavPcm16(bytes)
        val scorer = com.matthias.valet.voice.WakeOnnx.from(dir, runtime, gate, formatFile) ?: return JSONObject().put("error", "no model")
        val used = scorer.runtime
        val started = System.nanoTime()
        val scores = org.json.JSONArray()
        var peak = 0f; var peakAt = -1
        scorer.use {
            val frame = ShortArray(com.matthias.valet.voice.WakeWord.FRAME)
            var i = 0
            while ((i + 1) * frame.size <= pcm.size) {
                pcm.copyInto(frame, 0, i * frame.size, (i + 1) * frame.size)
                val s = it.score(frame)
                scores.put(Math.round(s * 10000) / 10000.0)
                if (s > peak) { peak = s; peakAt = i }
                i++
            }
        }
        val msPerFrame = (System.nanoTime() - started) / 1e6 / maxOf(1, scores.length())
        return JSONObject().put("runtime", used).put("ms_per_frame", Math.round(msPerFrame * 100) / 100.0)
            .put("gate", scorer.format.gate).put("embeddings", scorer.embeddingsRun)
            .put("ms_per_frame_mel_embed_classify", org.json.JSONArray(scorer.stageNanos.map {
                Math.round(it / 1e6 / maxOf(1, scores.length()) * 100) / 100.0 }))
            .put("frames", scores.length()).put("peak", Math.round(peak * 10000) / 10000.0)
            .put("peak_frame", peakAt).put("scores", scores)
    }

    /** The 16-bit samples of a mono 16 kHz PCM WAV (its "data" chunk). */
    private fun wavPcm16(b: ByteArray): ShortArray {
        val buf = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        require(String(b, 0, 4) == "RIFF" && String(b, 8, 4) == "WAVE") { "not a WAV" }
        var at = 12
        var channels = 0; var rate = 0; var bits = 0
        while (at + 8 <= b.size) {
            val id = String(b, at, 4); val size = buf.getInt(at + 4)
            if (id == "fmt ") { channels = buf.getShort(at + 10).toInt(); rate = buf.getInt(at + 12); bits = buf.getShort(at + 22).toInt() }
            if (id == "data") {
                require(channels == 1 && rate == 16_000 && bits == 16) { "not 16 kHz mono 16-bit" }
                val n = minOf(size, b.size - at - 8) / 2
                return ShortArray(n) { buf.getShort(at + 8 + it * 2) }
            }
            at += 8 + size + (size and 1)
        }
        error("no data")
    }

    private fun state(): JSONObject {
        val o = Tasks.outcome
        return JSONObject()
            .put("running", Tasks.running)
            .put("status", Tasks.status)
            .put("question", Tasks.question ?: JSONObject.NULL)
            // Saidia's own bytes, live (TrafficStats for its uid): the battery runs' data figure. netstats
            // can't be polled from adb's shell on Android 11 (Samsung), so it never moved.
            .put("rx_bytes", android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid()))
            .put("tx_bytes", android.net.TrafficStats.getUidTxBytes(android.os.Process.myUid()))
            .put("outcome", o?.let {
                JSONObject().put("ended_by", it.endedBy).put("status", it.status).put("steps", it.steps)
                    .put("message", it.message).put("answer", it.answer ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
    }

    companion object {
        const val ACTION_RUN = "com.matthias.valet.debug.RUN"
        const val ACTION_ANSWER = "com.matthias.valet.debug.ANSWER"
        const val ACTION_STOP = "com.matthias.valet.debug.STOP"
        const val ACTION_SHOW = "com.matthias.valet.debug.SHOW"
        const val ACTION_STATUS = "com.matthias.valet.debug.STATUS"
        const val ACTION_LINK_TEST = "com.matthias.valet.debug.LINK_TEST"
        const val ACTION_LINK_RESTORE = "com.matthias.valet.debug.LINK_RESTORE"
        const val ACTION_LINK_CHECK = "com.matthias.valet.debug.LINK_CHECK"
        const val ACTION_TEST_NOTES = "com.matthias.valet.debug.TEST_NOTES"
        private const val BACKUP_PREFS = "debug_link_backup"
        private const val KEY_BACKUP = "links"
        private const val KEY_HAS_BACKUP = "has_backup"
        const val ACTION_VOLUME = "com.matthias.valet.debug.VOLUME"
        const val ACTION_WAKE = "com.matthias.valet.debug.WAKE"
        const val ACTION_WAKE_FILE = "com.matthias.valet.debug.WAKE_FILE"
        const val ACTION_WAKE_RECORD = "com.matthias.valet.debug.WAKE_RECORD"
        const val ACTION_DUMP_SCREEN = "com.matthias.valet.debug.DUMP_SCREEN"
        const val ACTION_OPT_IN = "com.matthias.valet.debug.OPT_IN"
        const val ACTION_SEND_RUN = "com.matthias.valet.debug.SEND_RUN"
        const val ACTION_FORGET_RUN = "com.matthias.valet.debug.FORGET_RUN"
    }
}
