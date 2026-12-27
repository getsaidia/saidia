// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class BubbleShrinkTest {
    @Test
    fun `done or a short answer shrinks to the dot after a few seconds`() {
        assertEquals(Bubble.SHRINK_MIN_MS, Bubble.shrinkAfterMs(null, screenReader = false))
        assertEquals(Bubble.SHRINK_MIN_MS, Bubble.shrinkAfterMs("It's 24 degrees.", screenReader = false))
    }

    @Test
    fun `a longer answer stays longer to be read, up to a cap`() {
        val longer = "x".repeat(Bubble.SHORT_ANSWER_CHARS + 40)
        assertEquals(Bubble.SHRINK_MIN_MS + 40 * Bubble.READ_MS_PER_CHAR, Bubble.shrinkAfterMs(longer, screenReader = false))
        assertEquals(Bubble.SHRINK_MAX_MS, Bubble.shrinkAfterMs("x".repeat(2000), screenReader = false))
    }

    @Test
    fun `with a screen reader nothing moves away by itself`() {
        assertEquals(null, Bubble.shrinkAfterMs("Done", screenReader = true))
    }

    @Test
    fun `a card with a button to act on stays the longest, and the dot brings the button back`() {
        assertEquals(Bubble.SHRINK_MAX_MS, Bubble.shrinkAfterMs(null, screenReader = false, hasAction = true))
        assertEquals(null, Bubble.shrinkAfterMs(null, screenReader = true, hasAction = true))
        // The face comes from the state, so after the dot the same ending shows Try again again.
        val failed = Bubble.Ended(com.matthias.valet.data.RunStatus.Failed, "The brain couldn't answer", 3, retryable = true, explained = true)
        val face = Bubble.face(failed, 0, null, false)
        assertEquals(listOf(Bubble.Button.TryAgain), face.buttons)
        org.junit.Assert.assertTrue(face.buttons.any { it in Bubble.ACTIONS })
    }

    @Test
    fun `the dot after an ending names how it ended`() {
        val failed = Bubble.Ended(com.matthias.valet.data.RunStatus.Failed, "The brain couldn't answer", 3, retryable = true, explained = true)
        assertEquals("Didn't finish \u00b7 tap to see it again", Bubble.hiddenLine(failed, Bubble.face(failed, 0), notice = false))
        val done = Bubble.Ended(com.matthias.valet.data.RunStatus.Done, "Turned on the flashlight", 3)
        assertEquals("Done \u00b7 tap to see it again", Bubble.hiddenLine(done, Bubble.face(done, 0), notice = false))
    }
}
