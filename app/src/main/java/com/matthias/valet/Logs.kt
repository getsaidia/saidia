// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import android.util.Log

/**
 * The one way Saidia writes to the phone's system log (logcat), which other apps with the right
 * permission, a bug report or a computer on USB can read.
 *
 * In a release build nothing personal may reach it: no screen text, no request or goal, no spoken
 * words, no contact names or numbers, no message text (a release build once wrote the model's view of the screen
 * there). So there are two kinds of line:
 *
 * - [status] and [warn]: always written. For states, timings, counts and error codes ONLY. Anything
 *   interpolated into one must be a number, an enum or a class name, never text from the screen, the
 *   person or another app.
 * - [content]: written only in debug builds. Its text is built by a lambda, so a release build
 *   doesn't even assemble it.
 *
 * When unsure, use [content]. LogsTest fails the build if any file under app/src/main calls
 * android.util.Log directly.
 */
object Logs {
    /** Whether [content] lines are written: debug builds only. A test may set it. */
    @Volatile var debug: Boolean = BuildConfig.DEBUG

    /** Where lines go; a test swaps it to see what would be written. */
    @Volatile var sink: (priority: Int, tag: String, line: String) -> Unit = { p, t, l -> Log.println(p, t, l) }

    /** A state, timing, count or error code: written in every build. Never content. */
    fun status(tag: String, line: String) = sink(Log.INFO, tag, line)

    /** As [status], for something that went wrong. Never content. */
    fun warn(tag: String, line: String) = sink(Log.WARN, tag, line)

    /** As [status], at a priority chosen by the caller. Never content. */
    fun status(priority: Int, tag: String, line: String) = sink(priority, tag, line)

    /**
     * An exception for a [status] or [warn] line: its class name only in a release build, since a
     * message can carry a file path, a package or text; the message too in a debug build.
     */
    fun why(e: Throwable): String = if (debug) "${e.javaClass.simpleName}: ${e.message}" else e.javaClass.simpleName

    /** May hold screen text, a request, spoken words, names or numbers: debug builds only. */
    inline fun content(tag: String, priority: Int = Log.DEBUG, line: () -> String) {
        if (debug) sink(priority, tag, line())
    }
}
