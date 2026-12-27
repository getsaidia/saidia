// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.Manifest

/**
 * After a second Deny, Android 11+ never shows the permission box again ("don't ask again"):
 * asking returns denied at once, and a task ended in 1.1 s with "can't look in your contacts
 * without your OK" (Xiaomi tablet). Then, and only then, the person is sent to
 * Saidia's settings page to turn it on themselves; Saidia never touches the
 * switch for them. Kept free of Android so the rule can be tested.
 */
object PermissionBlock {

    /**
     * Whether Android refused without asking. [rationale]: Android's shouldShowRequestPermissionRationale,
     * false both before the first ask and once blocked, so it never decides alone. [boxShown]:
     * whether Android's box took the screen this time (null if that couldn't be seen); a Deny the
     * person just tapped in the box is theirs, so it's a refusal, not "blocked". When the box can't
     * be seen either way, Saidia's own record of an earlier Deny ([deniedBefore]) decides. Never from timing.
     */
    fun blocked(granted: Boolean, rationale: Boolean, deniedBefore: Boolean, boxShown: Boolean?): Boolean =
        !granted && !rationale && (boxShown == false || (boxShown == null && deniedBefore))

    /** The permission's name in Android's settings: "Contacts", "Phone". */
    fun settingName(permissions: Array<String>): String = when (permissions.firstOrNull()) {
        Manifest.permission.READ_CONTACTS -> "Contacts"
        Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE -> "Phone"
        else -> "the permission"
    }

    /** Said and shown when it's blocked. Draft wording. */
    fun line(permissions: Array<String>): String =
        "Android won't show the permission box again. Turn on ${settingName(permissions)} in Saidia's settings."

    /** What the person may say to the card: true to open settings, false to cancel, null if neither. */
    fun spoken(text: String?): Boolean? {
        val t = text?.lowercase()?.trim() ?: return null
        return when {
            Regex("""\b(cancel|no|stop|never mind|don't)\b""").containsMatchIn(t) -> false
            Regex("""\b(settings?|open|yes|ok|okay|sure)\b""").containsMatchIn(t) -> true
            else -> null
        }
    }

    const val OPEN = "Open settings"
    const val CANCEL = "Cancel"
}
