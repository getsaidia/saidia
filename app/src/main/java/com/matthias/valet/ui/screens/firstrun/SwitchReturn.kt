// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.matthias.valet.MainActivity

/**
 * The trip to Android's Accessibility settings and back. On a Samsung A10s, Valet's switch went on
 * and the person was left in Settings: Back walked through Settings' own history, because the page
 * had joined Settings' task, and only Valet's icon brought it back.
 * So Settings opens in a fresh task of its own, and Valet comes back by itself when its service
 * connects while it waits for that switch (an accessibility service may start an activity).
 */
object SwitchReturn {

    private const val PREFS = "valet"
    private const val KEY_UNTIL = "switch_wait_until" // kept in prefs: the phone may stop Valet's process meanwhile
    private const val WAIT_MS = 10 * 60 * 1000L

    /** Opens Accessibility settings, and waits up to ten minutes for Valet's switch. */
    fun openSettings(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_UNTIL, System.currentTimeMillis() + WAIT_MS).apply()
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    /** From the accessibility service's onServiceConnected: back to Valet, if it was waiting for this. */
    fun serviceConnected(context: Context) {
        KeepRunning.serviceConnected(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!shouldReturn(prefs.getLong(KEY_UNTIL, 0L), System.currentTimeMillis())) return
        prefs.edit().remove(KEY_UNTIL).apply()
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    /** Valet was sent to Settings for its switch, and not too long ago. */
    fun shouldReturn(until: Long, now: Long): Boolean = until > 0 && now <= until
}
