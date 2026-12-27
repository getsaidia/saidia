// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject
import java.util.IdentityHashMap

/**
 * The screen as Valet captured it, before filtering, as one line of JSON. The tools save it with each recorded step,
 * so old recordings can
 * be rendered again whenever [ScreenFilter] changes ([WRITER] says which version wrote the
 * text the model saw), and so element positions are known for drawing numbers on
 * screenshots.
 *
 * Holds the windows with every node's fields, the screen's size, the names of the apps on
 * screen, and each numbered element's box and node path ("0/2/1": window 0, child 2, child 1).
 * A password field's text is replaced by a fixed stand-in (••••). Sent only to a connected tool over the script
 * link, never to the log.
 */
object RawScreen {

    /** Bump whenever ScreenFilter's output changes, so recordings say which text they showed. */
    const val WRITER = "2026-12-24"

    fun toJson(windows: List<CapturedWindow>, screen: Box, apps: Map<String, String?>, shown: ScreenText): String {
        val paths = IdentityHashMap<ScreenNode, String>()
        val wins = JSONArray()
        windows.forEachIndexed { i, w ->
            wins.put(JSONObject().apply {
                put("title", w.title ?: JSONObject.NULL)
                put("kind", w.kind.name)
                put("package", w.packageName ?: JSONObject.NULL)
                put("box", box(w.box))
                put("focused", w.focused)
                if (w.layer != 0) put("layer", w.layer)
                if (w.pip) put("pip", true)
                if (w.cutOff) put("cutOff", true)
                w.root?.let { put("root", node(it, "$i", paths)) }
            })
        }
        val elements = JSONArray()
        for (e in shown.elements) {
            elements.put(JSONObject().apply {
                put("n", e.number)
                put("box", box(e.box))
                paths[e.node]?.let { put("path", it) }
            })
        }
        return JSONObject().apply {
            put("writer", WRITER)
            put("screen", box(screen))
            put("apps", JSONObject().apply { apps.forEach { (pkg, name) -> put(pkg, name ?: JSONObject.NULL) } })
            put("windows", wins)
            put("elements", elements)
        }.toString()
    }

    /** Reads [toJson]'s output back: the windows, the screen box and the app names. */
    fun fromJson(json: String): Triple<List<CapturedWindow>, Box, Map<String, String?>> {
        val o = JSONObject(json)
        val apps = o.getJSONObject("apps").let { a -> a.keys().asSequence().associateWith { k -> a.optStringOrNull(k) } }
        val windows = (0 until o.getJSONArray("windows").length()).map { i ->
            val w = o.getJSONArray("windows").getJSONObject(i)
            CapturedWindow(
                title = w.optStringOrNull("title"),
                kind = WindowKind.valueOf(w.getString("kind")),
                packageName = w.optStringOrNull("package"),
                box = box(w.getJSONArray("box")),
                focused = w.getBoolean("focused"),
                root = w.optJSONObject("root")?.let { readNode(it) },
                layer = w.optInt("layer", 0),
                pip = w.optBoolean("pip", false),
                cutOff = w.optBoolean("cutOff", false),
            )
        }
        return Triple(windows, box(o.getJSONArray("screen")), apps)
    }

    private fun box(b: Box) = JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom)
    private fun box(a: JSONArray) = Box(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))

    private fun JSONObject.optStringOrNull(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)

    /** Only fields that differ from ScreenNode's defaults, to keep the line short. */
    private fun node(n: ScreenNode, path: String, paths: IdentityHashMap<ScreenNode, String>): JSONObject {
        paths[n] = path
        return JSONObject().apply {
            put("class", n.className)
            put("box", box(n.box))
            // A password's text never leaves the phone: a fixed stand-in keeps "filled" vs "empty".
            n.text?.let { put("text", if (n.password) (if (it.isEmpty()) "" else "••••") else it) }
            n.description?.let { put("desc", it) }
            n.hint?.let { put("hint", it) }
            if (n.showingHint) put("showingHint", true)
            n.viewId?.let { put("id", it) }
            if (n.clickable) put("clickable", true)
            if (n.markedClickable != n.clickable) put("markedClickable", n.markedClickable)
            if (n.longClickable) put("longClickable", true)
            if (n.scrollable) put("scrollable", true)
            if (n.editable) put("editable", true)
            if (n.checkable) put("checkable", true)
            if (n.checked) put("checked", true)
            if (n.selected) put("selected", true)
            if (!n.enabled) put("enabled", false)
            if (!n.visible) put("visible", false)
            if (n.password) put("password", true)
            n.stateDescription?.let { put("state", it) }
            n.range?.let { r -> put("range", JSONObject().put("current", r.current.toDouble()).put("min", r.min.toDouble()).put("max", r.max.toDouble()).put("percent", r.percent)) }
            if (n.focused) put("focused", true)
            n.error?.let { put("error", it) }
            n.expansion?.let { put("expansion", it) }
            if (n.heading) put("heading", true)
            if (n.scrollActions.isNotEmpty()) put("scrollActions", JSONArray(n.scrollActions.sorted()))
            if (n.collectionRows != -1) put("rows", n.collectionRows)
            if (n.collectionColumns != -1) put("columns", n.collectionColumns)
            if (n.itemRow != -1) put("row", n.itemRow)
            if (n.itemColumn != -1) put("column", n.itemColumn)
            if (n.children.isNotEmpty()) put("children", JSONArray().apply {
                n.children.forEachIndexed { i, c -> put(node(c, "$path/$i", paths)) }
            })
        }
    }

    private fun readNode(o: JSONObject): ScreenNode {
        val clickable = o.optBoolean("clickable", false)
        return ScreenNode(
            className = o.getString("class"),
            text = o.optStringOrNull("text"),
            description = o.optStringOrNull("desc"),
            hint = o.optStringOrNull("hint"),
            showingHint = o.optBoolean("showingHint", false),
            viewId = o.optStringOrNull("id"),
            box = box(o.getJSONArray("box")),
            clickable = clickable,
            markedClickable = if (o.has("markedClickable")) o.getBoolean("markedClickable") else clickable,
            longClickable = o.optBoolean("longClickable", false),
            scrollable = o.optBoolean("scrollable", false),
            editable = o.optBoolean("editable", false),
            checkable = o.optBoolean("checkable", false),
            checked = o.optBoolean("checked", false),
            selected = o.optBoolean("selected", false),
            enabled = o.optBoolean("enabled", true),
            visible = o.optBoolean("visible", true),
            password = o.optBoolean("password", false),
            stateDescription = o.optStringOrNull("state"),
            range = o.optJSONObject("range")?.let { r ->
                Range(r.getDouble("current").toFloat(), r.getDouble("min").toFloat(), r.getDouble("max").toFloat(), r.optBoolean("percent", false))
            },
            focused = o.optBoolean("focused", false),
            error = o.optStringOrNull("error"),
            expansion = o.optStringOrNull("expansion"),
            heading = o.optBoolean("heading", false),
            scrollActions = o.optJSONArray("scrollActions")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(),
            collectionRows = o.optInt("rows", -1),
            collectionColumns = o.optInt("columns", -1),
            itemRow = o.optInt("row", -1),
            itemColumn = o.optInt("column", -1),
            children = o.optJSONArray("children")?.let { a -> (0 until a.length()).map { readNode(a.getJSONObject(it)) } } ?: emptyList(),
        )
    }
}
