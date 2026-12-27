// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

/**
 * Apps full of other people: messaging, email, phone, contacts, social and gallery apps. In these
 * the saved screenshot blacks out every text that isn't the app's own control, and photos bigger
 * than an icon ([ShotMask]). Three ways in: the list below, the phone's default SMS and Phone apps
 * (a maker's own Messages or Dialer counts even if it isn't listed), and any app Android files as
 * social.
 */
object PeopleApps {

    val LISTED = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.facebook.orca", "com.facebook.katana", "com.facebook.lite", "com.facebook.mlite", "com.instagram.android",
        "com.twitter.android", "com.snapchat.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.viber.voip", "com.discord", "com.Slack", "com.microsoft.teams", "com.linkedin.android", "com.tencent.mm",
        "jp.naver.line.android", "com.skype.raider", "com.truecaller", "com.google.android.gm", "com.microsoft.office.outlook",
        "com.yahoo.mobile.client.android.mail", "com.google.android.apps.messaging", "com.google.android.dialer",
        "com.google.android.contacts", "com.android.mms", "com.android.dialer", "com.android.contacts",
        "com.samsung.android.messaging", "com.samsung.android.dialer", "com.samsung.android.app.contacts",
        "com.android.incallui", "com.miui.contacts", "com.google.android.apps.photos", "com.sec.android.gallery3d",
        "com.miui.gallery", "com.google.android.apps.googlevoice", "com.google.android.apps.tachyon",
    )

    /** Whether [pkg] is one, on this phone. Looked up once per package. */
    fun of(context: Context): (String) -> Boolean {
        val app = context.applicationContext
        val defaults = listOfNotNull(
            runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull(),
            runCatching { app.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage }.getOrNull(),
        ).toSet()
        val seen = HashMap<String, Boolean>()
        return { pkg ->
            seen.getOrPut(pkg) {
                pkg in LISTED || pkg in defaults || (Build.VERSION.SDK_INT >= 26 && runCatching {
                    app.packageManager.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_SOCIAL
                }.getOrDefault(false))
            }
        }
    }

    /** The saved contacts' names, read on the phone only; empty without contacts access. */
    fun contactNames(context: Context): List<String> {
        val app = context.applicationContext
        if (app.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        return runCatching {
            app.contentResolver.query(android.provider.ContactsContract.Contacts.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use { c ->
                buildList { while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let(::add) }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }
}
