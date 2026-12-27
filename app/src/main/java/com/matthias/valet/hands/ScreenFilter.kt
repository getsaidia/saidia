// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Turns the raw screen tree into the short numbered list the model reads:
 *
 *   App: Settings
 *   Window "Settings" (left pane)
 *   [1] text field "Search settings" (empty)
 *   [2] button "Display & brightness"
 *   Window "Wi-Fi" (right pane, focused)
 *   [3] switch "Wi-Fi" (on)
 *
 * The rules, each from a case seen on a real device:
 * - Anything you can act on (tap, long-press, type into, scroll) gets a number.
 * - A tappable row is labelled with the text inside it, and that text isn't listed again.
 * - A switch or checkbox inside a tappable row is folded into the row: one line, with its state.
 * - A second tappable thing inside a row (like a "details" arrow) keeps its own number.
 * - A row's own text or description wins over the descriptions of icons inside it.
 * - Text outside anything tappable is listed as text, so the model can read the page.
 * - Hidden, offscreen and zero-size nodes, and empty wrapper boxes, are dropped.
 * - Status and navigation bars are dropped; an open keyboard is one line, not every key.
 * - Password fields never show their content.
 * - Samsung's Quick Settings tiles, two items each, are one toggle with on/off (SamsungTiles).
 * - The app is named as on the home screen ("App: YouTube"), not by its package
 *   (com.google.android.youtube): a model copied the package into open_app, and didn't
 *   recognise it as YouTube already being open.
 *
 * Pure Kotlin, no Android classes, so it's unit-tested in ScreenFilterTest.
 */
object ScreenFilter {

    /** The first line when a big system window is in front instead of an app. */
    const val PANEL_LINE = "Panel: system (notifications, quick settings or lock screen)"

    private const val MAX_LABEL = 100
    private const val FIELD_HEAD = 60
    private const val FIELD_TAIL = 30

    /**
     * [appName] turns a package into the app's name on the home screen, or null if it has
     * none; the package is shown then.
     */
    fun build(
        windows: List<CapturedWindow>,
        screen: Box,
        ownPackage: String? = null,
        appName: (String) -> String? = { null },
    ): ScreenText {
        val kept = windows.filter { keepWindow(it, screen, ownPackage) }
        // A window entirely behind another (an app under the Control Centre) isn't on screen at all.
        val shown = kept
            .filter { w -> kept.none { it !== w && it.layer > w.layer && w.box.inside(it.box) } }
            .sortedWith(compareBy({ it.box.top }, { it.box.left }))

        val lines = mutableListOf<String>()
        val elements = mutableListOf<ScreenElement>()
        val lineOf = mutableListOf<Int>() // where each element's line is, to add look-alike hints at the end

        // A big system window in front (notification shade, Quick Settings, lock screen) isn't an
        // app, and Android gives it no title, so say what kind of thing it is instead.
        val panel = shown.firstOrNull { it.kind == WindowKind.System && it.focused && isBig(it.box, screen) }
        val app = shown.firstOrNull { it.focused && it.kind == WindowKind.App } ?: shown.firstOrNull { it.kind == WindowKind.App }
        if (panel != null) {
            lines += PANEL_LINE
        } else {
            app?.packageName?.let { lines += "App: " + appLine(app, it, shown, screen, appName) }
        }

        // A focused dialog or popup in front: the app windows behind it can't be used until it closes.
        val dialog = shown.filter { it.focused && it.kind != WindowKind.Keyboard && isDialog(it, screen) }.maxByOrNull { it.layer }

        val contentWindows = shown.count { it.kind != WindowKind.Keyboard }
        for (window in shown) {
            if (window.kind == WindowKind.Keyboard) {
                lines += "Keyboard is open"
                continue
            }
            val behindDialog = dialog != null && window !== dialog && window.kind == WindowKind.App &&
                window.layer < dialog.layer
            if (behindDialog) {
                lines += "Window " + windowLabel(window, screen, note = "behind the dialog: close the dialog first")
                continue
            }
            if (contentWindows > 1) lines += "Window " + windowLabel(window, screen)
            val root = window.root ?: continue
            // Windows drawn over this one: what's under them can't be seen, and a tap there would
            // land on them (the keyboard, a notification, the Control Centre over an app).
            val covers = shown.filter { it !== window && it.layer > window.layer }.map { it.box }
            val found = mutableListOf<ScreenElement>()
            visit(root, insideList = false, found)
            val tidied = if (window.packageName == SystemPanel.SYSTEM_UI) SamsungTiles.tidy(found) else found
            for (e in tidied) {
                if (covers.any { it.contains(e.box.centerX, e.box.centerY) }) continue
                val numbered = e.copy(number = elements.size + 1)
                elements += numbered
                lineOf += lines.size
                lines += numbered.describe()
            }
            if (window.cutOff) lines += "(not all of this window was read: too many elements)"
        }
        // Lines that would read exactly the same get a hint saying which is which.
        val tagged = LookAlikes.tag(elements, screen)
        tagged.forEachIndexed { i, e -> if (e !== elements[i]) lines[lineOf[i]] = e.describe() }
        return ScreenText(lines.joinToString("\n"), tagged)
    }

    /**
     * The app's name for the App line. When the focused window is a pane and the left pane is
     * another app's, the app you opened is the left one: Xiaomi's Settings shows its Storage
     * page from the Security app in the right pane, and the model was told "now in Security"
     * after tapping Settings (seen on a tablet). Then: "Settings (right pane from Security)".
     */
    private fun appLine(app: CapturedWindow, pkg: String, shown: List<CapturedWindow>, screen: Box, appName: (String) -> String?): String {
        fun name(p: String) = appName(p) ?: p
        val pane = position(app, screen)
        val host = shown.firstOrNull { it.kind == WindowKind.App && it !== app && position(it, screen) == "left pane" }
        val hostPkg = host?.packageName
        if (pane != "right pane" || hostPkg == null || hostPkg == pkg) return name(pkg)
        return "${name(hostPkg)} ($pane from ${name(pkg)})"
    }

    private val SCRIM = Regex("\\bscrim\\b", RegexOption.IGNORE_CASE)

    private fun Box.inside(o: Box) = left >= o.left && top >= o.top && right <= o.right && bottom <= o.bottom

    /** A window that's neither full-screen nor a pane against an edge: a dialog, menu or popup. */
    private fun isDialog(w: CapturedWindow, screen: Box): Boolean =
        w.kind != WindowKind.System && !w.pip && position(w, screen).let { it == "dialog" || it == "popup" }

    /**
     * Where a window sits: null when it fills the screen; "left pane" or "right pane" only when
     * it reaches that edge (a tall dialog in the middle used to be called "right pane");
     * "dialog" when tall and centred; "popup" when small; "floating video" for picture-in-picture.
     */
    private fun position(w: CapturedWindow, screen: Box): String? {
        if (w.pip) return "floating video"
        val wide = w.box.width * 10 >= screen.width * 9
        val tall = w.box.height * 10 >= screen.height * 6
        val edge = screen.width / 50 // within 2% of the side counts as touching it
        return when {
            wide && tall -> null
            tall && w.box.left <= screen.left + edge -> "left pane"
            tall && w.box.right >= screen.right - edge -> "right pane"
            tall -> "dialog"
            else -> "popup"
        }
    }

    // ----- windows -----

    private fun keepWindow(w: CapturedWindow, screen: Box, ownPackage: String?): Boolean {
        if (w.root == null) return false
        if (w.kind == WindowKind.AccessibilityOverlay && w.packageName == ownPackage) return false // Valet's own bar
        val area = w.box.width.toLong() * w.box.height
        val screenArea = screen.width.toLong() * screen.height
        if (area * 50 < screenArea) return false // under 2% of the screen: tiny system controls
        // Status bar and navigation bar: thin system windows across the screen.
        if (w.kind == WindowKind.System && w.box.height * 100 < screen.height * 8) return false
        return true
    }

    /** Covers at least a quarter of the screen. */
    private fun isBig(box: Box, screen: Box) =
        box.width.toLong() * box.height * 4 >= screen.width.toLong() * screen.height

    private fun windowLabel(w: CapturedWindow, screen: Box, note: String? = null): String {
        val details = listOfNotNull(position(w, screen), if (w.focused) "focused" else null, note)
        return buildString {
            append(w.title?.let { Clip.quoted(clip(it)) } ?: w.kind.name.lowercase())
            if (details.isNotEmpty()) append(" (").append(details.joinToString(", ")).append(')')
        }
    }

    // ----- elements -----

    private fun visit(node: ScreenNode, insideList: Boolean, out: MutableList<ScreenElement>) {
        if (!isShown(node)) return
        when {
            node.scrollable -> {
                // A list: listed itself, then its items one by one. Never labelled with
                // all the text inside it, which would be every item at once.
                out += element(node, kindOf(node, insideList), ownLabel(node), states(node, kindOf(node, insideList), node.checked), out)
                node.children.forEach { visit(it, insideList = true, out) }
            }
            node.actionable -> {
                if (mergeWithOnlyChild(node, insideList, out)) return
                val label = ownLabel(node).ifEmpty { textInside(node) }.ifEmpty { fallbackLabel(node) }
                // A panel's wordless backdrop ("id: scrim behind" in Android's Quick Settings): tapping
                // it only closes the panel, and models took it for a button (seen on a tablet).
                if (label.startsWith("id: ") && SCRIM.containsMatchIn(label)) return node.children.forEach { visit(it, insideList, out) }
                var kind = kindOf(node, insideList)
                var checked = node.checked
                val separate = mutableListOf<ScreenNode>()
                for (inner in actionablesInside(node)) {
                    if (foldsInto(inner, label)) {
                        // A switch inside a row: the row takes its kind and on/off state.
                        if (inner.checkable && !node.checkable) {
                            kind = kindOf(inner, insideList = false)
                            checked = inner.checked
                        }
                    } else {
                        separate += inner
                    }
                }
                val states = states(node, kind, checked).toMutableList()
                // Xiaomi's Light / Dark mode cards: the row is tapped, but "selected" sits on the
                // wordless box around the chosen card's words (seen on a tablet).
                if ("selected" !in states && kind != "radio" && selectedTextInside(node)) states += "selected"
                out += element(node, kind, label, states, out)
                separate.forEach { visit(it, insideList, out) }
            }
            hasOwnText(node) -> {
                val kind = when {
                    node.text.isNullOrBlank() -> "image"
                    node.heading -> "heading"
                    else -> "text"
                }
                out += element(node, kind, ownLabel(node), states(node, kind, node.checked), out)
                node.children.forEach { visit(it, insideList, out) }
            }
            else -> node.children.forEach { visit(it, insideList, out) } // an empty wrapper box
        }
    }

    /**
     * A tappable box with no words of its own around exactly one labelled tappable thing
     * becomes one line. Seen in Xiaomi's Control Centre: each tile is a wordless clickable
     * box holding a long-press-only switch named "Torch". One number then does both:
     * tap toggles the tile, long press opens its settings.
     *
     * Only when the line can't lie about what a tap hits: the inner element can't be
     * tapped itself, and it fills at least half the box. A card that opens on tap with a
     * small "Delete" button inside stays two lines, or "tap Delete" would open the card.
     */
    private fun mergeWithOnlyChild(node: ScreenNode, insideList: Boolean, out: MutableList<ScreenElement>): Boolean {
        if (ownLabel(node).isNotEmpty() || textInside(node).isNotEmpty()) return false
        val only = actionablesInside(node).singleOrNull() ?: return false
        if (only.scrollable || only.editable || actionablesInside(only).isNotEmpty()) return false
        if (only.markedClickable) return false
        if (only.box.width.toLong() * only.box.height * 2 < node.box.width.toLong() * node.box.height) return false
        val label = ownLabel(only).ifEmpty { textInside(only) }
        if (label.isEmpty()) return false
        val merged = node.copy(
            className = only.className,
            clickable = node.clickable || only.clickable,
            longClickable = node.longClickable || only.longClickable,
            checkable = node.checkable || only.checkable,
            checked = only.checked,
            enabled = node.enabled && only.enabled,
            stateDescription = node.stateDescription ?: only.stateDescription,
        )
        val kind = kindOf(merged, insideList)
        out += ScreenElement(out.size + 1, kind, label, states(merged, kind, merged.checked), node.box, merged)
        return true
    }

    private fun element(node: ScreenNode, kind: String, label: String, states: List<String>, out: List<ScreenElement>) =
        ScreenElement(number = out.size + 1, kind = kind, label = label, states = states, box = node.box, node = node)

    private fun isShown(n: ScreenNode) = n.visible && !n.box.isEmpty

    private fun hasOwnText(n: ScreenNode) = !n.text.isNullOrBlank() || !n.description.isNullOrBlank()

    /**
     * Should a tappable thing inside a row be folded into the row? Yes when it adds
     * nothing the model needs separately: no label of its own, or the same words as
     * the row, and nothing tappable inside it.
     */
    private fun foldsInto(inner: ScreenNode, rowLabel: String): Boolean {
        if (inner.scrollable || inner.editable) return false
        if (actionablesInside(inner).isNotEmpty()) return false
        val innerLabel = ownLabel(inner).ifEmpty { textInside(inner) }
        return innerLabel.isEmpty() || rowLabel.contains(innerLabel, ignoreCase = true)
    }

    /** The nearest tappable things inside a node (not looking inside those). */
    private fun actionablesInside(node: ScreenNode): List<ScreenNode> {
        val found = mutableListOf<ScreenNode>()
        fun walk(n: ScreenNode) {
            for (child in n.children) {
                if (!isShown(child)) continue
                if (child.actionable) found += child else walk(child)
            }
        }
        walk(node)
        return found
    }

    /** A node's own words. For a text field that's its hint or description, not what's typed. */
    private fun ownLabel(n: ScreenNode): String {
        val parts = if (n.editable) {
            listOf(n.hint ?: n.text.takeIf { n.showingHint }, n.description)
        } else {
            listOf(n.text, n.description)
        }
        return clip(distinctWords(parts).joinToString(", "))
    }

    /** Text from inside a row, skipping anything tappable in it. Icon descriptions only if there's no text. */
    /** A selected box inside [node] (not inside another tappable thing) that holds some of [node]'s words. */
    private fun selectedTextInside(node: ScreenNode): Boolean {
        fun hasText(n: ScreenNode): Boolean = n.children.any { isShown(it) && !it.actionable && (!it.text.isNullOrBlank() || hasText(it)) }
        fun walk(n: ScreenNode): Boolean = n.children.any { c ->
            isShown(c) && !c.actionable && ((c.selected && (!c.text.isNullOrBlank() || hasText(c))) || walk(c))
        }
        return walk(node)
    }

    private fun textInside(node: ScreenNode): String {
        val texts = mutableListOf<String?>()
        val descriptions = mutableListOf<String?>()
        fun walk(n: ScreenNode) {
            for (child in n.children) {
                if (!isShown(child) || child.actionable) continue
                texts += child.text
                descriptions += child.description
                walk(child)
            }
        }
        walk(node)
        val words = distinctWords(texts).ifEmpty { distinctWords(descriptions) }
        return clip(words.joinToString(", "))
    }

    /**
     * For a tappable thing with no visible words: the text of its hidden parts (a row
     * half scrolled off often has its text just out of view), or else its resource id,
     * like "settings_search" becoming "id: settings search". Better than a bare number.
     */
    private fun fallbackLabel(node: ScreenNode): String {
        val hidden = mutableListOf<String?>()
        fun walk(n: ScreenNode) {
            for (child in n.children) {
                if (child.actionable) continue
                hidden += child.text
                hidden += child.description
                walk(child)
            }
        }
        walk(node)
        distinctWords(hidden).takeIf { it.isNotEmpty() }?.let { return clip(it.joinToString(", ")) }
        val id = generateSequence(node) { it.children.singleOrNull() }.mapNotNull { it.viewId }.firstOrNull()
        return id?.let { "id: " + it.replace('_', ' ') } ?: ""
    }

    private fun kindOf(n: ScreenNode, insideList: Boolean): String {
        val c = n.className
        return when {
            n.password -> "password field"
            n.editable -> "text field"
            c.contains("Switch") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            // Before lists: sliders often say they scroll. Anything with a value is a slider,
            // whatever its class: the Pixel's brightness slider is a plain Compose View.
            c.contains("SeekBar") || c.contains("Slider") -> "slider"
            c.contains("ProgressBar") -> "progress bar" // a download or loading bar: has a value, can't be set
            n.range != null -> "slider"
            n.scrollable -> if (c.contains("Horizontal") || c.contains("ViewPager")) "carousel" else "list"
            n.checkable && n.clickable -> "toggle"
            c.endsWith("Button") -> "button"
            insideList && (n.clickable || n.longClickable) -> "item"
            else -> "button"
        }
    }

    private fun states(n: ScreenNode, kind: String, checked: Boolean): List<String> {
        val s = mutableListOf<String>()
        when (kind) {
            "switch", "toggle" -> s += if (checked) "on" else "off"
            "checkbox" -> s += if (checked) "checked" else "unchecked"
            "radio" -> s += if (checked) "selected" else "not selected"
        }
        if (n.editable) {
            val typed = n.text?.takeIf { it.isNotBlank() && !n.showingHint }
            s += when {
                typed == null -> "empty"
                n.password -> "filled"
                // Start and end, within MAX_LABEL: the end is where typing happens.
                else -> "contains " + Clip.quoted(Clip.headTail(typed, FIELD_HEAD, FIELD_TAIL))
            }
        }
        n.range?.let { s += "at ${it.position}%" }
        appState(n, s)?.let { s += it }
        if (n.editable && n.focused) s += "focused"
        n.error?.takeIf { it.isNotBlank() }?.let { s += "error: " + Clip.quoted(Clip.headTail(it, 50, 0)) }
        n.expansion?.let { s += it }
        if (n.selected && kind != "radio" && "selected" !in s) s += "selected"
        if (n.scrollable) s += scrollState(n, kind)
        if (n.longClickable && n.clickable) s += "long-press"
        if (n.longClickable && !n.clickable) s += "long-press only"
        if (!n.enabled) s += "disabled"
        return s
    }

    /**
     * The app's own state words ("On", "Selected", "Not checked"), when they add something:
     * newer toggles report their state only this way. Left out when it repeats a state
     * already shown, or a slider's value (which the position already says).
     */
    private fun appState(n: ScreenNode, shown: List<String>): String? {
        val words = n.stateDescription?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (n.range != null) return null
        val lower = words.lowercase()
        if (shown.any { it.equals(lower, ignoreCase = true) }) return null
        if (n.checkable && lower in setOf("on", "off", "checked", "not checked", "unchecked", "ticked", "not ticked")) return null
        return Clip.headTail(lower, 30, 0).replace('"', '\'')
    }

    /**
     * Which way a list can move right now, and which items are showing, e.g.
     * "scrollable: down · items 1–8 of 23". Many apps only say "forward" and "backward";
     * those are turned into up/down, or left/right for sideways lists and sliders.
     * When the app reports no direction at all it's just "scrollable", and the
     * before/after check after a scroll covers it.
     */
    private fun scrollState(n: ScreenNode, kind: String): String {
        val sideways = kind == "carousel" || kind == "slider" ||
            (n.collectionColumns > 1 && n.collectionRows in 0..1)
        val a = n.scrollActions
        val directions = buildList {
            if ("up" in a || (!sideways && "backward" in a)) add("up")
            if ("down" in a || (!sideways && "forward" in a)) add("down")
            if ("left" in a || (sideways && "backward" in a)) add("left")
            if ("right" in a || (sideways && "forward" in a)) add("right")
        }
        val parts = mutableListOf<String>()
        if (directions.isNotEmpty()) parts += directions.joinToString(", ")
        itemRange(n, sideways)?.let { parts += it }
        return if (parts.isEmpty()) "scrollable" else "scrollable: " + parts.joinToString(" · ")
    }

    /** "items 1–8 of 23" from the items showing inside a list, when the app numbers them. */
    private fun itemRange(list: ScreenNode, sideways: Boolean): String? {
        val indexes = mutableListOf<Int>()
        fun walk(n: ScreenNode) {
            for (child in n.children) {
                if (!isShown(child)) continue
                val index = if (sideways) child.itemColumn else child.itemRow
                if (index >= 0) indexes += index
                if (!child.scrollable) walk(child) // a list inside the list numbers its own items
            }
        }
        walk(list)
        if (indexes.isEmpty()) return null
        val total = if (sideways) list.collectionColumns else list.collectionRows
        val first = indexes.min() + 1
        val last = indexes.max() + 1
        val range = if (first == last) "item $first" else "items $first–$last"
        return if (total > 0) "$range of $total" else range
    }

    /**
     * Non-blank, single-line, without repeats. A description often repeats the text,
     * like text "Mi Browser" and description "Mi Browser, 1 unread notifications":
     * a part already contained in another part is dropped.
     */
    private fun distinctWords(parts: List<String?>): List<String> {
        val clean = parts.mapNotNull { it?.replace('\n', ' ')?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        return clean.filterIndexed { i, part ->
            clean.withIndex().none { (j, other) -> j != i && other.length > part.length && other.contains(part, ignoreCase = true) }
        }
    }

    private fun clip(s: String): String {
        val flat = s.replace('\n', ' ').trim()
        return if (flat.length > MAX_LABEL) flat.take(MAX_LABEL - 1) + "…" else flat
    }
}
