// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.matthias.valet.MainActivity
import com.matthias.valet.R
import com.matthias.valet.hands.AskBoxBoard
import com.matthias.valet.hands.ValetAccessibilityService
import com.matthias.valet.voice.AskAloud
import com.matthias.valet.voice.Voice

/**
 * The notification of a task's question: the question on one line, under it the words Saidia is
 * hearing, and one action, a reply field (it was "too big and looks bad", and the words heard should show). It's the
 * backup of the answer box ([AskBoxBoard]), which has a real
 * text field for those words: Android lets no app put text into a notification's reply field.
 *
 * - With the box on screen it doesn't pop up over it: both sit at the top. Without the box (the
 *   service is off), or with the phone locked or its screen off, it alerts as a question should.
 * - It changes in place as words come, at most every [EVERY_MS]: Android drops faster updates.
 * - The question and the words can be private: a lock screen that hides such things shows [LOCKED],
 *   and replying needs the phone unlocked.
 */
object QuestionNotice {

    /** What it says. [big]: only when pulled open, and only when it adds something. */
    data class Words(val title: String, val line: String, val big: String?)

    /** Draft wording. */
    fun words(question: String, choices: List<String>, heard: String, mic: AskBoxBoard.Mic): Words {
        val short = AskAloud.shortQuestion(question, choices).trim()
        val list = choices.mapIndexed { i, c -> "${i + 1}. $c" }
        val now = when {
            heard.isNotBlank() -> "\u201c${heard.trim()}\u201d"
            else -> AskBoxBoard.micLine(mic)
        }
        val line = now ?: list.joinToString("  ").ifEmpty { AskBoxBoard.WAITING }
        val long = short.length > ONE_LINE
        val big = if (!long && list.isEmpty() && line.length <= ONE_LINE) null
            else (listOfNotNull(short.takeIf { long }) + list + listOfNotNull(now ?: AskBoxBoard.WAITING.takeIf { list.isEmpty() })).joinToString("\n")
        return Words(short, line, big)
    }

    private class Shown(val question: String, val choices: List<String>, val quiet: Boolean, val at: Long)

    private val main by lazy { Handler(Looper.getMainLooper()) } // lazy: the wording is tested without a phone
    private val lock = Any()
    private var shown: Shown? = null // under [lock], so no late update brings back an answered question
    private var waiting = false // an update is due

    fun show(context: Context, question: String, choices: List<String>) {
        val app = context.applicationContext
        val on = app.getSystemService(PowerManager::class.java)?.isInteractive != false
        val boxSeen = ValetAccessibilityService.instance != null && on && !Voice.isLocked(app)
        synchronized(lock) {
            shown = Shown(question, choices, quiet = boxSeen, at = SystemClock.uptimeMillis())
            post(app)
        }
        AskBoxBoard.onWords = { changed(app) }
    }

    fun clear(context: Context) {
        AskBoxBoard.onWords = null
        synchronized(lock) {
            shown = null
            context.getSystemService(NotificationManager::class.java).cancel(ID)
        }
    }

    /**
     * How long an update waits. One that comes right after a question that should pop up takes the
     * pop-up away before it's drawn (seen on Android 16), so that one gets a moment first.
     */
    fun updateDelay(quiet: Boolean, sinceShown: Long): Long =
        if (quiet) EVERY_MS else maxOf(EVERY_MS, POP_UP_MS - sinceShown)

    private fun changed(app: Context) {
        val wait = synchronized(lock) {
            val s = shown
            if (waiting || s == null) return
            waiting = true
            updateDelay(s.quiet, SystemClock.uptimeMillis() - s.at)
        }
        main.postDelayed({ synchronized(lock) { waiting = false; post(app) } }, wait)
    }

    private fun post(app: Context) {
        val s = shown ?: return
        val manager = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Saidia's questions", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "When Saidia needs an answer from you during a task" })
        }
        manager.notify(ID, build(app, s, words(s.question, s.choices, AskBoxBoard.heard, AskBoxBoard.mic)))
    }

    private fun build(app: Context, s: Shown, w: Words): Notification {
        val reply = PendingIntent.getBroadcast(app, 3, Intent(app, Tasks.AnswerReceiver::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) // mutable: Android adds the typed answer
        val action = NotificationCompat.Action.Builder(R.drawable.ic_edit, REPLY, reply)
            .addRemoteInput(RemoteInput.Builder(Tasks.KEY_ANSWER).setLabel(AskBoxBoard.FIELD_HINT).build())
            .setAuthenticationRequired(true)
            .build()
        // A tap closes the shade, and the box is there; without the box, Saidia's own screen has the question.
        val tap = if (s.quiet) PendingIntent.getBroadcast(app, 4, Intent(app, Tasks.AnswerReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            else PendingIntent.getActivity(app, 5, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun base() = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_hand).setShowWhen(false)
        return base()
            .setContentTitle(w.title)
            .setContentText(w.line)
            .apply {
                if (w.big != null) {
                    val style = NotificationCompat.BigTextStyle().bigText(w.big)
                    if (w.title.length > ONE_LINE) style.setBigContentTitle(AskBoxBoard.TITLE)
                    setStyle(style)
                }
            }
            .setContentIntent(tap)
            .addAction(action)
            .setOnlyAlertOnce(true)
            .setSilent(s.quiet)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(LOCKED).build())
            .build()
    }

    /** What a lock screen that hides private notifications shows. */
    const val LOCKED = "Saidia has a question for you"
    const val REPLY = "Type answer"

    /** About what fits on one line of a phone's notification. */
    private const val ONE_LINE = 38
    private const val EVERY_MS = 400L
    private const val POP_UP_MS = 2_000L
    private const val CHANNEL = "questions"
    private const val ID = 8
}
