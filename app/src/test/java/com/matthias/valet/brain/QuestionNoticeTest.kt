// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.AskBoxBoard
import com.matthias.valet.hands.AskBoxBoard.Mic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The question's notification: one clear line, the words heard, and no taller than it needs to be. */
class QuestionNoticeTest {

    @After fun tidy() { AskBoxBoard.onWords = null; AskBoxBoard.clearAndWait() }

    private fun words(q: String, choices: List<String> = emptyList(), heard: String = "", mic: Mic = Mic.Off) =
        QuestionNotice.words(q, choices, heard, mic)

    @Test fun `a short question is the title, with the mic's state under it and nothing to pull open`() {
        assertEquals(QuestionNotice.Words("What time?", "Listening\u2026", null), words("What time?", mic = Mic.Listening))
        assertEquals(QuestionNotice.Words("What time?", "Waiting for you", null), words("What time?"))
    }

    @Test fun `the words heard take the line as they come`() {
        assertEquals("\u201chalf past\u201d", words("What time?", heard = "half past", mic = Mic.Listening).line)
        assertEquals("\u201chalf past six\u201d", words("What time?", heard = " half past six ", mic = Mic.Heard).line)
    }

    @Test fun `a long question can be read whole when pulled open, with the words heard`() {
        val q = "Which of your two alarms for tomorrow morning should I turn off?"
        val w = words(q, heard = "the first", mic = Mic.Listening)
        assertEquals(q, w.title)
        assertEquals("$q\n\u201cthe first\u201d", w.big)
    }

    @Test fun `a which-one question lists its choices by number`() {
        val w = words("Which one?", listOf("Matthias Work", "Matthias Home"))
        assertEquals("1. Matthias Work  2. Matthias Home", w.line)
        assertEquals("1. Matthias Work\n2. Matthias Home", w.big)
        val heard = words("Which one?", listOf("Matthias Work", "Matthias Home"), heard = "the second", mic = Mic.Listening)
        assertEquals("\u201cthe second\u201d", heard.line)
        assertTrue("Matthias Work" in heard.big!!)
    }

    @Test fun `an update leaves a question that pops up time to be seen`() {
        assertEquals(400L, QuestionNotice.updateDelay(quiet = true, sinceShown = 0))
        assertEquals(1_900L, QuestionNotice.updateDelay(quiet = false, sinceShown = 100))
        assertEquals(400L, QuestionNotice.updateDelay(quiet = false, sinceShown = 5_000))
    }

    @Test fun `the locked wording gives nothing away`() {
        assertFalse("?" in QuestionNotice.LOCKED)
    }

    @Test fun `each change of words or mic is told once, and a new question starts with no words`() {
        AskBoxBoard.show(AskBoxBoard.Ask("What time?"))
        var told = 0
        AskBoxBoard.onWords = { told++ }
        AskBoxBoard.mic = Mic.Listening
        AskBoxBoard.heard = "half"
        AskBoxBoard.heard = "half"
        assertEquals(2, told)
        AskBoxBoard.show(AskBoxBoard.Ask("Which day?"))
        assertEquals("", AskBoxBoard.heard)
        assertNull(AskBoxBoard.micLine(AskBoxBoard.mic))
    }
}
