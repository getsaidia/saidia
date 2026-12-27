// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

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
 * Lets Valet hear the person while another app is in front, during a spoken task and its
 * conversation: a foreground service of the microphone type. Android lets an app use the mic
 * from the background only through one, and only if it was started while the app was on
 * screen (Android 11+, on 14+ it fails at once otherwise, research). So it starts
 * when the person taps Valet's mic ([start], from MainActivity), and ends with the
 * conversation ([stop]). It doesn't record anything itself: [VoiceTurns] opens the
 * recogniser only for a turn, and Android's green mic dot shows each one.
 *
 * Its notification says Valet may listen between turns, with End conversation.
 */
class VoiceSession : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            VoiceTurns.endConversation(this, say = false)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_WAKE_OFF) {
            WakeWord.setEnabled(this, false)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_END_TAKE) { // test build only
            WakeWord.take?.stop()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, ID, notification(this), type)
            running = true // only now: Android took it as a microphone service
            com.matthias.valet.Logs.status(TAG, "voice session on")
            WakeWord.attach(this) // "Hey Felix", if its switch is on
        } catch (e: Exception) { // started from the background after all, or no mic permission
            com.matthias.valet.Logs.status(TAG, "Couldn't start the voice session: ${com.matthias.valet.Logs.why(e)}")
            running = false
            stopSelf()
        } finally {
            starting = false
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        WakeWord.detach()
        running = false
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Valet"
        private const val ID = 9
        internal const val CHANNEL = "voice_session"
        private const val ACTION_END = "com.matthias.valet.END_CONVERSATION"
        private const val ACTION_END_TAKE = "com.matthias.valet.END_TEST_TAKE"
        private const val ACTION_WAKE_OFF = "com.matthias.valet.WAKE_WORD_OFF"
        // "Hey Felix"'s notification wording: one source, WakeWordSetting.
        private const val WAKE_TITLE = WakeWordSetting.NOTICE_TITLE
        private const val WAKE_TURN_OFF = WakeWordSetting.NOTICE_TURN_OFF

        /**
         * The service is up as a microphone service: Valet may open the mic with another app in
         * front. Set once Android has taken it ([onStartCommand]), not when it's asked for: from
         * the background Android may refuse it, and a mic opened then hears nothing (Xiaomi tablet, double tap over YouTube).
         */
        @Volatile var running = false
            private set

        /** Asked for and not yet taken or refused. */
        @Volatile var starting = false
            private set

        /**
         * Starts it: while Valet's own screen is in front (the mic tap), or, for "Hey Felix" after its
         * process ended, from the background. Android may refuse the mic there: a plain start then just
         * ends, where a foreground start that can't follow through crashes the app.
         */
        fun start(context: Context, inFront: Boolean = true) {
            if (running || starting) return
            if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            try {
                val intent = Intent(context, VoiceSession::class.java)
                starting = true
                if (inFront && Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: Exception) {
                starting = false
                com.matthias.valet.Logs.status(TAG, "Couldn't start the voice session: ${com.matthias.valet.Logs.why(e)}")
            }
        }

        const val TASK_TITLE = "Saidia can listen during this task"
        const val TASK_TEXT = "Only when you double-tap the bubble or answer its question"

        /** The notification again, for a conversation that began while the session was up for a task. */
        fun refresh(context: Context) {
            if (!running) return
            runCatching { context.getSystemService(NotificationManager::class.java).notify(ID, notification(context)) }
        }

        fun stop(context: Context) {
            if (!running && !starting) return
            // "Hey Felix" is on: the session stays, listening for it, with its own notification.
            if (WakeWord.enabled(context) || WakeWord.take != null) { refresh(context); return }
            running = false
            starting = false
            context.stopService(Intent(context, VoiceSession::class.java))
        }

        /** Why "Hey Felix" waits, for the notification; null while it listens. */
        private fun wakePause(s: WakeWord.State): String? = WakeWordSetting.noticeText(s)

        private fun notification(context: Context): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Saidia's conversation", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "While you talk to Saidia: it may listen for your answer between turns"
                    },
                )
            }
            val end = PendingIntent.getService(context, 4, Intent(context, VoiceSession::class.java).setAction(ACTION_END),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val open = PendingIntent.getActivity(context, 5, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val talking = VoiceTurns.active
            val waking = !talking && !com.matthias.valet.brain.Tasks.running && WakeWord.enabled(context)
            val b = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                // During a task the session only holds the mic's right, for a double tap or a question
                // ("keep the voice session on for the whole task").
                .setContentTitle(if (talking) "Talking to Saidia" else if (waking) WAKE_TITLE else TASK_TITLE)
                .setOngoing(true)
                // Never over the screen ("a short notification that does not cover much of the screen"): a low channel, silent, no
// banner; an icon and one line.
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(open)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            if (WakeWord.take != null) { // test build only
                val stop = PendingIntent.getService(context, 7, Intent(context, VoiceSession::class.java).setAction(ACTION_END_TAKE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val screen = PendingIntent.getActivity(context, 8, Intent("com.matthias.valet.debug.TEST_TAKES").setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                return b.setContentTitle("Recording a test take").setContentIntent(screen).addAction(R.drawable.ic_stop, "Stop", stop).build()
            }
            if (waking) {
                wakePause(WakeWord.state.value)?.let { b.setContentText(it) }
                val off = PendingIntent.getService(context, 6, Intent(context, VoiceSession::class.java).setAction(ACTION_WAKE_OFF),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(R.drawable.ic_stop, WAKE_TURN_OFF, off)
                return b.build()
            }
            if (talking) b.setContentText("Saidia listens only after it speaks, for a few seconds")
            // During a task: the title alone in the shade; the rest only when the person expands it.
            else b.setStyle(NotificationCompat.BigTextStyle().bigText(TASK_TEXT))
            if (talking) b.addAction(R.drawable.ic_stop, "End conversation", end)
            return b.build()
        }
    }
}
