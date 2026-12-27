// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * WhatsApp's own screens that mean a message can't be sent yet, recognised by code from the
 * screen text, never by the model. On a tablet where WhatsApp was never set up, its chat link
 * opens "Welcome to WhatsApp · Agree and continue" (seen on the test tablet),
 * and send_message could only say it found no chat.
 */
object WhatsAppScreens {
    /**
     * WhatsApp's chat window came to the front ("com.whatsapp.Conversation"): after opening a chat,
     * that's what was asked, so the read needn't wait for the screen to go quiet. On
     * a Xiaomi tablet the two-pane layout changed 55 times in 3.6 s and the read waited for the cap.
     * The picker and Home come first sometimes; they don't count.
     */
    fun isChatWindow(pkg: String?, className: String?): Boolean =
        pkg == "com.whatsapp" && className?.substringAfterLast('.') == "Conversation"


    /** Welcome, terms, phone number, verification, backup restore and profile set-up: all before WhatsApp works. */
    private val SET_UP = Regex(
        "(?i)welcome to whatsapp|agree and continue|enter your phone number|verify your (phone )?number|" +
            "verifying your number|enter the 6-digit code|restore (your )?(chat )?backup|profile info|link (this|a) device|" +
            "use whatsapp on this (tablet|device)|register (this|a) (phone|device)")

    /** Whether [screen] (Valet's text, its first line "App: …") is WhatsApp before it's set up or signed in. */
    fun notSetUp(screen: String): Boolean {
        val app = ReadBack.appOf(screen) ?: return false
        return app.contains("WhatsApp", ignoreCase = true) && SET_UP.containsMatchIn(screen.substringAfter('\n', ""))
    }
}
