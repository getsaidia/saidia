// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * A model that picks Valet's next action. Every brain gets the same system prompt, the same
 * "what the model sees" text ([ModelView.view]) and the same reply schema, and Valet's own
 * checks, stop rules and the person's Allow card apply whichever brain answered.
 *
 * [ask] blocks (network or the phone's GPU): call it off the main thread.
 */
interface Brain : AutoCloseable {
    /** Which brain this is, as recorded with each run ("ollama qwen2.5:14b at 127.0.0.1:11435"). */
    val label: String

    /** Where the brain runs: decides redaction, the notice the person sees, and training use. */
    val where: Where

    /** One step: the reply text (one JSON object), and what it cost. Throws [BrainOffline]. */
    fun ask(system: String, user: String, schema: JSONObject): Reply

    /** Whether this brain can look at a screenshot as well as the screen's text ([ask] with one). */
    val takesScreenshots: Boolean get() = false

    /**
     * One step with a screenshot of the same screen, for when the text isn't enough
     * ([ScreenshotRule]). Brains that can't see images ignore it.
     */
    fun ask(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): Reply = ask(system, user, schema)

    override fun close() {}

    enum class Where {
        /** Gemma inside the app: nothing leaves the phone. */
        PHONE,
        /** A server the person runs (their desktop over Tailscale or USB, a home server). */
        OWN_SERVER,
        /** A company's servers (Gemini, or an OpenAI-compatible provider). */
        CLOUD,
        /**
         * Anthropic's servers. Like CLOUD, and also: runs made with it must never become
         * training data (Anthropic's usage policy), so they're recorded as not trainable.
         */
        CLAUDE,
    }
}

/**
 * What came of one ask: the model's reply text, the seconds it took, token counts when the
 * brain says, and the request and answer bodies' sizes for brains reached over the network
 * (null on the phone). [thoughtTokens]: thinking, billed as output on Gemini.
 */
data class Reply(
    val text: String,
    val seconds: Double,
    val promptTokens: Long? = null,
    val outputTokens: Long? = null,
    val sentBytes: Long? = null,
    val receivedBytes: Long? = null,
    val thoughtTokens: Long? = null,
)

/**
 * A shrunk JPEG of the screen, for brains that can look at one. [saved]: the run's copy with
 * [masked] private boxes blacked out ([com.matthias.valet.hands.ShotMask]); null when it's [jpeg] itself.
 */
class Screenshot(val jpeg: ByteArray, val width: Int, val height: Int, val saved: ByteArray? = null, val masked: Int = 0,
                 /** False: no picture is saved ([com.matthias.valet.hands.ShotMask.decide]); the model still gets [jpeg]. */
                 val keep: Boolean = true,
                 /** The boxes by what they hid ("names": 3, …), for the run's log. */
                 val maskedKinds: Map<String, Int> = emptyMap())

/** The brain couldn't answer (unreachable, refused, wrong key); [message] says why, for the person. */
open class BrainOffline(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A cloud brain before the person agreed to the cloud (ruling 1): nothing was sent. Ends as "cloud_not_agreed". */
class CloudNotAgreed(message: String) : BrainOffline(message)

/** The server answered with an error status; [body] is its answer, for brains that read their provider's errors. */
class HttpFailed(val code: Int, val body: String, message: String, val remaining: Int? = null,
                 /** Saidia Cloud renewed the session on this reply ([CloudAccount]). */
                 val renewed: CloudAccount.Session? = null) : BrainOffline(message)

/** The cloud answered with a refusal of [kind] (the daily limit, busy, a bad key...); [message] is the person's line. */
/** The phone's own model isn't downloaded (or not fully): the task never starts ([TaskLoop.MODEL_MISSING]). */
class ModelMissing : BrainOffline(TaskLoop.MODEL_MISSING_LINE)

class CloudProblem(val kind: GeminiErrors.Kind, message: String, cause: Throwable? = null,
                   /** What answered and how, for the run log ([CloudCode]): "503 gemini UNAVAILABLE". */
                   val code: String? = null) : BrainOffline(message, cause)

/**
 * A failed cloud answer as a short code for the run log, so a 503 says whose it was: Gemini's
 * passed through the relay, the relay's own (VALET_), or neither (Cloudflare's edge, a captive
 * portal). Only the HTTP code and an error status name: never a message or a body.
 */
object CloudCode {
    private val STATUS = Regex("^[A-Z][A-Z0-9_]{0,47}$")

    fun of(code: Int, body: String, viaRelay: Boolean): String {
        val error = runCatching { org.json.JSONObject(body).optJSONObject("error") }.getOrNull()
        val status = error?.optString("status").orEmpty().takeIf { STATUS.matches(it) }
        val from = when {
            error == null -> if (viaRelay) "edge" else "gemini"
            status != null && status.startsWith("VALET_") -> "relay"
            else -> "gemini"
        }
        return listOfNotNull("$code", from, status).joinToString(" ")
    }
}

/** The server couldn't be reached at all: no connection, or it didn't answer in time. */
open class Unreachable(message: String, cause: Throwable? = null) : BrainOffline(message, cause)

/** The server took the request but didn't answer within [seconds]: the run ends, plainly, instead of hanging. */
class BrainTimeout(val seconds: Int, val host: String, cause: Throwable? = null) :
    Unreachable("The brain didn't answer in $seconds s ($host).", cause)

/** One HTTP exchange: the answer, and the request and answer bodies' sizes in bytes. */
internal class Exchange(val json: JSONObject, val sentBytes: Long, val receivedBytes: Long, val remaining: Int? = null,
                        val renewed: CloudAccount.Session? = null)

/** Saidia Cloud's count of requests left today, on its answers (the relay's X-Saidia-Remaining). */
internal const val REMAINING_HEADER = "X-Saidia-Remaining"
/** Saidia Cloud's own code on a refusal ("VALET_SIGN_IN"), as in its body. */
internal const val CODE_HEADER = "X-Saidia-Code"

/**
 * Plain HTTP for the brains that need no library. Every call has a connect timeout, a read
 * timeout and a hard deadline over the whole exchange: a request that went nowhere (a stale
 * USB or SSH tunnel accepts the connection and never answers) once left a run on "Still
 * thinking" for over 70 s. The deadline also covers what the socket timeouts don't (a slow
 * name lookup, a server that trickles bytes, the connection's silent retries).
 */
internal object Http {

    /** Long enough for a slow mobile network; a server that's there connects in well under a second. */
    const val CONNECT_MS = 15_000
    /** Ollama's first reply can include loading the model (~25 s on the desktop), so a step gets 120 s. */
    const val READ_MS = 120_000

    /** POSTs [body] as JSON and returns the answer's JSON; throws [BrainOffline] with a readable reason. */
    fun postJson(url: String, body: JSONObject, headers: Map<String, String> = emptyMap(), timeoutMs: Int = READ_MS): JSONObject =
        request("POST", url, body, headers, timeoutMs).json

    /** As [postJson], with the bodies' sizes, for the data a task uses. */
    fun post(url: String, body: JSONObject, headers: Map<String, String> = emptyMap(), timeoutMs: Int = READ_MS): Exchange =
        request("POST", url, body, headers, timeoutMs)

    fun getJson(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15_000): JSONObject =
        request("GET", url, null, headers, timeoutMs).json

    /** The whole exchange may take at most this long: connecting, sending, and the read. */
    fun deadlineMs(readMs: Int) = CONNECT_MS + readMs.toLong() + 5_000

    private fun request(method: String, url: String, body: JSONObject?, headers: Map<String, String>, timeoutMs: Int): Exchange {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw BrainOffline("\"$url\" isn't a web address Saidia can use", e)
        }
        val seconds = (timeoutMs + 999) / 1000
        // The exchange runs on its own thread so the deadline holds whatever the socket does.
        val exchange = java.util.concurrent.FutureTask { exchange(connection, method, url, body, headers, timeoutMs) }
        Thread(exchange, "valet-http").apply { isDaemon = true }.start()
        try {
            return exchange.get(deadlineMs(timeoutMs), java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw BrainTimeout(seconds, host(url), e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw BrainOffline("the request to ${host(url)} was interrupted", e)
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause
            if (cause is java.net.SocketTimeoutException) throw BrainTimeout(seconds, host(url), cause)
            if (cause is BrainOffline) throw cause
            if (cause is IOException) throw Unreachable(unreachable(url), cause)
            throw BrainOffline("the request to ${host(url)} failed (${cause?.message ?: cause?.javaClass?.simpleName})", cause)
        } finally {
            connection.disconnect() // also ends a read still waiting on the other thread
        }
    }

    private fun exchange(connection: HttpURLConnection, method: String, url: String, body: JSONObject?,
                         headers: Map<String, String>, timeoutMs: Int): Exchange {
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_MS
        connection.readTimeout = timeoutMs
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
        if (body != null) {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size) // sent as is, not buffered and resent
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(bytes) }
        }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
            // Java can hold back the body of a 401 to a streamed request; the relay's code is in a header too.
            .ifEmpty { connection.getHeaderField(CODE_HEADER)?.let { JSONObject().put("error", JSONObject().put("status", it)).toString() }.orEmpty() }
        val remaining = connection.getHeaderField(REMAINING_HEADER)?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        val renewed = CloudAccount.renewal(connection.getHeaderField(CloudAccount.RENEWED_HEADER), connection.getHeaderField(CloudAccount.RENEWED_ENDS_HEADER))
        if (code !in 200..299) throw HttpFailed(code, text, "${host(url)} said $code: ${text.take(300)}", remaining, renewed)
        return try {
            Exchange(JSONObject(text), bytes.size.toLong(), text.toByteArray().size.toLong(), remaining, renewed)
        } catch (e: Exception) {
            throw BrainOffline("${host(url)} sent something that isn't JSON: ${text.take(200)}", e)
        }
    }

    /**
     * Said to the person when a server doesn't answer. The socket's own error ("Failed to
     * connect to /127.0.0.1:11435 ...") stays in the exception's cause, not in what they read:
     * a fresh install's brain is the laptop over USB, and on a new phone that address meant
     * nothing (Pixel 7).
     */
    fun unreachable(url: String): String {
        val where = host(url)
        val local = runCatching { URL(url).host }.getOrNull() in setOf("127.0.0.1", "localhost")
        return if (local) "can't reach $where, the laptop over USB. Plug the laptop in with its tunnel running, or choose another brain on the Brain screen."
        else "can't reach $where. Check that the server is on and this phone is online, or choose another brain on the Brain screen."
    }

    fun host(url: String): String = runCatching { URL(url).let { it.host + if (it.port > 0) ":${it.port}" else "" } }.getOrDefault(url)
}
