// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import com.matthias.valet.hands.PrivateScreens

/**
 * The person's own blocked apps, by package (Settings > Blocked apps): Valet stops a task when
 * one comes to the front. The built-in password managers
 * ([PrivateScreens.BUILT_IN]) are blocked whatever this list says. Kept on this phone only.
 */
class BlockedApps(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The packages the person blocked. */
    fun packages(): Set<String> = prefs.getStringSet(KEY, null)?.toSet().orEmpty()

    fun set(pkg: String, blocked: Boolean) {
        prefs.edit().putStringSet(KEY, PrivateScreens.toggled(packages(), pkg, blocked)).apply()
    }

    /**
     * Apps that look like banking ([com.matthias.valet.hands.MoneyApps]) but that the person
     * allowed: a task doesn't stop in them by itself.
     */
    fun allowed(): Set<String> = prefs.getStringSet(KEY_ALLOWED, null)?.toSet().orEmpty()

    /**
     * A switch on Blocked apps: whether a task stops in [pkg]. For a banking app ([money]) off
     * means allowed, and on means stopped by itself again; for any other app, the person's list.
     */
    fun setStops(pkg: String, money: Boolean, stops: Boolean) {
        if (!money) return set(pkg, stops)
        val allowed = PrivateScreens.toggled(allowed(), pkg, !stops)
        val yours = if (stops) packages() else packages() - pkg
        prefs.edit().putStringSet(KEY_ALLOWED, allowed).putStringSet(KEY, yours).apply()
    }

    /**
     * Home's one-time banking row ("Your bank apps are off limits to Saidia") was answered: opened or dismissed
     * (shown once after the first run, Settings keeps a row for it).
     */
    var bankingSuggested: Boolean
        get() = prefs.getBoolean(KEY_BANKING, false)
        set(value) { prefs.edit().putBoolean(KEY_BANKING, value).apply() }

    private companion object {
        const val PREFS = "blocked_apps"
        const val KEY = "packages"
        const val KEY_BANKING = "banking_suggested"
        const val KEY_ALLOWED = "allowed_money_apps"
    }
}
