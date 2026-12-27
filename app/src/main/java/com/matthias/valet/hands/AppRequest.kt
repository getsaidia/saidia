// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The app's task loop waiting for one request's lines ([ValetAccessibilityService.runForApp]):
 * it blocks until "Script finished" or "Script stopped". Whatever takes the request's place
 * must say so, or the task waits out its two-minute limit with nothing on screen.
 *
 * That happened on a Xiaomi tablet: a request on the tools' debug link while the
 * Allow card was up replaced the app's script and cancelled the card, and the app's listener
 * was dropped without a word, so "call my mother" sat on "Still thinking" after Don't call.
 */
class AppRequest {

    private var listener: ((String) -> Unit)? = null

    /** Whether the app is waiting for lines right now. */
    val waiting get() = listener != null

    /** A new request from the app; one still waiting is ended first. */
    fun start(onLine: (String) -> Unit) {
        replace("the app sent Saidia a new request, which replaced this one")
        listener = onLine
    }

    /** One of Valet's lines for the app; the script's last line ends the request. */
    fun send(line: String) {
        val l = listener ?: return
        if (line == FINISHED || line == STOPPED) listener = null
        l(line)
    }

    /** Something else took over: the waiting request gets a failed result and its end, so its task ends now. */
    fun replace(why: String) {
        val l = listener ?: return
        listener = null
        l(">>> (this request) -> failed: $why")
        l(STOPPED)
    }

    companion object {
        const val FINISHED = "Script finished"
        const val STOPPED = "Script stopped"
    }
}
