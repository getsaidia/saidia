// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * After a tap on a switch, toggle or checkbox, checks whether its on/off state really
 * changed, by finding the same element on the screen read afterwards.
 *
 * Android can accept a click without anything happening. On a Pixel 7 the "Use Bluetooth"
 * switch in the Quick Settings dialog said yes to every click and stayed on, and the model
 * was told "ok" three times. Some switch rows open a page instead of switching (the Pixel's
 * Dark theme row on the Display page), and the model then believed it had switched.
 *
 * Radio buttons aren't checked: tapping one that's already selected rightly changes nothing.
 */
object SwitchCheck {

    enum class Outcome {
        /** Its state flipped. */
        Changed,
        /** Still there, same state. */
        Unchanged,
        /** Gone, and most of the screen is different: the tap opened something else. */
        OpenedElsewhere,
        /** Gone from a screen that's mostly the same, or no screen to compare: can't tell. */
        Unknown,
    }

    data class Check(val outcome: Outcome, val before: String?, val after: String?)

    private val OPPOSITE = mapOf("on" to "off", "off" to "on", "checked" to "unchecked", "unchecked" to "checked")

    /** "on", "off", "checked" or "unchecked", or null if the element has no two-way state. */
    fun stateOf(element: ScreenElement): String? = element.states.firstOrNull { it in OPPOSITE }

    /** Only a tap on an element shown with an on/off state is checked. */
    fun applies(action: Action, before: ScreenText?): Boolean =
        action is Action.Tap && before?.element(action.element)?.let { stateOf(it) } != null

    fun check(action: Action, before: ScreenText?, after: ScreenText?): Check {
        val target = (action as? Action.Tap)?.let { before?.element(it.element) }
        val was = target?.let { stateOf(it) } ?: return Check(Outcome.Unknown, null, null)
        if (before == null || after == null) return Check(Outcome.Unknown, was, null)
        val found = find(target, after)
        val now = found?.let { stateOf(it) }
        return when {
            now == null && mostlyDifferent(before, after) -> Check(Outcome.OpenedElsewhere, was, null)
            now == null -> Check(Outcome.Unknown, was, null)
            now == was -> Check(Outcome.Unchanged, was, now)
            else -> Check(Outcome.Changed, was, now)
        }
    }

    /**
     * The result to record. [result] is what the action itself reported ("ok", "ok (by gesture)");
     * anything that isn't "ok" is kept as it is.
     */
    fun result(result: String, check: Check): String {
        if (!result.startsWith("ok")) return result
        return when (check.outcome) {
            Outcome.Changed -> "$result, now ${check.after}"
            Outcome.Unchanged -> "failed: it's still ${check.before}: the tap didn't switch it"
            Outcome.OpenedElsewhere -> "$result, but it opened another screen instead of switching ${OPPOSITE[check.before]}"
            Outcome.Unknown -> result
        }
    }

    /**
     * The same element on a later screen: same kind at the same place, or else the only
     * element of that kind with the same label. Its label may change with its state
     * ("Bluetooth is off, …"), which is why the place comes first.
     */
    fun find(target: ScreenElement, screen: ScreenText): ScreenElement? {
        val twoWay = screen.elements.filter { it.kind == target.kind && stateOf(it) != null }
        return twoWay.firstOrNull { it.box == target.box }
            ?: twoWay.filter { it.label == target.label }.singleOrNull()
    }

    /**
     * Where to touch it: on the switch itself when the element is a row holding one (touching
     * the middle of a row can land on its text, which some rows ignore), else its centre.
     */
    fun touchPoint(element: ScreenElement): Pair<Int, Int> {
        val box = if (element.node.checkable) element.box else checkableInside(element.node)?.box ?: element.box
        return box.centerX to box.centerY
    }

    private fun checkableInside(node: ScreenNode): ScreenNode? {
        for (child in node.children) {
            if (child.checkable && child.visible && child.box.width > 0 && child.box.height > 0) return child
            checkableInside(child)?.let { return it }
        }
        return null
    }

    /** Fewer than half the elements before (kind and label, numbers ignored) are still there. */
    private fun mostlyDifferent(before: ScreenText, after: ScreenText): Boolean {
        val was = before.elements.map { "${it.kind}|${it.label}" }
        if (was.isEmpty()) return false
        val now = after.elements.map { "${it.kind}|${it.label}" }.toSet()
        return was.count { it in now } * 2 < was.size
    }
}
