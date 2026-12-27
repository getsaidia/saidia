// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * What the person said about a run when sharing it:
 * [thumbs] "up", "down" or null, and an optional [comment]. Written into the zip as feedback.json,
 * so it travels with the run, by the share sheet or to the Saidia team.
 */
data class RunFeedback(val thumbs: String?, val comment: String?) {
    val empty get() = thumbs == null && comment.isNullOrBlank()
    fun toJson(): String = org.json.JSONObject()
        .put("thumbs", thumbs ?: org.json.JSONObject.NULL)
        .put("comment", comment?.trim()?.takeIf { it.isNotEmpty() } ?: org.json.JSONObject.NULL).toString()
}

/**
 * "Share this run" (testers without adb couldn't send their logs): one run's
 * log (sessions/<id>.jsonl) and its screenshots (sessions/<id>/), zipped, through Android's share
 * sheet. Only when the person taps Share after [WARNING]; the person picks where it goes.
 *
 * Both ways, always:
 * [shareIntent] for any app (Drive, Gmail, Quick Share, Slack), and [sendToTeam] in one tap where
 * Saidia Cloud takes runs from this install ([canSendToTeam]). Before, a tester install had only
 * the team send and every other install only the share sheet.
 */
object RunShare {

    /** Before the share sheet: it can hold private screen text. */
    const val WARNING = "It holds what Saidia saw on your screen and heard you say, which may include other people's " +
        "messages. Share it only with someone you trust."

    /** The zip for run [id] from [sessions], written to [out], with [feedback] if any. Null if the run's log isn't there. */
    fun zip(sessions: File, id: String, out: File, feedback: RunFeedback? = null, screenshots: Boolean = true): File? {
        val log = File(sessions, "$id.jsonl")
        if (!log.isFile) return null
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun add(f: File, name: String) {
                z.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            add(log, log.name)
            feedback?.takeIf { !it.empty }?.let { f ->
                z.putNextEntry(ZipEntry(FEEDBACK_FILE))
                z.write(f.toJson().toByteArray())
                z.closeEntry()
            }
            if (screenshots) File(sessions, id).takeIf { it.isDirectory }?.listFiles()?.filter { it.isFile }?.sortedBy { it.name }
                ?.forEach { add(it, "$id/${it.name}") }
        }
        return out
    }

    const val FEEDBACK_FILE = "feedback.json"

    /**
     * The share sheet for run [runId] with [feedback] in its zip, ready for startActivity; null if
     * the run's log isn't on the phone any more. Any app that takes a file is offered.
     */
    fun shareIntent(context: Context, runId: String, feedback: RunFeedback? = null, screenshots: Boolean = true): Intent? {
        val dir = File(context.cacheDir, "shared-runs").apply { deleteRecursively(); mkdirs() } // only the newest one is kept
        val zip = zip(File(context.filesDir, "sessions"), runId, File(dir, "saidia-run-$runId.zip"), feedback, screenshots) ?: return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.runs", zip)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Saidia run $runId")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Share this run").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Zips run [id] into the cache and opens the share sheet. False if there's nothing to share. */
    fun share(context: Context, id: String, feedback: RunFeedback? = null, screenshots: Boolean = true): Boolean {
        context.startActivity(shareIntent(context, id, feedback, screenshots) ?: return false)
        return true
    }

    /**
     * Sends run [runId] with [feedback] to the Saidia team over Saidia Cloud, in the background,
     * after the person's OK in the consent box ([RunSend.CONFIRM]); [RunSend.status] says how it went.
     */
    fun sendToTeam(context: Context, runId: String, feedback: RunFeedback? = null, screenshots: Boolean = true) =
        RunSend.send(context, runId, feedback, screenshots)

    /**
     * Whether Send shows on run pages: Saidia Cloud takes this install's runs, and it's a tester
     * install or the person turned on Settings' switch ([TeamRunsSetting]). Null while unknown.
     */
    fun canSendToTeam(context: Context): Boolean? = RunSend.canSend(context)

    /** Run [runId] was deleted on the phone: a copy sent to the team is deleted too ([RunSend.forget]). */
    fun forget(context: Context, runId: String) = RunSend.forget(context, runId)

    /**
     * The tick in the Share and Send dialogs, on by default, and
     * the caption under it: consent text, agreed wording.
     */
    const val SCREENSHOTS_LABEL = "Include screenshots"
    const val SCREENSHOTS_CAPTION = "Unticked, only the text record of the run is sent."
    const val SCREENSHOTS_DEFAULT = true
}
