// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject

/**
 * Valet Cloud's models, each with a plain line (what leaves the phone, speed, cost). The relay's
 * GET /v1/models says which it offers, so the list can change without an app update; the last
 * answer is kept on the phone, and the list built in here is used until there is one.
 *
 * One model may be marked [Model.careful]: the larger one behind the Brain screen's "Valet Cloud,
 * careful" choice, for long tasks. None is marked yet,
 * so that choice says "Not available yet"; the relay can mark one ("careful": true) without an app
 * update.
 */
object ValetCloudModels {

    data class Model(val id: String, val title: String, val line: String, val careful: Boolean = false)

    val BUILT_IN = listOf(
        Model(GeminiBrain.DEFAULT_MODEL, "Gemini 3.5 Flash-Lite",
            "Screen text (private text hidden first) and, when needed, a screenshot go to Google through Saidia Cloud. Free during this preview."),
        Model(GeminiBrain.CHEAPER_MODEL, "Gemini 3.1 Flash-Lite",
            "Another cheaper model. Free during this preview."),
    )

    /** The relay's answer read, or null if it isn't a list with at least one usable model. */
    fun parse(json: String): List<Model>? {
        val a = runCatching { JSONObject(json).getJSONArray("models") }.getOrNull() ?: return null
        val models = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            if (id.isEmpty()) null else Model(id, o.optString("title").ifBlank { id }, o.optString("line"), o.optBoolean("careful", false))
        }
        return models.ifEmpty { null }
    }

    /** The larger model for "Saidia Cloud, careful", or null while none is marked. */
    fun careful(models: List<Model>): Model? = models.firstOrNull { it.careful }

    /**
     * The model for plain "Saidia Cloud": [current] while it's an everyday model on the list (a
     * developer may have picked 3.1), else the first everyday one, else the built-in default.
     */
    fun everyday(models: List<Model>, current: String): String {
        val plain = models.filter { !it.careful }
        return plain.firstOrNull { it.id == current }?.id ?: plain.firstOrNull()?.id ?: GeminiBrain.DEFAULT_MODEL
    }

    /** The list to show: the kept answer if it reads, else the built-in one. */
    fun list(cached: String): List<Model> = parse(cached) ?: BUILT_IN

    /** Asks the relay for its list (blocking: off the main thread) and keeps it; the list to show either way. */
    fun refresh(s: BrainSettings): List<Model> {
        val url = s.relayUrl.takeIf { it.isNotBlank() } ?: return list(s.valetModelsJson)
        val answer = runCatching { Http.getJson("$url/v1/models", emptyMap()).toString() }.getOrNull()
        if (answer != null && parse(answer) != null) s.valetModelsJson = answer
        return list(s.valetModelsJson)
    }
}
