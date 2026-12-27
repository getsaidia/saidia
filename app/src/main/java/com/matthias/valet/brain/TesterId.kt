// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

/**
 * An install's Tester ID: the first 16 hex characters of the SHA-256 of its lowercased install
 * token, as the relay's tierOf compares it against TESTER_ACCOUNTS. The
 * person can read it out from Settings › Advanced so the team can list a phone with no cable.
 * Never the token itself: the ID can't be turned back into it.
 */
object TesterId {
    fun of(token: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(token.lowercase().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(LENGTH)

    const val LENGTH = 16

    /** Draft wording. */
    const val CAPTION = "Only needed if the Saidia team asks for it."
}
