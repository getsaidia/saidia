// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the open chat's messages, with whose each one is, for "what does Jordan's last message
 * say" (brain/ChatRead.kt). The numbered screen the model gets can't tell: chat apps show whose
 * a message is only by where it sits, the other person's on the left and yours on the right.
 * So this reads the captured tree's boxes instead.
 *
 * The messages: text in the app's scrolling list, or, when the list is too short to scroll (and
 * so doesn't say it's a list), the app's window below its top bar. Text in fields, buttons and
 * headings is left out, and so are times and dates on their own ("10:42", "Yesterday").
 * Whose: the side with the smaller gap to the list's edge; one centred with room on both sides
 * is the app's own (a date, "Messages are end-to-end encrypted").
 *
 * Answered only to whoever asked (the app's loop, or the tool on the link), never to the log.
 */
object ChatReader {

    enum class Side { THEIRS, MINE, MIDDLE }

    data class Message(val text: String, val side: Side, val top: Int)

    /** Whether a request asks for this: {"chat_read": {}}. */
    fun isQuery(line: String): Boolean {
        val t = line.trim()
        if (!t.startsWith("{")) return false
        return try { JSONObject(t).has("chat_read") } catch (e: org.json.JSONException) { false }
    }

    /** The messages on screen, top to bottom; empty when no app window has any. */
    fun messages(windows: List<CapturedWindow>): List<Message> {
        val apps = windows.filter { it.kind == WindowKind.App && it.root != null }
        val window = apps.firstOrNull { it.focused } ?: apps.maxByOrNull { it.box.width.toLong() * it.box.height } ?: return emptyList()
        val root = window.root ?: return emptyList()
        val list = largestScrollable(root)?.takeIf { it.box.height >= window.box.height / 3 }
        val area = list?.box ?: Box(window.box.left, window.box.top + (window.box.height * TOP_BAR).toInt(), window.box.right, window.box.bottom)
        val texts = mutableListOf<ScreenNode>()
        collect(list ?: root, area, texts)
        return texts.map { Message(label(it)!!, sideOf(it.box, area), it.box.top) }.sortedBy { it.top }
    }

    /** The JSON line Valet answers with: {"messages": [{"text", "side", "top"}]}. */
    fun toJson(messages: List<Message>): String = JSONObject().put("messages", JSONArray().apply {
        messages.forEach { put(JSONObject().put("text", it.text).put("side", it.side.name.lowercase()).put("top", it.top)) }
    }).toString()

    fun fromJson(json: String): List<Message> {
        val a = runCatching { JSONObject(json).getJSONArray("messages") }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val side = runCatching { Side.valueOf(o.getString("side").uppercase()) }.getOrNull() ?: return@mapNotNull null
            Message(o.getString("text"), side, o.optInt("top"))
        }
    }

    fun sideOf(box: Box, area: Box): Side {
        val leftGap = box.left - area.left
        val rightGap = area.right - box.right
        val w = area.width.coerceAtLeast(1)
        if (kotlin.math.abs(leftGap - rightGap) < w * CENTRED && minOf(leftGap, rightGap) > w * CENTRED_ROOM) return Side.MIDDLE
        return if (leftGap <= rightGap) Side.THEIRS else Side.MINE
    }

    private fun largestScrollable(node: ScreenNode): ScreenNode? {
        var best: ScreenNode? = if (node.scrollable && node.visible) node else null
        for (c in node.children) {
            val found = largestScrollable(c) ?: continue
            if (best == null || found.box.width.toLong() * found.box.height > best.box.width.toLong() * best.box.height) best = found
        }
        return best
    }

    private fun collect(node: ScreenNode, area: Box, out: MutableList<ScreenNode>) {
        if (!node.visible) return
        // A field (with its label and what's typed), a button (with its text) or a heading isn't a message.
        if (node.editable || node.heading || node.password) return
        if (node.clickable && node.className.contains("Button")) return
        val text = label(node)
        if (text != null && node.box.intersects(area) && !TIME.matches(text)) out += node
        else node.children.forEach { collect(it, area, out) }
    }

    private fun label(node: ScreenNode): String? =
        (node.text?.takeUnless { node.showingHint } ?: node.description)?.trim()?.takeIf { it.isNotEmpty() }

    /** The top of an app window that's its bar (title, back), when there's no list to go by. */
    private const val TOP_BAR = 0.12
    /** Centred: the two gaps within this share of the width... */
    private const val CENTRED = 0.06
    /** ...and both at least this share: a full-width line isn't "centred". */
    private const val CENTRED_ROOM = 0.12

    /** A time, a day or a date on its own, which chat apps put beside or between messages. */
    private val TIME = Regex(
        "(?i)(\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?|today|yesterday|monday|tuesday|wednesday|thursday|friday|saturday|sunday" +
            "|\\d{1,2}/\\d{1,2}(/\\d{2,4})?|\\d{1,2} $MONTH( \\d{4})?|$MONTH \\d{1,2}(, \\d{4})?)"
    )
    private const val MONTH = "(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)\\p{L}*"
}
