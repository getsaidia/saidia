// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Apps that look like banking or payment apps, by their name and package only: Valet never opens
 * them or reads their screens to decide. A task stops in one unless the person allowed it
 * (PrivateScreens.Reason.MoneyApp: "yes, stop automatically in banking apps"), and Blocked apps lists them first
 * (not every bank hides its screens from Valet).
 * Since a match now stops tasks, words that catch everyday apps are kept out (MoneyAppsTest).
 *
 * Android has no finance category on the phone (ApplicationInfo.category stops at productivity),
 * and Play's own category isn't readable from the phone, so this is a word list. Words, not
 * brands: Valet is for any country. A bank whose app name has none of these words isn't
 * suggested, which is why Blocked apps lists every app under the suggestions.
 */
object MoneyApps {
    /** Found anywhere in the name or package: "MyBank", "bancoapp", "walletnfcrel". */
    private val PARTS = listOf("bank", "banco", "banca", "banque", "wallet", "crypto", "financ", "finanz", "coinbase")

    /**
     * Whole words that start with one of these: "Pay", "PayPal", "Payments", "Investing". Not
     * "coin" (the game Coin Master); "invest" but not "investigat" (detective games).
     */
    private val STARTS = listOf("pay", "cash", "money", "loan", "invest", "trading", "broker", "credit")

    /** Words that start like money but aren't: checked before [STARTS]. */
    private val NOT_STARTS = listOf("investigat")

    /** Whole words that end with one of these: "GPay", "Pay"; "Bitcoin", not "coin" alone (Coin Master). */
    private val ENDS = listOf("pay")
    private val ENDS_LONGER = listOf("coin")

    fun looksLikeMoney(pkg: String, name: String): Boolean {
        val all = "$pkg $name".lowercase()
        if (PARTS.any { it in all }) return true
        val words = all.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        return words.any { w -> NOT_STARTS.none { w.startsWith(it) } && STARTS.any { w.startsWith(it) } ||
            ENDS.any { w.endsWith(it) } || ENDS_LONGER.any { w.length > it.length && w.endsWith(it) } }
    }
}
