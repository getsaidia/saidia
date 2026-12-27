// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The wake-word model in the app: one asset folder and its format.json. */
class WakeAssetsTest {
    private val assets = File("src/main/assets/wake")
    private val names = listOf("format.json", "melspectrogram.onnx", "embedding_model.onnx", "hey_felix_v6e.onnx")

    @Test
    fun `the bundled folder holds every file its format note names, and the note's numbers`() {
        val format = WakePipeline.Format.parse(File(assets, WakeAssets.FORMAT).readText())
        for (name in listOf(format.melModel, format.embeddingModel, format.classifierModel)) assertTrue(name, File(assets, name).isFile)
        assertEquals("hey_felix_v6e.onnx", format.classifierModel)
        assertEquals(0.0485f, format.threshold!!, 1e-6f)
    }

    @Test
    fun `the bundled classifier is the one checked on the tablet`() {
        val sha = MessageDigest.getInstance("SHA-256").digest(File(assets, "hey_felix_v6e.onnx").readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("c89e94c0c3e53d6030c948bae53dace204c704461c87a21ce4c8a96f0234197f", sha)
    }

    @Test
    fun `a pushed model counts only in a test build`() {
        assertTrue(WakeAssets.usePushed(pushedHasFormat = true, debug = true))
        assertFalse(WakeAssets.usePushed(pushedHasFormat = true, debug = false))
        assertFalse(WakeAssets.usePushed(pushedHasFormat = false, debug = true))
    }

    @Test
    fun `copied once per version, again if a file is missing, and the licence text stays behind`() {
        assertTrue(WakeAssets.needsCopy(null, "2002", names, emptySet()))
        assertFalse(WakeAssets.needsCopy("2002", "2002", names, names.toSet() + "copied-for"))
        assertTrue(WakeAssets.needsCopy("2001", "2002", names, names.toSet()))
        assertTrue(WakeAssets.needsCopy("2002", "2002", names, names.toSet() - "embedding_model.onnx"))
        assertFalse(WakeAssets.needsCopy(null, "2002", emptyList(), emptySet()))
        assertFalse(WakeAssets.ships("NOTICE.md"))
        assertTrue(WakeAssets.ships("format.json") && WakeAssets.ships("hey_felix_v6e.onnx"))
    }
}
