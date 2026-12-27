// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * "Hey Felix, what's my battery?" in one breath: the last [HOLD_FRAMES] of
 * sound (3 s), held while the wake listener runs, so the words said straight after the name aren't lost.
 *
 * What the person agreed to ([WakeWordSetting.CONSENT]) is what this does: memory only, old sound
 * erased as new comes, all of it erased on any pause ([drop]: the screen off, a call, the switch off).
 * It has no file, log or network path; only a [SoundFeed] made after the name gets the sound.
 *
 * After the name it looks at [LOOK_FRAMES] more: still talking, and the sound goes to the recogniser
 * ([Step.FEED], no start sound over their words); quiet, and it's erased and the usual listen opens
 * with its start sound ([Step.PLAIN]). Quiet, but with [SENTENCE_FRAMES] of speech up to there: the wake
 * came at the end of the whole request, so that goes to the recogniser too ("open settings" was erased, and the
 * listen after it heard nothing). Plain Kotlin, so it's tested without a phone.
 */
class OneBreath {

    enum class Step { NONE, FEED, PLAIN }

    private val held = ArrayDeque<ShortArray>()
    private var looking = -1
    private var floorDb = 0.0
    private var talked = 0

    /** How loud the quiet between words was at the last name, for [SpeechEnd]. */
    val floor: Double @Synchronized get() = floorDb

    /** Frames held now, for the tests. */
    val size: Int @Synchronized get() = held.size

    /** One frame of the mic; [hit]: the name was heard as it ended. The frame itself isn't kept, a copy is. */
    @Synchronized
    fun frame(frame: ShortArray, hit: Boolean): Step {
        held.addLast(frame.copyOf())
        while (held.size > HOLD_FRAMES) held.removeFirst().fill(0)
        if (looking < 0) {
            if (!hit) return Step.NONE
            looking = 0
            talked = 0
            // The quiet between words, not the voice: the 20th percentile of the held frames.
            floorDb = held.map(::db).sorted().let { it[it.size / 5] }
            return Step.NONE
        }
        looking++
        // The first frames may still be the end of "Felix".
        if (looking > SKIP_FRAMES && db(frame) >= maxOf(floorDb + OVER_FLOOR_DB, MIN_SPEECH_DB)) talked++
        if (looking < LOOK_FRAMES) return Step.NONE
        looking = -1
        measure()
        if (talked >= TALK_FRAMES || spoken >= SENTENCE_FRAMES) return Step.FEED
        drop()
        return Step.PLAIN
    }

    private var spoken = 0
    private var quietNow = 0

    /** Frames of unbroken speech up to the look's end, pauses under [GAP_FRAMES] included. */
    val spokenFrames: Int @Synchronized get() = spoken

    /** Where [SpeechEnd] starts: what's been said since the name (a whole sentence counts), and the quiet so far. */
    val soFar: Pair<Int, Int> @Synchronized get() = (if (spoken >= SENTENCE_FRAMES) SpeechEnd.SAID_FRAMES else talked) to quietNow

    private fun measure() {
        val over = maxOf(floorDb + OVER_FLOOR_DB, MIN_SPEECH_DB)
        var i = held.size - 1
        quietNow = 0
        while (i >= 0 && db(held[i]) < over) { i--; quietNow++ }
        spoken = 0
        var n = 0
        var gap = 0
        while (i >= 0 && gap < GAP_FRAMES) { n++; if (db(held[i]) < over) gap++ else { gap = 0; spoken = n }; i-- }
    }

    /**
     * After [Step.FEED]: the last [FEED_FRAMES], the name included, for the recogniser. Further back
     * while the sound there is unbroken speech, to the last pause: a wake that came late, at the end of
     * a quick request, had its start cut ("Youtube" for "open YouTube"). Nothing stays held here.
     */
    @Synchronized
    fun take(): List<ShortArray> {
        val over = maxOf(floorDb + OVER_FLOOR_DB, MIN_SPEECH_DB)
        var from = (held.size - FEED_FRAMES).coerceAtLeast(0)
        var quiet = 0
        while (from > 0 && quiet < GAP_FRAMES) { from--; if (db(held[from]) < over) quiet++ else quiet = 0 }
        val out = held.drop(from).map { it.copyOf() }
        drop()
        return out
    }

    /** Erases everything held. Any thread. */
    @Synchronized
    fun drop() {
        held.forEach { it.fill(0) }
        held.clear()
        looking = -1
    }

    companion object {
        /** 80 ms each: 3 s. "The last few seconds", as the consent line says. */
        const val HOLD_FRAMES = 38
        /** 2 s: the name, and little of what came before it. */
        const val FEED_FRAMES = 25
        /** 0.5 s: a pause between sentences, longer than the one after "Felix,". */
        const val GAP_FRAMES = 6
        /** 1.2 s: "Hey Felix" alone was 0.5 to 1.1 s in nearly all of our test takes. */
        const val SENTENCE_FRAMES = 15
        const val LOOK_FRAMES = 6
        const val SKIP_FRAMES = 2
        const val TALK_FRAMES = 2
        const val OVER_FLOOR_DB = 8.0
        const val MIN_SPEECH_DB = -60.0

        fun db(frame: ShortArray): Double {
            var sum = 0.0
            for (v in frame) sum += v.toDouble() * v
            return 20 * log10(sqrt(sum / frame.size.coerceAtLeast(1)).coerceAtLeast(1.0) / 32768)
        }
    }
}

/**
 * Whether the person has finished: [QUIET_FRAMES] of the live sound in a row no louder than the room
 * ([floorDb]), the [quiet] before it began included. Until they've said [SAID_FRAMES] since the wake ([talked]: already said by then), it may
 * be the pause after the name, so [PAUSE_FRAMES]: on a Xiaomi tablet the sound was
 * ended 1.2 s after the wake, before the request came.
 */
class SpeechEnd(floorDb: Double, private var talked: Int = 0, private var quiet: Int = 0) {
    private val over = maxOf(floorDb + OneBreath.OVER_FLOOR_DB, OneBreath.MIN_SPEECH_DB)
    /** How much was said after the wake, for the log. */
    val saidMs: Int get() = talked * 80

    fun frame(frame: ShortArray): Boolean {
        if (OneBreath.db(frame) < over) quiet++ else { quiet = 0; talked++ }
        return quiet >= if (talked >= SAID_FRAMES) QUIET_FRAMES else PAUSE_FRAMES
    }

    companion object {
        /** 1.2 s: longer than the pauses inside a request. */
        const val QUIET_FRAMES = 15
        /** 2 s: the pause between the name and the request. */
        const val PAUSE_FRAMES = 25
        /** 0.5 s: more than the end of the name. */
        const val SAID_FRAMES = 6
    }
}

/**
 * How long a one-breath listen waits. On a Xiaomi tablet the recogniser took the
 * sound and never gave a final result, so Saidia sat for its whole 30 s limit. With no new words for
 * [NO_WORDS_MS] the sound is ended, which tells the recogniser there's no more; with no result
 * [RESULT_MS] after the sound ended, Saidia goes on with the words so far, or the usual listen.
 */
object OneBreathWait {
    enum class Do { WAIT, END_SOUND, GIVE_UP }

    const val NO_WORDS_MS = 4_000L
    const val RESULT_MS = 2_500L

    /** [lastWordsAt]: when words last came, or the listen's start. [endedAt]: when the sound ended, or null. */
    fun next(now: Long, lastWordsAt: Long, endedAt: Long?): Do = when {
        endedAt != null -> if (now - maxOf(endedAt, lastWordsAt) >= RESULT_MS) Do.GIVE_UP else Do.WAIT
        now - lastWordsAt >= NO_WORDS_MS -> Do.END_SOUND
        else -> Do.WAIT
    }
}

/**
 * Whether the phone's recogniser takes the sound it's given. One that never reads it, [MOST] times in
 * a row, can't: the usual listen until Saidia restarts. Once wasn't enough to tell: on
 * a Xiaomi tablet every request said with the name was lost, and one slow start was enough for that.
 */
class OneBreathSupport {
    private var ignored = 0
    val off: Boolean @Synchronized get() = ignored >= MOST

    /** A listen given the sound has ended. Neither [taken] nor [ignored]: too short to tell. */
    @Synchronized
    fun ended(taken: Boolean, ignored: Boolean) {
        if (taken) this.ignored = 0 else if (ignored) this.ignored++
    }

    companion object { const val MOST = 3 }
}

/** How sure the wake model was: [score] as the name was heard, and the live model's own [threshold] (its format note). */
data class WakeSureness(val score: Float, val threshold: Float) {
    /** A wake at least this sure is trusted without the name in the words. Below 1, so a high threshold can still be strong. */
    val bar: Float get() = (threshold * STRONG).coerceAtMost(0.95f)
    val strong: Boolean get() = score >= bar
    override fun toString() = "score %.3f, bar %.3f".format(java.util.Locale.ROOT, score, bar)

    companion object {
        /** It may change: times the live threshold, so it follows a model change. */
        const val STRONG = 1.8f
    }
}

/**
 * What the words said with "Hey Felix" come to: with the name in them, or
 * nearly, they're the request. Without it they are only after a strong wake ([WakeSureness]), since a
 * weak one may be a television. Otherwise Saidia listens again, with its start sound.
 */
object OneBreathWords {
    enum class Case(val label: String) {
        NOTHING("nothing heard, listening again"),
        NAME_ONLY("the name only, listening again"),
        NAMED("a request, with the name"),
        STRONG("a request without the name, after a strong wake"),
        WEAK("words without the name, after a weak wake, listening again"),
    }

    data class Came(val case: Case, val request: String?)

    fun of(heard: String?, name: String, wake: WakeSureness): Came {
        if (heard.isNullOrBlank()) return Came(Case.NOTHING, null)
        val request = VoiceName.request(heard, name)
        return when {
            request.isBlank() -> Came(Case.NAME_ONLY, null)
            VoiceName.afterName(heard, name) != null -> Came(Case.NAMED, request)
            wake.strong -> Came(Case.STRONG, request)
            else -> Came(Case.WEAK, null)
        }
    }

    /**
     * Whether the words so far are already enough to listen again, while the person may still be
     * talking: after a weak wake, [MISSING_WORDS] or more with no name in them for [MISSING_MS]
     * (the recogniser corrects its first guesses, and the name may follow words said before it).
     */
    fun giveUpEarly(soFar: String, name: String, wake: WakeSureness, forMs: Long): Boolean =
        lacksName(soFar, name, wake) && forMs >= MISSING_MS

    fun lacksName(soFar: String, name: String, wake: WakeSureness): Boolean =
        !wake.strong && soFar.trim().split(Regex("\\s+")).size >= MISSING_WORDS && VoiceName.afterName(soFar, name) == null

    /**
     * What to do with a request said in one breath, once the name is off it (seen in testing: "From" went to the
     * model, which opened an app nobody asked for). [known]: a command or answer
     * Saidia has without the model. [app]: it's exactly an installed app's name.
     */
    enum class Next { GO, OPEN_APP, ASK }

    /**
     * The app a short request means to open, or null: its name alone ("Youtube"), or after something
     * close to "open" ("opened YouTube", "a pen YouTube"). Never after another word, which may ask for more.
     */
    fun appToOpen(request: String, app: (String) -> Boolean): String? {
        val words = request.trim().trimEnd('.', '!', '?', ',').split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > APP_WORDS + 2) return null
        for (skip in 0..minOf(2, words.size - 1)) {
            if (skip > 0 && words.take(skip).joinToString("").lowercase().trim(',', '.') !in LIKE_OPEN) continue
            val name = words.drop(skip).joinToString(" ")
            if (words.size - skip <= APP_WORDS && app(name)) return name
        }
        return null
    }

    private val LIKE_OPEN = setOf("opened", "opening", "opens", "apen", "ohpen", "upin", "open", "hopen", "hoping", "openthe", "openup")

    /** For the log: how long the request is and whether it starts as commands do, never its words. */
    fun shape(request: String): String =
        "${request.trim().split(Regex("\\s+")).size} words, starts with a command word: ${if (VoiceName.startsWithCommand(request)) "yes" else "no"}"

    fun next(request: String, known: (String) -> Boolean, app: (String) -> Boolean): Next {
        val words = request.trim().lowercase().split(Regex("\\s+")).map { it.trim(',', '.', '!', '?') }.filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> Next.ASK
            known(request) -> Next.GO
            appToOpen(request, app) != null -> Next.OPEN_APP
            words.size == 1 || words.all { it in FILLER } -> Next.ASK
            else -> Next.GO
        }
    }

    /**
     * The request in words heard after a weak wake, or null when they aren't clearly one: the wake may
     * have been a call or a television, so its talk must not become a task.
     * Clear: something Saidia knows without the model, an app's name, the name said again with a request,
     * or words that start as a command does.
     */
    fun clear(heard: String, name: String, known: (String) -> Boolean, app: (String) -> Boolean): String? {
        if (TalkTurn.soundsLikeReply(heard)) return null
        val request = VoiceName.request(heard, name)
        return request.takeIf {
            when (next(request, known, app)) {
                Next.OPEN_APP -> true
                Next.ASK -> false
                Next.GO -> known(request) || VoiceName.afterName(heard, name) != null ||
                    (VoiceName.startsWithCommand(request) && request.trim().substringBefore(' ').lowercase().trim(',', '.') !in SMALL)
            }
        }
    }

    /** Start some requests ("the torch on"), but any talk too, so not enough after a weak wake. */
    private val SMALL = setOf("the", "in", "on", "no", "yes", "next")

    /** Misses so far when the words with the name gave no request: the name alone was no miss, so it gets both listens. */
    fun missesAfter(case: Case): Int = if (case == Case.NAME_ONLY) 0 else 1

    /** Said when the words weren't a request, only after a strong wake. Draft. */
    const val ASK_LINE = "What would you like me to do?"
    private const val APP_WORDS = 3
    private val FILLER = setOf("a", "an", "and", "as", "at", "but", "by", "for", "from", "if", "in", "into", "is", "it", "of", "on", "or",
        "so", "that", "the", "then", "there", "this", "to", "uh", "um", "was", "with", "hey", "hi", "oh", "well", "yeah")

    const val MISSING_WORDS = 3
    const val MISSING_MS = 700L
}
