// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that every action in the plan's table reads correctly, and that mistakes are explained. */
class ActionParserTest {

    private fun parse(json: String) = ActionParser.parse(json)

    private fun error(json: String): String =
        assertThrows(ActionParser.BadAction::class.java) { ActionParser.parse(json) }.message!!

    @Test
    fun `every example in the plan's table reads`() {
        assertEquals(Action.Tap(7), parse("""{"action":"tap","element":7}"""))
        assertEquals(Action.LongPress(7), parse("""{"action":"long_press","element":7}"""))
        assertEquals(Action.Type(3, "on my way"), parse("""{"action":"type","element":3,"text":"on my way"}"""))
        assertEquals(Action.Scroll(Direction.Down, 2), parse("""{"action":"scroll","direction":"down","element":2}"""))
        assertEquals(Action.Swipe(Direction.Left), parse("""{"action":"swipe","direction":"left"}"""))
        assertEquals(Action.OpenApp("WhatsApp"), parse("""{"action":"open_app","name":"WhatsApp"}"""))
        assertEquals(Action.Back, parse("""{"action":"back"}"""))
        assertEquals(Action.Home, parse("""{"action":"home"}"""))
        assertEquals(Action.OpenQuickSettings, parse("""{"action":"open_quick_settings"}"""))
        assertEquals(Action.OpenNotifications, parse("""{"action":"open_notifications"}"""))
        assertEquals(Action.Wait, parse("""{"action":"wait"}"""))
        assertEquals(Action.AskUser("Send \"on my way\" to Gift?"), parse("""{"action":"ask_user","question":"Send \"on my way\" to Gift?"}"""))
        assertEquals(Action.Done, parse("""{"action":"done"}"""))
    }

    @Test
    fun `scroll works without an element`() {
        assertEquals(Action.Scroll(Direction.Up, null), parse("""{"action":"scroll","direction":"up"}"""))
    }

    @Test
    fun `swipe can name an element to swipe inside`() {
        assertEquals(Action.Swipe(Direction.Up, 4), parse("""{"action":"swipe","direction":"up","element":4}"""))
        assertEquals("swipe up [4]", Action.Swipe(Direction.Up, 4).describe())
    }

    @Test
    fun `element numbers written as text are accepted`() {
        assertEquals(Action.Tap(7), parse("""{"action":"tap","element":"7"}"""))
        assertEquals(Action.Tap(7), parse("""{"action":"tap","element":"[7]"}"""))
    }

    @Test
    fun `mistakes say what is wrong`() {
        assertEquals("missing \"action\"", error("""{"element":7}"""))
        assertEquals("unknown action \"click\"", error("""{"action":"click","element":7}"""))
        assertEquals("\"tap\" needs \"element\"", error("""{"action":"tap"}"""))
        assertEquals("\"element\" must be a number from the screen, got seven", error("""{"action":"tap","element":"seven"}"""))
        assertEquals("\"element\" must be a number from the screen, got 0", error("""{"action":"tap","element":0}"""))
        assertEquals("\"direction\" must be up, down, left or right, got \"sideways\"", error("""{"action":"swipe","direction":"sideways"}"""))
        assertEquals("\"type\" needs \"text\"", error("""{"action":"type","element":3}"""))
        assertEquals("\"name\" is empty", error("""{"action":"open_app","name":" "}"""))
        assertTrue(error("""tap 7""").startsWith("not valid JSON"))
    }

    @Test
    fun `a script is a list of actions, and errors say which one`() {
        assertEquals(
            listOf(Action.Home, Action.OpenApp("Settings"), Action.Scroll(Direction.Down)),
            ActionParser.parseList("""[{"action":"home"},{"action":"open_app","name":"Settings"},{"action":"scroll","direction":"down"}]"""),
        )
        assertEquals(listOf(Action.Back), ActionParser.parseList("""{"action":"back"}"""))
        val e = assertThrows(ActionParser.BadAction::class.java) {
            ActionParser.parseList("""[{"action":"home"},{"action":"tap"}]""")
        }
        assertEquals("action 2: \"tap\" needs \"element\"", e.message)
    }

    @Test
    fun `actions describe themselves for the history`() {
        assertEquals("tap [7]", Action.Tap(7).describe())
        assertEquals("type [3] \"on my way\"", Action.Type(3, "on my way").describe())
        assertEquals("scroll down [2]", Action.Scroll(Direction.Down, 2).describe())
        assertEquals("scroll up", Action.Scroll(Direction.Up).describe())
        assertEquals("open_app WhatsApp", Action.OpenApp("WhatsApp").describe())
    }

    @Test
    fun `null, 0 or empty for an optional element means none`() {
        // The reply schema has every field, so models fill unused ones with null, 0 or "".
        assertEquals(Action.Scroll(Direction.Down, null), parse("""{"action":"scroll","direction":"down","element":null}"""))
        assertEquals(Action.Scroll(Direction.Down, null), parse("""{"action":"scroll","direction":"down","element":0}"""))
        assertEquals(Action.Swipe(Direction.Left, null), parse("""{"action":"swipe","direction":"left","element":""}"""))
    }

    @Test
    fun `null text is missing, not the word null`() {
        assertEquals("\"type\" needs \"text\"", error("""{"action":"type","element":3,"text":null}"""))
        assertEquals("\"open_app\" needs \"name\"", error("""{"action":"open_app","name":null}"""))
    }

    @Test
    fun `tapping element 0 is still an error`() {
        assertTrue(error("""{"action":"tap","element":0}""").startsWith("\"element\" must be a number from the screen"))
    }

    @Test
    fun `submit works with or without an element`() {
        assertEquals(Action.Submit(), parse("""{"action":"submit"}"""))
        assertEquals(Action.Submit(3), parse("""{"action":"submit","element":3}"""))
        assertEquals(Action.Submit(), parse("""{"action":"submit","element":null}"""))
        assertEquals("submit [3]", Action.Submit(3).describe())
    }

    @Test
    fun `set_value takes a percentage`() {
        assertEquals(Action.SetValue(5, 40), parse("""{"action":"set_value","element":5,"value":40}"""))
        assertEquals(Action.SetValue(5, 40), parse("""{"action":"set_value","element":5,"value":"40%"}"""))
        assertEquals(Action.SetValue(5, 33), parse("""{"action":"set_value","element":5,"value":33.4}"""))
        assertEquals("set_value [5] 40%", Action.SetValue(5, 40).describe())
    }

    @Test
    fun `set_value explains a bad value`() {
        assertEquals("\"set_value\" needs \"value\" (0–100)", error("""{"action":"set_value","element":5}"""))
        assertTrue(error("""{"action":"set_value","element":5,"value":140}""").startsWith("\"value\" must be a number from 0 to 100"))
    }

    @Test
    fun `only an exact true confirms`() {
        assertEquals(Action.Tap(4, confirmed = true), parse("""{"action":"tap","element":4,"confirmed":true}"""))
        assertEquals(Action.Tap(4), parse("""{"action":"tap","element":4,"confirmed":"true"}"""))
        assertEquals(Action.Tap(4), parse("""{"action":"tap","element":4,"confirmed":1}"""))
        assertEquals(Action.Submit(null, confirmed = true), parse("""{"action":"submit","confirmed":true}"""))
    }

    @org.junit.Test
    fun `alarm and timer shortcuts wait for no window and no screen change`() {
        org.junit.Assert.assertTrue(Action.showsNothing(Action.SetAlarm(6, 30)))
        org.junit.Assert.assertTrue(Action.showsNothing(Action.SetTimer(300)))
        org.junit.Assert.assertFalse(Action.showsNothing(Action.OpenApp("Clock")))
        org.junit.Assert.assertFalse(Action.showsNothing(Action.SearchYouTube("piano")))
    }
}
