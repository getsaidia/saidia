// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import org.json.JSONObject

/**
 * A brain made only when the model is first needed (PRD stage 2: tasks 1-5 in under 2 s). A
 * routed command ("open WhatsApp", "how much battery do I have?") then never waits for Gemma
 * to load (9-20 s) and never fails for a missing key; if the route fails and the model takes
 * over, the brain is made at that point. [label] and [where] are known from the settings
 * beforehand, for the run's start line; once made, [label] is the real brain's ("gemini
 * gemini-3.5-flash-lite"), the form the training export reads. [takesScreenshots] is known
 * from the settings too (Gemini), so the loop can attach one before the brain is made.
 */
class LaterBrain(
    private val shownLabel: String,
    override val where: Brain.Where,
    override val takesScreenshots: Boolean = false,
    private val make: () -> Brain,
) : Brain {

    override val label: String get() = made?.label ?: shownLabel

    /** The real brain, once made. */
    var made: Brain? = null
        private set

    /** Makes the brain now (throws [BrainOffline] as the brain's settings would). */
    fun get(): Brain = made ?: make().also { made = it }

    override fun ask(system: String, user: String, schema: JSONObject): Reply = get().ask(system, user, schema)

    override fun ask(system: String, user: String, schema: JSONObject, screenshot: Screenshot?): Reply =
        get().ask(system, user, schema, screenshot)

    override fun close() { made?.close() }
}
