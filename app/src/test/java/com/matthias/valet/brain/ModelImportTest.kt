// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class ModelImportTest {

    @get:Rule val tmp = TemporaryFolder()

    private val e2b = ByteArray(3_000) { (it % 251).toByte() }
    private val e4b = ByteArray(5_000) { (it % 13).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val known = listOf(ModelImport.Known(PhoneBrain.E2B, e2b.size.toLong(), sha(e2b)), ModelImport.Known(PhoneBrain.E4B, e4b.size.toLong(), sha(e4b)))
    private fun dest(id: String) = File(tmp.root, "$id.litertlm")
    private fun files() = tmp.root.list()!!.sorted()

    @Test
    fun `a published file is copied and put in place`() {
        val seen = mutableListOf<Long>()
        val r = ModelImport.copy(e2b.inputStream(), e2b.size.toLong(), ::dest, { n, _ -> seen.add(n) }, known = known)
        assertEquals(ModelImport.Result.Done(PhoneBrain.E2B), r)
        assertTrue(dest(PhoneBrain.E2B).readBytes().contentEquals(e2b))
        assertEquals(listOf("e2b.litertlm"), files())
        assertEquals(e2b.size.toLong(), seen.last())
    }

    @Test
    fun `with no size from the picker, the bytes say which model it is`() {
        assertEquals(ModelImport.Result.Done(PhoneBrain.E4B), ModelImport.copy(e4b.inputStream(), null, ::dest, known = known))
        assertEquals(listOf("e4b.litertlm"), files())
    }

    @Test
    fun `a wrong size is refused before any copy`() {
        assertEquals(ModelImport.Result.NotAModel, ModelImport.copy(e2b.inputStream(), 1234L, ::dest, known = known))
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun `a changed or cut file is never kept`() {
        val changed = e2b.copyOf().also { it[10] = 99 }
        assertEquals(ModelImport.Result.NotAModel, ModelImport.copy(changed.inputStream(), e2b.size.toLong(), ::dest, known = known))
        assertEquals(ModelImport.Result.NotAModel, ModelImport.copy(e2b.copyOf(2_000).inputStream(), null, ::dest, known = known))
        assertEquals(ModelImport.Result.NotAModel, ModelImport.copy(ByteArray(9_000).inputStream(), null, ::dest, known = known))
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun `a copy that stops leaves nothing behind`() {
        val breaks = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 1000) 1 else throw IOException("gone")
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (n > 0) throw IOException("gone"); n++; b.fill(1, off, off + 100); return 100 }
        }
        assertEquals(ModelImport.Result.Failed("gone"), ModelImport.copy(breaks, e2b.size.toLong(), ::dest, known = known))
        assertEquals(ModelImport.Result.Failed("cancelled"), ModelImport.copy(e2b.inputStream(), e2b.size.toLong(), ::dest, cancelled = { true }, known = known))
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun `the published list has both versions of each model`() {
        assertEquals(listOf(PhoneBrain.E2B, PhoneBrain.E2B, PhoneBrain.E4B, PhoneBrain.E4B), ModelImport.KNOWN.map { it.id })
        // The tablet's AI Edge Gallery copy and the current download.
        assertTrue(ModelImport.KNOWN.any { it.bytes == 2_588_147_712L })
        assertTrue(ModelImport.KNOWN.any { it.bytes == PhoneBrain.MODEL_BYTES })
        assertFalse(ModelImport.KNOWN.any { it.sha256.length != 64 })
    }
}
