// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The prompt packed into the app (app/build.gradle.kts, promptAssets): no notes, and the model's text unchanged. */
class PromptAssetTest {

    private val source = File("../tools/prompt.md").readText()
    private val packed = File("build/generated/promptAssets/prompt.md").readText()

    @Test
    fun `the model gets the same bytes from the packed prompt as from the source`() {
        val before = ModelView.prompt(source).toByteArray()
        assertTrue(before.size > 1000)
        assertArrayEquals(before, ModelView.prompt(packed).toByteArray())
    }

    @Test
    fun `the packed prompt is only what the model reads`() {
        assertArrayEquals(ModelView.prompt(source).toByteArray(), packed.toByteArray())
        assertFalse("<!--" in packed)
        assertFalse("-->" in packed)
    }
}
