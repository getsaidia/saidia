// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Handler
import android.util.Log
import java.io.IOException
import java.io.OutputStreamWriter

/**
 * A faster way for the tools to drive Valet than `am broadcast` plus reading the log
 * (debug builds only). The tools forward a local port to it with
 * `adb forward tcp:0 localabstract:com.matthias.valet.scripts`, send one script as a line
 * of JSON, and get back the same lines Valet writes to the log for it, ending with
 * "Script finished" or "Script stopped". That saves starting `am` on the phone for every
 * action and polling the log (measured at about 2 s per action from the desktop test tool's side, of which the
 * tool's own overhead was a good part).
 *
 * Only adb's shell user (and root) may connect, checked by the socket's peer, so no app
 * on the phone can drive Valet this way: the same rule as the broadcast's DUMP permission.
 */
class ScriptLink(
    private val handler: Handler,
    /** Runs a script on the main thread; Valet's lines for it are passed to [send] meanwhile. */
    private val run: (String) -> Unit,
) {
    private var server: LocalServerSocket? = null
    @Volatile private var client: LocalSocket? = null
    private var writer: OutputStreamWriter? = null

    fun start(triesLeft: Int = 5) {
        val socket = try {
            LocalServerSocket(NAME)
        } catch (e: IOException) {
            // The service was restarted in the same process (opening Valet revives it) and the
            // old socket's name is only freed once its accept thread has let go: try again shortly.
            if (triesLeft > 0) { handler.postDelayed({ if (server == null) start(triesLeft - 1) }, RETRY_MS); return }
            com.matthias.valet.Logs.warn(TAG, "Script link not started: ${com.matthias.valet.Logs.why(e)}")
            return
        }
        server = socket
        Thread({ acceptLoop(socket) }, "valet-script-link").apply { isDaemon = true }.start()
    }

    fun stop() {
        // close() alone doesn't wake a thread blocked in accept(), which keeps the name taken
        // for the next service in this process; shutting the socket down does.
        server?.let { s -> runCatching { android.system.Os.shutdown(s.fileDescriptor, android.system.OsConstants.SHUT_RDWR) } }
        runCatching { server?.close() }
        server = null
        handler.post { detach() }
    }

    private fun acceptLoop(socket: LocalServerSocket) {
        while (true) {
            val conn = try { socket.accept() } catch (e: IOException) { return } // closed: Valet stopped
            val uid = runCatching { conn.peerCredentials.uid }.getOrDefault(-1)
            if (uid != SHELL_UID && uid != ROOT_UID) {
                com.matthias.valet.Logs.warn(TAG, "Script link: refused a connection from uid $uid")
                runCatching { conn.close() }
                continue
            }
            val line = try {
                conn.soTimeout = READ_TIMEOUT_MS
                conn.inputStream.bufferedReader().readLine()
            } catch (e: IOException) { null }
            if (line.isNullOrBlank()) { runCatching { conn.close() }; continue }
            handler.post {
                detach() // a new script replaces one still running, as with the broadcast
                client = conn
                writer = OutputStreamWriter(conn.outputStream, Charsets.UTF_8)
                run(line)
            }
        }
    }

    /** Whether a tool is connected right now (to send it what only goes over the link). */
    val connected get() = writer != null

    /** Sends one of Valet's lines to the connected tool, if any; closes it after the script's last line. */
    fun send(line: String) {
        val w = writer ?: return
        try {
            w.write(line)
            w.write("\n")
            w.flush()
        } catch (e: IOException) {
            detach()
            return
        }
        if (line == "Script finished" || line == "Script stopped") detach()
    }

    private fun detach() {
        runCatching { writer?.flush() }
        runCatching { client?.close() }
        writer = null
        client = null
    }

    private companion object {
        const val TAG = "Valet"
        const val RETRY_MS = 400L
        const val NAME = "com.matthias.valet.scripts"
        const val SHELL_UID = 2000
        const val ROOT_UID = 0
        const val READ_TIMEOUT_MS = 5000
    }
}
