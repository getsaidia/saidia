// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.data.RunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Valet's bubble says in each state of a task. */
class BubbleTest {

    private val t0 = 1_000_000L

    @Test
    fun `working shows the step in plain words and the time so far, with only Stop on the pill`() {
        val face = Bubble.face(Bubble.Working(2, "tapping \"Search\"", t0, t0 + 3_000), now = t0 + 4_000)
        assertEquals("Step 2: tapping \"Search\"", face.title)
        assertEquals("0:04", face.clock)
        assertEquals(listOf(Bubble.Button.Stop), face.buttons)
        assertTrue(face.opens)
        assertEquals(Bubble.Tone.Busy, face.tone)
    }

    @Test
    fun `a tap opens the working pill out to show Take over`() {
        val w = Bubble.Working(2, "tapping \"Search\"", t0, t0)
        assertEquals(listOf(Bubble.Button.Stop, Bubble.Button.TakeOver, Bubble.Button.Talk), Bubble.face(w, t0 + 1_000, open = true).buttons)
        assertEquals(listOf(Bubble.Button.Stop, Bubble.Button.TakeOver, Bubble.Button.Talk), Bubble.face(w, t0 + 6_000, open = true).buttons)
        // Nothing else opens: the question, a pause and an ending keep their own buttons.
        assertFalse(Bubble.face(Bubble.Asking("Which network?", t0), t0, open = true).opens)
        assertFalse(Bubble.face(Bubble.Paused(2, t0), t0, open = true).opens)
        assertFalse(Bubble.face(Bubble.Ended(RunStatus.Done, "Opened Clock", 2), t0, open = true).opens)
        // Nor the Allow card's pointer: the card has the buttons.
        val card = Bubble.face(w, t0, card = "Saidia wants to tap \"Send\"", open = true)
        assertFalse(card.opens)
        assertEquals(emptyList<Bubble.Button>(), card.buttons)
    }

    @Test
    fun `the pill stays open through one run's steps and closes for anything else`() {
        val w1 = Bubble.Working(1, "opening WhatsApp", t0, t0)
        val w2 = Bubble.Working(2, "tapping \"Search\"", t0, t0 + 3_000)
        assertTrue(Bubble.keepsOpen(w1, w2))
        assertFalse(Bubble.keepsOpen(w1, Bubble.Working(1, "opening WhatsApp", t0 + 60_000, t0 + 60_000))) // a new run
        assertFalse(Bubble.keepsOpen(w2, Bubble.Paused(2, t0)))
        assertFalse(Bubble.keepsOpen(w2, Bubble.Asking("Which Matthias?", t0)))
        assertFalse(Bubble.keepsOpen(null, w1))
        try {
            BubbleBoard.show(w1)
            assertFalse(BubbleBoard.open)
            BubbleBoard.toggleOpen()
            assertTrue(BubbleBoard.open)
            BubbleBoard.show(w2)
            assertTrue(BubbleBoard.open)
            BubbleBoard.show(Bubble.Paused(2, t0)) // Take over: the pause has Hand back and Stop
            assertFalse(BubbleBoard.open)
            BubbleBoard.show(w2)
            BubbleBoard.toggleOpen()
            BubbleBoard.toggleOpen()
            assertFalse(BubbleBoard.open) // a second tap closes it
            BubbleBoard.toggleOpen()
            BubbleBoard.close() // hidden to the dot: it comes back closed
            assertFalse(BubbleBoard.open)
        } finally {
            BubbleBoard.clear()
        }
    }

    @Test
    fun `five seconds without a new step is Still thinking, with Stop still there`() {
        val w = Bubble.Working(3, null, t0, t0 + 10_000)
        assertEquals("Step 3: thinking", Bubble.face(w, now = t0 + 14_999).title)
        val slow = Bubble.face(w, now = t0 + 15_000)
        assertEquals("Still thinking", slow.title)
        assertEquals("Step 3: thinking", slow.detail)
        assertEquals("0:15", slow.clock)
        assertEquals(listOf(Bubble.Button.Stop), slow.buttons)
    }

    @Test
    fun `before step 1 it says what it's doing`() {
        assertEquals("Getting ready on this phone", Bubble.face(Bubble.Working(0, "getting ready on this phone", t0, t0), t0).title)
    }

    @Test
    fun `the Allow card's question shows as Needs you, with the buttons left to the card`() {
        val face = Bubble.face(Bubble.Working(4, "tapping \"Send\"", t0, t0), t0 + 1_000, card = "Saidia wants to tap \"Send\"")
        assertEquals(Bubble.WAITING, face.title)
        assertEquals("Saidia wants to tap \"Send\"", face.detail)
        assertEquals(emptyList<Bubble.Button>(), face.buttons)
    }

    @Test
    fun `the model's question shows with Answer and Stop`() {
        val face = Bubble.face(Bubble.Asking("Which network?", t0), t0)
        assertEquals("Which network?", face.detail)
        assertEquals(listOf(Bubble.Button.Answer, Bubble.Button.Stop), face.buttons)
    }

    @Test
    fun `taken over offers Hand back`() {
        val face = Bubble.face(Bubble.Paused(2, t0), t0 + 61_000)
        assertEquals("Paused: you have the phone", face.title)
        assertEquals("1:01", face.clock)
        assertEquals(listOf(Bubble.Button.HandBack, Bubble.Button.Stop), face.buttons)
    }

    @Test
    fun `an ending offers optional thumbs instead of Did that work, and Try again when it didn't finish`() {
        val ended = Bubble.Ended(RunStatus.Failed, "Stopped at step 4. No progress in 5 steps", 42)
        val face = Bubble.face(ended, t0)
        assertEquals("Didn't finish", face.title)
        assertTrue(face.thumbs)
        // No Yes and No chips, and no Dismiss chip: the X dismisses.
        assertEquals(listOf(Bubble.Button.TryAgain), face.buttons)
        assertEquals("0:42", face.clock)
        val answered = Bubble.face(ended.copy(answered = true), t0)
        assertFalse(answered.thumbs)
        assertEquals(listOf(Bubble.Button.TryAgain), answered.buttons)
        val done = Bubble.face(Bubble.Ended(RunStatus.Done, "Done in 3 steps.", 9), t0)
        assertEquals(Bubble.Tone.Good, done.tone)
        assertTrue(done.thumbs)
        assertEquals(emptyList<Bubble.Button>(), done.buttons)
    }

    @Test
    fun `the thumbs fade after a few seconds, unless a screen reader is on`() {
        val face = Bubble.face(Bubble.Ended(RunStatus.Done, "Opened Clock", 2), t0)
        assertTrue(Bubble.thumbsShown(face, 0, screenReader = false))
        assertTrue(Bubble.thumbsShown(face, Bubble.THUMBS_MS - 1, screenReader = false))
        assertFalse(Bubble.thumbsShown(face, Bubble.THUMBS_MS, screenReader = false))
        assertTrue(Bubble.thumbsShown(face, 60_000, screenReader = true))
        // Once answered, or after an ending Valet explained, there are none to show.
        val answered = Bubble.face(Bubble.Ended(RunStatus.Done, "Opened Clock", 2, answered = true), t0)
        assertFalse(Bubble.thumbsShown(answered, 0, screenReader = true))
    }

    @Test
    fun `the thumbs say what they record, for TalkBack`() {
        assertEquals("It worked", Bubble.Button.Worked.label)
        assertEquals("It didn't work", Bubble.Button.DidNotWork.label)
    }

    @Test
    fun `endings say what it did, or where it stopped and why`() {
        assertEquals("Done in 3 steps.", Bubble.endingText(RunStatus.Done, "Done in 3 steps.", 3, "tapping \"Wi-Fi\""))
        assertEquals("You stopped it at step 2 (tapping \"Search\"). Nothing more will run.",
            Bubble.endingText(RunStatus.Stopped, "Stopped by you.", 2, "tapping \"Search\""))
        assertEquals("You stopped it. Nothing more will run.", Bubble.endingText(RunStatus.Stopped, "Stopped by you.", 0, null))
        // The debug hook's STOP never says "You stopped it".
        assertEquals("A test stopped it at step 2. Nothing more will run.",
            Bubble.endingText(RunStatus.Stopped, com.matthias.valet.brain.TaskLoop.TEST_STOP_LINE, 2, null))
        assertEquals("Stopped at step 5 (scrolling down). No progress in 5 steps",
            Bubble.endingText(RunStatus.Failed, "Stopped: no progress in 5 steps", 5, "scrolling down"))
        assertEquals("Saidia didn't answer: is its accessibility service on?",
            Bubble.endingText(RunStatus.Failed, "Saidia didn't answer: is its accessibility service on?", 0, null))
    }

    @Test
    fun `the three endings`() {
        assertEquals(RunStatus.Done, Bubble.statusOf("done"))
        assertEquals(RunStatus.Stopped, Bubble.statusOf("stopped"))
        assertEquals(RunStatus.Failed, Bubble.statusOf("failed"))
    }

    @Test
    fun `listening shows the words so far, with Cancel`() {
        val face = Bubble.face(Bubble.Listening("tell my mother"), t0)
        assertEquals("tell my mother", face.detail)
        assertEquals(listOf(Bubble.Button.Cancel), face.buttons)
    }

    @Test
    fun `an answer is shown in full, and a private one never on the lock screen`() {
        val summary = "Matthias asks about Friday. Your parcel arrived."
        val face = Bubble.face(Bubble.Ended(RunStatus.Done, "Read 2 notifications.", 4, answer = summary), t0)
        assertEquals(summary, face.answer)
        assertNull(face.detail) // no "Read 2 notifications." line: the answer says what happened
        assertEquals(summary, Bubble.answerShown(face, locked = false))
        assertEquals(Bubble.LOCKED_ANSWER, Bubble.answerShown(face, locked = true))
        // A phone question's answer (battery, time) holds nothing private: the lock screen may show it.
        val battery = Bubble.face(Bubble.Ended(RunStatus.Done, "Answered on the phone.", 1, answer = "Battery is at 67%.", private = false), t0)
        assertEquals("Battery is at 67%.", Bubble.answerShown(battery, locked = true))
        assertNull(Bubble.answerShown(Bubble.face(Bubble.Ended(RunStatus.Done, "Done in 3 steps.", 9), t0), locked = false))
    }

    @Test
    fun `a slow private run offers Switch to cloud behind the tap, others don't`() {
        val slow = Bubble.Working(2, null, t0, t0)
        assertEquals(listOf(Bubble.Button.Stop, Bubble.Button.TakeOver, Bubble.Button.Talk), Bubble.face(slow, t0 + 6_000, open = true).buttons)
        assertEquals(listOf(Bubble.Button.Stop, Bubble.Button.TakeOver, Bubble.Button.Talk, Bubble.Button.SwitchToCloud),
            Bubble.face(slow.copy(canSwitch = true), t0 + 6_000, open = true).buttons)
        // The closed pill has only Stop.
        assertEquals(listOf(Bubble.Button.Stop), Bubble.face(slow.copy(canSwitch = true), t0 + 6_000).buttons)
        // Not while it's moving along: only once it's "Still thinking".
        assertEquals(listOf(Bubble.Button.Stop, Bubble.Button.TakeOver, Bubble.Button.Talk),
            Bubble.face(slow.copy(canSwitch = true), t0 + 1_000, open = true).buttons)
    }

    @Test
    fun `an answer docks at the foot of the screen, and a long one is capped`() {
        assertTrue(Bubble.docked(Bubble.Ended(RunStatus.Done, "Answered on the phone.", 1, answer = "Battery is at 67%.")))
        assertFalse(Bubble.docked(Bubble.Ended(RunStatus.Done, "Opened Clock", 2)))
        assertFalse(Bubble.docked(Bubble.Working(2, null, t0, t0)))
        // A short answer is one row beside its thumbs and X.
        assertTrue(Bubble.shortAnswer("The phone has Android version 11.", offerRead = false))
        // A long one, one with more than one line, or one that offers Read it aloud gets a second row.
        val long = "Your parcel was delivered to the front door, your library book is due on Monday, " +
            "and the team lunch moved to Friday at 1 pm. Two more are from apps."
        assertFalse(Bubble.shortAnswer(long, offerRead = false))
        assertFalse(Bubble.shortAnswer("Matthias: see you Friday\nGift: thanks", offerRead = false))
        assertFalse(Bubble.shortAnswer("Matthias asks about Friday.", offerRead = true))
        assertTrue(Bubble.shortAnswer("x".repeat(Bubble.SHORT_ANSWER_CHARS), offerRead = false))
        assertFalse(Bubble.shortAnswer("x".repeat(Bubble.SHORT_ANSWER_CHARS + 1), offerRead = false))
        // At most three lines before Show all, so the bubble stays under a quarter of the Samsung's screen.
        assertEquals(3, Bubble.ANSWER_LINES)
    }

    @Test
    fun `the X hides a running task, and dismisses or cancels the rest`() {
        assertEquals(Bubble.Close.Hide, Bubble.closeFor(Bubble.Working(2, null, t0, t0)))
        assertEquals(Bubble.Close.Hide, Bubble.closeFor(Bubble.Asking("Which network?", t0)))
        assertEquals(Bubble.Close.Hide, Bubble.closeFor(Bubble.Paused(2, t0)))
        assertEquals(Bubble.Close.Dismiss, Bubble.closeFor(Bubble.Ended(RunStatus.Done, "Opened WhatsApp", 3)))
        assertEquals(Bubble.Close.Cancel, Bubble.closeFor(Bubble.Listening("call")))
        // TalkBack hears that hiding doesn't stop anything.
        assertTrue(Bubble.closeLabel(Bubble.Close.Hide).contains("keeps working"))
    }

    @Test
    fun `a hidden bubble stays hidden through steps, and comes back when it needs the person or ends`() {
        val w1 = Bubble.Working(1, "opening WhatsApp", t0, t0)
        val w2 = Bubble.Working(2, "tapping \"Search\"", t0, t0 + 3_000)
        val ask = Bubble.Asking("Which Matthias?", t0)
        assertFalse(Bubble.bringsBack(w1, w2))
        assertFalse(Bubble.bringsBack(w2, Bubble.Paused(2, t0)))
        assertFalse(Bubble.bringsBack(Bubble.Paused(2, t0), w2))
        assertTrue(Bubble.bringsBack(w2, ask))
        assertFalse(Bubble.bringsBack(ask, ask.copy()))
        assertTrue(Bubble.bringsBack(ask, ask.copy(question = "Which chat?")))
        assertFalse(Bubble.bringsBack(ask, w2)) // carrying on after the answer
        assertTrue(Bubble.bringsBack(w2, Bubble.Ended(RunStatus.Failed, "Stopped at step 2", 9)))
        // A new task after an ending starts with the whole bubble.
        assertTrue(Bubble.bringsBack(Bubble.Ended(RunStatus.Done, "Done", 3), w1))
        assertTrue(Bubble.bringsBack(null, w1))
    }

    @Test
    fun `the dot says it's still working and where Stop is, so hiding never looks like stopping`() {
        val w = Bubble.Working(2, "tapping \"Search\"", t0, t0)
        val face = Bubble.face(w, t0)
        assertEquals("Still working \u00b7 tap to see, or Stop in the notification", Bubble.hiddenLine(w, face, notice = true))
        assertEquals("Still working \u00b7 tap to see or stop", Bubble.hiddenLine(w, face, notice = false))
        assertEquals("Saidia is still working: Step 2: tapping \"Search\". Tap to show the bubble, with Stop", Bubble.dotLabel(w, face))
        val ask = Bubble.Asking("Which Matthias?", t0)
        assertEquals("Needs you \u00b7 tap to see", Bubble.hiddenLine(ask, Bubble.face(ask, t0), notice = true))
        assertEquals("Saidia needs you: Which Matthias?. Tap to show the bubble", Bubble.dotLabel(ask, Bubble.face(ask, t0)))
        val paused = Bubble.Paused(2, t0)
        assertEquals("Paused \u00b7 tap to carry on", Bubble.hiddenLine(paused, Bubble.face(paused, t0), notice = true))
    }

    @Test
    fun `the board hides on the X, keeps it through steps, and shows it again for a card or the ending`() {
        try {
            BubbleBoard.show(Bubble.Working(1, "opening WhatsApp", t0, t0))
            BubbleBoard.close()
            assertTrue(BubbleBoard.hidden)
            BubbleBoard.show(Bubble.Working(2, "typing", t0, t0 + 2_000))
            assertTrue(BubbleBoard.hidden)
            BubbleBoard.card = "Send \u201con my way\u201d to Mum?"
            assertFalse(BubbleBoard.hidden) // the card needs the person: the bubble points at it
            BubbleBoard.card = null
            BubbleBoard.close()
            BubbleBoard.unhide()
            assertFalse(BubbleBoard.hidden) // a tap on the dot
            BubbleBoard.close()
            BubbleBoard.show(Bubble.Ended(RunStatus.Done, "Sent", 12))
            assertFalse(BubbleBoard.hidden)
            // On an ending the X dismisses: it goes to the task side as Dismiss.
            var tapped: Bubble.Button? = null
            BubbleBoard.onTap = { tapped = it }
            BubbleBoard.close()
            assertEquals(Bubble.Button.Dismiss, tapped)
            assertFalse(BubbleBoard.hidden)
        } finally {
            BubbleBoard.onTap = {}
            BubbleBoard.card = null
            BubbleBoard.clear()
        }
    }

    @Test
    fun `no thumbs after an ending Valet explained`() {
        val refused = Bubble.face(Bubble.Ended(RunStatus.Failed, "Saidia can't call on Telegram yet.", 0, explained = true), t0)
        assertFalse(refused.thumbs)
        assertEquals(emptyList<Bubble.Button>(), refused.buttons)
        val offline = Bubble.face(Bubble.Ended(RunStatus.Failed, "The brain didn't answer.", 60, explained = true, retryable = true), t0)
        assertFalse(offline.thumbs)
        assertEquals(listOf(Bubble.Button.TryAgain), offline.buttons)
        // An ordinary failure still offers them.
        assertTrue(Bubble.face(Bubble.Ended(RunStatus.Failed, "Gave up.", 9), t0).thumbs)
    }

    @Test
    fun `no phone model offers Download, not Try again, and stays up for the tap`() {
        val missing = Bubble.face(Bubble.Ended(RunStatus.Failed, "The phone's model isn't downloaded yet.", 0, explained = true,
            retryable = true, modelMissing = true), t0)
        assertEquals(listOf(Bubble.Button.Download), missing.buttons)
        assertFalse(missing.thumbs)
        assertTrue(Bubble.Button.Download in Bubble.ACTIONS)
    }

    @Test
    fun `a task that needs signing in offers Sign in, and stays up for the tap`() {
        val face = Bubble.face(Bubble.Ended(RunStatus.Failed, "Saidia Cloud needs you to sign in with Google.", 0, explained = true, signIn = true), t0)
        assertEquals(listOf(Bubble.Button.SignIn), face.buttons)
        assertFalse(face.thumbs)
        assertTrue(Bubble.Button.SignIn in Bubble.ACTIONS)
    }

    @Test
    fun `an ending isn't shown over Valet's own screen`() {
        try {
            BubbleBoard.show(Bubble.Ended(RunStatus.Done, "Opened Clock", 2))
            BubbleBoard.valetInFront(true) // the person comes back to Valet: Home's Last task says it
            assertEquals(null, BubbleBoard.state)
            BubbleBoard.show(Bubble.Ended(RunStatus.Failed, "Saidia can't call on Telegram yet.", 0, explained = true))
            assertEquals(null, BubbleBoard.state)
            val working = Bubble.Working(1, null, t0, t0)
            BubbleBoard.show(working) // a run under way still shows
            assertEquals(working, BubbleBoard.state)
        } finally {
            BubbleBoard.valetInFront(false)
            BubbleBoard.clear()
        }
    }

    @Test fun `a question Valet is listening for says so, the same question stays put`() {
        val t0 = 1_000L
        val asking = Bubble.Asking("Who is your mother in your contacts?", t0)
        assertEquals(Bubble.WAITING, Bubble.face(asking, t0).title)
        val listening = asking.copy(listening = true)
        assertEquals(com.matthias.valet.voice.AskAloud.LISTENING_TITLE, Bubble.face(listening, t0).title)
        assertEquals(asking.question, Bubble.face(listening, t0).detail)
        assertFalse(Bubble.bringsBack(asking, listening))
    }

    @Test
    fun `a chat answer says Answering while it's said, then Answered, never Done`() {
        val chat = Bubble.Ended(RunStatus.Done, "Answered.", 2, answer = "About 384,400 km away.", private = false, chat = true)
        assertEquals("Answering", Bubble.face(chat, t0, speaking = true).title)
        assertEquals("Answered", Bubble.face(chat, t0).title)
        assertEquals("About 384,400 km away.", Bubble.answerShown(Bubble.face(chat, t0, speaking = true), locked = false))
        // A task's ending stays Done, spoken or not.
        assertEquals("Done", Bubble.face(chat.copy(chat = false), t0, speaking = true).title)
    }

    @Test
    fun `the thumbs wait while the answer is being said, then fade as usual`() {
        val face = Bubble.face(Bubble.Ended(RunStatus.Done, "Answered.", 2, answer = "Paris.", chat = true), t0)
        assertTrue(Bubble.thumbsShown(face, 60_000, screenReader = false, speaking = true))
        assertTrue(Bubble.thumbsShown(face, Bubble.THUMBS_MS - 1, screenReader = false))
        assertFalse(Bubble.thumbsShown(face, Bubble.THUMBS_MS, screenReader = false))
        // An ending with no thumbs doesn't grow them by speaking.
        assertFalse(Bubble.thumbsShown(face.copy(thumbs = false), 0, screenReader = false, speaking = true))
    }

    @Test
    fun `an ending whose time is up closes by itself without the person's X, which stops the voice`() {
        val taps = mutableListOf<Bubble.Button>()
        val before = BubbleBoard.onTap
        BubbleBoard.onTap = { taps += it }
        try {
            val ended = Bubble.Ended(RunStatus.Done, "Answered.", 2, answer = "Paris.", chat = true)
            BubbleBoard.show(ended)
            BubbleBoard.timeUp(ended)
            assertNull(BubbleBoard.state)
            assertEquals(emptyList<Bubble.Button>(), taps)
            // Something newer is up by then: it stays.
            val working = Bubble.Working(0, "starting", t0, t0)
            BubbleBoard.show(working)
            BubbleBoard.timeUp(ended)
            assertEquals(working, BubbleBoard.state)
            // The person's own X is the tap that stops the voice.
            BubbleBoard.show(ended)
            BubbleBoard.close()
            assertEquals(listOf(Bubble.Button.Dismiss), taps)
        } finally { BubbleBoard.onTap = before; BubbleBoard.clear() }
    }

    @Test
    fun `an ending waits for the voice, but not for ever`() = kotlinx.coroutines.runBlocking {
        var waited = 0L
        Bubble.untilQuiet({ waited < 3_000 }) { waited += it }
        assertEquals(3_000L, waited)
        waited = 0
        Bubble.untilQuiet({ false }) { waited += it }
        assertEquals(0L, waited)
        // A speech engine that never says it's done.
        Bubble.untilQuiet({ true }) { waited += it }
        assertEquals(Bubble.VOICE_WAIT_MS, waited)
        assertTrue(Bubble.waitsForVoice(true, Bubble.VOICE_WAIT_MS - 1))
        assertFalse(Bubble.waitsForVoice(true, Bubble.VOICE_WAIT_MS))
    }

    @Test
    fun `only an answer being said is Answering, not Saidia's other lines`() {
        assertTrue(com.matthias.valet.voice.Utterance.isAnswer("valet-answer-123"))
        assertFalse(com.matthias.valet.voice.Utterance.isAnswer("valet-123"))
        assertFalse(com.matthias.valet.voice.Utterance.isAnswer("valet-ask-123"))
        assertFalse(com.matthias.valet.voice.Utterance.isAnswer(null))
    }
}
