// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * When Saidia's own step may skip a read of the screen (and the Redmi's 1.1-1.4 s a read of its Home screen). Everything else is read, and every
 * read gets the full private check: the model's steps, any action that uses the screen, any check
 * that looks at more than which app is in front.
 */
object UnreadSteps {
    /** Only "the app is in front": Android's window says it, no screen needed. */
    fun onlyForeground(checks: List<GoalChecks.Check>) = checks.isNotEmpty() && checks.all { it.kind == "foreground" }

    /**
     * No read before the step: Saidia's own, asked for ([lookBefore] false), with actions that don't
     * use the screen (the screen was read a moment ago, at the task's start); a done only when its
     * checks need no screen.
     */
    fun skipBefore(byModel: Boolean, lookBefore: Boolean, kind: String, actions: List<Action>, checks: List<GoalChecks.Check>): Boolean =
        !byModel && !lookBefore && actions.all { PrivateScreens.screenFree(it) } && (kind != "done" || onlyForeground(checks))

    /**
     * No read of the page the step's command opened: Saidia's own, asked for ([lookAfter] false), its
     * last action, one that doesn't use the screen, and checked only by the app in front. If that
     * check fails and the model carries on, its first look reads the page with the full check.
     */
    /** How often, and how long at most, a launch waits for its app by the window alone ([appWaitOver]). */
    const val APP_POLL_MS = 100L
    const val APP_WAIT_MS = 6_000L

    /**
     * A launch's wait for [target] by its window is over: it's in front; or another window than the
     * one before ([from]) came up instead (a picker for two copies, a dialog, a sign-in), which the
     * settle then reads; or time's up. Saidia's own window ([self]) doesn't count.
     */
    fun appWaitOver(front: String?, target: String, from: String?, self: String, waited: Long): Boolean =
        front == target || (front != null && front != from && front != self) || waited >= APP_WAIT_MS

    fun skipAfter(byModel: Boolean, lookAfter: Boolean, action: Action, last: Boolean, checks: List<GoalChecks.Check>): Boolean =
        !byModel && !lookAfter && last && PrivateScreens.screenFree(action) && onlyForeground(checks)
}
