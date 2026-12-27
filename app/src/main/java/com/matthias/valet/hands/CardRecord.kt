// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A record of each approval card, kept in the run's own log under its step (a send was approved on the card, and a
 * shared run couldn't show it happened). The service says
 * "Card: {…}" once the card is answered; the loop puts it in the step's "cards"; "See each step"
 * shows "You approved: …".
 *
 * It holds the card's own lines (what the person saw), the answer, when it was shown and
 * answered, and how: a tap, the card's X (the same as Don't), a spoken answer, two unclear ones,
 * or no answer.
 */
object CardRecord {

    const val PREFIX = "Card: "

    enum class By(val word: String) { TAP("tap"), CLOSED("closed"), VOICE("voice"), TIMEOUT("timeout"), UNCLEAR("unclear") }

    /** The service's line for an answered card. [shownAt] and [answeredAt]: wall-clock milliseconds. */
    fun line(q: AskPerson.Question, shownAt: Long, answer: AskPerson.Answer, choice: Int?, answeredAt: Long, by: By,
             zone: ZoneId = ZoneId.systemDefault()): String = PREFIX + JSONObject()
        .put("shown_at", time(shownAt, zone))
        .put("title", q.title)
        .put("detail", q.detail)
        .put("app", q.app ?: JSONObject.NULL)
        .put("answer", when (answer) {
            AskPerson.Answer.Allow -> "allowed"
            AskPerson.Answer.Deny -> "declined"
            AskPerson.Answer.Timeout -> "no answer"
        })
        .apply { choice?.let { q.choices.getOrNull(it) }?.let { put("choice", it) } }
        .put("answered_at", time(answeredAt, zone))
        .put("by", by.word)
        .toString()

    /** The cards in a request's lines, in order. */
    fun from(lines: List<String>): List<JSONObject> = lines.filter { it.startsWith(PREFIX) }
        .mapNotNull { runCatching { JSONObject(it.removePrefix(PREFIX)) }.getOrNull() }

    /** A step's cards as "See each step" says them: "You approved: Send "hi" to Matthias (by voice)". */
    fun said(step: JSONObject): List<String> {
        val cards = step.optJSONArray("cards") ?: return emptyList()
        return (0 until cards.length()).mapNotNull { cards.optJSONObject(it) }.map { c ->
            val title = c.optString("title")
            val choice = c.optString("choice").takeIf { it.isNotEmpty() }?.let { ", $it" } ?: ""
            val how = when (c.optString("by")) { "voice" -> " (by voice)"; "closed" -> " (closed the card)"; else -> "" }
            when (c.optString("answer")) {
                "allowed" -> "You approved: $title$choice$how"
                "declined" -> "You declined: $title$how"
                else -> if (c.optString("by") == "unclear") "No clear answer: $title" else "No answer in time: $title"
            }
        }
    }

    fun array(cards: List<JSONObject>) = JSONArray(cards)

    private fun time(ms: Long, zone: ZoneId) = OffsetDateTime.ofInstant(Instant.ofEpochMilli(ms), zone).truncatedTo(ChronoUnit.SECONDS)
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"))
}
