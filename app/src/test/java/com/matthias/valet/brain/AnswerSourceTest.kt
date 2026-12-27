// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.brain.AnswerSource.Kind
import com.matthias.valet.brain.AnswerSource.Source
import org.junit.Assert.assertEquals
import org.junit.Test

/** Made-up screens in Valet's text, shaped like Gmail's inbox, an opened email and a WhatsApp chat. */
class AnswerSourceTest {

    private val inbox = """
        App: Gmail
        [1] button "Open navigation drawer"
        [2] button "Search in mail"
        [3] list (scrollable: down)
        [4] item "Unread, TechCabal, Fintech funding hits a new high, This week in African tech: three rounds closed and…, 10:32 am"
        [5] item "Exemplo Beispielmann, Lunch on Friday?, Are you free after the meeting? I was thinking…, 9:14 am"
        [6] item "Lagos Library, Your loan is due, Return or renew by Monday, Yesterday"
        [7] button "Compose"
    """.trimIndent()

    private val opened = """
        App: Gmail
        [1] button "Navigate up"
        [2] button "Archive"
        [3] heading "Fintech funding hits a new high"
        [4] text "TechCabal"
        [5] text "to me"
        [6] text "10:32 am"
        [7] text "This week in African tech: three rounds closed and two new funds launched, with most of the money going to payments companies in Lagos and Nairobi. Here is what that means for founders."
        [8] button "Reply"
        [9] button "Forward"
    """.trimIndent()

    private val chat = """
        App: WhatsApp
        [1] button "Navigate up"
        [2] button "Mummy"
        [3] button "Video call"
        [4] button "Voice call"
        [5] list (scrollable: up)
        [6] text "Are you coming home tonight?"
        [7] text "I'll be late, around 9"
        [8] text field "Message"
        [9] button "Voice message"
    """.trimIndent()

    @Test
    fun `a subject read off the inbox is a list row, named by its sender`() {
        assertEquals(Source("TechCabal", Kind.LIST_ROW),
            AnswerSource.of("Your latest email is from TechCabal: “Fintech funding hits a new high”.", inbox))
        assertEquals(Source("Exemplo Beispielmann", Kind.LIST_ROW), AnswerSource.of("Exemplo Beispielmann: Lunch on Friday?", inbox))
        assertEquals(Source("Lagos Library", Kind.LIST_ROW), AnswerSource.of("The subject is “Your loan is due”.", inbox))
    }

    @Test
    fun `the preview line is the body's start, so it asks`() {
        val s = AnswerSource.of("Exemplo Beispielmann asks: are you free after the meeting? I was thinking", inbox)
        assertEquals(Source("Exemplo Beispielmann", Kind.UNKNOWN), s)
    }

    @Test
    fun `an answer no row backs, or that two rows fit, is unknown`() {
        assertEquals(Source(null, Kind.UNKNOWN), AnswerSource.of("You have no new email from your bank.", inbox))
        val twin = inbox.replace("Lagos Library, Your loan is due", "TechCabal, Your loan is due")
        assertEquals(Source(null, Kind.UNKNOWN), AnswerSource.of("It's from TechCabal.", twin))
    }

    @Test
    fun `an opened email is a body, named by its from line`() {
        assertEquals(Source("TechCabal", Kind.BODY),
            AnswerSource.of("TechCabal says three rounds closed and two new funds launched this week.", opened))
        assertEquals(Source(null, Kind.BODY), AnswerSource.of("Three rounds closed this week.", opened))
    }

    @Test
    fun `a conversation is a chat, named by its title`() {
        assertEquals(Source("Mummy", Kind.CHAT), AnswerSource.of("Mummy's last message: “I'll be late, around 9”", chat))
        assertEquals(Source(null, Kind.CHAT), AnswerSource.of("The last message says “I'll be late, around 9”", chat))
    }

    @Test
    fun `a search box isn't a chat's message box`() {
        val withSearch = inbox.replace("[2] button \"Search in mail\"", "[2] text field \"Search in mail\"")
        assertEquals(Kind.LIST_ROW, AnswerSource.of("TechCabal: Fintech funding hits a new high", withSearch).kind)
    }

    @Test
    fun `no answer or no screen is unknown`() {
        assertEquals(Source(null, Kind.UNKNOWN), AnswerSource.of(null, inbox))
        assertEquals(Source(null, Kind.UNKNOWN), AnswerSource.of("TechCabal", null))
    }

    // Gmail 2026.12.07 on the Play emulator, as Valet read it: the test account's
    // inbox, whose rows start "Unread, <sender>, …", and the test mail opened. Its sender is renamed.
    private val playInbox = """
        App: Gmail
        [1] list (scrollable: down · items 1–8)
        [2] button "Open navigation drawer"
        [3] text field "Search in mail" (empty)
        [4] item "Gemini button"
        [5] button "Signed in as Agent Lab test@example.com Account and settings."
        [6] text "Primary"
        [7] item "Tap a sender image to select that conversation."
        [8] button "Dismiss tip"
        [9] item "Unread, Google’s Find Hub, Your Android device will soon join the Find Hub network, Find Hub networ…" (long-press)
        [10] item "Add star" (for "Google’s Find Hub")
        [11] item "Unread, Mail, 5 messages, Address not found Your message wasn't delivered to test@example.com becau…" (long-press)
        [12] item "Add star" (for "Mail")
        [13] item "Unread, Kai Brook, Valet test subject 4821, Test message for the inbox subject-searc…" (long-press)
        [14] item "Add star" (for "Kai Brook")
        [15] item "Unread, Google, ✅ Agent, finish setting up your new Google Account on your Google emulator, Finish …" (long-press)
        [16] item "Add star" (for "Google", 1 of 2)
        [17] item "Unread, Google Phone Verification, Verifying phone numbers on your Google emulator, Making sure you…" (long-press)
        [18] item "Add star" (for "Google Phone Verification")
        [19] item "Unread, Google, ✅ Finish setting up your Linux with Google, Finish your setup, 2:47 AM" (long-press)
        [20] item "Add star" (for "Google", 2 of 2)
        [21] button "Compose"
        [22] image "Mail, 6 new notifications" (selected)
        [23] button "Meet"
    """.trimIndent()

    private val playOpened = """
        App: Gmail
        [1] carousel (scrollable: left, right)
        [2] item "Valet test subject 4821 Inbox" (long-press only)
        [3] item "Add star"
        [4] item "Kai Brook, 3:11 AM" (long-press)
        [5] item "Show contact information for Kai Brook"
        [6] item "to me"
        [7] item "Add emoji reaction" (for "Kai Brook")
        [8] item "Reply" (for "Kai Brook")
        [9] item "More options" (long-press)
        [10] text "Test message for the inbox subject-search task. Please ignore."
        [11] item "Reply" (for "Forward")
        [12] item "Forward"
        [13] item "Add emoji reaction" (for "Forward")
        [14] button "Navigate up"
        [15] button "Archive"
        [16] button "Delete"
        [17] button "Mark unread"
        [18] button "More options" (long-press)
        [19] image "Mail, 5 new notifications" (selected)
        [20] button "Meet"
    """.trimIndent()

    @Test
    fun `on the Play emulator's Gmail, a subject off the inbox is a list row from its sender`() {
        assertEquals(Source("Kai Brook", Kind.LIST_ROW),
            AnswerSource.of("Your latest email from Kai Brook is \u201cValet test subject 4821\u201d.", playInbox))
    }

    @Test
    fun `on the Play emulator's Gmail, an opened mail's words are its body, from its sender`() {
        assertEquals(Source("Kai Brook", Kind.BODY), AnswerSource.of(
            "Kai Brook wrote: \u201cTest message for the inbox subject-search task. Please ignore.\u201d", playOpened))
        // Without the sender's name in the answer, it's still the body, but whose isn't said.
        assertEquals(Kind.BODY, AnswerSource.of("It says: Test message for the inbox subject-search task. Please ignore.", playOpened).kind)
    }
}
