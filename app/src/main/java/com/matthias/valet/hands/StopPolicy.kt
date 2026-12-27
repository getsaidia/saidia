// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * When a task must stop, decided by code, not the model. One copy for
 * every loop: the desktop test tool and the task suite get its verdicts from Valet over the script
 * link, and the app's own loop will use it directly (stage 3).
 *
 * Before an action ([before]):
 * - the model picks the same action on the same screen: the 2nd time it runs with a warning
 *   ([Verdict.Warn]); the 3rd time it isn't run and the task stops ("repeat")
 * - the model waits [waitsInARow] times in a row and wants to wait again: stop ("waits")
 *
 * After a step ([after]), a ladder for each signal: a hint, then a
 * warning, as a "Saidia: …" line the model sees with the next screen, then a stop:
 * - steps in a row that failed ("failed …", "not run …", an unusable reply) or changed nothing
 *   on screen, in any mix: hint 2, stop 3 (3 steps with no progress, not 15). A pure run of one keeps its kind
 *   ("failures", "unchanged");
 *   a mix stops as "stalled"
 * - steps in a row without a screen not seen before: hint 4, warn 6, stop 8
 * - the step limit: "5 steps left" with 5 left, a warning with 2 or fewer left, stop at the limit
 *
 * "Same screen" compares [gist]s: the screen without element numbers or any digits, so a
 * ticking clock doesn't make a screen new. "Changed nothing" compares [changeView]s, which keep
 * the digits (only the clock's time is masked): typing 1500 on a timer's keypad or 12 into a
 * calculator changes only digits, and isn't a step that changed nothing. Only the model's own actions count towards
 * repeats and waits; a person typing an action resets the waits.
 */
class StopPolicy(
    private val repeatWarn: Int = 2,
    private val repeatStop: Int = 3,
    private val waitsInARow: Int = 3,
) {
    sealed class Verdict {
        data object Go : Verdict()
        /** Run it, and add [text] to its result so the model sees it. */
        data class Warn(val text: String) : Verdict()
        /** Don't run anything more. [kind]: repeat, waits, failures, unchanged, stalled, no_progress or step_limit. */
        data class Stop(val kind: String, val message: String) : Verdict()
    }

    /** How a step went, for the ladders. */
    enum class Outcome { Ok, Failed, Unchanged }

    /** After a step: a stop, or a line for the model's next view ("Saidia: …"), or neither. */
    data class After(val stop: Verdict.Stop? = null, val note: String? = null)

    private val picked = HashMap<Pair<String, String>, Int>()
    private val screens = HashSet<String>()
    private var stale = 0
    private var waits = 0
    private var failures = 0
    private var unchanged = 0
    /** Steps in a row that failed or changed nothing, in any mix. */
    private var stalled = 0
    private var doneRefused = 0

    /** A new task: forget everything, and count its first screen as seen. */
    fun start(firstScreen: String) {
        picked.clear()
        screens.clear()
        stale = 0
        waits = 0
        failures = 0
        unchanged = 0
        stalled = 0
        doneRefused = 0
        screens += firstScreen
    }

    /**
     * The model said done, and the task's checks say otherwise ([GoalChecks], phase 1.5): the
     * first time the done is refused ([Verdict.Warn] with "not done: …", and the run goes on);
     * the second time the task stops ("false_done").
     */
    fun falseDone(why: String): Verdict {
        doneRefused++
        return if (doneRefused >= 2) Verdict.Stop("false_done", "the model said done twice, but $why")
        else Verdict.Warn("not done: $why")
    }

    /**
     * Before an action runs (ask_user included). [action] is its short form as the model
     * chose it, [screen] the gist of the screen the model was shown.
     */
    fun before(action: String, isWait: Boolean, screen: String, byModel: Boolean): Verdict {
        val repeats = if (byModel) (picked.getOrDefault(action to screen, 0) + 1).also { picked[action to screen] = it } else 0
        waits = if (byModel && isWait) waits + 1 else 0
        return when {
            repeats >= repeatStop -> Verdict.Stop("repeat",
                "the model picked \"$action\" on this same screen $repeats times without getting anywhere")
            waits > waitsInARow -> Verdict.Stop("waits",
                "the model waited $waitsInARow times in a row and wanted to wait again")
            repeats >= repeatWarn -> Verdict.Warn(REPEAT_WARNING)
            else -> Verdict.Go
        }
    }

    /**
     * After step [step] of at most [limit] ended on [screen] with [outcome]. [countProgress]:
     * a model is in the loop and the step got a usable action (an invalid reply counts as a
     * failure and towards the limit, but not towards progress).
     */
    /**
     * A step past the limit, refused before its action runs. The limit stop comes after the
     * last step; a step sent after it ran its action before the stop repeated (Samsung).
     */
    fun overLimit(step: Int, limit: Int): Verdict.Stop? =
        if (limit > 0 && step > limit) Verdict.Stop("step_limit", "the $limit-step limit was reached") else null

    fun after(screen: String, step: Int, limit: Int, countProgress: Boolean, outcome: Outcome = Outcome.Ok): After {
        failures = if (outcome == Outcome.Failed) failures + 1 else 0
        unchanged = if (outcome == Outcome.Unchanged) unchanged + 1 else 0
        stalled = if (outcome == Outcome.Ok) 0 else stalled + 1
        if (countProgress) {
            if (screen in screens) stale++ else { screens += screen; stale = 0 }
        }
        val left = limit - step
        // Stops first, then the strongest note: a warning before a hint.
        return when {
            failures >= STALL_STOP -> After(Verdict.Stop("failures", "the last $failures actions failed"))
            unchanged >= STALL_STOP -> After(Verdict.Stop("unchanged", "the last $unchanged actions changed nothing"))
            stalled >= STALL_STOP -> After(Verdict.Stop("stalled", "the last $stalled actions failed or changed nothing"))
            countProgress && stale >= 8 -> After(Verdict.Stop("no_progress", "$stale steps in a row reached no new screen"))
            left <= 0 -> After(Verdict.Stop("step_limit", "the $limit-step limit was reached"))
            countProgress && stale in 6..7 -> After(note = stuckWarning(stale))
            left <= 2 -> After(note = "Saidia: $left step${if (left == 1) "" else "s"} left: if you can't finish, reply done with goal_met false and say why.")
            // One more such step stops the task. The model's lines are as they were (no new wording without the maintainers'
// OK): the hints for 2 of a kind, the stuck warning for a mix.
            failures == 2 -> After(note = "Saidia: the last 2 actions failed. Look for another way.")
            unchanged == 2 -> After(note = "Saidia: the last 2 actions changed nothing on screen. Look for another way.")
            stalled == 2 -> After(note = stuckWarning(stalled))
            countProgress && stale in 4..5 -> After(note = "Saidia: $stale steps without reaching a new screen. Look for another way.")
            left == 5 -> After(note = "Saidia: 5 steps left.")
            else -> After()
        }
    }

    private fun stuckWarning(steps: Int) =
        "Saidia: stuck for $steps steps. If the goal can't be reached, reply done with goal_met false and say why."

    companion object {
        /** Steps in a row that failed or changed nothing before the task stops. */
        const val STALL_STOP = 3

        const val REPEAT_WARNING = "repeated: you already did this on this same screen. " +
            "Try something different, or done if the goal is met"

        /** The screen without element numbers and with every digit as "#", as play-model's screen_gist. */
        fun gist(screenText: String): String = screenText.lines()
            .joinToString("\n") { it.replace(Regex("^\\[\\d+\\] "), "") }
            .replace(Regex("\\d+"), "#")

        /**
         * The screen for "did this step change anything": without element numbers, and with the
         * clock's time ("22:11", "6:27 pm") masked, since the shade shows a clock that ticks
         * between two screens; every other digit kept. A timer's "00:05:00" isn't a clock.
         */
        fun changeView(screenText: String): String = screenText.lines()
            .joinToString("\n") { it.replace(Regex("^\\[\\d+\\] "), "") }
            .replace(CLOCK, "#:##")

        private val CLOCK = Regex("(?<![\\d:.])\\d{1,2}:\\d{2}(?![\\d:])(\\s?[ap]\\.?m\\.?)?", RegexOption.IGNORE_CASE)

        /**
         * How a step went, from its result and the screens before and after ([changeView]s). A held-back
         * action ("failed: not done: …", waiting for the person's OK) isn't a failure.
         * Scrolls and swipes say "no change" themselves; waits aren't meant to change anything.
         */
        fun outcomeOf(result: String?, action: String?, before: String, after: String): Outcome = when {
            result == null -> Outcome.Ok
            result.startsWith("failed: not done:") -> Outcome.Ok
            result.startsWith("failed") || result.startsWith("not run") -> Outcome.Failed
            result.startsWith("no change") -> Outcome.Unchanged
            action != null && (action == "wait" || action.startsWith("scroll") || action.startsWith("swipe")) -> Outcome.Ok
            result.startsWith("ok") && before == after -> Outcome.Unchanged
            else -> Outcome.Ok
        }
    }
}
