// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

/**
 * Starting a WhatsApp voice or video call to one contact from Valet ("call mum on WhatsApp").
 *
 * WhatsApp keeps rows of its own in the phone's contacts, once it has synced them: for each of
 * a contact's numbers on WhatsApp, a "Voice call" and a "Video call" row (the ones the Contacts
 * app shows and opens). Opening that row (ACTION_VIEW on content://com.android.contacts/data/<id>,
 * with the row's type, in WhatsApp) starts the call in WhatsApp. There's no official document;
 * this is what the Contacts app does, and what Tasker's "Contact Via App" and older developer
 * posts use (a 2019 blog by E. Yurtesen, Stack Overflow 52875921, B4X 2021). Reading the rows
 * needs Contacts (READ_CONTACTS).
 *
 * Everything is checked before the person is asked, so the card is never shown for a call
 * that can't start, and nothing ever falls back to a phone call.
 */
object WhatsAppCalls {

    const val PACKAGE = "com.whatsapp"
    const val VOICE_TYPE = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    const val VIDEO_TYPE = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"

    fun typeFor(video: Boolean) = if (video) VIDEO_TYPE else VOICE_TYPE

    /**
     * WhatsApp's "Message" row for a number, beside the call rows: opening it opens the chat with
     * that contact in WhatsApp, a first chat too, with no number to format. The chat link with a
     * local number sent WhatsApp to its contact picker instead (Xiaomi tablet).
     */
    const val CHAT_TYPE = "vnd.android.cursor.item/vnd.com.whatsapp.profile"

    /** Whether a WhatsApp call can start, before asking. */
    sealed class Check {
        /** WhatsApp's call row for the contact: its id in the phone's contacts data. */
        data class Ready(val row: Long) : Check()
        data object NotInstalled : Check()
        data object NoContactsAccess : Check()
        /** No call row for the contact: not on WhatsApp, or WhatsApp hasn't synced its contacts. */
        data object NotOnWhatsApp : Check()
    }

    /** One of WhatsApp's call rows for a contact: [id], and its DATA1, WhatsApp's id for the number ("2348000004567@s.whatsapp.net"). */
    data class Row(val id: Long, val data: String?,
                   /** The phone contact it belongs to ([android.provider.ContactsContract.Data.CONTACT_ID]); 0 when unknown. */
                   val contact: Long = 0,
                   /** Its raw contact's sync account, as "type/name" (never shown or logged; only counted), or null. */
                   val account: String? = null)

    /**
     * The row for [number] among one contact's call [rows]: the one whose digits end like the
     * number's (so "0800 000 4567" finds "2348000004567@…"), else the only row. Null when there
     * are none, or several and none is that number: Valet doesn't guess which to call.
     */
    fun pick(rows: List<Row>, number: String, preferred: Set<Long> = emptySet()): Row? {
        val tail = number.filter { it.isDigit() }.takeLast(MATCH_DIGITS)
        if (tail.length >= MIN_DIGITS) {
            val forNumber = rows.filter { matches(it, tail) }
            // T7: the same number saved as two contacts gives a row under each; the one the person
            // linked in People (by its name) first, so the chat is the one they chose.
            (forNumber.firstOrNull { it.contact in preferred } ?: forNumber.firstOrNull())?.let { return it }
        }
        return rows.filter { it.contact in preferred }.singleOrNull() ?: rows.singleOrNull()
    }

    /**
     * For the log (counts only, never a number): how many rows the contact has and how many are for
     * [number]. T7: more than one for the number means two WhatsApps (a
     * phone's dual apps) or a stale row, and [pick] takes the oldest.
     */
    fun counts(rows: List<Row>, number: String, preferred: Set<Long> = emptySet()): String {
        val tail = number.filter { it.isDigit() }.takeLast(MATCH_DIGITS)
        val forNumber = if (tail.length >= MIN_DIGITS) rows.filter { matches(it, tail) } else emptyList()
        return "${rows.size} row${if (rows.size == 1) "" else "s"}, ${forNumber.size} for the number" +
            " (${forNumber.count { it.contact in preferred }} under the linked name, " +
            "${forNumber.mapNotNull { it.account }.distinct().size} sync account${if (forNumber.mapNotNull { it.account }.distinct().size == 1) "" else "s"})"
    }

    private fun matches(row: Row, tail: String) = row.data.orEmpty().substringBefore('@').filter { c -> c.isDigit() }.endsWith(tail)

    private const val MATCH_DIGITS = 8
    private const val MIN_DIGITS = 6
}
