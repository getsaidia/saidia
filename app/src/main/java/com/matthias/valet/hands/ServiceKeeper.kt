// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager

/**
 * Switches Valet's accessibility service back on after the phone killed it (on Xiaomi,
 * swiping Valet out of recent apps or "clear all" leaves it off, or listed but not running).
 *
 * For development and test phones only: it needs WRITE_SECURE_SETTINGS, which only adb can
 * grant (`adb shell pm grant app.saidia android.permission.WRITE_SECURE_SETTINGS`).
 * Without it this does nothing, and the person switches the service on in Android's
 * settings, which is how it must work for everyone else. Keeping Valet alive on ordinary
 * phones is a separate job.
 */
object ServiceKeeper {

    private const val TAG = "Valet"

    private const val REVIVE_GAP_MS = 5000L
    /** Between switching the service off and on again, so Android sees a change. */
    private const val OFF_ON_GAP_MS = 1500L
    /** The second try's pause, if the first off-and-on didn't bring it back. */
    private const val RETRY_GAP_MS = 3000L
    /** How long after switching it on Valet looks whether Android connected it. */
    private const val CONFIRM_AFTER_MS = 5000L

    
    const val SWITCHING_ON = "Switching Saidia's accessibility service back on…"
    const val DIDNT_COME_BACK =
        "Saidia's accessibility service didn't come back. Switch Saidia off and on in Accessibility settings."

    private var lastRevive = -REVIVE_GAP_MS
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** True while the service is connected. The service runs in the app's process, so the app can see it. */
    @Volatile
    var connected = false

    fun canRevive(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** What [revive] does, from what the setting and Android say. */
    enum class Plan {
        /** Connected, or a reboot's check with the service still listed. */
        NOTHING,
        /** Listed and bound by Android, not connected yet: it's connecting (a fresh process). */
        WAIT,
        /** Not listed: putting it back is enough. */
        ON,
        /** Listed but Android doesn't have it bound: stuck; off, a pause, then on. */
        OFF_ON,
    }

    /**
     * [connected]: this process's service has connected. [listed]: in the accessibility setting.
     * [bound]: Android has it among its bound services. [onlyIfMissing]: after a reboot,
     * Android binds listed services itself a moment later.
     */
    fun plan(connected: Boolean, listed: Boolean, bound: Boolean, onlyIfMissing: Boolean): Plan = when {
        connected -> Plan.NOTHING
        !listed -> Plan.ON
        onlyIfMissing -> Plan.NOTHING
        bound -> Plan.WAIT
        else -> Plan.OFF_ON
    }

    /**
     * Brings the service back if the phone killed it, keeping other accessibility services as
     * they are. Off-and-on needs a pause between: written back to back, Android sees no change
     * and leaves a listed-but-stopped service unbound (Xiaomi tablet).
     * Returns a line for the person when it starts switching, or null if it does nothing;
     * [onFailed] runs if the service still isn't connected after a second try.
     */
    fun revive(context: Context, onlyIfMissing: Boolean = false, onFailed: (() -> Unit)? = null): String? {
        if (connected || !canRevive(context)) return null
        // Connecting takes a moment; don't switch it off and on again meanwhile (the app's
        // resume can fire twice in a row).
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastRevive < REVIVE_GAP_MS) return null
        val app = context.applicationContext
        val me = ComponentName(app, ValetAccessibilityService::class.java)
        val listed = listedServices(app)
        val others = listed.filter { ComponentName.unflattenFromString(it) != me }
        val plan = plan(connected, others.size < listed.size, boundByAndroid(app, me), onlyIfMissing)
        if (plan == Plan.NOTHING || plan == Plan.WAIT) {
            if (plan == Plan.WAIT) com.matthias.valet.Logs.status(TAG, "Accessibility service is connecting: left alone")
            return null
        }
        lastRevive = now
        val on = (others + me.flattenToString()).joinToString(":")
        return try {
            if (plan == Plan.ON) {
                write(app, on)
                com.matthias.valet.Logs.status(TAG, "Accessibility service was off: switched it back on")
                confirm(app, others, on, retried = false, onFailed)
            } else {
                offThenOn(app, others, on, OFF_ON_GAP_MS, retried = false, onFailed)
            }
            SWITCHING_ON
        } catch (e: SecurityException) {
            com.matthias.valet.Logs.warn(TAG, "Couldn't switch the accessibility service back on: ${com.matthias.valet.Logs.why(e)}")
            null
        }
    }

    /** Switches it off now and on after [gapMs], then [confirm]s. Throws if the "off" is refused. */
    private fun offThenOn(app: Context, others: List<String>, on: String, gapMs: Long,
                          retried: Boolean, onFailed: (() -> Unit)?) {
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
        main.postDelayed({
            try {
                write(app, on)
                com.matthias.valet.Logs.status(TAG, "Accessibility service was on but not running: switched it off and, $gapMs ms later, on")
                confirm(app, others, on, retried, onFailed)
            } catch (e: SecurityException) {
                com.matthias.valet.Logs.warn(TAG, "Couldn't switch it back on: ${com.matthias.valet.Logs.why(e)}")
                onFailed?.invoke()
            }
        }, gapMs)
    }

    /** A few seconds after the "on": connected, or one more off-and-on with a longer pause, then [onFailed]. */
    private fun confirm(app: Context, others: List<String>, on: String, retried: Boolean, onFailed: (() -> Unit)?) {
        main.postDelayed({
            when {
                connected -> com.matthias.valet.Logs.status(TAG, "Accessibility service still connected, ${CONFIRM_AFTER_MS / 1000} s after switching it on")
                !retried -> {
                    com.matthias.valet.Logs.warn(TAG, "Accessibility service didn't connect: one more try, with a longer pause")
                    try {
                        offThenOn(app, others, on, RETRY_GAP_MS, retried = true, onFailed)
                    } catch (e: SecurityException) {
                        com.matthias.valet.Logs.warn(TAG, "Couldn't switch it off: ${com.matthias.valet.Logs.why(e)}")
                        onFailed?.invoke()
                    }
                }
                else -> {
                    com.matthias.valet.Logs.warn(TAG, "Accessibility service still not connected after two tries")
                    onFailed?.invoke()
                }
            }
        }, CONFIRM_AFTER_MS)
    }

    private fun write(app: Context, services: String) {
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services)
        Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    private fun listedServices(app: Context): List<String> =
        Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').filter { it.isNotBlank() }

    /** Android's own list: getEnabledAccessibilityServiceList gives the services it has bound, not the setting. */
    private fun boundByAndroid(app: Context, me: ComponentName): Boolean {
        val manager = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { info -> info.resolveInfo?.serviceInfo?.let { ComponentName(it.packageName, it.name) } == me }
    }
}

/** After a reboot: puts the service back if the phone dropped it from the list. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action == android.content.Intent.ACTION_BOOT_COMPLETED) ServiceKeeper.revive(context, onlyIfMissing = true)
    }
}
