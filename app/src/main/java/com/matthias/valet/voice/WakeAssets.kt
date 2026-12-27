// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.Context
import java.io.File

/**
 * The wake-word model that ships in the app: assets/wake holds format.json and the model files it
 * names, and nothing else decides which model it is, so another model is a change of those files
 * only. ONNX Runtime opens files, so they're copied once into the app's own
 * private folder, and again when an update brings other ones.
 *
 * A test build still takes a model pushed to the external files/wake folder ([WakeWord.modelDir])
 * first, as the test tools do. A release build never does: on Android 10 and older, another app
 * with storage access could put files there.
 */
object WakeAssets {
    const val FOLDER = "wake"
    const val FORMAT = "format.json"
    private const val COPY = "wake-bundled"
    private const val STAMP = "copied-for"

    /** Where the scorer loads from: [pushed] in a test build that has a format.json there, else the bundled copy. */
    fun dir(context: Context, pushed: File): File {
        if (usePushed(File(pushed, FORMAT).isFile, com.matthias.valet.BuildConfig.DEBUG)) return pushed
        val copy = File(context.noBackupFilesDir, COPY) // never in a backup: the app brings it
        val names = runCatching { context.assets.list(FOLDER) }.getOrNull().orEmpty().filter { ships(it) }
        val stamp = File(copy, STAMP)
        val version = com.matthias.valet.BuildConfig.VERSION_CODE.toString()
        val have = copy.list()?.toSet().orEmpty()
        if (needsCopy(runCatching { stamp.readText() }.getOrNull(), version, names, have)) runCatching {
            copy.mkdirs()
            stamp.delete() // a copy cut short is made again
            for (name in names) context.assets.open("$FOLDER/$name").use { from -> File(copy, name).outputStream().use { from.copyTo(it) } }
            stamp.writeText(version)
        }
        return copy
    }

    /** A pushed model counts only in a test build. */
    internal fun usePushed(pushedHasFormat: Boolean, debug: Boolean) = debug && pushedHasFormat

    /** The files the scorer needs: the note and the models, not the licence text beside them. */
    internal fun ships(name: String) = name == FORMAT || name.endsWith(".onnx")

    /** Copy when this version hasn't yet ([stamp]), or a file is missing; never when the app ships none. */
    internal fun needsCopy(stamp: String?, version: String, names: List<String>, have: Set<String>) =
        names.isNotEmpty() && (stamp != version || names.any { it !in have })
}
