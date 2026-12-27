// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.PlayCheck.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayCheckTest {

    @Test
    fun `a play goal's target is what it names, and the app`() {
        val t = PlayCheck.target("Can you play Burna Boy on Spotify please")!!
        assertEquals(listOf("burna", "boy"), t.words)
        assertEquals("com.spotify.music", t.app)
        assertEquals("Burna Boy", t.said)
        assertEquals(listOf("burna", "boy"), PlayCheck.target("play Last Last by Burna Boy")!!.words)
        assertEquals("com.google.android.apps.youtube.music", PlayCheck.target("put on Wizkid in YouTube Music")!!.app)
        assertEquals(listOf("beyonce"), PlayCheck.target("play Beyoncé")!!.words)
    }

    @Test
    fun `a play goal that names nothing plays anything`() {
        for (goal in listOf("Can you open YouTube and play the last video I was playing", "Play the current video", "play some music",
            "Can you play my", "resume", "shuffle my liked songs on Spotify")) {
            assertTrue(goal, PlayCheck.target(goal)!!.anything)
        }
        assertNull(PlayCheck.target("How do I play chess"))
        assertNull(PlayCheck.target("Open the Play Store"))
    }

    @Test
    fun `the person's answer fills in what to play, and no means nothing`() {
        val t = PlayCheck.target("Can you play my")!!
        assertEquals(listOf("burna", "boy"), PlayCheck.answered(t, "Burna Boy").words)
        assertEquals(t, PlayCheck.answered(t, "the music"))
        for (no in listOf("nothing", "Nothing nothing", "no", "never mind", "Nope.", "no thanks")) assertTrue(no, PlayCheck.declines(no))
        assertFalse(PlayCheck.declines("Nothing Compares 2 U"))
    }

    private val burna = PlayCheck.target("play Burna Boy on Spotify")!!
    private val anything = PlayCheck.target("play some music")!!
    private fun session(title: String, artist: String) = PlayCheck.NowPlaying(title, artist, null, "com.spotify.music")

    @Test
    fun `Android's media sessions say whether it's the asked-for thing`() {
        assertEquals(Verdict.MATCH, PlayCheck.verdict(burna, listOf(session("Last Last", "Burna Boy")), null, true))
        assertEquals(Verdict.OTHER, PlayCheck.verdict(burna, listOf(session("Essence", "Wizkid")), null, true))
        assertEquals(Verdict.MATCH, PlayCheck.verdict(anything, listOf(session("Essence", "Wizkid")), null, true))
        assertEquals(Verdict.NOT_PLAYING, PlayCheck.verdict(burna, emptyList(), null, null))
    }

    @Test
    fun `without sessions, the player's Pause and the words on the same screen say it`() {
        val player = "App: Spotify\n[1] text \"Last Last\"\n[2] text \"Burna Boy\"\n[3] button \"Pause\""
        assertEquals(Verdict.MATCH, PlayCheck.verdict(burna, null, player, null))
        // Spotify's mini-player playing someone else: playing, but not what was asked.
        val mini = "App: Spotify\n[1] text \"Essence\"\n[2] text \"Wizkid\"\n[3] button \"Pause\""
        assertEquals(Verdict.UNCONFIRMED, PlayCheck.verdict(burna, null, mini, null))
        // The words only in the search box, with a preview playing: not a match.
        val results = "App: YouTube\n[1] text field \"Search YouTube\" (contains \"burna boy\")\n[2] button \"Pause video\""
        assertEquals(Verdict.UNCONFIRMED, PlayCheck.verdict(burna, null, results, null))
        assertEquals(Verdict.NOT_PLAYING, PlayCheck.verdict(burna, null, "App: Spotify\n[1] text \"Burna Boy\"\n[2] button \"Play\"", null))
        assertEquals(Verdict.CANT_TELL, PlayCheck.verdict(burna, null, "App: Spotify", null))
        assertEquals(Verdict.UNCONFIRMED, PlayCheck.verdict(burna, null, "App: Spotify", true))
        assertEquals(Verdict.MATCH, PlayCheck.verdict(anything, null, "App: Spotify", true))
    }

    @Test
    fun `a long title still counts with one word missing in three`() {
        val words = PlayCheck.words("Love Nwantiti Ah Ah Ah")
        assertTrue(PlayCheck.matches(words.distinct(), "CKay - Love Nwantiti (Ah Ah Ah)"))
        assertTrue(PlayCheck.matches(listOf("love", "nwantiti", "remix"), "Love Nwantiti"))
        assertFalse(PlayCheck.matches(listOf("burna", "boy"), "Burna"))
    }
}
