// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Import a model file the person already has (in Downloads, or shared by Xender) instead of
 * the 2.4 GB download. The file is picked with Android's own picker
 * ([pickIntent]: no storage permission), copied into [PhoneBrain.modelFile], and used only if it's
 * byte for byte one of Google's published Gemma 4 files ([KNOWN]): a renamed, cut-short or changed
 * file is never loaded. The name doesn't matter; the size and SHA-256 do.
 *
 * The UI is the option on Brain › On the phone, with progress and the result line.
 */
object ModelImport {

    /** One published file: its model, size and SHA-256. */
    data class Known(val id: String, val bytes: Long, val sha256: String)

    /**
     * Google's files on Hugging Face (litert-community/gemma-4-E2B-it-litert-lm and -E4B-, the
     * .litertlm for CPU and GPU), from the repository's own file metadata (the LFS oid), both
     * revisions of each: the one before the December 2026 update (the one the AI Edge Gallery had) and the current one. 
     */
    val KNOWN = listOf(
        Known(PhoneBrain.E2B, 2_481_831_936L, "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"),
        Known(PhoneBrain.E2B, 2_588_147_712L, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"),
        Known(PhoneBrain.E4B, 3_486_040_064L, "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d"),
        Known(PhoneBrain.E4B, 3_659_530_240L, "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0"),
    )

    sealed class Result {
        /** Copied, checked and in place: [id] is ready to load. */
        data class Done(val id: String) : Result()
        /** Not one of the published files (its size or its bytes): nothing was kept. */
        data object NotAModel : Result()
        /** Not enough free space for the copy. */
        data class NoSpace(val needBytes: Long) : Result()
        /** The copy stopped part way (the file went away, the storage failed, or it was cancelled). */
        data class Failed(val why: String) : Result()
    }

    /** Android's file picker for any file: a .litertlm has no type of its own. */
    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")

    /**
     * Imports the picked [uri]: blocking, about 1 to 2 minutes for 2.4 GB, so off the main thread.
     * [progress] gets (bytes copied, total). [cancelled] is asked between chunks.
     */
    fun import(context: Context, uri: Uri, progress: (Long, Long) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): Result {
        val size = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
        val input = try { context.contentResolver.openInputStream(uri) } catch (e: Exception) { null }
            ?: return Result.Failed("the file couldn't be opened")
        return input.use { copy(it, size, { id -> PhoneBrain.modelFile(context, id) }, progress, cancelled) }
    }

    /**
     * The copy and check, without Android: [size] from the picker (null if it didn't say), [dest]
     * the file a model's id goes to. The bytes go to "<dest>.part" and are renamed only once their
     * SHA-256 is a [KNOWN] one; any other ending deletes the part.
     */
    fun copy(input: InputStream, size: Long?, dest: (String) -> File, progress: (Long, Long) -> Unit = { _, _ -> },
             cancelled: () -> Boolean = { false }, known: List<Known> = KNOWN): Result {
        // A size the picker gives must be a published one: a wrong file is refused before 2 GB are copied.
        val sized = if (size != null) known.filter { it.bytes == size }.ifEmpty { return Result.NotAModel } else known
        val ids = sized.map { it.id }.distinct()
        // Only one model can match a known size; with no size, copy beside E2B's and move it once known.
        val first = dest(ids.first())
        val part = File(first.parentFile, first.name + ".part")
        val need = size ?: sized.maxOf { it.bytes }
        val free = first.parentFile?.usableSpace ?: 0L
        if (free in 1 until need + SPARE_BYTES) return Result.NoSpace(need + SPARE_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            part.parentFile?.mkdirs()
            part.outputStream().use { out ->
                val buf = ByteArray(CHUNK)
                while (true) {
                    if (cancelled()) { part.delete(); return Result.Failed("cancelled") }
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    copied += n
                    // Longer than any published file: not a model.
                    if (copied > known.maxOf { it.bytes }) { part.delete(); return Result.NotAModel }
                    progress(copied, size ?: need)
                }
            }
        } catch (e: IOException) {
            part.delete()
            return Result.Failed(e.message ?: "the copy failed")
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val match = known.firstOrNull { it.bytes == copied && it.sha256 == sha }
        if (match == null) { part.delete(); return Result.NotAModel }
        val target = dest(match.id)
        target.delete()
        if (!part.renameTo(target)) { part.delete(); return Result.Failed("the copied file couldn't be put in place") }
        return Result.Done(match.id)
    }

    /** Room kept free beyond the file itself. */
    private const val SPARE_BYTES = 200_000_000L
    private const val CHUNK = 1 shl 20
}
