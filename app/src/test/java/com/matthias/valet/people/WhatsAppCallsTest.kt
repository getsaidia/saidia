// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import com.matthias.valet.people.WhatsAppCalls.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which of WhatsApp's call rows for a contact Valet opens: the one for the number, never a guess. */
class WhatsAppCallsTest {

    @Test
    fun `the row for the number, however the number is written`() {
        val rows = listOf(Row(1, "447700900123@s.whatsapp.net"), Row(2, "2348000004567@s.whatsapp.net"))
        assertEquals(2L, WhatsAppCalls.pick(rows, "0800 000 4567")?.id)
        assertEquals(2L, WhatsAppCalls.pick(rows, "+234 800 000 4567")?.id)
        assertEquals(1L, WhatsAppCalls.pick(rows, "+44 7700 900123")?.id)
    }

    @Test
    fun `one row is that contact's, several that don't match are not guessed`() {
        assertEquals(7L, WhatsAppCalls.pick(listOf(Row(7, "2348000004567@s.whatsapp.net")), "0800 000 0000")?.id)
        assertNull(WhatsAppCalls.pick(listOf(Row(1, "447700900123@s.whatsapp.net"), Row(2, "2348000009999@s.whatsapp.net")), "0800 000 0000"))
        assertNull(WhatsAppCalls.pick(emptyList(), "0800 000 4567"))
    }

    @Test
    fun `voice and video are WhatsApp's two row types`() {
        assertEquals("vnd.android.cursor.item/vnd.com.whatsapp.voip.call", WhatsAppCalls.typeFor(video = false))
        assertEquals("vnd.android.cursor.item/vnd.com.whatsapp.video.call", WhatsAppCalls.typeFor(video = true))
    }

    /**
     * T7, part B: which "Message" row a contact with several opens. Made-up
     * numbers. The asked number's row when it has one; the contact's only row when it doesn't (that
     * person's other number); the oldest when two rows are for the same number (two WhatsApps on a
     * dual-apps phone, or a stale row WhatsApp left behind), so the pick is the same every time;
     * nothing when several rows don't match.
     */
    @Test
    fun `T7 B, a contact with several numbers or rows, which Message row opens`() {
        val home = Row(11, "447700900101@s.whatsapp.net")
        val work = Row(12, "447700900202@s.whatsapp.net")
        // Both numbers on WhatsApp: the asked one, whichever row comes first.
        assertEquals(12L, WhatsAppCalls.pick(listOf(home, work), "07700 900202")?.id)
        assertEquals(11L, WhatsAppCalls.pick(listOf(home, work), "+44 7700 900101")?.id)
        // Asked for the number that isn't on WhatsApp, the other is: the chat with the other number.
        assertEquals(11L, WhatsAppCalls.pick(listOf(home), "07700 900202")?.id)
        // Two rows for the same number (a second WhatsApp, or a stale row): the first, oldest by the query's order.
        val again = Row(31, "447700900101@s.whatsapp.net")
        assertEquals(11L, WhatsAppCalls.pick(listOf(home, again), "07700 900101")?.id)
        assertEquals("2 rows, 2 for the number (0 under the linked name, 0 sync accounts)", WhatsAppCalls.counts(listOf(home, again), "07700 900101"))
        // A row WhatsApp writes without the number (an id that isn't digits of it): only used when it's the only row.
        val hidden = Row(41, "184467440737095@lid")
        assertEquals(41L, WhatsAppCalls.pick(listOf(hidden), "07700 900101")?.id)
        assertEquals(11L, WhatsAppCalls.pick(listOf(hidden, home), "07700 900101")?.id)
        assertNull(WhatsAppCalls.pick(listOf(hidden, work), "07700 900101"))
        assertEquals("1 row, 0 for the number (0 under the linked name, 0 sync accounts)", WhatsAppCalls.counts(listOf(hidden), "07700 900101"))
    }

    /**
     * T7 across two contacts: the same number saved as two contacts gives a row
     * under each. The one under the name linked in People comes first; without a linked match, the
     * oldest. Made-up numbers and ids.
     */
    @Test
    fun `T7, one number saved as two contacts, the linked one's row first`() {
        val first = Row(11, "447700900101@s.whatsapp.net", contact = 100, account = "a")
        val second = Row(21, "447700900101@s.whatsapp.net", contact = 200, account = "b")
        assertEquals(21L, WhatsAppCalls.pick(listOf(first, second), "07700 900101", preferred = setOf(200L))?.id)
        assertEquals(11L, WhatsAppCalls.pick(listOf(first, second), "07700 900101", preferred = setOf(100L))?.id)
        assertEquals(11L, WhatsAppCalls.pick(listOf(first, second), "07700 900101")?.id) // no linked match: the oldest
        // No row for the number: the linked contact's only row before guessing between two.
        val other = Row(31, "447700900909@s.whatsapp.net", contact = 200)
        val stranger = Row(41, "447700900808@s.whatsapp.net", contact = 100)
        assertEquals(31L, WhatsAppCalls.pick(listOf(stranger, other), "07700 900101", preferred = setOf(200L))?.id)
        assertNull(WhatsAppCalls.pick(listOf(stranger, other), "07700 900101"))
        assertEquals("2 rows, 2 for the number (1 under the linked name, 2 sync accounts)",
            WhatsAppCalls.counts(listOf(first, second), "07700 900101", setOf(200L)))
    }
}
