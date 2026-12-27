// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyAppsTest {
    @Test
    fun `banking and payment apps are suggested by their names`() {
        assertTrue(MoneyApps.looksLikeMoney("com.example.mobilebanking", "My Bank"))
        assertTrue(MoneyApps.looksLikeMoney("com.google.android.apps.nbu.paisa.user", "Google Pay"))
        assertTrue(MoneyApps.looksLikeMoney("com.google.android.apps.walletnfcrel", "Wallet"))
        assertTrue(MoneyApps.looksLikeMoney("com.paypal.android.p2pmobile", "PayPal"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "Banco Ejemplo"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "Ma Banque"))
        assertTrue(MoneyApps.looksLikeMoney("com.coinbase.android", "Coinbase"))
        assertTrue(MoneyApps.looksLikeMoney("net.one97.paytm", "Paytm"))
        assertTrue(MoneyApps.looksLikeMoney("com.samsung.android.spay", "Samsung Wallet"))
        assertTrue(MoneyApps.looksLikeMoney("com.squareup.cash", "Cash App"))
        assertTrue(MoneyApps.looksLikeMoney("com.revolut.revolut", "Revolut Banking"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "Bitcoin Wallet"))
        assertTrue(MoneyApps.looksLikeMoney("com.safaricom.mpesa.lifestyle", "M-PESA Money"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "GPay"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "Mobile Money"))
        assertTrue(MoneyApps.looksLikeMoney("com.example.app", "Investing"))
    }

    @Test
    fun `everyday apps are not`() {
        for ((pkg, name) in listOf(
            "com.android.settings" to "Settings",
            "com.android.vending" to "Google Play Store",
            "com.spotify.music" to "Spotify",
            "com.google.android.youtube" to "YouTube",
            "com.example.display" to "Display tuner",
            "com.google.android.apps.photos" to "Photos",
            "com.whatsapp" to "WhatsApp",
            "com.google.android.apps.wallpaper" to "Wallpaper & style",
            "com.android.deskclock" to "Clock",
            // Since a match stops tasks: common apps whose names come close.
            "com.google.android.play.games" to "Google Play Games",
            "com.google.android.gms" to "Google Play services",
            "com.moonactive.coinmaster" to "Coin Master",
            "com.example.detective" to "Criminal Case: Investigation",
            "com.android.chrome" to "Chrome",
            "com.google.android.gm" to "Gmail",
            "com.google.android.apps.maps" to "Maps",
            "com.google.android.apps.messaging" to "Messages",
            "com.google.android.dialer" to "Phone",
            "com.google.android.contacts" to "Contacts",
            "com.google.android.calendar" to "Calendar",
            "com.android.camera" to "Camera",
            "com.google.android.apps.nbu.files" to "Files by Google",
            "com.facebook.katana" to "Facebook",
            "com.instagram.android" to "Instagram",
            "com.zhiliaoapp.musically" to "TikTok",
            "org.telegram.messenger" to "Telegram",
            "com.ubercab" to "Uber",
            "ee.mtakso.client" to "Bolt",
            "com.netflix.mediaclient" to "Netflix",
            "us.zoom.videomeetings" to "Zoom",
            "com.microsoft.teams" to "Teams",
            "com.microsoft.office.outlook" to "Outlook",
            "com.truecaller" to "Truecaller",
            "com.shazam.android" to "Shazam",
            "com.duolingo" to "Duolingo",
            "com.ebay.mobile" to "eBay",
            "com.amazon.mshop.android.shopping" to "Amazon Shopping",
            "com.miui.securitycenter" to "Security",
            "com.miui.player" to "Music",
            "com.android.vending" to "Play Store",
            "com.google.android.apps.youtube.music" to "YouTube Music",
            "com.mxtech.videoplayer.ad" to "MX Player",
            "com.sec.android.app.samsungapps" to "Galaxy Store",
            "com.android.calculator2" to "Calculator",
        )) assertFalse("$name was suggested", MoneyApps.looksLikeMoney(pkg, name))
    }
}
