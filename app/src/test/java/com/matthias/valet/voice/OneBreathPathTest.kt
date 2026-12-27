// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.hands.PhoneQuestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bug B (Xiaomi tablet): "Hey Felix, what's my battery?" in one breath ended in
 * "didn't catch that". The words through every step Tasks.talkListen and Tasks.start take, made-up
 * recogniser texts: the request must come out as a phone question.
 */
class OneBreathPathTest {
    private val texts = listOf("hey felix, what's my battery?", "Hey Felix what's my battery", "Felix. What's my battery",
        "Hey Felix what\u2019s my battery", "hey phoenix what's my battery", "Hey Felix, what is my battery level?",
        // Bug A: the wake model heard the name, the recogniser didn't write it (tries 1, 3 and 5).
        "what's my battery", "hey what's my battery", "Phoenix what's my battery", "fee licks what's my battery",
        "Felicks, what's my battery?", "hey Alex what's my battery", "Helix what's my battery")

    @Test
    fun `one breath, each way of writing it, is a phone question`() {
        for (said in texts) {
            val rest = VoiceName.request(said, VoiceName.DEFAULT)
            assertTrue(said, rest.isNotBlank())
            assertFalse(said, TalkTurn.soundsLikeReply(rest))
            val goal = (TalkTurn.meaning(rest, paused = false) as? TalkTurn.Meant.Goal)?.text
            assertNotNull(said, goal)
            val started = VoiceName.strip(goal!!, VoiceName.DEFAULT)
            assertNotNull("$said -> $started", PhoneQuestions.match(started))
        }
    }

    @Test
    fun `the request keeps its own words`() {
        assertEquals("what's my battery?", VoiceName.request("hey felix, what's my battery?", VoiceName.DEFAULT))
        assertEquals("What's my battery", VoiceName.request("Felix. What's my battery", VoiceName.DEFAULT))
    }

    @Test
    fun `the name alone, however it is written, is no request`() {
        for (said in listOf("hey felix", "Felix", "hey phoenix", "Hey", "fee licks")) assertEquals(said, "", VoiceName.request(said, VoiceName.DEFAULT))
    }

    private fun next(request: String) = OneBreathWords.next(request,
        known = { PhoneQuestions.match(it) != null || com.matthias.valet.hands.Router.route(it) != null },
        app = { com.matthias.valet.hands.AppMatch.pick(listOf("YouTube", "WhatsApp", "Play Store"), listOf("a", "b", "c"), it, strict = true) != null })

    @Test
    fun `name-like words before the first command word go, so it opens without the model`() {
        for (said in listOf("If Alex open YouTube", "Alex open YouTube", "hey if Alex open YouTube", "fee licks open YouTube", "Hey Felix, open YouTube")) {
            val rest = VoiceName.request(said, VoiceName.DEFAULT)
            assertEquals(said, "open YouTube", rest)
            assertEquals(said, "open_app", com.matthias.valet.hands.Router.route(rest)?.pattern)
            assertEquals(said, OneBreathWords.Next.GO, next(rest))
        }
    }

    @Test
    fun `other words before a command word stay`() {
        for (said in listOf("YouTube play some jazz", "Tomorrow remind me to pay rent", "My sister call her", "First open YouTube", "I want you to open YouTube", "Email Sam and call him"))
            assertEquals(said, VoiceName.request(said, VoiceName.DEFAULT))
    }

    @Test
    fun `an app's name alone opens it`() {
        for (said in listOf("Youtube", "YouTube.", "You Tube", "Play Store", "What's App")) assertEquals(said, OneBreathWords.Next.OPEN_APP, next(said))
        assertEquals("open_app", com.matthias.valet.hands.Router.route("Open Youtube")?.pattern)
    }

    @Test
    fun `words that ask for nothing are asked about, never given to the model`() {
        for (said in listOf("From", "from.", "and the", "Banana", "", "Open")) assertEquals(said, OneBreathWords.Next.ASK, next(said))
        for (said in listOf("what's my battery", "open YouTube", "order food on Chowdeck", "dark mode", "find me a recipe")) assertEquals(said, OneBreathWords.Next.GO, next(said))
    }

    @Test
    fun `an app's name after something like open opens it, after another word it doesn't`() {
        val apps = { n: String -> com.matthias.valet.hands.AppMatch.pick(listOf("YouTube", "Settings"), listOf("a", "b"), n, strict = true) != null }
        for (said in listOf("opened YouTube", "a pen YouTube", "up in Youtube.", "Youtube", "opening You Tube")) assertTrue(said, OneBreathWords.appToOpen(said, apps) != null)
        for (said in listOf("uninstall YouTube", "close YouTube", "not YouTube", "delete Settings", "opened my mail", "")) assertEquals(said, null, OneBreathWords.appToOpen(said, apps))
    }

    @Test
    fun `the log's shape of a request has no words in it`() {
        assertEquals("2 words, starts with a command word: yes", OneBreathWords.shape("open YouTube"))
        assertEquals("3 words, starts with a command word: yes", OneBreathWords.shape("what's my battery"))
        assertEquals("1 words, starts with a command word: no", OneBreathWords.shape("From"))
    }

    private fun clear(heard: String) = OneBreathWords.clear(heard, VoiceName.DEFAULT,
        known = { PhoneQuestions.match(it) != null || com.matthias.valet.hands.Router.route(it) != null },
        app = { com.matthias.valet.hands.AppMatch.pick(listOf("YouTube", "WhatsApp"), listOf("a", "b"), it, strict = true) != null })

    @Test
    fun `after a weak wake a clear request still goes on`() {
        for (said in listOf("what's my battery", "open YouTube", "Youtube", "remind me to pay rent", "Call Sam", "find me a recipe",
            "please order some food")) assertEquals(said, said, clear(said))
        assertEquals("jazz for the evening", clear("Hey Felix, jazz for the evening")) // the name said again
    }

    @Test
    fun `after a weak wake other talk is dropped`() {
        for (said in listOf("and now the weather for the weekend", "I think that makes sense for us", "the meeting is at three", "yes exactly",
            "no I don't think so", "in that case we wait", "From", "", "Hey Felix", "Your alarm is set for 6:30", "Here's what I found"))
            assertEquals(said, null, clear(said))
    }

    @Test
    fun `nothing heard or a stranger's words use up a listen, the name alone doesn't`() {
        assertEquals(1, OneBreathWords.missesAfter(OneBreathWords.Case.NOTHING))
        assertEquals(1, OneBreathWords.missesAfter(OneBreathWords.Case.WEAK))
        assertEquals(0, OneBreathWords.missesAfter(OneBreathWords.Case.NAME_ONLY))
    }
}
