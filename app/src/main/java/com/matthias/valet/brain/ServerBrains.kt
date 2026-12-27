// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ollama, the brain the desktop test tool uses: the same request as tools/valet_brain.chat, so a
 * run from the app and one from the laptop ask the model the same way. Works with Ollama on
 * the desktop over Tailscale, or over USB through `adb reverse` (the dev route).
 */
class OllamaBrain(private val url: String, private val model: String, override val where: Brain.Where = Brain.Where.OWN_SERVER) : Brain {

    override val label = labelFor(model, url)

    override fun ask(system: String, user: String, schema: JSONObject): Reply {
        val body = JSONObject()
            .put("model", model)
            .put("stream", false)
            .put("keep_alive", KEEP_ALIVE)
            .put("options", JSONObject().put("num_ctx", 8192).put("temperature", 0))
            .put("format", schema)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
        val exchange = Http.post(url.trimEnd('/') + "/api/chat", body) // Http.READ_MS allows for a cold start (~25 s)
        val reply = exchange.json
        return Reply(
            text = reply.optJSONObject("message")?.optString("content").orEmpty(),
            seconds = reply.optLong("total_duration") / 1e9,
            promptTokens = reply.optLong("prompt_eval_count").takeIf { reply.has("prompt_eval_count") },
            outputTokens = reply.optLong("eval_count").takeIf { reply.has("eval_count") },
            sentBytes = exchange.sentBytes,
            receivedBytes = exchange.receivedBytes,
        )
    }

    /** The models this server has, for the settings screen's check. */
    fun models(): List<String> {
        val tags = Http.getJson(url.trimEnd('/') + "/api/tags").optJSONArray("models") ?: JSONArray()
        return (0 until tags.length()).map { tags.getJSONObject(it).optString("name") }
    }

    companion object {
        /** The label runs with this brain are logged under ([BrainSettings.runLabel]). */
        fun labelFor(model: String, url: String) = "ollama $model at ${Http.host(url)}"
        /** Stay loaded between steps, as valet_brain.KEEP_ALIVE. */
        const val KEEP_ALIVE = "1h"
    }
}

/**
 * Any server that speaks OpenAI's chat completions: llama.cpp, vLLM, LM Studio, a private
 * server, or a provider that offers that API. The reply schema goes as `response_format`
 * (json_schema); servers that ignore it still get the prompt's instructions, and Valet still
 * checks every reply.
 */
class OpenAiCompatibleBrain(
    private val url: String,
    private val model: String,
    private val key: String?,
    override val where: Brain.Where,
) : Brain {

    override val label = labelFor(model, url)

    private val endpoint = url.trimEnd('/').let { if (it.endsWith("/v1")) "$it/chat/completions" else "$it/v1/chat/completions" }

    override fun ask(system: String, user: String, schema: JSONObject): Reply {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
            .put("response_format", JSONObject().put("type", "json_schema")
                .put("json_schema", JSONObject().put("name", "valet_step").put("schema", schema)))
        val started = System.nanoTime()
        val exchange = Http.post(endpoint, body, headers())
        val reply = exchange.json
        val usage = reply.optJSONObject("usage")
        return Reply(
            text = reply.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty(),
            seconds = (System.nanoTime() - started) / 1e9,
            promptTokens = usage?.optLong("prompt_tokens"),
            outputTokens = usage?.optLong("completion_tokens"),
            sentBytes = exchange.sentBytes,
            receivedBytes = exchange.receivedBytes,
        )
    }

    fun models(): List<String> {
        val data = Http.getJson(endpoint.removeSuffix("/chat/completions") + "/models", headers()).optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).map { data.getJSONObject(it).optString("id") }
    }

    private fun headers() = if (key.isNullOrBlank()) emptyMap() else mapOf("Authorization" to "Bearer $key")

    companion object {
        /** The label runs with this brain are logged under ([BrainSettings.runLabel]). */
        fun labelFor(model: String, url: String) = "openai-compatible $model at ${Http.host(url)}"
    }
}

