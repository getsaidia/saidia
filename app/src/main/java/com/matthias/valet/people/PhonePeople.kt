// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.PhoneLookup
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale

/**
 * [People] on the phone: the links in Valet's private preferences, and the phone's contacts
 * read with READ_CONTACTS. Everything stays on the phone: contacts are only searched for the
 * name the person gave, and only the chosen contact's name and number are kept.
 */
class PhonePeople(context: Context) : People {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override val links = ContactLinks(object : ContactLinks.Storage {
        override fun read(): String? = prefs.getString(KEY_LINKS, null)
        override fun write(json: String) { prefs.edit().putString(KEY_LINKS, json).apply() }
    })

    /**
     * The links as stored, for the debug hook's test link only (TestTasks: the ten-task check backs
     * up the person's own links inside the app, links a test contact, and puts them back exactly).
     */
    var storedLinks: String?
        get() = prefs.getString(KEY_LINKS, null)
        set(value) { prefs.edit().apply { if (value == null) remove(KEY_LINKS) else putString(KEY_LINKS, value) }.commit() }

    override val mayReadContacts get() = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** The phone's own contact search (by the start of any word of the name), one entry per number. */
    override fun search(name: String): List<Contact> {
        if (!mayReadContacts) throw NoContactsAccess()
        if (name.isBlank()) return emptyList()
        val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(name.trim()))
        val columns = arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL)
        val out = mutableListOf<Contact>()
        app.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext() && out.size < MAX_ROWS) {
                val shown = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                val label = Phone.getTypeLabel(app.resources, c.getInt(2), c.getString(3)).toString()
                out.add(Contact(shown, number, label))
            }
        }
        return out
    }

    override val tidyMessages: Boolean get() = prefs.getBoolean(KEY_TIDY, true)

    fun setTidyMessages(on: Boolean) { prefs.edit().putBoolean(KEY_TIDY, on).apply() }

    /**
     * WhatsApp's call row for [contact]: the contact found by its number (the phone's own
     * lookup), then WhatsApp's voice or video row for that contact ([WhatsAppCalls.pick]).
     */
    override fun whatsAppCall(contact: Contact, video: Boolean): WhatsAppCalls.Check {
        val installed = try {
            app.packageManager.getPackageInfo(WhatsAppCalls.PACKAGE, 0); true
        } catch (e: PackageManager.NameNotFoundException) { false }
        if (!installed) return WhatsAppCalls.Check.NotInstalled
        if (!mayReadContacts) return WhatsAppCalls.Check.NoContactsAccess
        return whatsAppRow(contact, WhatsAppCalls.typeFor(video))?.let { WhatsAppCalls.Check.Ready(it) } ?: WhatsAppCalls.Check.NotOnWhatsApp
    }

    override fun whatsAppChatRow(contact: Contact): Long? {
        if (!mayReadContacts) return null
        try { app.packageManager.getPackageInfo(WhatsAppCalls.PACKAGE, 0) } catch (e: PackageManager.NameNotFoundException) { return null }
        return try { whatsAppRow(contact, WhatsAppCalls.CHAT_TYPE) } catch (e: SecurityException) { null }
    }

    /** One of WhatsApp's own rows of [type] for [contact]'s number, by [WhatsAppCalls.pick]; null when there's none. */
    private fun whatsAppRow(contact: Contact, type: String): Long? {
        val ids = mutableSetOf<Long>()
        // The contacts saved under the linked name, of those with this number (T7: one number saved twice).
        val named = mutableSetOf<Long>()
        val lookup = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(contact.number.trim()))
        app.contentResolver.query(lookup, arrayOf(PhoneLookup._ID, PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                ids.add(c.getLong(0))
                if (c.getString(1)?.trim().equals(contact.name.trim(), ignoreCase = true)) named.add(c.getLong(0))
            }
        }
        if (ids.isEmpty()) return null
        val rows = mutableListOf<WhatsAppCalls.Row>()
        app.contentResolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.DATA1, Data.CONTACT_ID, Data.RAW_CONTACT_ID),
            // Oldest first, so the same row is picked every time (the provider's own order isn't fixed).
            "${Data.MIMETYPE} = ? AND ${Data.CONTACT_ID} IN (${ids.joinToString(",")})", arrayOf(type), "${Data._ID} ASC")?.use { c ->
            while (c.moveToNext()) rows.add(WhatsAppCalls.Row(c.getLong(0), c.getString(1), c.getLong(2), accountOf(c.getLong(3))))
        }
        com.matthias.valet.Logs.status("Valet", "WhatsApp ${if (type == WhatsAppCalls.CHAT_TYPE) "chat" else "call"} rows: " +
            "${ids.size} contact${if (ids.size == 1) "" else "s"}, ${WhatsAppCalls.counts(rows, contact.number, named)}")
        return WhatsAppCalls.pick(rows, contact.number, named)?.id
    }

    /** A raw contact's sync account, "type/name", for counting how many there are (never logged as such). */
    private fun accountOf(raw: Long): String? = try {
        app.contentResolver.query(android.content.ContentUris.withAppendedId(android.provider.ContactsContract.RawContacts.CONTENT_URI, raw),
            arrayOf(android.provider.ContactsContract.RawContacts.ACCOUNT_TYPE, android.provider.ContactsContract.RawContacts.ACCOUNT_NAME,
                android.provider.ContactsContract.RawContacts.DATA_SET), null, null, null)
            ?.use { c -> if (c.moveToFirst()) "${c.getString(0)}/${c.getString(1)}/${c.getString(2)}" else null }
    } catch (e: SecurityException) { null }

    override fun whatsAppSetUp(): Boolean? {
        if (!mayReadContacts) return null
        try {
            app.packageManager.getPackageInfo(WhatsAppCalls.PACKAGE, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return null // not installed: said as that, later
        }
        return app.contentResolver.query(android.provider.ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(android.provider.ContactsContract.RawContacts._ID),
            "${android.provider.ContactsContract.RawContacts.ACCOUNT_TYPE} = ?", arrayOf(WhatsAppCalls.PACKAGE), null)
            ?.use { it.count > 0 }
    }

    private val sims by lazy { PhoneSims(app) }

    override fun phoneLine(): PhoneCalls.Line = sims.line()

    override fun callingSims(): PhoneCalls.SimPlan = PhoneCalls.plan(sims.sims(), sims.phoneDefault(), sims.mayCall)

    override fun international(number: String): String? = Numbers.international(number, country()) { n, iso ->
        PhoneNumberUtils.formatNumberToE164(n, iso)
    }

    /** The phone's country: its SIM's, else its network's, else its language setting's ("NG"). */
    private fun country(): String? {
        val t = app.getSystemService(TelephonyManager::class.java)
        return listOf(t?.simCountryIso, t?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrBlank() }?.uppercase()
    }

    companion object {
        const val PREFS = "people"
        private const val KEY_LINKS = "links"
        private const val KEY_TIDY = "tidy_messages"
        /**
         * The most rows one search reads: one per phone number, so a common first name runs past a
         * small cap. At 50, 34 contacts with the same first name came back as 26, the two with the
         * word the person then typed among those left out, so the answer matched no one listed (Xiaomi tablet, 2, 170 contacts). Short rows: a thousand is quick.
         */
        private const val MAX_ROWS = 1000
    }
}

/** Phone numbers in the full international form WhatsApp's link needs: digits only, country code first. */
object Numbers {
    /**
     * "+234 800 000 4567" and "00234…" → "2348000004567"; a local "0800 000 4567" goes through
     * [toE164] with the phone's [country]. Null when it can't be made international.
     */
    fun international(number: String, country: String?, toE164: (String, String) -> String?): String? {
        // "+44 (0)20 …": the (0) is dialled only from inside the country, never after its code.
        val t = number.trim().replace(Regex("\\(\\s*0\\s*\\)"), "")
        val digits = t.filter { it.isDigit() }
        val intl = when {
            t.startsWith("+") || digits.startsWith("00") -> {
                val bare = if (t.startsWith("+")) digits else digits.removePrefix("00")
                // Android's own parser, for a trunk 0 kept after the country code ("+234 0800 …"),
                // which WhatsApp's link can't use; as stored when it can't tell (any country, no list here).
                toE164("+$bare", country ?: "ZZ")?.filter { it.isDigit() }?.takeIf { it.length in 8..15 } ?: bare
            }
            country != null -> toE164(t, country)?.filter { it.isDigit() }
            else -> null
        }
        return intl?.takeIf { it.length in 8..15 }
    }
}
