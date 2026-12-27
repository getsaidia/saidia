// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import org.json.JSONArray
import org.json.JSONObject

/**
 * Claude, through Anthropic's official SDK, with the reply held to Claude's copy of the reply
 * schema ([ModelView.forClaude]: structured outputs). Claude always gets the full schema, the
 * same every step: the API compiles each new schema and limits how many different ones it
 * compiles, and Valet's own checks catch an element that isn't on the screen anyway.
 *
 * Refusal fallbacks are on (`fallbacks: "default"`): if a safety check declines a step, the
 * API answers it with another model instead of stopping the task.
 *
 * Runs made with Claude are recorded as not trainable ([Brain.Where.CLAUDE]).
 */
class ClaudeBrain(private val model: String, key: String, private val effort: String = "low") : Brain {

    override val label = labelFor(model, effort)
    override val where = Brain.Where.CLAUDE

    // The SDK's default waits up to 10 minutes and retries twice; a step gets Http.READ_MS, once retried.
    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(key)
        .timeout(java.time.Duration.ofMillis(Http.READ_MS.toLong())).maxRetries(1).build()

    override fun ask(system: String, user: String, schema: JSONObject): Reply {
        val started = System.nanoTime()
        var message = send(system, user)
        if (message.stopReason().orElse(null) == BetaStopReason.SCHEMA_ENFORCEMENT_FAILED) {
            message = send(system, user) // the API advises sending such a request again once
        }
        when (val stop = message.stopReason().orElse(null)) {
            BetaStopReason.END_TURN, null -> {}
            BetaStopReason.REFUSAL -> throw BrainOffline("Claude declined this step")
            BetaStopReason.SCHEMA_ENFORCEMENT_FAILED -> throw BrainOffline("Claude's reply didn't fit the reply form twice")
            else -> throw BrainOffline("Claude stopped early ($stop)")
        }
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.lastOrNull().orEmpty()
        val usage = message.usage()
        return Reply(text, (System.nanoTime() - started) / 1e9, usage.inputTokens(), usage.outputTokens())
    }

    private fun send(system: String, user: String): BetaMessage {
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8_000) // thinking counts toward this; the reply itself is one small object
            .system(system)
            .addUserMessage(user)
            .outputConfig(BetaOutputConfig.builder()
                .effort(EFFORTS[effort] ?: BetaOutputConfig.Effort.LOW)
                .format(BetaJsonOutputFormat.builder().schema(SCHEMA).build())
                .build())
            .fallbacksDefault()
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .build()
        return try {
            client.beta().messages().create(params)
        } catch (e: UnauthorizedException) {
            throw BrainOffline("Anthropic didn't accept the API key", e)
        } catch (e: RateLimitException) {
            throw BrainOffline("Anthropic says slow down (rate limit): ${e.apiMessage().orElse("")}", e)
        } catch (e: AnthropicServiceException) {
            throw BrainOffline("Anthropic said ${e.statusCode()}: ${e.apiMessage().orElse(e.message ?: "")}", e)
        } catch (e: AnthropicIoException) {
            throw BrainOffline("can't reach Anthropic (${e.message})", e)
        }
    }

    override fun close() = client.close()

    companion object {
        /** The label runs with this brain are logged under ([BrainSettings.runLabel]). */
        fun labelFor(model: String, effort: String) = "claude $model (effort $effort)"

        /** The model unless the person picks another in the settings. */
        const val DEFAULT_MODEL = "claude-opus-5-6"

        private val EFFORTS = mapOf(
            "low" to BetaOutputConfig.Effort.LOW, "medium" to BetaOutputConfig.Effort.MEDIUM,
            "high" to BetaOutputConfig.Effort.HIGH, "xhigh" to BetaOutputConfig.Effort.XHIGH, "max" to BetaOutputConfig.Effort.MAX,
        )

        /** Claude's copy of the full reply schema, built once. */
        private val SCHEMA: BetaJsonOutputFormat.Schema by lazy {
            val schema = ModelView.forClaude(ModelView.replySchema())
            BetaJsonOutputFormat.Schema.builder()
                .putAllAdditionalProperties(schema.keys().asSequence().associateWith { JsonValue.from(plain(schema.get(it))) })
                .build()
        }

        /** org.json values as plain maps and lists, which the SDK's JsonValue understands. */
        private fun plain(v: Any?): Any? = when (v) {
            is JSONObject -> v.keys().asSequence().associateWith { plain(v.get(it)) }
            is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
            JSONObject.NULL -> null
            else -> v
        }
    }
}
