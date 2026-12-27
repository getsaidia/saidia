// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.os.Build
import android.os.Handler
import android.view.accessibility.AccessibilityWindowInfo

/**
 * The notification shade or Quick Settings, open over everything. An app started while it's
 * open starts behind it: Home, open_quick_settings, then open_app Settings failed 3 of 3 on a
 * Pixel 6 emulator (Android 13) with "Settings didn't come to the front" and the shade still
 * focused. Android's "active" window was still the
 * app below, so the panel is found by the focused window too.
 */
object SystemPanel {

    const val SYSTEM_UI = "com.android.systemui"

    /**
     * What the check needs of a window: whether it's System UI's, a system window, focused or active, and its share of the screen's height.
     * [packageKnown]: its root could be read, so [systemUi] is known; false when Android gave no root.
     */
    data class Win(val systemUi: Boolean, val system: Boolean, val focused: Boolean, val active: Boolean, val heightShare: Float,
                   val packageKnown: Boolean = true) {
        /** For the log: numbers and kinds only, never anything on it. */
        override fun toString() = (if (!packageKnown) "pkg?" else if (systemUi) "sysui" else "other") + "/" + (if (system) "system" else "app") +
            (if (focused) "/focused" else "") + (if (active) "/active" else "") + "/%.2f".format(java.util.Locale.ROOT, heightShare)
    }

    /**
     * Whether a system panel is in front: the active window is System UI's, or a System UI system
     * window covering most of the screen is focused or active (not the status bar, a thin strip).
     */
    fun inFront(windows: List<Win>, activePackage: String?): Boolean =
        activePackage == SYSTEM_UI || windows.any { (it.systemUi || !it.packageKnown) && it.system && (it.focused || it.active) && it.heightShare > 0.5f }

    /** Whether the shade or Quick Settings is open in front now. Never on the lock screen, which is the same window. */
    fun isOpen(service: AccessibilityService): Boolean {
        if (service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return false
        val height = service.resources.displayMetrics.heightPixels.takeIf { it > 0 } ?: return false
        return inFront(windows(service, height), service.rootInActiveWindow?.packageName?.toString())
    }

    private fun windows(service: AccessibilityService, height: Int): List<Win> =
        runCatching { service.windows }.getOrNull().orEmpty().map { w ->
            val box = android.graphics.Rect().also { w.getBoundsInScreen(it) }
            // A Samsung A10s (One UI 3, Android 11) left the shade open after a task, though the
            // screen read just before said "Panel: system": its root may not be readable.
            val pkg = w.root?.packageName?.toString()
            Win(systemUi = pkg == SYSTEM_UI, system = w.type == AccessibilityWindowInfo.TYPE_SYSTEM,
                focused = w.isFocused, active = w.isActive, heightShare = box.height().toFloat() / height, packageKnown = pkg != null)
        }

    /** The windows as [isOpen] sees them, for the log when a panel the task opened wasn't found: kinds and sizes only. */
    fun describe(service: AccessibilityService): String {
        val height = service.resources.displayMetrics.heightPixels.takeIf { it > 0 } ?: return "no display"
        val active = service.rootInActiveWindow?.packageName?.toString()
        return windows(service, height).joinToString(", ") + "; active " + when (active) { null -> "unknown"; SYSTEM_UI -> "sysui"; else -> "an app" }
    }

    /**
     * After a task: closes the panel and waits until it has gone (off the main thread), Back once
     * more halfway if it's still there. "closed", "still open", or null when none was open.
     */
    fun closeAndWait(service: AccessibilityService): String? {
        if (!close(service)) return null
        val started = android.os.SystemClock.uptimeMillis()
        var backed = false
        while (true) {
            Thread.sleep(POLL_MS)
            val waited = android.os.SystemClock.uptimeMillis() - started
            if (!isOpen(service)) return "closed"
            if (waited >= GIVE_UP_MS) return "still open"
            if (!backed && waited >= GIVE_UP_MS / 2) { backed = true; service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        }
    }

    /**
     * Closes it: Android's close-the-shade action (Android 12 and later), else Back. Xiaomi's
     * Control Centre refused the first (it returned false on a Xiaomi tablet), and Back
     * closes it as it would for you. True if it was open and something was sent.
     */
    fun close(service: AccessibilityService): Boolean {
        if (!isOpen(service)) return false
        val dismissed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        return dismissed || service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    /**
     * Closes the panel if it's open, waits until it has gone (checked every [POLL_MS], Back once
     * more halfway if it's still there), then runs [then]: at once when no panel was open.
     */
    fun closeThen(service: AccessibilityService, handler: Handler, then: () -> Unit) {
        if (!close(service)) return then()
        val started = android.os.SystemClock.uptimeMillis()
        var backed = false
        fun check() {
            val waited = android.os.SystemClock.uptimeMillis() - started
            when {
                !isOpen(service) -> { com.matthias.valet.Logs.status("Valet", "System panel closed after $waited ms"); then() }
                waited >= GIVE_UP_MS -> { com.matthias.valet.Logs.status("Valet", "System panel still open after $waited ms; going on"); then() }
                else -> {
                    if (!backed && waited >= GIVE_UP_MS / 2) { backed = true; service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
                    handler.postDelayed(::check, POLL_MS)
                }
            }
        }
        handler.postDelayed(::check, POLL_MS)
    }

    const val POLL_MS = 100L
    const val GIVE_UP_MS = 1500L
}
