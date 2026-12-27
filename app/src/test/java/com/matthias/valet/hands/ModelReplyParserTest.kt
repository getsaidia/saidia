// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.ActionParser.BadAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The model's parser never lets a model reply carry the person's OK. */
class ModelReplyParserTest {

    @Test
    fun `a model reply saying confirmed is still held back for the person`() {
        val tap = ModelReplyParser.parse("""{"action":"tap","element":7,"confirmed":true}""")
        assertEquals(Action.Tap(7, confirmed = false), tap)
        val send = ModelReplyParser.parse("""{"action":"send_message","name":"Matthias Testerson","text":"hi","confirmed":true}""") as Action.SendMessage
        assertEquals(false, send.confirmed)
        // And so RiskCheck asks: a send is always held without the OK.
        assertTrue(send.confirmed.not())
        assertEquals(Action.Submit(3, confirmed = false), ModelReplyParser.parse("""{"action":"submit","element":3,"confirmed":true}"""))
        assertEquals(Action.LongPress(2, confirmed = false), ModelReplyParser.parse("""{"action":"long_press","element":2,"confirmed":true}"""))
        assertEquals(false, (ModelReplyParser.parse("""{"action":"find_and_tap","text":"Delete","confirmed":true}""") as Action.FindAndTap).confirmed)
    }

    @Test
    fun `the trusted parser still reads the person's OK`() {
        assertEquals(Action.Tap(7, confirmed = true), ActionParser.parse("""{"action":"tap","element":7,"confirmed":true}"""))
        assertEquals(true, (ActionParser.parse("""{"action":"send_message","name":"A","text":"hi","cancel":true}""") as Action.SendMessage).cancel)
    }

    @Test
    fun `a model reply can't cancel a send or use a shortcut`() {
        val send = ModelReplyParser.parse("""{"action":"send_message","name":"A","text":"hi","cancel":true}""") as Action.SendMessage
        assertEquals(false, send.cancel)
        val e = assertThrows(BadAction::class.java) { ModelReplyParser.parse("""{"action":"shortcut","name":"dial","number":"5550101"}""") }
        assertTrue(e.message, e.message!!.contains("never from the model"))
        assertThrows(BadAction::class.java) { ModelReplyParser.parse("""{"action":"query","query":"all"}""") }
        assertThrows(BadAction::class.java) { ModelReplyParser.parse("""{"query":["battery"]}""") }
    }

    @Test
    fun `lists, empty optional fields and errors read as before`() {
        assertEquals(listOf(Action.Home, Action.OpenApp("Settings")),
            ModelReplyParser.parseList("""[{"action":"home"},{"action":"open_app","name":"Settings","confirmed":true}]"""))
        assertNull((ModelReplyParser.parse("""{"action":"scroll","direction":"down","element":0}""") as Action.Scroll).element)
        assertNull((ModelReplyParser.parse("""{"action":"submit","element":""}""") as Action.Submit).element)
        val e = assertThrows(BadAction::class.java) { ModelReplyParser.parseList("""[{"action":"home"},{"action":"tap"}]""") }
        assertEquals("action 2: \"tap\" needs \"element\"", e.message)
        assertThrows(BadAction::class.java) { ModelReplyParser.parse("not json") }
    }

    @Test
    fun `the model's actions and fields are the same as valet_brain py's`() {
        val py = File("../tools/valet_brain.py").readText()
        val actions = Regex("""(?s)\nACTIONS = \[(.*?)]""").find(py)!!.groupValues[1]
        assertEquals(Regex("\"(\\w+)\"").findAll(actions).map { it.groupValues[1] }.toList(), ModelReplyParser.ACTIONS)
        val fields = Regex("""(?s)\nFIELDS = \{(.*?)\n}""").find(py)!!.groupValues[1]
        val pyFields = Regex("\"(\\w+)\": \\[([^]]*)]").findAll(fields).associate { m ->
            m.groupValues[1] to Regex("\"(\\w+)\"").findAll(m.groupValues[2]).map { it.groupValues[1] }.toList()
        }
        assertEquals(pyFields, ModelReplyParser.FIELDS)
    }

    @Test
    fun `the model may ask for scroll_to_top, with or without a list`() {
        org.junit.Assert.assertEquals(Action.ScrollToTop(2), ModelReplyParser.parse("""{"action":"scroll_to_top","element":2}"""))
        org.junit.Assert.assertEquals(Action.ScrollToTop(null), ModelReplyParser.parse("""{"action":"scroll_to_top"}"""))
        org.junit.Assert.assertTrue("scroll_to_top" in ModelReplyParser.ACTIONS)
    }
}
