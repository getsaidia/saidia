// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import com.matthias.valet.brain.isLastRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Samsung A10s app.saidia test: the dialog didn't say the sent copy goes, and Home kept the deleted run's answer. */
class DeleteRunWordsTest {
    @Test
    fun `a sent run's delete dialog says the team's copy is deleted too`() {
        assertEquals("Its log and screenshots are removed from this phone. This can't be undone.", DeleteRunWords.text(sent = false))
        assertTrue("copy you sent to the Saidia team is deleted too" in DeleteRunWords.text(sent = true))
    }

    @Test
    fun `only the last task's own run clears Home's card, once it has ended`() {
        assertTrue(isLastRun("2026-12-27T13-46-59.jsonl", "2026-12-27T13-46-59", running = false))
        assertFalse(isLastRun("2026-12-27T13-46-59.jsonl", "2026-12-27T13-46-59", running = true))
        assertFalse(isLastRun("2026-12-27T13-50-02.jsonl", "2026-12-27T13-46-59", running = false))
        assertFalse(isLastRun(null, "2026-12-27T13-46-59", running = false))
    }
}
