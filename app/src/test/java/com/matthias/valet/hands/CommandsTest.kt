// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The command registry ([Commands], [Router.ROUTES]) says the same as the lists it replaced:
 * trusted-only, the card, screen-free, starts an app, shows nothing, and the loop's route sets.
 */
class CommandsTest {

    /** One of every action. */
    private val all: List<Action> = listOf(
        Action.Tap(1), Action.LongPress(1), Action.Type(1, "x"), Action.Scroll(Direction.Down), Action.ScrollToTop(),
        Action.Swipe(Direction.Left), Action.Submit(), Action.SetValue(1, 50), Action.OpenApp("Clock"), Action.Back, Action.Home,
        Action.OpenQuickSettings, Action.OpenNotifications, Action.Wait, Action.AskUser("which one?"), Action.Done,
        Action.FindAndTap("Display"), Action.SendMessage("Matthias", "hi"), Action.SetTimer(60), Action.Torch(true),
        Action.SetAlarm(6, 30), Action.OpenSettingsPage("wifi"), Action.Dial("123"), Action.Call("+2348000004567", "Matthias"),
        Action.WhatsAppCall(5, "Matthias"), Action.WhatsAppChat("2348000004567", "hi"), Action.SearchYouTube("piano"),
        Action.PlayFromSearch("Burna Boy", "com.spotify.music"), Action.Clock(ClockKind.STOP_ALARM),
        Action.AddEvent("Dentist", "friday", 900), Action.WebSearch("bus times"), Action.Directions("the station"), Action.Volume("up"),
    )

    private fun names(pick: (Action) -> Boolean) = all.filter(pick).map { it::class.simpleName }.toSet()

    @Test
    fun `every action is listed once`() {
        assertEquals(all.size, all.map { it::class }.toSet().size)
    }

    @Test
    fun `trusted-only is the shortcut list it was`() {
        assertEquals(setOf("SetTimer", "Torch", "SetAlarm", "OpenSettingsPage", "Dial", "Call", "WhatsAppCall", "WhatsAppChat",
            "SearchYouTube", "PlayFromSearch", "Clock", "AddEvent", "WebSearch", "Directions", "Volume"), names { it.trustedOnly })
    }

    @Test
    fun `screen-free is the list it was`() {
        assertEquals(setOf("OpenApp", "Home", "OpenQuickSettings", "OpenNotifications", "Wait", "Done", "Torch", "SetTimer", "SetAlarm",
            "OpenSettingsPage", "SearchYouTube", "PlayFromSearch", "Dial", "Call", "WhatsAppCall", "WhatsAppChat", "Clock", "AddEvent", "WebSearch", "Directions", "Volume"),
            names { PrivateScreens.screenFree(it) })
    }

    @Test
    fun `starts an app and shows nothing are the lists they were`() {
        assertEquals(setOf("OpenApp", "OpenSettingsPage", "SearchYouTube", "PlayFromSearch", "Dial", "Call", "WhatsAppChat", "WhatsAppCall", "AddEvent", "WebSearch", "Directions"),
            names { Commands.traits(it).startsApp })
        assertEquals(setOf("SetAlarm", "SetTimer", "Clock", "Torch"), names { Action.showsNothing(it) })
        // The show ones open the Clock app; stop and snooze work unseen.
        assertTrue(Commands.traits(Action.Clock(ClockKind.SHOW_ALARMS)).startsApp)
        assertTrue(!Action.showsNothing(Action.Clock(ClockKind.SHOW_TIMERS)))
    }

    @Test
    fun `every action marked for the card asks until it is confirmed`() {
        assertEquals(setOf("Dial", "Call", "WhatsAppCall"), names { Commands.traits(it).card == Commands.Card.ALWAYS })
        for (a in all.filter { Commands.traits(it).card == Commands.Card.ALWAYS }) assertNotNull(a.describe(), RiskCheck.always(a))
        assertNull(RiskCheck.always(Action.Dial("123", confirmed = true)))
        assertNull(RiskCheck.always(Action.Call("+2348000004567", "Matthias", confirmed = true)))
        assertNull(RiskCheck.always(Action.WhatsAppCall(5, "Matthias", confirmed = true)))
        for (a in all.filter { Commands.traits(it).card != Commands.Card.ALWAYS }) assertNull(a.describe(), RiskCheck.always(a))
    }

    @Test
    fun `the card's lines are the ones it had`() {
        assertEquals("opens the dialler to call 123", RiskCheck.always(Action.Dial("123")))
        assertEquals("calls Matthias (+2348000004567)", RiskCheck.always(Action.Call("+2348000004567", "Matthias")))
        assertEquals("calls Matthias on WhatsApp (video)", RiskCheck.always(Action.WhatsAppCall(5, "Matthias", video = true)))
    }

    @Test
    fun `send_message keeps its own read-back and screen actions keep the screen rules`() {
        assertEquals(Commands.Card.OWN_FLOW, Commands.traits(Action.SendMessage("Matthias", "hi")).card)
        assertEquals(setOf("Tap", "LongPress", "Type", "Swipe", "Submit", "FindAndTap"), names { Commands.traits(it).card == Commands.Card.BY_SCREEN })
    }

    @Test
    fun `the loop's route sets are the ones it had`() {
        assertEquals(setOf("reminder", "alarm", "timer", "torch", "clock", "volume"), Router.named(Router.Treat.ACTING))
        assertEquals(setOf("youtube_search", "call", "settings_page", "play_search", "youtube_play", "clock_show", "calendar_add"), Router.named(Router.Treat.LAUNCH))
        assertEquals(setOf("play_search", "youtube_play"), Router.named(Router.Treat.PLAY))
    }

    @Test
    fun `route names are unique and every match names its route`() {
        val names = Router.ROUTES.map { it.name }
        assertEquals(names.size, names.toSet().size)
        for (request in listOf("set a timer for 5 minutes", "wake me at 6:30", "go home", "turn on the torch", "go back",
                "open wifi settings", "call 08000004567", "play Burna Boy on Spotify", "play Burna Boy on YouTube", "search YouTube",
                "search YouTube for piano", "open WhatsApp", "open wifi", "stop the alarm", "show my alarms", "add dentist to my calendar on Friday at 3", "google bus times", "navigate to the station", "volume up",
                "what's the weather tomorrow?", "how do I get to the station", "remind me to call Mum in 20 minutes")) {
            val m = Router.route(request)
            assertNotNull(request, m)
            assertTrue("$request -> ${m!!.pattern}", m.pattern in names)
        }
    }
}
