// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.matthias.valet.hands.Notifications
import com.matthias.valet.hands.Redactor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Task 8: which goals ask for the notifications, what the model is given, and the code's fallback. */
class NotificationDigestTest {

    private val now = 1_800_000_000_000L
    private fun note(app: String, title: String, text: String, minAgo: Long, pkg: String = app.lowercase(),
                     ongoing: Boolean = false, summary: Boolean = false) =
        Notifications.Note(app, pkg, title, text, now - minAgo * 60_000, ongoing, summary)

    @Test
    fun `which goals ask for a digest`() {
        assertTrue(NotificationDigest.isAsk("What are my new notifications?"))
        assertTrue(NotificationDigest.isAsk("read my notifications"))
        assertTrue(NotificationDigest.isAsk("what did I miss"))
        assertFalse(NotificationDigest.isAsk("turn off notifications for WhatsApp"))
        assertFalse(NotificationDigest.isAsk("open notification settings"))
        assertFalse(NotificationDigest.isAsk("open the notifications"))
        assertFalse(NotificationDigest.isAsk("open WhatsApp"))
    }

    /**
     * Heard on a Xiaomi tablet, singular too: each must reach the reader, so none may be
     * taken first by a phone question, a routed command or a person task ([Tasks.start]'s order).
     */
    @Test
    fun `the goals heard on the tablet reach the notification reader`() {
        for (goal in listOf("summarise my notification", "Summarise my notification.", "my notification",
                "My notifications", "summarize my notifications", "Summarise my notifications", "read my notification",
                "what are my notifications?", "any notifications?", "check my notifications")) {
            assertNull(goal, com.matthias.valet.hands.PhoneQuestions.match(goal))
            assertNull(goal, com.matthias.valet.hands.Router.route(goal))
            assertFalse(goal, TaskLoop.codeOnly(goal))
            assertTrue(goal, NotificationDigest.isAsk(goal))
        }
    }

    @Test
    fun `ongoing, summaries, Valet's own and empty ones are left out, newest first`() {
        val picked = Notifications.select(listOf(
            note("WhatsApp", "Mummy", "Are you coming?", 5),
            note("Spotify", "Now playing", "Song", 1, ongoing = true),
            note("WhatsApp", "2 new messages", "", 4, summary = true),
            note("Saidia", "Saidia is working", "Stop", 0, pkg = "com.matthias.valet"),
            note("Gmail", "", "", 3),
            note("Calendar", "Standup", "in 10 minutes", 2),
        ), "com.matthias.valet")
        assertEquals(listOf("Calendar", "WhatsApp"), picked.map { it.app })
        assertEquals("Calendar \u00b7 Standup: in 10 minutes (2 min ago)\nWhatsApp \u00b7 Mummy: Are you coming? (5 min ago)",
            Notifications.text(picked, now))
    }

    @Test
    fun `the code's count when there's no model`() {
        assertEquals("No new notifications.", Notifications.count(emptyList()))
        assertEquals("3 notifications: WhatsApp (2), Gmail.", Notifications.count(listOf(
            note("WhatsApp", "A", "x", 1), note("Gmail", "B", "y", 2), note("WhatsApp", "C", "z", 3))))
    }

    private class OneReply(val reply: String?, override val where: Brain.Where = Brain.Where.CLOUD) : Brain {
        var seen = ""
        override val label = "test"
        override fun ask(system: String, user: String, schema: JSONObject): Reply {
            seen = user
            return Reply(reply ?: throw BrainOffline("No internet"), 1.0)
        }
    }

    @Test
    fun `the model sums up, private names hidden and put back`() {
        val brain = OneReply("""{"summary": "<PRIVATE_1> asks if you're coming."}""")
        val r = NotificationDigest.summarise(brain, listOf(note("WhatsApp", "Matthias Testerson", "Are you coming?", 5)), now, Redactor(listOf("Matthias Testerson")))
        assertFalse(brain.seen, "Matthias Testerson" in brain.seen)
        assertEquals("Matthias Testerson asks if you're coming.", r.message)
        assertTrue(r.byModel)
    }

    @Test
    fun `a brain that fails leaves the count`() {
        val r = NotificationDigest.summarise(OneReply(null), listOf(note("WhatsApp", "A", "x", 1)), now)
        assertEquals("1 notification: WhatsApp.", r.message)
        assertFalse(r.byModel)
        assertEquals("No internet", r.error)
    }

    @Test
    fun `the summary is read from either reply form`() {
        assertEquals("Two messages.", NotificationDigest.summaryOf("""{"summary": "Two messages."}"""))
        assertEquals("Two messages.", NotificationDigest.summaryOf("""{"goal_met": true, "reason": "Two messages.", "action": "done"}"""))
        assertNull(NotificationDigest.summaryOf("not json"))
    }

    @Test
    fun `what's said aloud is only the count`() {
        assertEquals("You have 6 notifications. The summary is on screen", com.matthias.valet.voice.VoiceLines.forNotifications(6))
        assertEquals("You have 1 notification. The summary is on screen", com.matthias.valet.voice.VoiceLines.forNotifications(1))
        assertEquals("No new notifications", com.matthias.valet.voice.VoiceLines.forNotifications(0))
        assertEquals("I need notification access first. Open Saidia to turn it on", com.matthias.valet.voice.VoiceLines.forOutcome("needs_access"))
    }

    @Test
    fun `an outcome's short line leaves its answer out`() {
        val done = TaskLoop.Outcome("done", "Done in 3 steps. The model says: Jordan says see you at 6", 3,
            answer = "Jordan says see you at 6", headline = "Done in 3 steps.")
        assertEquals("Done in 3 steps.", done.shortLine)
        assertEquals("I couldn't do that.", TaskLoop.Outcome("gave_up", "Gave up after 2 steps.", 2).shortLine)
    }

    @org.junit.Test
    fun `the debug count and the digest use the same rule`() {
        val own = "com.matthias.valet"
        fun n(pkg: String, title: String = "t", ongoing: Boolean = false, summary: Boolean = false) =
            com.matthias.valet.hands.Notifications.Note("App", pkg, title, "", 0L, ongoing, summary)
        val shade = listOf(n("android", "USB debugging connected", ongoing = true), n(own, "Saidia is listening"),
            n("com.whatsapp", summary = true), n("com.whatsapp", "Mum"), n("com.google.android.gm", ""))
        val counted = shade.count { com.matthias.valet.hands.Notifications.worthTelling(it, own) }
        org.junit.Assert.assertEquals(1, counted)
        org.junit.Assert.assertEquals(counted, com.matthias.valet.hands.Notifications.select(shade, own).size)
    }
}
