// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import com.matthias.valet.hands.Redactor
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * "See each step" on the run page: for every step, what the model
 * was given (its screen text) and, where Saidia sent one, the screenshot. Read from the run's own
 * files on the phone, only when the list is opened; nothing leaves the phone.
 */
object RunSteps {

    /**
     * One step's extra detail, in the order of [Run.steps].
     * [text]: what the model got at this step, as sent; for a step Saidia did itself, the screen it read.
     * [sentToModel]: false for Saidia's own steps, whose screen went to no model.
     * [screenshot]: the screenshot sent at this step, relative to sessions/ ("<id>/screen-003.jpg"); null if none.
     * [masked]: the saved copy has private details blacked out (the model got it whole): "screenshot_saved": "masked".
     */
    data class Detail(val text: String?, val sentToModel: Boolean, val screenshot: String?, val masked: Boolean = false,
                      /** The step's approval cards in words: "You approved: …" ([com.matthias.valet.hands.CardRecord]). */
                      val cards: List<String> = emptyList(),
                      /**
                       * The AI saw a picture of this step, but none was kept: Saidia couldn't check it for
                       * private details.
                       */
                      val pictureNotSaved: Boolean = false,
                      /** What was blacked out in the saved picture, by kind ("names" to 3), from the step's "masked". */
                      val maskedKinds: Map<String, Int> = emptyMap())

    /**
     * "Blacked out in this saved copy: messages, names and typed text.", most first, for a masked
     * picture whose kinds are known; null otherwise (the caller keeps its general line). The
     * person's own private words aren't named (they'd echo the list). Draft wording.
     */
    fun maskedLine(kinds: Map<String, Int>): String? {
        val words = kinds.filter { it.value > 0 }.entries.sortedByDescending { it.value }.mapNotNull { KIND_WORDS[it.key] }.distinct()
        if (words.isEmpty()) return null
        val list = if (words.size == 1) words[0] else words.dropLast(1).joinToString(", ") + " and " + words.last()
        return "Blacked out in this saved copy: $list."
    }

    /** ShotMask.Kind.key in plain words; private_words is left out on purpose. */
    private val KIND_WORDS = mapOf(
        "passwords" to "passwords", "typed" to "typed text", "emails_links_numbers" to "emails, links or numbers",
        "names" to "names", "messages" to "messages", "notifications" to "notifications",
        "accounts" to "card or account details", "codes" to "codes", "addresses" to "addresses", "photos" to "photos",
        "devices" to "device names", // The person's own and nearby devices
    )

    /**
     * The details of the run in [lines]. A log whose start says "stored": "as_sent" keeps each step's
     * text exactly as the model got it: shown as it is. An older
     * log kept it before redaction: if its start says "redacted", it's hidden again the same way, with
     * one [Redactor] over the steps in order, so the stand-ins (<PRIVATE_1>) come out as the model saw
     * them. [privateWords] are the person's words today: if they changed since the run, so can that.
     */
    fun details(lines: List<String>, privateWords: List<String>): List<Detail> {
        val records = lines.mapNotNull { l -> l.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } }
        val start = records.firstOrNull { it.optString("type") == "start" }
        val asSent = start?.optString("stored") == AS_SENT
        val redacted = start?.optBoolean("redacted", false) == true
        val redactor = if (redacted && !asSent) Redactor(privateWords) else null
        return records.filter { it.optString("type") == "step" }.map { r ->
            val sent = r.optString("user_text").takeIf { r.has("user_text") && it.isNotBlank() }
            val text = if (sent != null) redactor?.text(sent) ?: sent
                else r.optString("screen").takeIf { r.has("screen") && !r.isNull("screen") && it.isNotBlank() }
            Detail(text, sent != null, r.optString("screenshot").takeIf { SHOT.matches(it) },
                masked = r.optString("screenshot_saved") == "masked", cards = com.matthias.valet.hands.CardRecord.said(r),
                pictureNotSaved = r.optString("screenshot_saved") == "none",
                maskedKinds = r.optJSONObject("masked")?.let { m -> m.keys().asSequence().associateWith { m.optInt(it) } }.orEmpty())
        }
    }

    /** The start record's "stored" when user_text is what the model got (TaskLoop.STORED_AS_SENT). */
    const val AS_SENT = "as_sent"

    /** Only a run's own screenshot, never a path out of sessions/. */
    private val SHOT = Regex("""[\w-]+/screen-\d{3}\.jpg""")

    /**
     * The screenshot at [path] ([Detail.screenshot]) as bytes: from sessions/, or else from a zip of
     * the run (sessions/<id>.zip, or the newest one shared from this phone). Null if it's in neither.
     */
    fun shot(sessions: File, path: String, sharedZips: File? = null): ByteArray? {
        if (!SHOT.matches(path)) return null
        File(sessions, path).takeIf { it.isFile }?.let { return runCatching { it.readBytes() }.getOrNull() }
        val id = path.substringBefore('/')
        val zips = listOfNotNull(File(sessions, "$id.zip"), sharedZips?.let { File(it, "saidia-run-$id.zip") })
        for (z in zips.filter { it.isFile }) {
            runCatching { ZipFile(z).use { zip -> zip.getEntry(path)?.let { e -> return zip.getInputStream(e).use { it.readBytes() } } } }
        }
        return null
    }
}
