// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

/**
 * The first run's steps in Android's settings, each a short instruction with its verb, in the
 * phone's own names (on a Xiaomi tablet: "Downloaded apps, Saidia, OK" said too little). [heading]: where this phone
 * lists Saidia in Accessibility
 * ([com.matthias.valet.hands.PhoneSetup.accessibilityHeading]); null when the maker isn't known.
 * Draft wording.
 */
object AccessSteps {
    /** One line above the steps: why Saidia asks for this. */
    const val WHY = "This lets Saidia see the screen and tap for you. It\u2019s the one permission it can\u2019t work without."

    /**
     * To Saidia's entry from the Accessibility page. On a Samsung the list is a row to tap ("Installed
     * apps", "Installed services"); on Pixel-style phones "Downloaded apps" is only a heading with
     * Saidia right under it, nothing to tap (seen on an Android 15 emulator). Where the
     * phone isn't known, one sentence that is right either way. [greyed]: the entry is blocked.
     */
    private fun toSaidia(heading: String?, greyed: Boolean = false): List<String> {
        val tail = if (greyed) " It looks greyed out; tap it anyway." else ""
        return when {
            heading == null -> listOf("Find \u201cSaidia\u201d, under \u201cDownloaded apps\u201d or \u201cInstalled apps\u201d, and tap it.$tail")
            isRow(heading) -> listOf("Tap \u201c$heading\u201d.", "Tap \u201cSaidia\u201d.$tail")
            else -> listOf("Under \u201c$heading\u201d, tap \u201cSaidia\u201d.$tail")
        }
    }

    /** Samsung's names are rows; the "Downloaded …" ones are headings. */
    internal fun isRow(heading: String) = heading.startsWith("Installed")

    /** Turning Saidia on, from Android's Accessibility page; [switchRow] says which row is the switch. */
    fun turnOn(heading: String?) = toSaidia(heading) + listOf("Turn on \u201cUse Saidia\u201d, the switch at the top.", "Android asks if you\u2019re sure. Tap \u201cAllow\u201d.")
    fun switchRow(heading: String?) = toSaidia(heading).size

    /** A direct download, part 1: letting Android show its block once. */
    fun seeBlock(heading: String?) = toSaidia(heading, greyed = true) + "Android shows a warning. Tap \u201cOK\u201d to close it, then come back here."

    /** A direct download, part 2: App info's menu. */
    val ALLOW = listOf("Tap \u22ee at the top right.", "Tap \u201cAllow restricted settings\u201d.",
        "If the phone asks, enter your PIN or use your fingerprint. Then come back here.")
}
