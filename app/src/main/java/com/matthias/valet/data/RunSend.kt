// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Share this run" straight to the Saidia team, on a tester install:
 * the same zip as [RunShare], uploaded to Saidia Cloud's POST /v1/runs in the
 * background, after one small line the person confirms. Anywhere else Share keeps Android's
 * share sheet. GET /v1/runs says whether this install is a tester's (204) or not (403); the
 * answer is kept for a day. Nothing is sent without the person's Send.
 */
object RunSend {

    /** The line before sending, above the "Include screenshots" tick: agreed wording. */
    const val CONFIRM = "Sends this run to the Saidia team."
    const val SEE_WHATS_SENT = "See what\u2019s sent"
    const val SENDING = "Sending\u2026"
    /** On an opt-in send, for the relay's records: no content. */
    const val OPT_IN_HEADER = "X-Saidia-Runs-Opt-In"
    /** After a failure that may pass (offline, busy, full). Draft. */
    const val FAILED = "Couldn\u2019t send. Try again later."

    /** "Sent · r-7f3k2q": the id the Saidia team finds it by. */
    fun sentLine(id: String) = "Sent \u00b7 $id"

    /** Where each run stands this session, by run id: [SENDING], [sentLine] or a failure line. Shown on the run screen. */
    val status = mutableStateMapOf<String, String>()

    sealed interface Result {
        data class Sent(val id: String) : Result
        /** Not a tester install (any more): Share's sheet instead. */
        data class NotTester(val line: String) : Result
        data class Failed(val line: String) : Result
    }

    /**
     * What Saidia Cloud's answer means. The refusals the relay writes for the person (too big,
     * today's limit, not a run, not a tester) are shown as written; anything that may pass
     * (busy, full, offline, a server error) is [FAILED].
     */
    fun outcome(code: Int, body: String?): Result {
        val json = runCatching { JSONObject(body ?: "") }.getOrNull()
        if (code == 201) return json?.optString("id")?.takeIf { it.isNotBlank() }?.let { Result.Sent(it) } ?: Result.Failed(FAILED)
        val error = json?.optJSONObject("error")
        val message = error?.optString("message")?.takeIf { it.isNotBlank() }
        return when (error?.optString("status")) {
            "VALET_NOT_TESTER" -> Result.NotTester(message ?: FAILED)
            "VALET_TOO_BIG", "VALET_RUNS_CAP", "VALET_NOT_A_RUN" -> Result.Failed(message ?: FAILED)
            else -> Result.Failed(FAILED)
        }
    }

    /** GET /v1/runs: true for a tester install (204), false when the relay says no (403), null when it couldn't tell. */
    fun testerAnswer(code: Int): Boolean? = when (code) {
        204 -> true
        403 -> false
        else -> null
    }

    /** What would be sent for run [id]: the zip's size, its log's lines as they are, and its screenshots. */
    data class Preview(val bytes: Long, val lines: List<String>, val screenshots: List<File>)

    fun preview(context: Context, id: String): Preview? {
        val sessions = File(context.filesDir, "sessions")
        val zip = zipFor(context, id) ?: return null
        val bytes = zip.length().also { zip.delete() }
        val shots = File(sessions, id).takeIf { it.isDirectory }?.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        return Preview(bytes, File(sessions, "$id.jsonl").readLines().filter { it.isNotBlank() }, shots)
    }

    /** "1.2 MB" / "640 KB". */
    fun size(bytes: Long): String = if (bytes >= 1_000_000) "%.1f MB".format(java.util.Locale.ENGLISH, bytes / 1_000_000.0)
        else "${maxOf(1, bytes / 1000)} KB"

    private fun zipFor(context: Context, id: String, feedback: RunFeedback? = null, screenshots: Boolean = true): File? {
        val dir = File(context.cacheDir, "sent-runs").apply { mkdirs() }
        return RunShare.zip(File(context.filesDir, "sessions"), id, File(dir, "saidia-run-$id.zip"), feedback, screenshots)
    }

    // ----- may this install send runs? -----

    /**
     * What Saidia Cloud says of this install (GET /v1/runs): [TESTER] sends as it is, [OPT_IN] may
     * send once the person turns on [optedIn] (any signed-in Saidia Cloud user, after opting in), [NO] doesn't.
     */
    enum class Access { TESTER, OPT_IN, NO }

    private const val PREFS = "run_send"
    /** The relay's ids of runs sent from this phone, by run id, so deleting a run deletes the team's copy. Kept across sign-ins. */
    private const val SENT_PREFS = "run_sent"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    /** A "no" is asked again after an hour: a phone just made a tester gets the button that day. */
    private const val NO_KEPT_MS = 60 * 60 * 1000L

    /** GET /v1/runs: 204 a tester, 200 {"opt_in": true} after the person's opt-in, 403 no; null when it couldn't tell. */
    fun access(code: Int, body: String?): Access? = when (code) {
        204 -> Access.TESTER
        200 -> if (runCatching { JSONObject(body ?: "").optBoolean("opt_in") }.getOrDefault(false)) Access.OPT_IN else null
        403 -> Access.NO
        else -> null
    }

    /** The kept answer, if still good: a yes for a day, a no for an hour. Null: not asked yet, or too old. */
    fun knownAccess(context: Context, now: Long = System.currentTimeMillis()): Access? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val access = p.getString("access", null)?.let { a -> Access.entries.firstOrNull { it.name == a } } ?: return null
        return kept(access, p.getLong("tester_at", 0L), now)
    }

    /** A kept [access] saved [at] still good [now], else null. */
    fun kept(access: Access, at: Long, now: Long): Access? {
        if (at == 0L || now < at || now - at > (if (access == Access.NO) NO_KEPT_MS else DAY_MS)) return null
        return access
    }

    fun knownTester(context: Context): Boolean? = knownAccess(context)?.let { it == Access.TESTER }

    private fun keep(context: Context, access: Access) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("access", access.name).putLong("tester_at", System.currentTimeMillis())
            // Also the old key, which the training choice reads.
            .putBoolean("tester", access == Access.TESTER).apply()
    }

    /** The person turned on Settings' "Send runs to the Saidia team" (off by default; cleared at sign-in or out). */
    fun optedIn(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("opted_in", false)

    fun setOptedIn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("opted_in", on).apply()
    }

    /** Whether Send shows on run pages: a tester install, or an opt-in one the person turned on. Null while unknown. */
    fun canSend(access: Access?, optedIn: Boolean): Boolean? = when (access) {
        Access.TESTER -> true
        Access.OPT_IN -> optedIn
        Access.NO -> false
        null -> null
    }

    fun canSend(context: Context): Boolean? = canSend(knownAccess(context), optedIn(context))

    /** Whether Saidia Cloud is set up and signed in here, so the Settings switch means something. */
    fun cloudReady(context: Context): Boolean = relay(context) != null

    /** Asks Saidia Cloud when the kept answer is too old, off the main thread; [then] gets [canSend] (null: couldn't tell). */
    fun checkTester(context: Context, then: (Boolean?) -> Unit = {}) {
        val app = context.applicationContext
        knownAccess(app)?.let { then(canSend(it, optedIn(app))); return }
        val (url, headers) = relay(app) ?: run { then(null); return }
        Thread {
            val answer = runCatching {
                val c = (URL("$url/v1/runs").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 10_000; readTimeout = 10_000
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    val code = c.responseCode
                    val body = if (code == 200) c.inputStream?.bufferedReader()?.use { it.readText() } else null
                    access(code, body).also { heard(app, c, headers) }
                } finally { c.disconnect() }
            }.getOrNull()
            answer?.let { keep(app, it) }
            then(canSend(answer, optedIn(app)))
        }.start()
    }

    /** The relay's id for run [runId] sent from here, or null. */
    fun sentId(context: Context, runId: String): String? =
        context.getSharedPreferences(SENT_PREFS, Context.MODE_PRIVATE).getString(runId, null)

    /**
     * Run [runId] was deleted on the phone: the team's copy goes too (the consent text says so),
     * in the background. Nothing if it was never sent. Retried at the next delete if offline.
     */
    fun forget(context: Context, runId: String) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(SENT_PREFS, Context.MODE_PRIVATE)
        val relayId = prefs.getString(runId, null) ?: return
        Thread {
            val done = runCatching {
                val (url, headers) = relay(app) ?: return@runCatching false
                val c = (URL("$url/v1/runs/$relayId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"; connectTimeout = 10_000; readTimeout = 15_000
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try { c.responseCode.let { it == 204 || it == 404 }.also { heard(app, c, headers) } } finally { c.disconnect() }
            }.getOrDefault(false)
            // Gone (or never there): forgotten. Else kept, so a later delete or sign-in can try again.
            if (done) prefs.edit().remove(runId).apply()
        }.start()
    }

    // ----- sending -----

    /** Uploads run [id] in the background; [status] says how it went. Never blocks the caller. */
    fun send(context: Context, id: String, feedback: RunFeedback? = null, screenshots: Boolean = true) {
        val app = context.applicationContext
        if (status[id] == SENDING) return
        status[id] = SENDING
        Thread {
            val result = runCatching {
                val (url, headers) = relay(app) ?: return@runCatching Result.Failed(FAILED)
                val zip = zipFor(app, id, feedback, screenshots) ?: return@runCatching Result.Failed(FAILED)
                val c = (URL("$url/v1/runs").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 60_000
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    setRequestProperty("Content-Type", "application/zip")
                    // The person's switch, not the kept answer (which may be over a day old): the relay
                    // takes a non-tester's run only with it.
                    if (knownAccess(app) != Access.TESTER && optedIn(app)) setRequestProperty(OPT_IN_HEADER, "1")
                    setFixedLengthStreamingMode(zip.length())
                }
                try {
                    c.outputStream.use { out -> zip.inputStream().use { it.copyTo(out) } }
                    val code = c.responseCode
                    heard(app, c, headers)
                    val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }
                    outcome(code, body)
                } finally {
                    c.disconnect()
                    zip.delete()
                }
            }.getOrElse { Result.Failed(FAILED) }
            if (result is Result.NotTester) keep(app, Access.NO)
            if (result is Result.Sent) app.getSharedPreferences(SENT_PREFS, Context.MODE_PRIVATE).edit().putString(id, result.id).apply()
            val line = when (result) {
                is Result.Sent -> sentLine(result.id)
                is Result.NotTester -> result.line
                is Result.Failed -> result.line
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { status[id] = line }
        }.start()
    }

    /**
     * Whether this phone may send is asked again, and the opt-in is cleared: someone signed in or out
     * ([com.matthias.valet.brain.CloudAccount]), and each person opts in for themselves.
     */
    fun forgetTester(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()

    /** Keeps a session Saidia Cloud renewed on this reply. */
    private fun heard(context: Context, c: HttpURLConnection, headers: Map<String, String>) {
        val sentWith = headers["Authorization"]?.removePrefix("Bearer ") ?: return
        com.matthias.valet.brain.CloudAccount.renewal(c.getHeaderField(com.matthias.valet.brain.CloudAccount.RENEWED_HEADER),
            c.getHeaderField(com.matthias.valet.brain.CloudAccount.RENEWED_ENDS_HEADER))
            ?.let { com.matthias.valet.brain.CloudAccount(context).renewed(sentWith, it) }
    }

    /** Saidia Cloud's address and who is asking, or null in a build without Saidia Cloud, or with nobody signed in. */
    private fun relay(context: Context): Pair<String, Map<String, String>>? {
        val s = com.matthias.valet.brain.BrainSettings(context)
        if (com.matthias.valet.brain.CloudAccount.problem(s.account.state) != null) return null
        val url = s.relayUrl.trim().trimEnd('/').takeIf { it.isNotBlank() } ?: return null
        return url to com.matthias.valet.brain.CloudAccount.headers(s.account.relaySession()?.token(), s.installToken())
    }
}
