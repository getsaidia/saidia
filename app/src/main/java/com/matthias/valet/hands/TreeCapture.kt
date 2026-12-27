// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Copies Android's live accessibility tree into plain [ScreenNode]s, one window at a time.
 * The copy is what the filter works on; each copy keeps its Android node in `source`
 * so later actions (tap, type) can use it.
 *
 * Before Android 13, nodes were meant to be handed back with recycle() after use.
 * Keeping them for actions means this leaks a little on older phones; worth revisiting
 * if Valet ever targets them seriously. On Android 13 and later recycle() does nothing.
 */
object TreeCapture {

    private const val MAX_NODES = 1500
    private const val MAX_DEPTH = 40

    /** The whole display, in pixels, including the status and navigation bars. */
    @Suppress("DEPRECATION") // getRealSize still works, and needs no window to measure from
    fun screenBox(context: Context): Box {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point().also { display.getRealSize(it) }
        return Box(0, 0, size.x, size.y)
    }

    fun capture(windows: List<AccessibilityWindowInfo>): List<CapturedWindow> = windows.map { window ->
        val root = window.root
        val counter = intArrayOf(0)
        val box = Rect().also { window.getBoundsInScreen(it) }.toBox()
        val tree = root?.let { copy(it, depth = 0, counter, box) }
        CapturedWindow(
            title = window.title?.toString(),
            kind = when (window.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> WindowKind.App
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> WindowKind.Keyboard
                AccessibilityWindowInfo.TYPE_SYSTEM -> WindowKind.System
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> WindowKind.AccessibilityOverlay
                else -> WindowKind.Other
            },
            packageName = root?.packageName?.toString(),
            box = box,
            focused = window.isFocused,
            root = tree,
            layer = window.layer,
            pip = window.isInPictureInPictureMode,
            cutOff = counter[0] >= MAX_NODES,
            windowId = window.id,
        )
    }

    /**
     * Copies [node] and what's under it, up to [MAX_NODES] per window. Parts that can't be
     * seen and lie outside the window ([windowBox]), like a pager's other pages or a web
     * page's off-screen content, are skipped: the filter would drop them anyway, and they
     * used up the budget, so the end of the screen (a bottom bar, a Send button) was cut.
     */
    private fun copy(node: AccessibilityNodeInfo, depth: Int, counter: IntArray, windowBox: Box): ScreenNode {
        counter[0]++
        val children = mutableListOf<ScreenNode>()
        if (depth < MAX_DEPTH) {
            for (i in 0 until node.childCount) {
                if (counter[0] >= MAX_NODES) break
                val child = node.getChild(i) ?: continue
                if (!child.isVisibleToUser && !Rect().also { child.getBoundsInScreen(it) }.toBox().intersects(windowBox)) continue
                children += copy(child, depth + 1, counter, windowBox)
            }
        }
        return ScreenNode(
            className = node.className?.toString()?.substringAfterLast('.') ?: "View",
            text = node.text?.toString(),
            description = node.contentDescription?.toString(),
            hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString() else null,
            showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText,
            viewId = node.viewIdResourceName?.substringAfter(":id/"),
            box = Rect().also { node.getBoundsInScreen(it) }.toBox(),
            clickable = node.isClickable || node.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK),
            markedClickable = node.isClickable,
            longClickable = node.isLongClickable,
            scrollable = node.isScrollable,
            editable = node.isEditable,
            checkable = node.isCheckable,
            checked = node.isChecked,
            selected = node.isSelected,
            enabled = node.isEnabled,
            visible = node.isVisibleToUser,
            password = node.isPassword,
            stateDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) node.stateDescription?.toString() else null,
            range = node.rangeInfo?.let {
                Range(it.current, it.min, it.max, percent = it.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT)
            },
            focused = node.isFocused,
            error = node.error?.toString(),
            expansion = expansionOf(node),
            heading = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading,
            scrollActions = scrollActionsOf(node),
            collectionRows = node.collectionInfo?.rowCount ?: -1,
            collectionColumns = node.collectionInfo?.columnCount ?: -1,
            itemRow = node.collectionItemInfo?.rowIndex ?: -1,
            itemColumn = node.collectionItemInfo?.columnIndex ?: -1,
            children = children,
            source = node,
        )
    }

    /** Offering to expand means it's collapsed now, and the other way round. */
    private fun expansionOf(node: AccessibilityNodeInfo): String? {
        val ids = node.actionList.map { it.id }
        return when {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND.id in ids -> "collapsed"
            AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE.id in ids -> "expanded"
            else -> null
        }
    }

    private fun scrollActionsOf(node: AccessibilityNodeInfo): Set<String> {
        if (!node.isScrollable) return emptySet()
        val names = mapOf(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id to "forward",
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id to "backward",
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id to "up",
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id to "down",
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id to "left",
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id to "right",
        )
        return node.actionList.mapNotNull { names[it.id] }.toSet()
    }

    private fun Rect.toBox() = Box(left, top, right, bottom)
}
