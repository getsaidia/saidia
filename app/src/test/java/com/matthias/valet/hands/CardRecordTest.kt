// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class CardRecordTest {

    private val lagos = ZoneId.of("Africa/Lagos")
    private val q = AskPerson.Question("send this message", "it sends something", "Claude", verb = "Send")

    @Test
    fun `an answered card is recorded with its lines, the answer, the times and how`() {
        val line = CardRecord.line(q, 1_798_302_000_000, AskPerson.Answer.Allow, null, 1_798_302_004_000, CardRecord.By.VOICE, lagos)
        val c = CardRecord.from(listOf(">>> tap [24] -> ok", line, "Script finished")).single()
        assertEquals("Saidia wants to send this message", c.getString("title"))
        assertEquals("In Claude \u00b7 It sends something", c.getString("detail"))
        assertEquals("Claude", c.getString("app"))
        assertEquals("allowed", c.getString("answer"))
        assertEquals("voice", c.getString("by"))
        assertEquals("2026-12-26T17:20:00+01:00", c.getString("shown_at"))
        assertEquals("2026-12-26T17:20:04+01:00", c.getString("answered_at"))
    }

    @Test
    fun `See each step says each card in words`() {
        fun card(answer: AskPerson.Answer, by: CardRecord.By) = CardRecord.from(listOf(CardRecord.line(q, 0, answer, null, 1000, by, lagos))).single()
        val step = JSONObject().put("type", "step").put("cards", JSONArray(listOf(
            card(AskPerson.Answer.Allow, CardRecord.By.TAP), card(AskPerson.Answer.Allow, CardRecord.By.VOICE),
            card(AskPerson.Answer.Deny, CardRecord.By.CLOSED), card(AskPerson.Answer.Timeout, CardRecord.By.TIMEOUT))))
        assertEquals(listOf(
            "You approved: Saidia wants to send this message",
            "You approved: Saidia wants to send this message (by voice)",
            "You declined: Saidia wants to send this message (closed the card)",
            "No answer in time: Saidia wants to send this message"), CardRecord.said(step))
        val unclear = JSONObject().put("cards", JSONArray(listOf(card(AskPerson.Answer.Timeout, CardRecord.By.UNCLEAR))))
        assertEquals(listOf("No clear answer: Saidia wants to send this message"), CardRecord.said(unclear))
        assertEquals(emptyList<String>(), CardRecord.said(JSONObject().put("type", "step")))
    }
}
