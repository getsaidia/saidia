// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import android.content.Context
import java.time.LocalDate

/**
 * "I'm 18 or older": a tick the person must give before using Saidia (exactly those words, Continue stays off until
 * it's ticked, asked once, and once of an install that was set up before it existed). The date it was given is kept
 * on the phone only.
 */
object AgeCheck {
    /** The tick's words, approved as written. */
    const val LINE = "I\u2019m 18 or older"

    /** The one-time screen's title for an install set up before the tick existed. Draft. */
    const val CONFIRM_TITLE = "Before you go on"

    private const val PREFS = "valet"
    /** When the tick was given, as an ISO date ("2026-12-27"); absent until then. */
    const val KEY = "age_confirmed_on"

    /** Whether the tick is still to be given, from what's saved under [KEY]. */
    fun due(saved: String?): Boolean = saved.isNullOrBlank()

    fun due(context: Context): Boolean = due(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    /** The tick was given today: saved with the date, so it isn't asked again. */
    fun confirm(context: Context, today: LocalDate = LocalDate.now()) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, today.toString()).apply()
    }
}
