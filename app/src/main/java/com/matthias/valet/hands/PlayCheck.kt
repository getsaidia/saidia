// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.text.Normalizer

/**
 * Whether what a play goal asked for is playing (goal-met rules: "play <artist or song>" is done only when that artist or song is actually playing).
 *
 * Before this, a play goal ended "Done: it's playing." as soon as any Pause control showed or any
 * sound played: Spotify's mini-player or a YouTube preview could end "play Burna Boy on Spotify"
 * before anything was searched.
 *
 * What's playing comes from Android's media sessions (title, artist, album) when Saidia's
 * Notification access is on, else from the screen: a Pause control with the asked-for words on
 * the same screen, outside any text field (a search box holding them proves nothing).
 */
object PlayCheck {

    /**
     * What a play goal asks for: [words] to find (empty: anything that plays, as "play the current
     * video" or "play music"), the [app] it names if any, and [said], the person's own words for it.
     */
    data class Target(val words: List<String>, val app: String?, val said: String?) {
        val anything get() = words.isEmpty()
    }

    /** One media session playing now: its words, and the app it's in. */
    data class NowPlaying(val title: String?, val artist: String?, val album: String?, val pkg: String?)

    enum class Verdict {
        /** The asked-for thing plays (for "anything": something plays). */
        MATCH,
        /** Something plays, and Android names it: not what was asked. */
        OTHER,
        /** Something plays, but nothing says what (the screen shows Pause without the words). */
        UNCONFIRMED,
        /** Nothing plays. */
        NOT_PLAYING,
        /** The phone can't tell. */
        CANT_TELL,
    }

    /** The apps a play goal can name, as people say them, and Android's package for each. */
    val APPS = linkedMapOf(
        "spotify" to "com.spotify.music",
        "youtube music" to "com.google.android.apps.youtube.music",
        "yt music" to "com.google.android.apps.youtube.music",
        "youtube" to "com.google.android.youtube",
        "audiomack" to "com.audiomack",
        "boomplay" to "com.afmobi.boomplayer",
        "deezer" to "deezer.android.app",
        "soundcloud" to "com.soundcloud.android",
        "apple music" to "com.apple.android.music",
        "vlc" to "org.videolan.vlc",
    )

    private val PLAY = Regex("\\b(?:play|put on|shuffle)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ON_APP = Regex("^(.*?)\\s*\\b(?:on|in|from|with|using|via)\\s+(?:the\\s+)?(${APPS.keys.joinToString("|") { Regex.escape(it) }})(?:\\s+app)?$",
        RegexOption.IGNORE_CASE)

    /** Words that don't say what to play: "the", "my", "song", "last"… */
    private val FILLER = setOf(
        "the", "a", "an", "my", "me", "some", "something", "anything", "it", "this", "that", "these", "those", "again",
        "song", "songs", "music", "track", "tracks", "tune", "tunes", "video", "videos", "playlist", "album", "podcast",
        "by", "of", "from", "for", "to", "and", "called", "named", "titled", "artist", "singer", "band",
        "last", "latest", "current", "new", "newest", "recent", "previous", "favourite", "favorite", "liked", "best", "top",
        "i", "was", "were", "am", "playing", "played", "listening", "watching", "watched", "please", "now", "one", "ones",
        "on", "in", "up", "off", "all", "any", "more", "next", "other", "same", "few",
    )

    /** The goal's target, or null if [goal] isn't a play goal. */
    fun target(goal: String): Target? {
        if (!com.matthias.valet.voice.Endings.wantsPlayback(goal)) return null
        val core = com.matthias.valet.voice.Endings.core(goal)
        val what = PLAY.find(core)?.groupValues?.get(1)?.trim() ?: return Target(emptyList(), null, null) // "resume"
        val onApp = ON_APP.matchEntire(what)
        val thing = (onApp?.groupValues?.get(1) ?: what).trim().trimEnd(',', '.')
        val app = onApp?.groupValues?.get(2)?.lowercase()?.let { APPS[it] }
        val words = words(thing).filter { it !in FILLER }
        return Target(words, app, thing.takeIf { words.isNotEmpty() })
    }

    /** [target] with the person's answer to "What would you like me to play?" as what to play. */
    fun answered(target: Target, answer: String): Target {
        val words = words(answer).filter { it !in FILLER }
        if (words.isEmpty() || words.size > MAX_ANSWER_WORDS) return target
        return target.copy(words = words, said = answer.trim().trimEnd('.', '!'))
    }

    /** The whole answer is a no, said once or more: "nothing", "Nothing nothing", "no thanks"; not "Nothing Compares 2 U". */
    private val NO = Regex("^(?:(?:no|nope|nah|nothing|none|never ?mind|cancel|stop|forget it|not now|don'?t|not anything)[\\s,.!]*)+" +
        "(?:thanks|thank you)?[\\s.!]*$", RegexOption.IGNORE_CASE)

    /** Whether an answer says not to play anything ("nothing", "no", "never mind"). */
    fun declines(answer: String?): Boolean = answer != null && NO.containsMatchIn(answer.trim())

    /**
     * The verdict now. [sessions]: the media sessions playing (null: Saidia can't read them);
     * [screen]: the screen text; [audio]: Android's isMusicActive (null: can't tell).
     */
    fun verdict(target: Target, sessions: List<NowPlaying>?, screen: String?, audio: Boolean?): Verdict {
        val shown = PlayingScreen.of(screen)
        val onScreen = shown == true && (target.anything || matches(target.words, nearPause(screen)))
        if (sessions != null && sessions.isNotEmpty()) {
            if (target.anything) return Verdict.MATCH
            if (sessions.any { matches(target.words, listOfNotNull(it.title, it.artist, it.album).joinToString(" ")) }) return Verdict.MATCH
            // A session's words can lag a moment behind its player's screen.
            return if (onScreen && audio != false) Verdict.MATCH else Verdict.OTHER
        }
        if (shown == true) return if (onScreen) Verdict.MATCH else Verdict.UNCONFIRMED
        if (audio == true) return if (target.anything) Verdict.MATCH else Verdict.UNCONFIRMED
        return when {
            sessions != null -> Verdict.NOT_PLAYING // Android lists no session playing
            shown == false || audio == false -> Verdict.NOT_PLAYING
            else -> Verdict.CANT_TELL
        }
    }

    /**
     * Whether [text] holds the asked-for [words]: all of them for one or two, else all but one in
     * three (a title said with an extra word still counts).
     */
    fun matches(words: List<String>, text: String): Boolean {
        if (words.isEmpty()) return true
        val have = words(text).toSet()
        val found = words.count { it in have }
        val need = if (words.size <= 2) words.size else words.size - words.size / 3
        return found >= need
    }

    /**
     * The lines around each Pause control, without text fields: a player shows its song and artist
     * beside its controls. Words anywhere else prove nothing: Spotify's artist page names Burna Boy at
     * its top while its mini-player plays someone else (Xiaomi tablet),
     * and a search box holds the words before anything plays.
     */
    private fun nearPause(screen: String?): String {
        val lines = screen.orEmpty().lines()
        val near = mutableSetOf<Int>()
        lines.forEachIndexed { i, line -> if (PlayingScreen.of(line) == true) near += (i - BEFORE).coerceAtLeast(0)..(i + AFTER).coerceAtMost(lines.lastIndex) }
        return near.sorted().map { lines[it] }.filterNot { FIELD.containsMatchIn(it) }.joinToString("\n")
    }

    /** How many lines before and after a Pause control count as its player's. */
    private const val BEFORE = 6
    private const val AFTER = 3

    private val FIELD = Regex("^\\[\\d+] (?:text field|password field)\\b")

    /** Lower-case words without accents: "Beyoncé" is "beyonce". */
    fun words(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .split(Regex("[^\\p{L}\\p{N}']+")).map { it.trim('\'') }.filter { it.isNotEmpty() }

    private const val MAX_ANSWER_WORDS = 10
}
