// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import com.matthias.valet.R

/**
 * The cloud agreement (clear agreement before any screen text goes to the cloud), shown by the first run after "Sign
 * in for cloud" and by the Brain screen
 * before a cloud brain is first picked. Only what the code does today: ScreenshotRule sends a
 * picture when the text isn't enough, Redactor removes these patterns from the text (pictures
 * aren't cleaned), and the relay passes it on to Google's Gemini.
 */
object CloudAgreement {
    const val TITLE = "Saidia Cloud"

    val POINTS: List<Pair<Int, String>> = listOf(
        R.drawable.ic_cloud to "The text on your screen goes to Saidia's server and Google's Gemini to decide each next step, " +
            "and a picture of the screen when the text isn't enough.",
        R.drawable.ic_close to "Before text leaves your phone, Saidia removes phone numbers, email addresses, links and long numbers " +
            "such as card and account numbers. Pictures of the screen aren't cleaned this way.",
        // Approved wording, for when Saidia Cloud is on Google's paid service: that service's terms.
        R.drawable.ic_shield to "Saidia Cloud is free during this preview. It uses Google\u2019s paid service: Google doesn\u2019t use what\u2019s sent " +
            "to improve its products, and keeps it for a limited time to check for misuse.",
        R.drawable.ic_hand to "You can turn this off at any time in Settings, under Brain.",
    )

    /** The first run only, in a build without sign-in ([FirstRunFlow.SIGN_IN_READY]). */
    const val NO_SIGN_IN_YET = "Signing in isn't built yet. While Saidia is being tested, Saidia Cloud works without an account."

    const val AGREE = "I agree"
    const val PHONE_INSTEAD = "Use on this phone instead"

    /** The dialog's one text, for the Brain screen. */
    val DIALOG_TEXT: String get() = POINTS.joinToString("\n\n") { it.second }
}
