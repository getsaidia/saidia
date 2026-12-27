// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutsTest {

    private fun parse(json: String) = ActionParser.parse(json)
    private fun error(json: String) = assertThrows(ActionParser.BadAction::class.java) { parse(json) }.message!!

    @Test
    fun `find_and_tap reads its text and an optional list`() {
        assertEquals(Action.FindAndTap("Developer options"), parse("""{"action":"find_and_tap","text":"Developer options"}"""))
        assertEquals(Action.FindAndTap("Display", element = 2), parse("""{"action":"find_and_tap","text":"Display","element":2}"""))
        assertEquals(Action.FindAndTap("Display"), parse("""{"action":"find_and_tap","text":"Display","element":0}"""))
        assertEquals("\"text\" is empty", error("""{"action":"find_and_tap","text":"  "}"""))
        // Valet's own scroll count can't be set from outside.
        assertEquals(0, (parse("""{"action":"find_and_tap","text":"x","scrolls":5}""") as Action.FindAndTap).scrolls)
    }

    @Test
    fun `the four shortcuts read`() {
        assertEquals(Action.SetTimer(300), parse("""{"action":"shortcut","name":"set_timer","seconds":300}"""))
        assertEquals(Action.SetTimer(60, "Tea"), parse("""{"action":"shortcut","name":"set_timer","seconds":60,"label":"Tea"}"""))
        assertEquals(Action.SetAlarm(7, 30), parse("""{"action":"shortcut","name":"set_alarm","hour":7,"minute":30}"""))
        assertEquals(Action.OpenSettingsPage("display"), parse("""{"action":"shortcut","name":"settings_page","page":"Display"}"""))
        assertEquals(Action.Dial("+44 20 7946 0000"), parse("""{"action":"shortcut","name":"dial","number":"+44 20 7946 0000"}"""))
    }

    @Test
    fun `bad shortcuts are explained`() {
        assertTrue(error("""{"action":"shortcut","name":"set_timer","seconds":0}""").startsWith("\"seconds\" must be a whole number from 1"))
        assertEquals("\"seconds\" must be a number", error("""{"action":"shortcut","name":"set_timer","seconds":"300"}"""))
        assertTrue(error("""{"action":"shortcut","name":"set_alarm","hour":24,"minute":0}""").startsWith("\"hour\" must be"))
        assertTrue(error("""{"action":"shortcut","name":"settings_page","page":"secret"}""").startsWith("\"page\" must be one of settings, display"))
        assertTrue(error("""{"action":"shortcut","name":"dial","number":"call mum"}""").startsWith("\"number\" must be a phone number"))
        assertTrue(error("""{"action":"shortcut","name":"send_money"}""").startsWith("unknown shortcut \"send_money\""))
    }

    @Test
    fun `shortcuts are trusted-only, find_and_tap is not`() {
        assertTrue(Action.SetTimer(60).trustedOnly)
        assertTrue(Action.Dial("123").trustedOnly)
        assertFalse(Action.FindAndTap("x").trustedOnly)
        assertFalse(Action.Tap(1).trustedOnly)
    }

    @Test
    fun `the dialler waits for the person's OK, whatever the screen`() {
        assertEquals("opens the dialler to call 0123 456", RiskCheck.reason(Action.Dial("0123 456"), null))
        assertNull(RiskCheck.reason(Action.Dial("0123 456", confirmed = true), null))
        assertNull(RiskCheck.reason(Action.SetTimer(60), null))
    }

    @Test
    fun `descriptions for the history`() {
        assertEquals("find_and_tap \"Display\" in [2]", Action.FindAndTap("Display", 2).describe())
        assertEquals("shortcut set_timer 300s", Action.SetTimer(300).describe())
        assertEquals("shortcut set_alarm 07:05 \"Gym\"", Action.SetAlarm(7, 5, "Gym").describe())
    }

    @Test
    fun `the person shortcuts, call, a WhatsApp chat, a YouTube search`() {
        assertEquals(Action.Call("+234 800 000 4567", "Mummy"),
            parse("""{"action":"shortcut","name":"call","number":"+234 800 000 4567","contact":"Mummy"}"""))
        assertEquals(Action.WhatsAppChat("2348000004567", "I'm late"),
            parse("""{"action":"shortcut","name":"whatsapp_chat","number":"2348000004567","text":"I'm late"}"""))
        assertEquals(Action.SearchYouTube("jollof rice"), parse("""{"action":"shortcut","name":"youtube_search","query":" jollof rice "}"""))
        assertTrue(error("""{"action":"shortcut","name":"whatsapp_chat","number":"+234 800","text":"hi"}""").startsWith("\"number\" must be 7 to 15 digits"))
        // WhatsApp's "Message" row alone is enough: no number to format (Xiaomi tablet).
        assertEquals(Action.WhatsAppChat(null, "I'm late", 77L),
            parse("""{"action":"shortcut","name":"whatsapp_chat","row":77,"text":"I'm late"}"""))
        assertTrue(error("""{"action":"shortcut","name":"whatsapp_chat","text":"hi"}""").startsWith("\"number\" or \"row\" is needed"))
        assertTrue(error("""{"action":"shortcut","name":"call","number":"+234 800 000 4567","contact":""}""").startsWith("\"contact\" is empty"))
        assertEquals("shortcut call \"Mummy\" +234 800 000 4567", Action.Call("+234 800 000 4567", "Mummy").describe())
    }
}
