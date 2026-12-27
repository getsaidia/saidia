// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The one place that says what each action is:
 * whether only Saidia's own code may send it, whether it needs the person's OK on the card,
 * whether it runs without the screen, whether it starts another app.
 *
 * [traits] is a `when` over every action with no `else`: an action added to [Action] without
 * its line here doesn't compile, so a new send-type command can't slip past [RiskCheck] by
 * being forgotten. [RiskCheck.always], [Action.trustedOnly], [Action.showsNothing],
 * [PrivateScreens.screenFree] and the service's launch wait all read it.
 *
 * The routes themselves (the sentences each command takes, its check, how the loop treats it)
 * are listed in [Router.ROUTES].
 */
object Commands {

    /** When the person must OK an action first. */
    enum class Card {
        /** Never: it changes nothing for anyone else, or the person finishes it themselves. */
        NONE,
        /** Always, whatever the screen shows ([RiskCheck.always]), until it comes back `confirmed`. */
        ALWAYS,
        /** It works on the screen in front, and [RiskCheck] holds it by what it would touch. */
        BY_SCREEN,
        /** Its own flow asks before the one step that acts ([MessageFlow]: the read-back before Send). */
        OWN_FLOW,
    }

    data class Traits(
        /** Only Saidia's own code and the person's tools may send it, never the model. */
        val trusted: Boolean,
        val card: Card,
        /** It runs without reading or touching the screen in front ([PrivateScreens.screenFree]). */
        val screenFree: Boolean,
        /** It starts another app or a system page: the launch wait applies. */
        val startsApp: Boolean = false,
        /** Its app works unseen (EXTRA_SKIP_UI): no window and no screen change to wait for. */
        val showsNothing: Boolean = false,
        /** It needs Saidia's accessibility service (Saidia Lite has none). */
        val needsService: Boolean = true,
    )

    private val SCREEN = Traits(trusted = false, card = Card.BY_SCREEN, screenFree = false)
    private val MOVE = Traits(trusted = false, card = Card.NONE, screenFree = false)
    private val SYSTEM = Traits(trusted = false, card = Card.NONE, screenFree = true)
    private fun shortcut(card: Card = Card.NONE, startsApp: Boolean = true, showsNothing: Boolean = false) =
        Traits(trusted = true, card = card, screenFree = true, startsApp = startsApp, showsNothing = showsNothing, needsService = false)

    fun traits(action: Action): Traits = when (action) {
        // On the screen in front: RiskCheck reads what they'd touch.
        is Action.Tap, is Action.LongPress, is Action.Type, is Action.Submit, is Action.FindAndTap -> SCREEN
        is Action.Swipe -> SCREEN
        is Action.Scroll, is Action.ScrollToTop, is Action.SetValue -> MOVE
        Action.Back -> MOVE // it goes to the app in front
        // The phone itself, or the loop's own steps.
        Action.Home, Action.OpenQuickSettings, Action.OpenNotifications -> SYSTEM
        Action.Wait, Action.Done -> SYSTEM.copy(needsService = false)
        // A question to the person. Not screen-free: a private screen in front stops it, as before.
        is Action.AskUser -> Traits(trusted = false, card = Card.NONE, screenFree = false, needsService = false)
        is Action.OpenApp -> SYSTEM.copy(startsApp = true, needsService = false)
        // Valet's own route only ([CloseApp]): Recents, read and touched by Saidia's code, never the screen in front.
        is Action.CloseApp -> Traits(trusted = true, card = Card.NONE, screenFree = true)
        is Action.SendMessage -> Traits(trusted = false, card = Card.OWN_FLOW, screenFree = false)
        // Saidia's own shortcuts.
        is Action.SetTimer, is Action.SetAlarm -> shortcut(startsApp = false, showsNothing = true)
        is Action.Torch -> shortcut(startsApp = false, showsNothing = true) // the camera's light: nothing on screen
        // Stop and snooze work unseen, as a timer's set does; the show ones open the Clock app.
        is Action.Clock -> if (action.kind.shows) shortcut() else shortcut(startsApp = false, showsNothing = true)
        is Action.OpenSettingsPage, is Action.SearchYouTube, is Action.PlayFromSearch -> shortcut()
        is Action.WhatsAppChat -> shortcut() // it sends nothing: send_message asks before Send
        is Action.WebSearch, is Action.Directions -> shortcut()
        is Action.Volume -> shortcut(startsApp = false)
        is Action.AddEvent -> shortcut() // it keeps nothing: the person taps Save in their calendar
        is Action.Sms -> shortcut() // it sends nothing: the person taps Send in their messages app
        is Action.Dial, is Action.Call, is Action.WhatsAppCall -> shortcut(card = Card.ALWAYS)
    }

    /** Whether [action] has been OK'd by the person (only the tool or app sets it, after asking). */
    fun confirmed(action: Action): Boolean = when (action) {
        is Action.Tap -> action.confirmed
        is Action.LongPress -> action.confirmed
        is Action.Submit -> action.confirmed
        is Action.FindAndTap -> action.confirmed
        is Action.SendMessage -> action.confirmed
        is Action.Dial -> action.confirmed
        is Action.Call -> action.confirmed
        is Action.WhatsAppCall -> action.confirmed
        else -> false
    }
}
