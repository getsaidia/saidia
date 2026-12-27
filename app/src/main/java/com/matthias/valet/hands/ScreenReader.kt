// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Turns the screen's accessibility tree into readable lines, one per element.
 *
 * Each line looks like:
 *   ··Button "Search" desc="Search chats" id=search [0,84][120,180] clickable
 *
 * The dots show depth in the tree. This prints everything, unfiltered; picking out
 * the useful elements and numbering them is the next item in stage 1.
 */
object ScreenReader {

    /** Stops a runaway dump on screens with huge or looping trees. */
    private const val MAX_NODES = 600
    private const val MAX_DEPTH = 40

    /**
     * Every window on screen, each with a header line and then its tree.
     * Windows are listed top to bottom, then left to right, the way you'd read the screen,
     * so a tablet's two panes come out as left pane, then right pane.
     */
    fun describeWindows(windows: List<AccessibilityWindowInfo>): List<String> {
        val lines = mutableListOf<String>()
        val ordered = windows.sortedWith(compareBy({ boundsOf(it).top }, { boundsOf(it).left }))
        for (window in ordered) {
            val root = window.root
            lines += "--- Window: " + describeWindow(window, root?.packageName)
            if (root == null) {
                lines += "(no content)"
                continue
            }
            lines += describeTree(root)
            recycle(root)
        }
        return lines
    }

    /** One window: title, kind, which app, where it is, and whether it has focus. */
    private fun describeWindow(window: AccessibilityWindowInfo, packageName: CharSequence?): String {
        val kind = when (window.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "keyboard"
            AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "accessibility overlay"
            AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "split-screen divider"
            else -> "other"
        }
        val b = boundsOf(window)
        return buildString {
            window.title?.takeIf { it.isNotBlank() }?.let { append('"').append(oneLine(it)).append("\" ") }
            append(kind)
            packageName?.let { append(" · ").append(it) }
            append(" [${b.left},${b.top}][${b.right},${b.bottom}]")
            if (window.isActive) append(" active")
            if (window.isFocused) append(" focused")
        }
    }

    private fun boundsOf(window: AccessibilityWindowInfo) = Rect().also { window.getBoundsInScreen(it) }

    fun describeTree(root: AccessibilityNodeInfo): List<String> {
        val lines = mutableListOf<String>()
        walk(root, depth = 0, lines)
        if (lines.size >= MAX_NODES) lines += "… stopped after $MAX_NODES nodes"
        return lines
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, lines: MutableList<String>) {
        if (lines.size >= MAX_NODES || depth > MAX_DEPTH) return
        lines += "\u00b7".repeat(depth) + describe(node)

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, depth + 1, lines)
            recycle(child)
        }
    }

    /** One element: its type, text, description, id, position on screen and what it can do. */
    fun describe(node: AccessibilityNodeInfo): String {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return buildString {
            append(node.className?.toString()?.substringAfterLast('.') ?: "View")
            node.text?.takeIf { it.isNotBlank() }?.let { append(" \"").append(oneLine(it)).append('"') }
            node.contentDescription?.takeIf { it.isNotBlank() }?.let { append(" desc=\"").append(oneLine(it)).append('"') }
            node.viewIdResourceName?.let { append(" id=").append(it.substringAfter(":id/")) }
            append(" [${bounds.left},${bounds.top}][${bounds.right},${bounds.bottom}]")
            if (node.isClickable) append(" clickable")
            if (node.isLongClickable) append(" long-clickable")
            if (node.isScrollable) append(" scrollable")
            if (node.isEditable) append(" editable")
            if (node.isCheckable) append(if (node.isChecked) " checked" else " unchecked")
            if (node.isPassword) append(" password")
            if (!node.isEnabled) append(" disabled")
            if (!node.isVisibleToUser) append(" offscreen")
        }
    }

    /** Keep each element on one log line, and cut very long text. */
    private fun oneLine(text: CharSequence): String {
        val flat = text.toString().replace('\n', ' ').trim()
        return if (flat.length > 80) flat.take(80) + "…" else flat
    }

    /** Before Android 13, nodes taken from getChild() must be handed back, or they leak. */
    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) node.recycle()
    }
}
