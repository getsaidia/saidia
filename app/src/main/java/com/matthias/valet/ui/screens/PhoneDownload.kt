// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.matthias.valet.brain.PhoneBrain

/** Downloading the on-phone model, from the Brain screen or the first run's "Use on this phone only". */
object PhoneDownload {

    /** The saved download id's key (E2B's from before E4B existed). */
    fun key(modelId: String) = if (modelId == PhoneBrain.E2B) "gemma_download" else "gemma_download_$modelId"

    /** Where the model's file is: [percent] while it downloads or waits for Wi-Fi. */
    sealed interface Status {
        data object Here : Status
        data class Downloading(val percent: Long) : Status
        data class WaitingForWiFi(val percent: Long) : Status
        data object Failed : Status
        data object Missing : Status
    }

    /** The model's file now: on the phone, on its way (Saidia's own download), failed, or not started. */
    fun status(context: Context, modelId: String): Status {
        val file = PhoneBrain.modelFile(context, modelId)
        val model = PhoneBrain.model(modelId)
        val id = context.getSharedPreferences("brain", Context.MODE_PRIVATE).getLong(key(modelId), -1)
        val running = if (id < 0) null else context.getSystemService(DownloadManager::class.java)
            .query(DownloadManager.Query().setFilterById(id))?.use { cur ->
                if (!cur.moveToFirst()) null else {
                    val pct = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) * 100 / model.bytes
                    when (cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                        DownloadManager.STATUS_SUCCESSFUL -> null
                        DownloadManager.STATUS_FAILED -> Status.Failed
                        DownloadManager.STATUS_PAUSED -> Status.WaitingForWiFi(pct)
                        else -> Status.Downloading(pct)
                    }
                }
            }
        // A copy pushed from a computer counts once it's whole; while Saidia's download runs, its status decides.
        return running ?: if (PhoneBrain.looksComplete(file)) Status.Here else Status.Missing
    }

    /** Starts the model's download, on Wi-Fi only, unless the file is already whole or on its way. */
    fun start(context: Context, modelId: String) {
        val file = PhoneBrain.modelFile(context, modelId)
        if (PhoneBrain.looksComplete(file)) return
        val prefs = context.getSharedPreferences("brain", Context.MODE_PRIVATE)
        val manager = context.getSystemService(DownloadManager::class.java)
        val old = prefs.getLong(key(modelId), -1)
        if (old >= 0) manager.query(DownloadManager.Query().setFilterById(old))?.use { cur ->
            if (cur.moveToFirst() && cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_FAILED) return
        }
        file.delete()
        val request = DownloadManager.Request(Uri.parse(PhoneBrain.model(modelId).url))
            .setTitle("Gemma for Saidia")
            .setDestinationUri(Uri.fromFile(file))
            .setAllowedOverMetered(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        prefs.edit().putLong(key(modelId), manager.enqueue(request)).apply()
    }
}
