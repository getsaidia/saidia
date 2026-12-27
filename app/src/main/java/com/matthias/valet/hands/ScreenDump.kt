// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject

/**
 * A screen as Saidia captured it, as JSON: the windows and their element trees with bounds, and
 * the full screen size. Written by the debug build's DUMP_SCREEN (made-up test screens only, never a real person's
 * phone), read back by ShotMaskFixturesTest, so its test screens for the saved-screenshot blackout use exactly what
 * Saidia sees.
 */
object ScreenDump {

    data class Dump(val windows: List<CapturedWindow>, val screenWidth: Int, val screenHeight: Int)

    fun toJson(windows: List<CapturedWindow>, screen: Box): JSONObject = JSONObject()
        .put("screen", JSONObject().put("width", screen.width).put("height", screen.height))
        .put("windows", JSONArray(windows.map { w ->
            JSONObject().put("title", w.title ?: JSONObject.NULL).put("kind", w.kind.name)
                .put("package", w.packageName ?: JSONObject.NULL).put("box", box(w.box)).put("focused", w.focused)
                .put("layer", w.layer).put("root", w.root?.let(::node) ?: JSONObject.NULL)
        }))

    fun fromJson(o: JSONObject): Dump {
        val screen = o.getJSONObject("screen")
        val windows = o.getJSONArray("windows").let { a -> (0 until a.length()).map { i ->
            val w = a.getJSONObject(i)
            CapturedWindow(title = w.str("title"), kind = WindowKind.valueOf(w.optString("kind", "App")),
                packageName = w.str("package"), box = box(w.getJSONArray("box")), focused = w.optBoolean("focused"),
                root = w.optJSONObject("root")?.let(::node), layer = w.optInt("layer"))
        } }
        return Dump(windows, screen.getInt("width"), screen.getInt("height"))
    }

    private fun node(n: ScreenNode): JSONObject = JSONObject().put("className", n.className)
        .put("text", n.text ?: JSONObject.NULL).put("description", n.description ?: JSONObject.NULL)
        .put("hint", n.hint ?: JSONObject.NULL).put("showingHint", n.showingHint).put("viewId", n.viewId ?: JSONObject.NULL)
        .put("box", box(n.box)).put("clickable", n.clickable).put("editable", n.editable).put("password", n.password)
        .put("heading", n.heading).put("visible", n.visible).put("stateDescription", n.stateDescription ?: JSONObject.NULL)
        .put("children", JSONArray(n.children.map(::node)))

    private fun node(o: JSONObject): ScreenNode = ScreenNode(
        className = o.optString("className"), text = o.str("text"), description = o.str("description"), hint = o.str("hint"),
        showingHint = o.optBoolean("showingHint"), viewId = o.str("viewId"), box = box(o.getJSONArray("box")),
        clickable = o.optBoolean("clickable"), editable = o.optBoolean("editable"), password = o.optBoolean("password"),
        heading = o.optBoolean("heading"), visible = o.optBoolean("visible", true), stateDescription = o.str("stateDescription"),
        children = o.optJSONArray("children")?.let { a -> (0 until a.length()).map { node(a.getJSONObject(it)) } } ?: emptyList())

    private fun box(b: Box) = JSONArray(listOf(b.left, b.top, b.right, b.bottom))
    private fun box(a: JSONArray) = Box(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))
    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { has(k) }
}
