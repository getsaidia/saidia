// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.people

/**
 * A permission a task needs and Valet doesn't have yet: asked in place with Android's own
 * dialog, with [reason] above it, and on Allow the same task carries on.
 * Never "go to Saidia's settings". Wording: drafts.
 */
enum class NeededAccess(val reason: String, val refused: String) {
    Contacts(
        reason = "To find who you mean in your contacts, Saidia needs access to them.",
        refused = "Saidia can't look in your contacts without your OK, so nothing was done.",
    ),
}
