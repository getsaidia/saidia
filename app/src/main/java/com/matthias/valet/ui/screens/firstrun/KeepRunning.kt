// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import android.content.Context

/**
 * When to ask about battery: not in the first run, only once it's needed.
 * It's needed when Android has stopped Valet in the background (a Xiaomi's "Clear all" or battery
 * manager does this), or refused the "Saidia is working" notification. Killed,
 * the service gets no onDestroy, and Android may also drop it from the switched-on list, so it
 * can look as if the person switched it off: a service that was connected, wasn't shut down,
 * and isn't connected now was stopped by Android. Until then Home doesn't mention battery.
 */
object KeepRunning {
    private const val PREFS = "valet"
    private const val KEY_NEEDED = "keep_running_needed"
    private const val KEY_SEEN_CONNECTED = "service_seen_connected"
    private const val KEY_SHUT_DOWN = "service_shut_down"

    /** The service connected (it may have been killed since; [serviceShutDown] clears that doubt). */
    fun serviceConnected(context: Context) =
        prefs(context).edit().putBoolean(KEY_SEEN_CONNECTED, true).putBoolean(KEY_SHUT_DOWN, false).apply()

    /** The service was shut down properly: switched off, or unbound; a kill never gets here. */
    fun serviceShutDown(context: Context) = prefs(context).edit().putBoolean(KEY_SHUT_DOWN, true).apply()

    /** Android stopped Valet ([why] for the log): ask about battery from now on, until it's allowed. */
    fun markNeeded(context: Context, why: String) {
        if (needed(context)) return
        // Home's row shows only while battery optimisation still applies to Valet (FirstRunFlow.leftToDo):
        // with it already off there's nothing more to allow (Samsung).
        com.matthias.valet.Logs.status("ValetKeepRunning", "Android stopped Valet ($why): Home asks to keep it running, unless battery optimisation is already off")
        prefs(context).edit().putBoolean(KEY_NEEDED, true).apply()
    }

    fun needed(context: Context): Boolean = prefs(context).getBoolean(KEY_NEEDED, false)

    /** The check a few seconds after Valet comes to the front, once the service had time to connect. */
    fun checkStopped(context: Context, connected: Boolean) {
        val p = prefs(context)
        if (stopped(p.getBoolean(KEY_SEEN_CONNECTED, false), p.getBoolean(KEY_SHUT_DOWN, false), connected)) markNeeded(context, "killed, not shut down")
    }

    /** Connected once, never shut down properly, and not connected now: Android killed it. */
    fun stopped(seenConnected: Boolean, shutDown: Boolean, connected: Boolean): Boolean = seenConnected && !shutDown && !connected

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
