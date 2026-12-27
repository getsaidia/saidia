// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64

/**
 * Google's Gemini, through its generateContent API, with the reply schema as
 * `responseJsonSchema`. The key goes in the x-goog-api-key header, never in the address.
 *
 * The PRD's cloud mode is Gemini 3.5 Flash-Lite ([DEFAULT_MODEL]). Settings that matter there (from Google's docs):
 * - Thinking can't be switched off on 3.x Flash-Lite; MINIMAL ("little to no thinking") is the
 *   least, and thinking tokens are billed as output, so it's asked for explicitly.
 * - Gemini 3 is tuned for temperature 1.0 and Google warns lower values can make it loop, so
 *   temperature is left at its default there; older models keep 0, as the other brains.
 * - Valet's reply schema is a root anyOf with nothing beside it, which Gemini enforces. If a
 *   screen's schema is too complex for it (a 400 that names the schema), [GeminiSchema.flat] is
 *   sent instead, for the rest of the task; Valet checks every reply either way.
 */
class GeminiBrain(private val model: String, private val key: String, private val relay: Relay? = null,
                  /** Valet Cloud's daily cap, remembered once it's reached ([CapMemory]); null: not remembered. */
                  private val capMemory: CapMemory? = null) : Brain {

    /**
     * Where the time until Valet Cloud's daily cap may be asked again is kept, with the relay's
     * line. Asking again before then only meets the same refusal, after the whole request has gone
     * up: 7-10 s on a Samsung A10s.
     */
    interface CapMemory {
        fun get(): Pair<Long, String>?
        fun set(untilMs: Long, message: String)
        /** Which limit it was, as its [CloudCode] ("429 relay VALET_BUSY_TODAY"): everyone's isn't this phone's. */
        fun code(): String? = null
        fun setCode(code: String?) {}
        /** The relay's count of requests left today, as of [atMs] (for the Brain screen's "N left today"). */
        fun left(count: Int, atMs: Long) {}
    }

    /**
     * Valet Cloud: the same requests to Valet's relay, which adds the key; [token] is
     * this install's random token, which the relay counts requests by until the person signs in;
     * then [session] says who is asking, and [token] isn't sent. No key on the phone.
     */
    data class Relay(val url: String, val token: String, val session: CloudAccount.RelaySession? = null)

    // The training export reads runs by this label: keep the form ("gemini <model>", then where it went).
    override val label = labelFor(model, viaRelay = relay != null)
    private val service = if (relay == null) "Gemini" else "Saidia Cloud"
    private val address = relay?.let { "${it.url.trimEnd('/')}/v1beta/models/$model:generateContent" } ?: "$BASE/models/$model:generateContent"
    override val where = Brain.Where.CLOUD
    override val takesScreenshots = true

    /** Set once Gemini has turned the full schema down as too complex. */
    @Volatile private var flatSchema = false

    override fun ask(system: String, user: String, schema: JSONObject): Reply = ask(system, user, schema, null)

    override fun ask(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): Reply {
        val started = System.nanoTime()
        var sent = 0L
        var received = 0L
        var waited = false
        var attempt = 0
        if (relay != null) capMemory?.get()?.let { (until, message) ->
            if (System.currentTimeMillis() < until) throw CloudProblem(GeminiErrors.Kind.QUOTA_DAY, message, code = capMemory.code())
        }
        while (true) {
            attempt++
            val body = request(system, user, if (flatSchema) GeminiSchema.flat(schema) else schema, screenshot)
            // Read for each request: the relay may have renewed the session on the last one.
            val session = relay?.session?.let { it.token() ?: throw SignInNeeded(SignInWords.LAPSED + ".") }
            val headers = if (relay == null) mapOf("x-goog-api-key" to key) else CloudAccount.headers(session, relay.token)
            val exchange = try {
                Http.post(address, body, headers, timeoutMs = TIMEOUT_MS)
            } catch (e: HttpFailed) {
                if (relay != null) e.remaining?.let { capMemory?.left(it, System.currentTimeMillis()) }
                if (session != null) {
                    e.renewed?.let { relay.session.renewed(session, it) }
                    if (CloudAccount.isRefusal(e.code, e.body)) {
                        relay.session.refused(session)
                        throw SignInNeeded(SignInWords.LAPSED + ".")
                    }
                }
                sent += body.toString().toByteArray().size
                received += e.body.toByteArray().size
                val problem = if (relay == null) GeminiErrors.read(e.code, e.body, model) else ValetCloudErrors.read(e.code, e.body, model)
                when {
                    problem.kind == GeminiErrors.Kind.SCHEMA && !flatSchema -> { flatSchema = true; continue }
                    problem.kind in RETRY && !waited && (problem.retryAfterS ?: 2) <= MAX_WAIT_S && attempt < 3 -> {
                        waited = true
                        Thread.sleep((problem.retryAfterS ?: 2) * 1000L)
                        continue
                    }
                    else -> {
                        val code = CloudCode.of(e.code, e.body, viaRelay = relay != null)
                        if (relay != null && problem.kind == GeminiErrors.Kind.QUOTA_DAY) {
                            capMemory?.set(askAgainAt(System.currentTimeMillis()), problem.message)
                            capMemory?.setCode(code)
                        }
                        throw CloudProblem(problem.kind, problem.message, e, code)
                    }
                }
            } catch (e: Unreachable) {
                if (e is BrainTimeout) throw BrainTimeout(e.seconds, service, e)
                throw Unreachable(when (e.cause) {
                    is UnknownHostException -> "No internet: Saidia can't reach $service. Check Wi-Fi or mobile data."
                    is SocketTimeoutException -> "$service didn't answer in time. The connection may be slow: try again."
                    else -> if (relay == null) "Can't reach Gemini (${e.cause?.message ?: "no connection"}). Check Wi-Fi or mobile data."
                        else "Can't reach Saidia Cloud. Check Wi-Fi or mobile data, or try again later."
                }, e)
            }
            if (relay != null) exchange.remaining?.let { capMemory?.left(it, System.currentTimeMillis()) }
            if (session != null) exchange.renewed?.let { relay.session.renewed(session, it) }
            sent += exchange.sentBytes
            received += exchange.receivedBytes
            return read(exchange.json, (System.nanoTime() - started) / 1e9, sent, received)
        }
    }

    private fun request(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): JSONObject {
        val parts = JSONArray().put(JSONObject().put("text", user))
        if (screenshot != null) {
            parts.put(JSONObject().put("text", SCREENSHOT_CAPTION))
            parts.put(JSONObject().put("inlineData", JSONObject()
                .put("mimeType", "image/jpeg").put("data", Base64.getEncoder().encodeToString(screenshot.jpeg))))
        }
        val config = JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseJsonSchema", schema)
            .put("maxOutputTokens", MAX_OUTPUT_TOKENS)
        if (isGemini3OrLater(model)) config.put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))
        else config.put("temperature", 0)
        if (screenshot != null) config.put("mediaResolution", MEDIA_RESOLUTION)
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", config)
    }

    private fun read(reply: JSONObject, seconds: Double, sent: Long, received: Long): Reply {
        val candidate = reply.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw BrainOffline(GeminiErrors.blocked(reply.optJSONObject("promptFeedback")))
        val finish = candidate.optString("finishReason")
        if (finish.isNotEmpty() && finish != "STOP") throw BrainOffline(GeminiErrors.stoppedEarly(finish))
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = (0 until parts.length()).map { parts.getJSONObject(it) }
            .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        val usage = reply.optJSONObject("usageMetadata")
        val thoughts = usage?.optLong("thoughtsTokenCount")?.takeIf { usage.has("thoughtsTokenCount") }
        return Reply(text, seconds,
            promptTokens = usage?.optLong("promptTokenCount"),
            // Billed output: the reply and the thinking (Google bills both as output).
            outputTokens = usage?.let { it.optLong("candidatesTokenCount") + (thoughts ?: 0) },
            sentBytes = sent, receivedBytes = received, thoughtTokens = thoughts)
    }

    /** The models this key can use for generateContent, for the settings screen's check. */
    fun models(): List<String> {
        val models = Http.getJson("$BASE/models?pageSize=200", mapOf("x-goog-api-key" to key)).optJSONArray("models") ?: JSONArray()
        return (0 until models.length()).map { models.getJSONObject(it) }
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.toString()?.contains("generateContent") != false }
            .map { it.optString("name").removePrefix("models/") }
    }

    companion object {
        /** The label a brain for [model] logs runs under ([BrainSettings.runLabel] uses it before the brain is made). */
        fun labelFor(model: String, viaRelay: Boolean) = if (viaRelay) "gemini $model via Valet Cloud" else "gemini $model"

        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        /** The PRD's cloud model; 3.1 Flash-Lite ([CHEAPER_MODEL]) is the cheaper alternative. */
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        const val CHEAPER_MODEL = "gemini-3.1-flash-lite"

        /** A step's reply is one small object; this only stops a runaway (thinking counts toward it). */
        const val MAX_OUTPUT_TOKENS = 2048
        /** As the step's own limit ([StepDeadline.LIMIT_MS]): the PRD's "stop waiting after 15 seconds". */
        private const val TIMEOUT_MS = 15_000

        /**
         * Medium: Google's docs give 560 tokens an image on Gemini 3 (low is 280), about $0.0002
         * on 3.5 Flash-Lite. What costs the person is the bytes, and Valet shrinks those itself.
         */
        const val MEDIA_RESOLUTION = "MEDIA_RESOLUTION_MEDIUM"

        /** Said with the image: the model can still only act on the numbered list. */
        const val SCREENSHOT_CAPTION = "A screenshot of the same screen. Only the numbered elements above can be acted on."

        private val RETRY = setOf(GeminiErrors.Kind.QUOTA_MINUTE, GeminiErrors.Kind.BUSY)

        /**
         * When Valet Cloud may be asked again after its daily cap: midnight UTC, when it resets,
         * but within the hour at most, so a cap raised during the day is found soon.
         */
        fun askAgainAt(nowMs: Long): Long = minOf((nowMs / DAY_MS + 1) * DAY_MS, nowMs + CAP_RECHECK_MS)
        private const val DAY_MS = 86_400_000L
        const val CAP_RECHECK_MS = 3_600_000L
        /** The longest Valet waits for Gemini's per-minute limit before giving up on the step. */
        private const val MAX_WAIT_S = 20

        /** "gemini-3.5-flash-lite" as people say it: "3.5 Flash-Lite". */
        fun shortName(model: String): String {
            val words = model.removePrefix("gemini-").split("-").filter { it.isNotEmpty() }
            if (words.isEmpty()) return model
            val rest = words.drop(1).joinToString("-") { w -> w.replaceFirstChar { it.uppercase() } }
            return if (rest.isEmpty()) words[0] else "${words[0]} $rest"
        }

        /** gemini-3*, gemini-4* and later; gemini-2.5-flash-lite and older are not. */
        fun isGemini3OrLater(model: String): Boolean =
            Regex("^gemini-(\\d+)").find(model)?.groupValues?.get(1)?.toIntOrNull()?.let { it >= 3 } ?: true
    }
}

/**
 * Valet Cloud's answers turned into plain lines. The relay's own refusals have Gemini's error
 * shape with a status starting VALET_ and a message written for the person, shown as it is.
 * Gemini's errors passed through are read as [GeminiErrors] does, except that a problem with the
 * key or its quota is Valet's to fix, not the person's: no "paste a new key", no AI Studio.
 */
object ValetCloudErrors {

    fun read(code: Int, body: String, model: String): GeminiErrors.Problem {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val status = error?.optString("status").orEmpty()
        if (status.startsWith("VALET_")) {
            val message = error?.optString("message")?.takeIf { it.isNotBlank() } ?: "Saidia Cloud said no ($code)."
            val kind = when (status) {
                "VALET_DAILY_CAP", "VALET_BUSY_TODAY" -> GeminiErrors.Kind.QUOTA_DAY
                "VALET_TOKEN", "VALET_SIGN_IN" -> GeminiErrors.Kind.KEY
                "VALET_MODEL" -> GeminiErrors.Kind.NO_MODEL
                else -> GeminiErrors.Kind.OTHER
            }
            return GeminiErrors.Problem(kind, message)
        }
        if (error == null) {
            // Not an answer from the relay at all: a wrong address, or something in between.
            return when (code) {
                401, 403 -> GeminiErrors.Problem(GeminiErrors.Kind.KEY, "Saidia Cloud didn't accept this phone ($code).")
                // Draft; the code goes to the run log instead ([CloudCode]).
                in 500..599 -> GeminiErrors.Problem(GeminiErrors.Kind.BUSY, "Saidia Cloud is having trouble. Try again in a moment.", 2)
                else -> GeminiErrors.Problem(GeminiErrors.Kind.OTHER, "Saidia Cloud answered with something unexpected ($code). Try again later.")
            }
        }
        val gemini = GeminiErrors.read(code, body, model)
        return when (gemini.kind) {
            GeminiErrors.Kind.KEY, GeminiErrors.Kind.REGION ->
                gemini.copy(message = "Saidia Cloud can't use Gemini right now. It's Saidia's problem to fix, not yours: try again later.")
            GeminiErrors.Kind.QUOTA_DAY -> gemini.copy(message = "Saidia Cloud has used up today's Gemini allowance. Try again tomorrow.")
            GeminiErrors.Kind.NO_MODEL -> gemini.copy(message = "Saidia Cloud has no model called \"$model\" today. Pick another on the Brain screen.")
            // Gemini's own 503, passed through: Google's, not Saidia Cloud's.
            GeminiErrors.Kind.BUSY if code == 503 -> gemini.copy(message = "Google's Gemini is overloaded right now. Try again in a moment.")
            else -> gemini.copy(message = gemini.message.replace("Gemini", "Saidia Cloud"))
        }
    }
}

/**
 * Gemini's error answers turned into lines the person can act on. Google sends
 * `{"error": {"code", "message", "status", "details": [...]}}`; details can name the
 * reason (API_KEY_INVALID), the quota hit (…PerDay… or …PerMinute…) and how long to wait.
 */
object GeminiErrors {

    enum class Kind { KEY, QUOTA_MINUTE, QUOTA_DAY, NO_MODEL, SCHEMA, BUSY, REGION, OTHER }

    data class Problem(val kind: Kind, val message: String, val retryAfterS: Int? = null)

    fun read(code: Int, body: String, model: String): Problem {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val status = error?.optString("status").orEmpty()
        val text = error?.optString("message")?.takeIf { it.isNotBlank() } ?: body.take(200)
        val details = error?.optJSONArray("details")?.toString().orEmpty()
        val retry = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)(?:\\.\\d+)?s\"").find(details)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            "API_KEY_INVALID" in details || "API key not valid" in text || "API key expired" in text ->
                Problem(Kind.KEY, "Gemini didn't accept the API key. Paste a new one on the Brain screen (from aistudio.google.com/apikey).")
            code == 401 || code == 403 || status == "PERMISSION_DENIED" || status == "UNAUTHENTICATED" ->
                Problem(Kind.KEY, "Gemini says this key isn't allowed to use $model: $text")
            code == 429 || status == "RESOURCE_EXHAUSTED" ->
                if (Regex("PerDay", RegexOption.IGNORE_CASE).containsMatchIn(details) || "per day" in text.lowercase())
                    Problem(Kind.QUOTA_DAY, "Gemini's daily limit for this key is used up. It resets at midnight Pacific time " +
                        "(${resetTime()} here). Your limits are in AI Studio.")
                else Problem(Kind.QUOTA_MINUTE, "Gemini says slow down: too many requests this minute." +
                    (retry?.let { " Try again in $it s." } ?: " Try again in a minute."), retry ?: 30)
            code == 404 || status == "NOT_FOUND" ->
                Problem(Kind.NO_MODEL, "Gemini has no model called \"$model\" for this key. Pick another on the Brain screen.")
            code == 400 && (Regex("schema|too many states|constraint", RegexOption.IGNORE_CASE).containsMatchIn(text)) ->
                Problem(Kind.SCHEMA, "Gemini turned down the reply form as too complex: $text")
            status == "FAILED_PRECONDITION" && "location" in text.lowercase() ->
                Problem(Kind.REGION, "Gemini's API isn't offered in this country on this key: $text")
            code >= 500 -> Problem(Kind.BUSY, "Gemini is having trouble ($code). Try again in a moment.", 2)
            else -> Problem(Kind.OTHER, "Gemini said $code: $text")
        }
    }

    /** When Google's daily quotas reset (midnight Pacific), in the phone's own time: "09:00". */
    fun resetTime(zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), now: java.time.Instant = java.time.Instant.now()): String {
        val pacific = java.time.ZoneId.of("America/Los_Angeles")
        val midnight = now.atZone(pacific).toLocalDate().plusDays(1).atStartOfDay(pacific)
        return midnight.withZoneSameInstant(zone).toLocalTime().toString()
    }

    /** No answer at all: Google blocked the request itself. */
    fun blocked(feedback: JSONObject?): String {
        val reason = feedback?.optString("blockReason")?.takeIf { it.isNotEmpty() }
        return if (reason != null) "Gemini refused to look at this screen ($reason)." else "Gemini gave no answer."
    }

    fun stoppedEarly(finish: String): String = when (finish) {
        "MAX_TOKENS" -> "Gemini's answer ran too long and was cut off (MAX_TOKENS)."
        "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII" -> "Gemini wouldn't answer for this screen ($finish)."
        else -> "Gemini stopped early ($finish)."
    }
}

/**
 * A fallback for Gemini when Valet's schema is too complex for it: one object instead of one
 * shape per action. The action is still one of the offered ones and an element still one on
 * screen; which fields go with which action is left to the prompt and Valet's checks.
 */
object GeminiSchema {

    fun flat(schema: JSONObject): JSONObject {
        val shapes = schema.optJSONArray("anyOf") ?: return schema
        val props = JSONObject()
        val actions = JSONArray()
        for (i in 0 until shapes.length()) {
            val shapeProps = shapes.getJSONObject(i).getJSONObject("properties")
            actions.put(shapeProps.getJSONObject("action").getJSONArray("enum").get(0))
            for (key in shapeProps.keys()) if (key != "action" && !props.has(key)) props.put(key, JSONObject(shapeProps.getJSONObject(key).toString()))
        }
        val ordered = JSONObject()
            .put("goal_met", props.optJSONObject("goal_met") ?: JSONObject().put("type", "boolean"))
            .put("reason", props.optJSONObject("reason") ?: JSONObject().put("type", "string"))
            .put("action", JSONObject().put("type", "string").put("enum", actions))
        for (key in props.keys()) if (!ordered.has(key)) ordered.put(key, props.get(key))
        return JSONObject().put("type", "object").put("properties", ordered)
            .put("required", JSONArray(listOf("goal_met", "reason", "action"))).put("additionalProperties", false)
    }
}
