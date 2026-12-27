// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Finds the element the model meant on a fresher read of the screen.
 *
 * The model picks a number from the screen it was shown. By the time the action arrives
 * (seconds later, while the model was thinking) the screen may have changed: a feed added
 * rows, a notification came in, a chat moved to the top. Looking the number up on a new
 * read would then hit whatever has that number now, and report "ok". Instead the number
 * is looked up on the screen the model saw, and that element is found on the new read by
 * what it is: the same kind and label.
 *
 * Digits in labels are ignored ("5 min ago", unread counts), and so is the on/off state.
 * A row at the same place with a different label is a different element (lists reuse
 * their rows for new content), never a match.
 */
object ElementMatch {

    sealed class Outcome {
        /** Found on the new screen: run [action], which uses the new screen's numbers. */
        data class Found(val action: Action, val target: ScreenElement, val renumbered: Boolean) : Outcome()
        /** The element the model meant isn't on the new screen. */
        data class Gone(val meant: ScreenElement) : Outcome()
        /** The number wasn't on the screen the model saw either. */
        data class NotShown(val number: Int) : Outcome()
        /** The action names no element: nothing to match. */
        object NoElement : Outcome()
    }

    fun elementOf(action: Action): Int? = when (action) {
        is Action.Tap -> action.element
        is Action.LongPress -> action.element
        is Action.Type -> action.element
        is Action.Scroll -> action.element
        is Action.Swipe -> action.element
        is Action.Submit -> action.element
        is Action.SetValue -> action.element
        is Action.FindAndTap -> action.element
        else -> null
    }

    fun withElement(action: Action, number: Int): Action = when (action) {
        is Action.Tap -> action.copy(element = number)
        is Action.LongPress -> action.copy(element = number)
        is Action.Type -> action.copy(element = number)
        is Action.Scroll -> action.copy(element = number)
        is Action.Swipe -> action.copy(element = number)
        is Action.Submit -> action.copy(element = number)
        is Action.SetValue -> action.copy(element = number)
        is Action.FindAndTap -> action.copy(element = number)
        else -> action
    }

    fun resolve(action: Action, shown: ScreenText, current: ScreenText): Outcome {
        val number = elementOf(action) ?: return Outcome.NoElement
        val meant = shown.element(number) ?: return Outcome.NotShown(number)
        val found = find(meant, shown, current) ?: return Outcome.Gone(meant)
        return Outcome.Found(withElement(action, found.number), found, renumbered = found.number != number)
    }

    /**
     * [meant], taken from [shown], on [current]: among elements of the same kind and label,
     * the only one; or, with as many look-alikes as before, the one in the same order (the
     * second "Action menu" stays the second, even when a banner pushed them all down and
     * another one now sits in its old place); or the one in the same place; or the nearest.
     */
    fun find(meant: ScreenElement, shown: ScreenText, current: ScreenText): ScreenElement? {
        val key = key(meant)
        val candidates = current.elements.filter { key(it) == key }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        val lookAlikes = shown.elements.filter { key(it) == key }
        if (lookAlikes.size == candidates.size) return candidates[lookAlikes.indexOf(meant)]
        candidates.firstOrNull { it.box == meant.box }?.let { return it }
        return candidates.minByOrNull { distance(it.box, meant.box) }
    }

    /** What the model sees of an element, minus its number, state and digits. */
    private fun key(e: ScreenElement) = e.kind + "|" + e.label.replace(Regex("\\d+"), "#")

    private fun distance(a: Box, b: Box): Long {
        val dx = (a.centerX - b.centerX).toLong()
        val dy = (a.centerY - b.centerY).toLong()
        return dx * dx + dy * dy
    }

    /** How the element is named in results and logs: `item "Search"`. */
    fun name(e: ScreenElement): String =
        if (e.label.isEmpty()) e.kind else "${e.kind} " + Clip.quoted(Clip.headTail(e.label, 40, 0).replace("->", "→"))
}
