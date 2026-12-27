// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.matthias.valet.MainActivity
import com.matthias.valet.R

/**
 * "Saidia is working", with a Stop button, while a task runs. A foreground service: the person always sees
 * that Valet is working their phone and can stop it at once, and phones kill an app with
 * one far less. It goes a little after the last step ([IDLE_MS]), or at Stop.
 *
 * Android only lets it start while Valet may start foreground work (on most phones: battery
 * optimisation off, which the setup screen asks for). If it can't, Valet works on without
 * it and logs why.
 */
class WorkingNotice : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStop?.invoke()
            finish()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ID, notification(this, intent?.getStringExtra(EXTRA_DOING)), type)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun finish() {
        running = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val TAG = "Valet"
        private const val ID = 7
        private const val CHANNEL = "working"
        private const val ACTION_STOP = "com.matthias.valet.STOP"
        private const val EXTRA_DOING = "doing"

        /** After the last step, how long the notice stays (the next step usually follows within seconds). */
        const val IDLE_MS = 90_000L

        /** What Stop does: set by the accessibility service while it's connected. */
        @Volatile
        var onStop: (() -> Unit)? = null

        @Volatile
        private var running = false

        /** The notice (with Stop) is up, so the hidden bubble can point at it. */
        val showing get() = running

        /** Shows the notice, or updates its line ([doing]: "Step 3 of 15 · tap [7]"). */
        fun show(context: Context, doing: String?) {
            if (running) {
                context.getSystemService(NotificationManager::class.java).notify(ID, notification(context, doing))
                return
            }
            try {
                val intent = Intent(context, WorkingNotice::class.java).putExtra(EXTRA_DOING, doing)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                running = true
            } catch (e: Exception) { // Android 12+: ForegroundServiceStartNotAllowedException; others: SecurityException
                com.matthias.valet.Logs.status(TAG, "Couldn't show the working notice: ${com.matthias.valet.Logs.why(e)}")
                com.matthias.valet.ui.screens.firstrun.KeepRunning.markNeeded(context, "working notice refused")
            }
        }

        fun hide(context: Context) {
            if (!running) return
            running = false
            context.stopService(Intent(context, WorkingNotice::class.java))
        }

        private fun notification(context: Context, doing: String?): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Saidia is working", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown while Saidia works your phone, with a Stop button"
                    },
                )
            }
            val stop = PendingIntent.getService(
                context, 1, Intent(context, WorkingNotice::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                context, 2, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_hand)
                .setContentTitle("Saidia is working")
                .setContentText(doing ?: "Working your phone for you")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(R.drawable.ic_stop, "Stop", stop)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}
