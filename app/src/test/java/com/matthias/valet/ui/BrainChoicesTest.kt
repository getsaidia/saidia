// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui

import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.GeminiBrain
import com.matthias.valet.brain.PhoneBrain
import com.matthias.valet.brain.ValetCloudModels
import com.matthias.valet.ui.screens.Mode
import com.matthias.valet.ui.screens.dayOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The Brain screen's three choices, and Home's day headings. */
class BrainChoicesTest {

    private val plain = ValetCloudModels.BUILT_IN
    private val withCareful = plain + ValetCloudModels.Model("gemini-larger", "A larger Gemini", "", careful = true)

    @Test
    fun `ordinary people see three choices and the rest are for developers`() {
        assertEquals(listOf(Mode.PHONE, Mode.VALET_CLOUD, Mode.VALET_CAREFUL), Mode.entries.filter { !it.forDevelopers })
        assertEquals(listOf("On this phone", "Saidia Cloud", "Saidia Cloud, careful"), Mode.entries.filter { !it.forDevelopers }.map { it.title })
        // Nothing is lost for the developer: every kind still has a choice.
        for (kind in listOf(BrainSettings.GEMINI, BrainSettings.OLLAMA, BrainSettings.OPENAI, BrainSettings.CLAUDE)) {
            assertTrue(kind, Mode.entries.any { it.kind == kind && it.forDevelopers })
        }
        assertTrue(Mode.PHONE_LARGER.forDevelopers)
    }

    @Test
    fun `an upgraded install shows the brain it saved`() {
        assertEquals(Mode.OLLAMA, Mode.of(BrainSettings.OLLAMA, PhoneBrain.E2B))
        assertEquals(Mode.CLOUD, Mode.of(BrainSettings.GEMINI, PhoneBrain.E2B))
        assertEquals(Mode.CLAUDE, Mode.of(BrainSettings.CLAUDE, PhoneBrain.E2B))
        assertEquals(Mode.PHONE, Mode.of(BrainSettings.PHONE, PhoneBrain.E2B))
        assertEquals(Mode.PHONE_LARGER, Mode.of(BrainSettings.PHONE, PhoneBrain.E4B))
        assertEquals(Mode.VALET_CLOUD, Mode.of(BrainSettings.VALET, PhoneBrain.E2B))
        assertEquals(Mode.VALET_CAREFUL, Mode.of(BrainSettings.VALET, PhoneBrain.E2B, careful = true))
    }

    @Test
    fun `no careful model is listed yet so that choice has none to use`() {
        assertNull(ValetCloudModels.careful(plain))
        assertFalse(plain.any { it.careful })
        assertNull(Mode.valetModelFor(Mode.VALET_CAREFUL, plain, GeminiBrain.DEFAULT_MODEL))
    }

    @Test
    fun `careful uses the model the relay marks careful and Valet Cloud goes back to an everyday one`() {
        assertEquals("gemini-larger", Mode.valetModelFor(Mode.VALET_CAREFUL, withCareful, GeminiBrain.DEFAULT_MODEL))
        assertEquals(GeminiBrain.DEFAULT_MODEL, Mode.valetModelFor(Mode.VALET_CLOUD, withCareful, "gemini-larger"))
        // A developer's pick of 3.1 stays when they pick plain Valet Cloud again.
        assertEquals(GeminiBrain.CHEAPER_MODEL, Mode.valetModelFor(Mode.VALET_CLOUD, withCareful, GeminiBrain.CHEAPER_MODEL))
        assertNull(Mode.valetModelFor(Mode.PHONE, withCareful, GeminiBrain.DEFAULT_MODEL))
    }

    @Test
    fun `the relay can mark a model careful without an app update`() {
        val models = ValetCloudModels.parse("""{"models":[{"id":"a","title":"A"},{"id":"b","title":"B","careful":true}]}""")!!
        assertEquals("b", ValetCloudModels.careful(models)?.id)
        assertFalse(models[0].careful)
    }

    @Test
    fun `Home puts each task under its day`() {
        val today = LocalDate.of(2026, 12, 25)
        assertEquals("Today", dayOf("2026-12-25T09-41-00", today))
        assertEquals("Yesterday", dayOf("2026-12-24T23-59-59", today))
        assertEquals("Earlier", dayOf("2026-12-01T08-00-00", today))
        assertEquals("Recent", dayOf(null, today))
        assertEquals("Recent", dayOf("x", today))
    }
}
