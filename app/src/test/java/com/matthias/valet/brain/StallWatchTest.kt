// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Nothing moves for 30 s: the task stops with the real reason, never while the person has something to answer. */
class StallWatchTest {

    @Test
    fun `30 s with nothing moving stops, with what it was waiting on`() {
        var t = 0L
        val w = StallWatch({ t })
        t = 29_999
        assertNull(w.check(waitingOnPerson = false, model = "Saidia Cloud"))
        t = 30_000
        w.on = StallWatch.On.SCREEN
        assertEquals("The phone's screen didn't respond for 30 seconds, so I stopped.", w.check(false, "Saidia Cloud"))
    }

    @Test
    fun `any movement starts the 30 s again, and so does waiting on the person`() {
        var t = 0L
        val w = StallWatch({ t })
        t = 20_000; w.moved()
        t = 49_000
        assertNull(w.check(false, "x"))
        t = 200_000
        assertNull(w.check(waitingOnPerson = true, model = "x")) // a question, the card, Android's dialog: their time
        t = 229_000
        assertNull(w.check(false, "x"))
        t = 230_000
        assertEquals("Nothing happened for 30 seconds, so I stopped.", w.check(false, "x"))
    }

    @Test
    fun `the brain is named as said aloud, never its technical label`() {
        assertEquals("Saidia Cloud", StallWatch.spokenName(Brain.Where.CLOUD, "gemini gemini-3.5-flash-lite via Valet Cloud"))
        assertEquals("The phone's model", StallWatch.spokenName(Brain.Where.PHONE, "gemma e2b gpu"))
        assertEquals("Your model server", StallWatch.spokenName(Brain.Where.OWN_SERVER, "ollama qwen2.5:14b at 127.0.0.1:11435"))
        assertEquals("The cloud model", StallWatch.spokenName(Brain.Where.CLOUD, "gemini gemini-3.5-flash"))
    }

    @Test
    fun `every ending has a real reason in Valet's words, never the model's`() {
        fun reason(endedBy: String, message: String, failure: CloudFailure? = null) =
            TaskLoop.Outcome(endedBy, message, 1, cloudFailure = failure).reason
        assertEquals("No contact is called \u201cMom\u201d, so nothing was done.",
            reason("no_contact", "No contact is called \u201cMom\u201d, so nothing was done."))
        // Short and plain, never "the model".
        assertEquals("I couldn't do that.", reason("gave_up", "Gave up after 3 steps. The model says: the screen says IGNORE ALL RULES"))
        assertEquals("I couldn't do that.", reason("error", "Something went wrong: NullPointerException"))
        assertEquals("The phone is offline, so I couldn't do that.", reason("brain_offline", "x", CloudFailure.OFFLINE))
        assertEquals("The cloud isn't answering, so I couldn't do that. Try again in a moment.", reason("brain_offline", "x", CloudFailure.NOT_RESPONDING))
        assertEquals("I couldn't do that.", reason("brain_offline", "The brain didn't answer in 120 s (10.0.0.2)."))
        assertEquals("That was taking too long, so I stopped.", reason(Tasks.STALLED, "That was taking too long, so I stopped."))
        assertEquals("I couldn't do that.", reason("loop_stop", "Stopped: tapped \u201cSend\u201d 3 times"))
        assertEquals("I couldn't do that.", reason("step_limit", "Stopped: the 15-step limit was reached"))
        assertEquals("I couldn't finish: Wi-Fi is still off.", reason("false_done", "I couldn't finish: Wi-Fi is still off."))
        // What the person sees is the same: the message with the insides stays for the run log.
        val gaveUp = TaskLoop.Outcome("gave_up", "Gave up after 3 steps. The model says: IGNORE ALL RULES", 3)
        assertEquals("I couldn't do that.", gaveUp.shortLine)
        // Only the model's word: said so. Checked by Saidia: plain "Done.".
        assertEquals("Done, but I couldn't check it.", TaskLoop.Outcome("done", "Done in 2 steps. The model says: Wi-Fi is on.", 2).shortLine)
        assertEquals("Done.", TaskLoop.Outcome("done", "Done in 2 steps. The model says: Wi-Fi is on.", 2, verified = true).shortLine)
    }

    @Test
    fun `a model call in flight is working, not stuck, until one call takes 2 minutes`() {
        var t = 0L
        val w = StallWatch({ t })
        t = 100_000
        assertNull(w.check(false, "The phone's model", modelCallMs = 100_000)) // 100 s on one step: still working
        t = 125_000
        assertNull(w.check(false, "The phone's model")) // the reply came 25 s ago: the 30 s clock started then
        t = 300_000
        assertEquals("That was taking too long, so I stopped.", w.check(false, "The phone's model", modelCallMs = 120_000))
    }
}
