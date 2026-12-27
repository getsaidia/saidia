// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.OneBreath.Step
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the consent line promises about the held sound, and when it's used. */
class OneBreathTest {

    private fun frame(level: Int) = ShortArray(WakeWord.FRAME) { i -> (if (i % 2 == 0) level else -level).toShort() }
    private val quiet = frame(20)
    private val voice = frame(4000)

    /** A quiet room, then the name, its hit on the last frame. */
    private fun named() = OneBreath().apply {
        repeat(30) { frame(quiet, false) }
        repeat(9) { frame(voice, false) }
        assertEquals(Step.NONE, frame(voice, true))
    }

    @Test
    fun `it never holds more than 3 seconds`() {
        val b = OneBreath()
        repeat(1000) { b.frame(voice, false) }
        assertEquals(OneBreath.HOLD_FRAMES, b.size)
        assertTrue(OneBreath.HOLD_FRAMES * WakeWord.FRAME <= 3.1 * WakeWord.RATE)
    }

    @Test
    fun `still talking after the name, the sound goes to the recogniser and isn't held any more`() {
        val b = named()
        val steps = List(OneBreath.LOOK_FRAMES) { b.frame(voice, false) }
        assertEquals(Step.FEED, steps.last())
        assertTrue(steps.dropLast(1).all { it == Step.NONE })
        val sound = b.take()
        assertEquals(OneBreath.FEED_FRAMES + OneBreath.GAP_FRAMES, sound.size) // back to a pause
        assertArrayEquals(voice, sound.last())
        assertEquals(0, b.size)
    }

    @Test
    fun `quiet after the name, the sound is erased and the usual listen opens`() {
        val b = named()
        val steps = listOf(voice, voice, quiet, quiet, quiet, quiet).map { b.frame(it, false) } // "Felix" may still be ending
        assertEquals(Step.PLAIN, steps.last())
        assertEquals(0, b.size)
    }

    @Test
    fun `dropped, as when the screen goes off, nothing is left, even straight after the name`() {
        val b = named()
        b.drop()
        assertEquals(0, b.size)
        assertTrue(b.take().isEmpty())
        repeat(20) { assertEquals(Step.NONE, b.frame(voice, false)) } // the name before it is forgotten too
    }

    @Test
    fun `the caller's frame isn't kept or changed`() {
        val b = OneBreath()
        val f = frame(4000)
        b.frame(f, false)
        b.drop()
        assertArrayEquals(voice, f)
    }

    /** Memory only: the two classes that touch the held sound have no file or log in their code, and the listener erases it on every pause. */
    @Test
    fun `the held sound has no way to a file or a log`() {
        val dir = listOf("src/main/java", "app/src/main/java").map { File(it, "com/matthias/valet/voice") }.first { it.isDirectory }
        fun code(name: String) = File(dir, name).readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("//.*"), "")
        for (name in listOf("OneBreath.kt", "SoundFeed.kt")) for (way in listOf("java.io.File", "File(", "OutputStream", "Log.", "println", "SharedPreferences", "java.net", "MediaStore"))
            assertFalse("$way in $name", way in code(name))
        val wake = code("WakeWord.kt")
        assertTrue("if (pause != null) { ring.drop(); feed?.close()" in wake)
        assertTrue("screenWentOff = true; ring.drop(); feed?.close()" in wake)
    }

    @Test
    fun `the consent line is the approved one, word for word, and the old one doesn't cover holding sound`() {
        assertEquals("While your screen is on, Saidia listens on this phone for \u201cHey Felix\u201d, even when the Saidia app is closed. " +
            "It holds only the last few seconds of sound, in memory, and keeps erasing them. Nothing is saved or sent anywhere until you say " +
            "\u201cHey Felix\u201d; then what you say with it is used for your request, as when you tap the mic. A quiet notification shows " +
            "while this is on, and it uses some battery.", WakeWordSetting.CONSENT)
        assertFalse(WakeWordSetting.holdAgreed(1))
        assertTrue(WakeWordSetting.holdAgreed(2))
    }

    @Test
    fun `the request is what came after the name`() {
        fun after(s: String) = VoiceName.afterName(s, "Felix")
        assertEquals("what's my battery level", after("Hey Felix what's my battery level"))
        assertEquals("what's my battery level", after("so I told her hey Felix, what's my battery level"))
        assertEquals("what's my battery", after("hey Phoenix what's my battery"))
        assertEquals("open YouTube", after("Helix open YouTube"))
        assertEquals("call Felix", after("Hey Felix call Felix"))
        assertEquals("", after("Hey Felix"))
        assertNull(after("did you see the match last night"))
        assertNull(after(""))
    }

    @Test
    fun `the sound ends after the person goes quiet, not at a pause inside the request`() {
        val b = named()
        val end = SpeechEnd(b.floor)
        repeat(20) { assertFalse(end.frame(voice)) }
        repeat(SpeechEnd.QUIET_FRAMES - 1) { assertFalse(end.frame(quiet)) }
        assertFalse(end.frame(voice))
        repeat(SpeechEnd.QUIET_FRAMES - 1) { assertFalse(end.frame(quiet)) }
        assertTrue(end.frame(quiet))
    }

    @Test
    fun `a recogniser that never finishes is given up in seconds, not 30`() {
        var ended: Long? = null
        var gaveUp = -1L
        for (t in 0L..30_000L step 100) when (OneBreathWait.next(t, 0L, ended)) {
            OneBreathWait.Do.WAIT -> {}
            OneBreathWait.Do.END_SOUND -> ended = t
            OneBreathWait.Do.GIVE_UP -> if (gaveUp < 0) gaveUp = t
        }
        assertEquals(OneBreathWait.NO_WORDS_MS, ended)
        assertEquals(OneBreathWait.NO_WORDS_MS + OneBreathWait.RESULT_MS, gaveUp)
    }

    @Test
    fun `words still coming keep it open, and the quiet end gives the recogniser time to finish`() {
        assertEquals(OneBreathWait.Do.WAIT, OneBreathWait.next(20_000, 19_000, null))
        assertEquals(OneBreathWait.Do.WAIT, OneBreathWait.next(3_000 + OneBreathWait.RESULT_MS - 1, 1_000, 3_000))
        assertEquals(OneBreathWait.Do.WAIT, OneBreathWait.next(6_000, 5_000, 3_000)) // words came after the sound ended
        assertEquals(OneBreathWait.Do.GIVE_UP, OneBreathWait.next(3_000 + OneBreathWait.RESULT_MS, 1_000, 3_000))
    }

    private val weak = WakeSureness(0.2f, 0.15f)
    private val strong = WakeSureness(0.281f, 0.15f)
    private fun case(heard: String?, wake: WakeSureness) = OneBreathWords.of(heard, "Felix", wake)

    @Test
    fun `a strong wake is 1,8 times the live model's threshold, whatever it is`() {
        assertEquals(0.27f, WakeSureness(0f, 0.15f).bar, 0.0005f)
        assertEquals(0.1238f, WakeSureness(0f, 0.0688f).bar, 0.0005f)
        for (score in listOf(0.503f, 0.864f, 0.281f)) assertTrue(WakeSureness(score, 0.15f).strong) // wakes seen in testing
        assertFalse(WakeSureness(0.2f, 0.15f).strong)
        assertTrue(WakeSureness(0.2f, 0.0688f).strong)
        assertTrue(WakeSureness(0.96f, 0.6f).strong) // never out of reach
    }

    @Test
    fun `the words with the name are the request, however sure the wake`() {
        for (wake in listOf(weak, strong)) for (said in listOf("Hey Felix zebra crossing", "hey Phoenix zebra crossing", "Helix, zebra crossing"))
            assertEquals(said, OneBreathWords.Came(OneBreathWords.Case.NAMED, "zebra crossing"), case(said, wake))
    }

    @Test
    fun `without the name, the words count only after a strong wake`() {
        assertEquals(OneBreathWords.Came(OneBreathWords.Case.STRONG, "what's my battery"), case("what's my battery", strong))
        assertEquals(OneBreathWords.Came(OneBreathWords.Case.STRONG, "what's my battery"), case("Hey Phillips what's my battery", strong))
        assertEquals(OneBreathWords.Came(OneBreathWords.Case.WEAK, null), case("and now the weather for the weekend", weak))
    }

    @Test
    fun `the name alone, or nothing, listens again after any wake`() {
        for (wake in listOf(weak, strong)) {
            assertEquals(OneBreathWords.Came(OneBreathWords.Case.NAME_ONLY, null), case("Hey Felix.", wake))
            assertEquals(OneBreathWords.Came(OneBreathWords.Case.NOTHING, null), case(null, wake))
        }
    }

    @Test
    fun `after a weak wake it listens again while the words still come, once they've lacked the name a moment`() {
        val tv = "and now the weather"
        assertFalse(OneBreathWords.giveUpEarly(tv, "Felix", weak, OneBreathWords.MISSING_MS - 1))
        assertTrue(OneBreathWords.giveUpEarly(tv, "Felix", weak, OneBreathWords.MISSING_MS))
        assertFalse(OneBreathWords.giveUpEarly(tv, "Felix", strong, 5_000))
        assertFalse(OneBreathWords.giveUpEarly("hey Felix and now", "Felix", weak, 5_000))
        assertFalse(OneBreathWords.giveUpEarly("and now", "Felix", weak, 5_000)) // too few words to tell
    }

    @Test
    fun `the log line has the case and the numbers, never the words`() {
        assertEquals("score 0.200, bar 0.270", weak.toString())
        assertEquals(5, OneBreathWords.Case.entries.map { it.label }.toSet().size)
    }

    /** Made-up recogniser texts: the wake model heard the name, so the words are the request however it's written. */
    @Test
    fun `the request is found however the recogniser writes the name, and the battery question is answered`() {
        fun r(s: String) = VoiceName.request(s, "Felix")
        for (s in listOf("Hey Phoenix what's my battery", "hey felix, what's my battery?", "Felix. What's my battery", "Hey Phillips what's my battery",
            "Helix what's my battery", "hey fee licks what's my battery", "Hey, what's my battery", "what's my battery", "Felix\u2019s what\u2019s my battery",
            "so I said hey Felix what's my battery")) {
            assertEquals(s, "what's my battery", r(s).lowercase().replace('\u2019', '\'').trimEnd('?'))
            assertEquals(s, com.matthias.valet.hands.PhoneQuestions.Kind.BATTERY, com.matthias.valet.hands.PhoneQuestions.match(r(s)))
        }
        assertEquals("call Felix", r("hey Felix call Felix"))
        assertEquals("open YouTube", r("open YouTube"))
        assertEquals("find my alarm", r("hey find my alarm"))
        assertEquals("text Ada I'm late", r("text Ada I'm late"))
        assertEquals("Turn on dark mode", r("OK Turn on dark mode"))
        for (s in listOf("", "hey", "Hey Felix", "hey Phoenix.", "Phillips", "Hey Phillips", "fee licks")) assertEquals(s, "", r(s))
    }

    private fun loud() = ShortArray(1280) { 4000 }
    private fun framesToEnd(end: SpeechEnd): Int = (1..100).first { end.frame(ShortArray(1280)) }

    @Test
    fun `the pause after the name gets 2 s, the end of a request 1,2 s`() {
        assertEquals(25, framesToEnd(SpeechEnd(-60.0, talked = 2))) // the name's own end, then nothing yet
        assertEquals(15, framesToEnd(SpeechEnd(-60.0, talked = 1).apply { repeat(6) { frame(loud()) } }))
        val paused = SpeechEnd(-60.0, talked = 2)
        repeat(20) { assertFalse(paused.frame(ShortArray(1280))) } // 1.6 s, then the request
        repeat(10) { assertFalse(paused.frame(loud())) }
        assertEquals(15, framesToEnd(paused))
    }

    /** [spoken] frames of unbroken speech up to the hand-off, quiet before; how many the recogniser gets. */
    private fun fed(spoken: Int): Int {
        val b = OneBreath()
        repeat(38) { b.frame(ShortArray(1280), false) }
        repeat(spoken - OneBreath.LOOK_FRAMES) { b.frame(loud(), it == spoken - OneBreath.LOOK_FRAMES - 1) }
        var step = OneBreath.Step.NONE
        repeat(OneBreath.LOOK_FRAMES) { step = b.frame(loud(), false) }
        assertEquals(OneBreath.Step.FEED, step)
        return b.take().size
    }

    @Test
    fun `a late wake's sound goes back to where the person began, not to the middle of a word`() {
        assertEquals(31, fed(20)) // quiet at the 2 s mark: 0.5 s of it and no more
        assertEquals(36, fed(30)) // speech there: back to its start, and the pause before
    }

    /** [spoken] frames of speech, [late] quiet ones, the wake on the last of them, then a quiet look. */
    private fun lateWake(spoken: Int, late: Int): Pair<OneBreath.Step, OneBreath> {
        val b = OneBreath()
        repeat(38) { b.frame(ShortArray(1280), false) }
        repeat(spoken) { b.frame(loud(), late == 0 && it == spoken - 1) }
        repeat(late) { b.frame(ShortArray(1280), it == late - 1) }
        var step = OneBreath.Step.NONE
        repeat(OneBreath.LOOK_FRAMES) { step = b.frame(ShortArray(1280), false) }
        return step to b
    }

    @Test
    fun `a wake that comes after the whole request still passes the request on`() {
        val (step, b) = lateWake(spoken = 20, late = 2) // "Hey Felix, open settings", 1.6 s
        assertEquals(OneBreath.Step.FEED, step)
        assertEquals(20, b.spokenFrames)
        val (said, quiet) = b.soFar
        assertEquals(8, quiet)
        assertEquals(20, b.take().count { OneBreath.db(it) > -60 }) // all of it
        assertEquals(7, framesToEnd(SpeechEnd(-60.0, said, quiet))) // 1.2 s of quiet, most of it already gone
    }

    @Test
    fun `the name alone and quiet still opens the usual listen`() {
        for (spoken in listOf(6, 9, 13)) assertEquals(OneBreath.Step.PLAIN, lateWake(spoken, 0).first)
    }

    @Test
    fun `a recogniser slow to start once doesn't turn one breath off, three in a row do`() {
        val s = OneBreathSupport()
        s.ended(taken = false, ignored = true)
        s.ended(taken = false, ignored = true)
        assertFalse(s.off)
        s.ended(taken = true, ignored = false) // it works after all
        s.ended(taken = false, ignored = true)
        s.ended(taken = false, ignored = false) // too short to tell
        s.ended(taken = false, ignored = true)
        assertFalse(s.off)
        s.ended(taken = false, ignored = true)
        assertTrue(s.off)
    }

    @Test
    fun `without one breath the earlier approved line is shown, word for word, and agreeing to it doesn't cover holding sound`() {
        assertEquals("While your screen is on, Saidia listens on this phone for \u201cHey Felix\u201d, even when it\u2019s closed. " +
            "Nothing is recorded or sent until you say it. A quiet notification shows while this is on, and it uses some battery.",
            WakeWordSetting.consentShown(oneBreath = false))
        assertEquals(WakeWordSetting.CONSENT, WakeWordSetting.consentShown(oneBreath = true))
        assertFalse(WakeWordSetting.holdAgreed(WakeWordSetting.versionAgreed(oneBreath = false)))
        assertTrue(WakeWordSetting.holdAgreed(WakeWordSetting.versionAgreed(oneBreath = true)))
    }
}
