// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Valet's notification reader (PRD task 8, "What are my new notifications?": code reads, the
 * model summarises). Android keeps it bound once the person turns on Notification access for
 * Valet; it only reads the shade when asked ([current]), and keeps nothing.
 */
class ValetNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    /** What's in the shade now, as [Notifications.Note]s, newest first, without ongoing ones. */
    fun current(): List<Notifications.Note> {
        val shown = try { activeNotifications } catch (e: SecurityException) { null } ?: return emptyList()
        return Notifications.select(shown.map { note(it) }, packageName)
    }

    /** One shade entry as a [Notifications.Note] (also the debug hook's count, so it counts as the digest does). */
    fun note(sbn: StatusBarNotification): Notifications.Note {
        val extras = sbn.notification.extras
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        return Notifications.Note(
            app = appName(sbn.packageName), packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = text?.toString().orEmpty(),
            postedMs = sbn.postTime,
            ongoing = sbn.isOngoing || sbn.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            groupSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        )
    }

    /**
     * Presses the button titled [button] on a ringing alarm's or timer's notification (category
     * alarm, or from [clockPackage]): a clock that ignores AlarmClock's stop and snooze still
     * stops from its own notification (Xiaomi tablet). Whether it pressed one.
     */
    fun pressAlarmButton(button: Regex, clockPackage: String?): Boolean {
        val shown = try { activeNotifications } catch (e: SecurityException) { null } ?: return false
        for (sbn in shown) {
            val n = sbn.notification
            if (n.category != Notification.CATEGORY_ALARM && sbn.packageName != clockPackage) continue
            val action = n.actions?.firstOrNull { it.title?.toString()?.trim()?.let(button::matches) == true } ?: continue
            if (runCatching { action.actionIntent.send() }.isSuccess) return true
        }
        return false
    }

    private fun appName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        @Volatile var instance: ValetNotificationListener? = null
            private set

        /** Whether the person has turned on Notification access for Valet. */
        fun allowed(context: Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val me = ComponentName(context, ValetNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /** The settings page where the person turns access on: Valet's own switch on Android 11 and later. */
        fun settingsIntent(context: Context): android.content.Intent =
            if (android.os.Build.VERSION.SDK_INT >= 30)
                android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        ComponentName(context, ValetNotificationListener::class.java).flattenToString())
            else android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}

/** The notifications as plain data, and the text the model is given: no Android in here, so it's tested on the laptop. */
object Notifications {

    data class Note(val app: String, val packageName: String, val title: String, val text: String, val postedMs: Long,
                    val ongoing: Boolean = false, val groupSummary: Boolean = false)

    /** At most this many go to the model: the newest. */
    const val MAX = 20

    /**
     * The ones worth telling the person about: not ongoing (music, downloads, "Valet is
     * working"), not a group's summary line (its messages come separately), not Valet's own,
     * and not empty. Newest first.
     */
    fun select(notes: List<Note>, ownPackage: String): List<Note> = notes
        .filter { worthTelling(it, ownPackage) }
        .sortedByDescending { it.postedMs }
        .take(MAX)

    /** The digest's rule for one notification ([select]); the debug hook counts with it too. */
    fun worthTelling(n: Note, ownPackage: String): Boolean =
        !n.ongoing && !n.groupSummary && n.packageName != ownPackage && (n.title.isNotBlank() || n.text.isNotBlank())

    /** One line each for the model: "WhatsApp · Mummy: I'm home (5 min ago)". */
    fun text(notes: List<Note>, nowMs: Long): String = notes.joinToString("\n") { n ->
        val who = listOf(n.title, n.text.replace('\n', ' ').take(300)).filter { it.isNotBlank() }.joinToString(": ")
        "${n.app} \u00b7 $who (${ago(nowMs - n.postedMs)})"
    }

    /** Without a model: how many, and from which apps. "4 notifications: WhatsApp (2), Gmail, Calendar." */
    fun count(notes: List<Note>): String {
        if (notes.isEmpty()) return "No new notifications."
        val byApp = notes.groupBy { it.app }.entries.sortedByDescending { it.value.size }
            .joinToString(", ") { (app, list) -> if (list.size > 1) "$app (${list.size})" else app }
        return "${notes.size} notification${if (notes.size == 1) "" else "s"}: $byApp."
    }

    private fun ago(ms: Long): String {
        val min = (ms / 60_000).coerceAtLeast(0)
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} d ago"
        }
    }
}
