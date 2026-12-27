// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.app.AlarmManager
import android.app.UiModeManager
import android.content.Context
import android.os.BatteryManager
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reads the values [PhoneData] lists from Android. Read-only; null when Android won't say. */
class PhoneReader(private val context: Context) {

    /** Android's next alarm, with the app that set it; null when there's none or Android won't say. */
    fun nextAlarm(): AlarmCheck.Next? = try {
        context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.let { a ->
            AlarmCheck.Next(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(a.triggerTime), java.time.ZoneId.systemDefault()),
                a.showIntent?.creatorPackage)
        }
    } catch (e: Exception) { null }

    fun value(name: String): String? = try {
        when (name) {
            "battery" -> context.getSystemService(BatteryManager::class.java)?.let { bm ->
                PhoneData.battery(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY), bm.isCharging)
            }
            // The same words as `adb shell cmd uimode night`, which the task suite checks.
            "dark_mode" -> when (context.getSystemService(UiModeManager::class.java)?.nightMode) {
                UiModeManager.MODE_NIGHT_YES -> "yes"
                UiModeManager.MODE_NIGHT_NO -> "no"
                UiModeManager.MODE_NIGHT_AUTO -> "auto"
                UiModeManager.MODE_NIGHT_CUSTOM -> "custom"
                else -> null
            }
            "next_alarm" -> context.getSystemService(AlarmManager::class.java)?.let { am ->
                am.nextAlarmClock?.triggerTime?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it)) } ?: "none"
            }
            "next_alarm_early" -> if (AlarmCheck.unsure(android.os.Build.MANUFACTURER, android.os.Build.BRAND, nextAlarm()?.creator)) "yes" else "no"
            "media_volume" -> context.getSystemService(android.media.AudioManager::class.java)?.let { am ->
                "${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}"
            }
            "ringer_mode" -> when (context.getSystemService(android.media.AudioManager::class.java)?.ringerMode) {
                android.media.AudioManager.RINGER_MODE_NORMAL -> "normal"
                android.media.AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                android.media.AudioManager.RINGER_MODE_SILENT -> "silent"
                else -> null
            }
            "battery_saver" -> context.getSystemService(android.os.PowerManager::class.java)?.let { if (it.isPowerSaveMode) "yes" else "no" }
            "storage" -> android.os.StatFs(android.os.Environment.getDataDirectory().path).let { "${it.availableBytes}/${it.totalBytes}" }
            else -> when (PhoneData.SETTINGS[name]) {
                PhoneData.Table.System -> Settings.System.getString(context.contentResolver, name)
                PhoneData.Table.Global -> Settings.Global.getString(context.contentResolver, name)
                PhoneData.Table.Secure -> Settings.Secure.getString(context.contentResolver, name)
                null -> null
            }
        }
    } catch (e: SecurityException) {
        null
    }

    /** The answer lines for one query line from the link, without the closing "Script finished". */
    fun answer(line: String): List<String> = when (val q = PhoneData.parse(line)) {
        is PhoneData.Parsed.Bad -> listOf("Data: failed: ${q.message}")
        is PhoneData.Parsed.Query -> q.names.map { PhoneData.line(it, value(it)) }
    }
}
