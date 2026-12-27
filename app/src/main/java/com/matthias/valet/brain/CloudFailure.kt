// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Why a cloud step failed, in the PRD's three cases ("When the cloud fails"), each of which may
 * offer to run the task on the phone's own model instead. Anything else (a bad key, a refused
 * request) keeps the cloud's own line, with no offer: the phone wouldn't fix it.
 */
enum class CloudFailure {
    OFFLINE, NOT_RESPONDING, DAILY_LIMIT,
    /**
     * Saidia Cloud's limit for everyone together (the relay's VALET_BUSY_TODAY) is reached, not
     * this phone's own: a tester was told "You've used today's cloud limit".
     */
    EVERYONE_LIMIT,
    /** A request failed on a Wi-Fi Android hasn't validated: likely no internet there ([TaskLoop.NO_INTERNET]). */
    NO_INTERNET;

    companion object {
        /**
         * [e]: what the brain threw; [online]: whether the phone has a working internet connection
         * now (Android's validated network). A refusal means the cloud answered; anything that
         * didn't get an answer is "offline" without a connection, else "not responding".
         */
        fun of(e: BrainOffline, online: Boolean): CloudFailure? = when (e) {
            is CloudProblem -> when (e.kind) {
                GeminiErrors.Kind.QUOTA_DAY -> if (e.code?.contains(EVERYONE_CODE) == true) EVERYONE_LIMIT else DAILY_LIMIT
                GeminiErrors.Kind.BUSY, GeminiErrors.Kind.QUOTA_MINUTE -> NOT_RESPONDING
                else -> null
            }
            is HttpFailed -> if (e.code in 500..599) NOT_RESPONDING else null
            is Unreachable -> if (online) NOT_RESPONDING else OFFLINE
            else -> null
        }

        /**
         * The offer to say for [f], or null: not when the run was on the phone already, not when
         * it sent or called anything (running the goal again could do it twice), and only when the
         * phone's model is installed and can run here ([phoneUsable], asked last: it reads the disk).
         */
        fun offerFor(f: CloudFailure, onPhone: Boolean, mayRerun: Boolean, phoneUsable: () -> Boolean): String? =
            if (onPhone || !mayRerun || !phoneUsable()) null else offer(f)

        // Agreed wording.
        fun offer(f: CloudFailure): String = when (f) {
            OFFLINE -> "I'm offline. Shall I try it on the phone?"
            NOT_RESPONDING -> "The cloud isn't responding. Shall I try it on the phone?"
            DAILY_LIMIT -> "You've used today's cloud limit. Shall I try it on the phone?"
            EVERYONE_LIMIT -> "Saidia Cloud has reached today's limit for everyone. Shall I try it on the phone?" // draft
            NO_INTERNET -> "Your Wi-Fi has no internet. Shall I try it on the phone?" // draft
        }

        /**
         * A daily cap reached, with no phone to offer: when it resets, in the phone's own time and
         * clock format. Valet Cloud resets at midnight UTC; Gemini, with the
         * person's own key ([gemini]), at midnight Pacific time.
         */
        fun capLine(now: java.time.ZonedDateTime, is24Hour: Boolean, gemini: Boolean = false): String =
            (if (gemini) "You've used today's Gemini limit for your key." else "You've used today's cloud limit.") +
                " It resets at " + resetWhen(now, if (gemini) PACIFIC else java.time.ZoneOffset.UTC, is24Hour) + "."

        /** The relay's code for its limit for everyone ([EVERYONE_LIMIT]). */
        const val EVERYONE_CODE = "VALET_BUSY_TODAY"

        /** Saidia Cloud's limit for everyone reached, with no phone to offer: it resets at midnight UTC too. Draft. */
        fun everyoneLine(now: java.time.ZonedDateTime, is24Hour: Boolean): String =
            "Saidia Cloud has reached today's limit for everyone. It resets at " + resetWhen(now, java.time.ZoneOffset.UTC, is24Hour) + "."

        /** A daily limit of either kind: it resets at midnight, so trying again now is a dead end. */
        fun isLimit(f: CloudFailure?) = f == DAILY_LIMIT || f == EVERYONE_LIMIT

        /**
         * The next midnight in [resetZone], as the phone says it ([ClockWords]): "01:00 tonight" (the small hours of
         * the next day), "13:00 today", "19:00 tonight" (this evening), "09:00 tomorrow", or "1:00 am tonight".
         */
        fun resetWhen(now: java.time.ZonedDateTime, resetZone: java.time.ZoneId, is24Hour: Boolean): String {
            val reset = now.withZoneSameInstant(resetZone).toLocalDate().plusDays(1).atStartOfDay(resetZone)
                .withZoneSameInstant(now.zone)
            val time = com.matthias.valet.data.ClockWords.time(reset.toLocalTime(), is24Hour)
            val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), reset.toLocalDate())
            val day = when {
                days == 0L -> if (reset.hour >= EVENING) "tonight" else "today"
                days == 1L && reset.hour < SMALL_HOURS_END -> "tonight"
                days == 1L -> "tomorrow"
                else -> reset.format(java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.ENGLISH))
            }
            return "$time $day"
        }

        private val PACIFIC: java.time.ZoneId = java.time.ZoneId.of("America/Los_Angeles")
        /** From this hour, a time later today is "tonight". */
        private const val EVENING = 18
        /** Before this hour, a time tomorrow is still "tonight" ("1:00 tonight"). */
        private const val SMALL_HOURS_END = 5

        /** Said once a run, when a cloud step has taken [StepDeadline.SLOW_MS]. */
        const val STILL_TRYING = "Still trying"
    }
}

/**
 * The time limits on one cloud step (PRD: say "still trying" after 5 s, stop waiting after 15).
 * Real Valet Cloud and Gemini steps took a median 1.2-1.7 s, at most 8.5 s, in 276 steps on
 * a Xiaomi tablet and the Samsung A10s. The step runs on its own thread; past the
 * limit Valet stops waiting and the late answer is dropped.
 */
class StepDeadline(private val slowMs: Long = SLOW_MS, private val limitMs: Long = LIMIT_MS) : AutoCloseable {
    private val pool = Executors.newCachedThreadPool { Thread(it, "valet-cloud-step").apply { isDaemon = true } }

    /**
     * Runs [ask]; [onSlow] once it has taken [slowMs]; throws [BrainTimeout] past [limit] (this
     * deadline's [limitMs] unless shorter: a Wi-Fi Android hasn't validated, [UNVALIDATED_MS]).
     */
    fun <T> run(host: String, onSlow: () -> Unit, limit: Long = limitMs, ask: () -> T): T {
        val job = pool.submit<T> { ask() }
        try {
            return if (limit <= slowMs) job.get(limit, TimeUnit.MILLISECONDS) else try {
                job.get(slowMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                onSlow()
                job.get(limit - slowMs, TimeUnit.MILLISECONDS)
            }
        } catch (e: TimeoutException) {
            job.cancel(true)
            throw BrainTimeout(((limit + 999) / 1000).toInt(), host)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    override fun close() { pool.shutdownNow() }

    companion object {
        /** "Still trying" at 7 s (at 5 s it came in about half the Samsung's cloud runs). */
        const val SLOW_MS = 7_000L
        const val LIMIT_MS = 15_000L
        /**
         * On a Wi-Fi Android hasn't validated, the request is still sent (some countries block
         * Android's check server, and such a Wi-Fi then works), but waited on only this long.
         */
        const val UNVALIDATED_MS = 6_000L
    }
}
