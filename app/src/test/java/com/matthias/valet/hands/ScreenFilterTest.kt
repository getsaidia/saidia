// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the filter on small trees modelled on real dumps from the Xiaomi tablet.
 * Run with:  ./gradlew test
 */
class ScreenFilterTest {

    private val screen = Box(0, 0, 1600, 2560)

    // ----- helpers to build trees quickly -----

    private fun box(l: Int, t: Int, r: Int, b: Int) = Box(l, t, r, b)
    private val anywhere = box(0, 0, 100, 100)

    private fun node(
        className: String = "View",
        text: String? = null,
        description: String? = null,
        box: Box = anywhere,
        clickable: Boolean = false,
        scrollable: Boolean = false,
        editable: Boolean = false,
        checkable: Boolean = false,
        checked: Boolean = false,
        enabled: Boolean = true,
        visible: Boolean = true,
        password: Boolean = false,
        hint: String? = null,
        showingHint: Boolean = false,
        vararg children: ScreenNode,
    ) = ScreenNode(
        className = className, text = text, description = description, hint = hint, showingHint = showingHint,
        box = box, clickable = clickable, scrollable = scrollable, editable = editable, checkable = checkable,
        checked = checked, enabled = enabled, visible = visible, password = password, children = children.toList(),
    )

    private fun app(root: ScreenNode, title: String? = null, box: Box = screen, focused: Boolean = true) =
        CapturedWindow(title, WindowKind.App, "com.android.settings", box, focused, root)

    private fun lines(vararg windows: CapturedWindow) =
        ScreenFilter.build(windows.toList(), screen, ownPackage = "com.matthias.valet").text.lines()

    // ----- tests -----

    @Test
    fun `Valet's own bubble is left out of the screen, so the model can never tap it`() {
        // The bubble over Settings, big enough (an ending with its buttons) to pass the tiny-window rule.
        val settings = node("FrameLayout", box = screen, children = arrayOf(
            node("TextView", text = "Wi-Fi", box = box(0, 900, 1600, 1000), clickable = true),
        ))
        val bubbleBox = box(1000, 900, 1580, 1400)
        val bubble = CapturedWindow("Valet bubble", WindowKind.AccessibilityOverlay, "com.matthias.valet", bubbleBox, false,
            node("ComposeView", box = bubbleBox, children = arrayOf(
                node("TextView", text = "Step 2: tapping \"Wi-Fi\"", box = box(1020, 920, 1560, 980)),
                node("Button", text = "Stop", box = box(1020, 1300, 1200, 1380), clickable = true),
                node("Button", text = "Take over", box = box(1220, 1300, 1560, 1380), clickable = true),
            )), layer = 99)
        val out = lines(app(settings), bubble)
        assertTrue(out.toString(), out.none { "Stop" in it || "Take over" in it || "Step 2" in it })
        // The app element under it is still there, and taps go to its node, not the bubble.
        assertTrue(out.toString(), out.any { it.endsWith("\"Wi-Fi\"") })
    }

    @Test
    fun `another app's overlay of the same kind is still read`() {
        val settings = node("FrameLayout", box = screen, children = arrayOf(node("TextView", text = "Wi-Fi", box = box(0, 900, 1600, 1000))))
        val overlayBox = box(0, 1200, 1600, 1800)
        val other = CapturedWindow("Other helper", WindowKind.AccessibilityOverlay, "com.example.helper", overlayBox, false,
            node("Button", text = "Help me", box = overlayBox, clickable = true), layer = 99)
        assertTrue(lines(app(settings), other).any { it.endsWith("\"Help me\"") })
    }

    @Test
    fun `a row whose words sit in a selected box says selected (Xiaomi's Dark mode card)`() {
        // The Display page: a tappable row holding the Light mode card (tappable) and the chosen
        // Dark mode card (selected, not tappable), each a wordless box around its words.
        val dark = node("LinearLayout", children = arrayOf(node("TextView", text = "Dark mode"))).copy(selected = true)
        val tree = node("ViewGroup", clickable = true, children = arrayOf(
            node("LinearLayout", children = arrayOf(
                node("LinearLayout", clickable = true, children = arrayOf(node("TextView", text = "Light mode"))),
                dark,
            )),
        ))
        val out = lines(app(tree))
        assertTrue(out.toString(), out.any { it.endsWith("\"Dark mode\" (selected)") })
        assertTrue(out.toString(), out.any { it.endsWith("\"Light mode\"") })
    }

    @Test
    fun `the app is named as on the home screen, else by its package`() {
        val tree = node("TextView", text = "Wi-Fi")
        val names = mapOf("com.android.settings" to "Settings")
        val named = ScreenFilter.build(listOf(app(tree)), screen, appName = { names[it] }).text.lines()
        assertEquals("App: Settings", named.first())
        val unnamed = ScreenFilter.build(listOf(app(tree)), screen, appName = { null }).text.lines()
        assertEquals("App: com.android.settings", unnamed.first())
    }

    @Test
    fun `empty wrapper boxes are dropped`() {
        val tree = node("FrameLayout", children = arrayOf(
            node("LinearLayout", children = arrayOf(
                node("FrameLayout", children = arrayOf(node("TextView", text = "Wi-Fi"))),
            )),
        ))
        assertEquals(listOf("App: com.android.settings", "[1] text \"Wi-Fi\""), lines(app(tree)))
    }

    @Test
    fun `a switch inside a switch row is one line with its state`() {
        // From the Wi-Fi page: a clickable Switch row holding a title and a second clickable Switch.
        val row = node("Switch", description = "Wi-Fi", clickable = true, checkable = true, checked = true, children = arrayOf(
            node("View", box = box(793, 188, 793, 188), visible = false),
            node("TextView", text = "Wi-Fi"),
            node("LinearLayout", children = arrayOf(node("Switch", clickable = true, checkable = true, checked = true))),
        ))
        assertEquals("[1] switch \"Wi-Fi\" (on)", lines(app(row)).last())
    }

    @Test
    fun `a clickable row takes the kind and state of the switch inside it`() {
        // From the battery page: a clickable ViewGroup row with title, summary and a described Switch.
        val row = node("ViewGroup", clickable = true, children = arrayOf(
            node("TextView", text = "Allow background usage"),
            node("TextView", text = "Enable for real-time updates, disable to save battery"),
            node("Switch", description = "Allow background usage", clickable = true, checkable = true, checked = false),
        ))
        assertEquals(
            "[1] switch \"Allow background usage, Enable for real-time updates, disable to save battery\" (off)",
            lines(app(row)).last(),
        )
    }

    @Test
    fun `a details arrow inside a row keeps its own number`() {
        // From the Wi-Fi page: the connected-network row and its separate "details" button.
        val row = node("LinearLayout", description = "Corner Cafe 2.4GHz,Connected,Wi-Fi three bars.,Secure network", clickable = true, children = arrayOf(
            node("ImageView", description = "Wi-Fi two bars."),
            node("CheckedTextView", text = "Corner Cafe 2.4GHz", checkable = true, checked = false),
            node("TextView", text = "Tap to share password"),
            node("ImageView", description = "Corner Cafe 2.4GHz network details", clickable = true),
        ))
        val out = lines(app(row))
        // The row's own description wins over the icon's, and the CheckedTextView doesn't turn it into a toggle.
        assertEquals("[1] button \"Corner Cafe 2.4GHz,Connected,Wi-Fi three bars.,Secure network\"", out[1])
        assertEquals("[2] button \"Corner Cafe 2.4GHz network details\"", out[2])
        assertEquals(3, out.size)
    }

    @Test
    fun `a clickable box is labelled with the text inside it`() {
        // From Valet's own Setup screen (Compose): a clickable View holding the text and an empty Button.
        val button = node("View", clickable = true, children = arrayOf(
            node("TextView", text = "I understand, continue"),
            node("Button"),
        ))
        assertEquals("[1] button \"I understand, continue\"", lines(app(button)).last())
    }

    @Test
    fun `list items are numbered one by one and the list is not labelled with all of them`() {
        val list = node("RecyclerView", scrollable = true, children = arrayOf(
            node("LinearLayout", clickable = true, children = arrayOf(node("TextView", text = "Gift"))),
            node("LinearLayout", clickable = true, children = arrayOf(node("TextView", text = "Mum"))),
        ))
        assertEquals(
            listOf("[1] list (scrollable)", "[2] item \"Gift\"", "[3] item \"Mum\""),
            lines(app(list)).drop(1),
        )
    }

    private fun item(text: String, row: Int) = ScreenNode(
        className = "LinearLayout", box = anywhere, clickable = true, itemRow = row,
        children = listOf(node("TextView", text = text)),
    )

    @Test
    fun `a list says which way it can scroll and which items are showing`() {
        val list = ScreenNode(
            className = "RecyclerView", box = anywhere, scrollable = true,
            scrollActions = setOf("forward"), collectionRows = 23, collectionColumns = 1,
            children = (0..7).map { item("Chat ${it + 1}", it) },
        )
        assertEquals("[1] list (scrollable: down · items 1–8 of 23)", lines(app(list))[1])
    }

    @Test
    fun `a list in the middle can scroll both ways`() {
        val list = ScreenNode(
            className = "RecyclerView", box = anywhere, scrollable = true,
            scrollActions = setOf("forward", "backward", "down", "up"), collectionRows = 40,
            children = (4..11).map { item("Row $it", it) },
        )
        assertEquals("[1] list (scrollable: up, down · items 5–12 of 40)", lines(app(list))[1])
    }

    @Test
    fun `a sideways list scrolls left and right`() {
        val pager = ScreenNode(
            className = "HorizontalScrollView", box = anywhere, scrollable = true,
            scrollActions = setOf("backward", "forward"),
        )
        assertEquals("[1] carousel (scrollable: left, right)", lines(app(pager))[1])
    }

    @Test
    fun `offscreen, hidden and zero-size nodes are dropped`() {
        val tree = node("FrameLayout", children = arrayOf(
            node("TextView", text = "Visible"),
            node("TextView", text = "Hidden", visible = false),
            node("TextView", text = "Zero size", box = box(0, 2560, 0, 2560)),
        ))
        assertEquals(listOf("[1] text \"Visible\""), lines(app(tree)).drop(1))
    }

    @Test
    fun `a text field shows its hint as the label and whether it is empty`() {
        val field = node("EditText", text = "Search settings", editable = true, clickable = true, showingHint = true, hint = "Search settings")
        assertEquals("[1] text field \"Search settings\" (empty)", lines(app(field)).last())
    }

    @Test
    fun `a text field shows what has been typed`() {
        val field = node("EditText", text = "Gift", editable = true, clickable = true, hint = "Search")
        assertEquals("[1] text field \"Search\" (contains \"Gift\")", lines(app(field)).last())
    }

    // ----- details newer apps report -----

    @Test
    fun `a plain view with a value is a slider showing how far along it is`() {
        // The Pixel's brightness slider: a Compose View with a range, labelled by its description.
        val slider = node("View", description = "Display brightness").copy(range = Range(12f, 0f, 255f))
        assertEquals("[1] slider \"Display brightness\" (at 4%)", lines(app(slider)).last())
        val percent = node("SeekBar", description = "Volume").copy(range = Range(40f, 0f, 100f, percent = true))
        assertEquals("[1] slider \"Volume\" (at 40%)", lines(app(percent)).last())
    }

    @Test
    fun `a progress bar isn't called a slider`() {
        val bar = node("ProgressBar", description = "Downloading").copy(range = Range(3f, 0f, 10f))
        assertEquals("[1] progress bar \"Downloading\" (at 30%)", lines(app(bar)).last())
    }

    @Test
    fun `a toggle that only says its state in words shows it`() {
        // Compose and Material 3: no checkable flag, just "On" as the state description.
        val toggle = node("View", text = "Dark theme", clickable = true).copy(stateDescription = "On")
        assertEquals("[1] button \"Dark theme\" (on)", lines(app(toggle)).last())
    }

    @Test
    fun `state words that repeat the on-off state aren't shown twice`() {
        val sw = node("Switch", text = "Wi-Fi", clickable = true, checkable = true, checked = true).copy(stateDescription = "On")
        assertEquals("[1] switch \"Wi-Fi\" (on)", lines(app(sw)).last())
    }

    @Test
    fun `the field with the keyboard says so, and errors show`() {
        val to = node("EditText", editable = true, clickable = true, hint = "To").copy(focused = true)
        assertEquals("[1] text field \"To\" (empty, focused)", lines(app(to)).last())
        val email = node("EditText", text = "bob@", editable = true, clickable = true, hint = "Email").copy(error = "Invalid email")
        assertEquals("[1] text field \"Email\" (contains \"bob@\", error: \"Invalid email\")", lines(app(email)).last())
    }

    @Test
    fun `something that opens says whether it's open, and headings are headings`() {
        val section = node("View", text = "Advanced", clickable = true).copy(expansion = "collapsed")
        assertEquals("[1] button \"Advanced\" (collapsed)", lines(app(section)).last())
        val heading = node("TextView", text = "Network").copy(heading = true)
        assertEquals("[1] heading \"Network\"", lines(app(heading)).last())
    }

    @Test
    fun `a long text field shows its start and its end`() {
        // The end is where the next words go, so it matters more than the middle.
        val message = "Hi Gift, " + "blah ".repeat(40) + "see you at six"
        val line = lines(app(node("EditText", text = message, editable = true, clickable = true, hint = "Message"))).last()
        assertTrue(line, line.contains("(contains \"Hi Gift, blah"))
        assertTrue(line, line.endsWith("see you at six\")"))
        assertTrue(line, line.contains("…"))
    }

    @Test
    fun `a password field never shows its content`() {
        val field = node("EditText", text = "hunter2", editable = true, clickable = true, password = true, hint = "Password")
        val line = lines(app(field)).last()
        assertEquals("[1] password field \"Password\" (filled)", line)
        assertFalse(line.contains("hunter2"))
    }

    @Test
    fun `text repeated inside the description is not listed twice`() {
        // From the launcher: an app icon whose description repeats its name.
        val icon = node("TextView", text = "Mi Browser", description = "Mi Browser, 1 unread notifications", clickable = true)
        assertEquals("[1] button \"Mi Browser, 1 unread notifications\"", lines(app(icon)).last())
    }

    @Test
    fun `a row half scrolled off is labelled with its hidden text`() {
        val row = node("LinearLayout", clickable = true, children = arrayOf(node("TextView", text = "Lock screen", visible = false)))
        assertEquals("[1] button \"Lock screen\"", lines(app(row)).last())
    }

    @Test
    fun `an icon button with no words is labelled with its id`() {
        val icon = ScreenNode(className = "ImageView", viewId = "settings_search", box = anywhere, clickable = true)
        assertEquals("[1] button \"id: settings search\"", lines(app(icon)).last())
    }

    @Test
    fun `a panel's wordless backdrop isn't listed as a button`() {
        val scrim = ScreenNode(className = "View", viewId = "scrim_behind", box = anywhere, clickable = true)
        val tile = node("Switch", description = "Bluetooth", clickable = true, checkable = true)
        assertEquals(listOf("[1] switch \"Bluetooth\" (off)"), lines(app(node("FrameLayout", children = arrayOf(scrim, tile)))).drop(1))
    }

    @Test
    fun `disabled elements say so`() {
        val radio = node("View", clickable = true, enabled = false, children = arrayOf(node("TextView", text = "On-device · soon")))
        assertEquals("[1] button \"On-device · soon\" (disabled)", lines(app(radio)).last())
    }

    @Test
    fun `two panes are labelled and numbered in reading order`() {
        val left = app(node("TextView", text = "Display & brightness"), title = "Settings", box = box(0, 0, 720, 2560), focused = false)
        val right = app(node("Switch", description = "Wi-Fi", clickable = true, checkable = true, checked = true), title = "Wi-Fi", box = box(720, 0, 1600, 2560))
        assertEquals(
            listOf(
                "App: com.android.settings",
                "Window \"Settings\" (left pane)",
                "[1] text \"Display & brightness\"",
                "Window \"Wi-Fi\" (right pane, focused)",
                "[2] switch \"Wi-Fi\" (on)",
            ),
            lines(right, left), // given out of order on purpose
        )
    }

    @Test
    fun `a pane from another app is named after the app you opened (Xiaomi Settings' Storage page)`() {
        val left = app(node("TextView", text = "About tablet"), title = "Settings", box = box(0, 0, 720, 2560), focused = false)
        val right = CapturedWindow("Storage space", WindowKind.App, "com.miui.securitycenter", box(720, 0, 1600, 2560), true,
            node("TextView", text = "Storage"))
        val names = mapOf("com.android.settings" to "Settings", "com.miui.securitycenter" to "Security")
        val out = ScreenFilter.build(listOf(left, right), screen, appName = { names[it] }).text.lines()
        assertEquals("App: Settings (right pane from Security)", out.first())
        // The same app in both panes stays plain.
        val sameApp = app(node("TextView", text = "Wi-Fi"), title = "Wi-Fi", box = box(720, 0, 1600, 2560))
        assertEquals("App: Settings", ScreenFilter.build(listOf(left, sameApp), screen, appName = { names[it] }).text.lines().first())
    }

    @Test
    fun `status bar and tiny system windows are dropped, the keyboard is one line`() {
        val statusBar = CapturedWindow(null, WindowKind.System, "com.android.systemui", box(0, 0, 1600, 60), false, node("TextView", text = "12:49"))
        val tiny = CapturedWindow(null, WindowKind.App, "com.android.systemui", box(780, 26, 820, 34), false, node(description = "Window control bar"))
        val keyboard = CapturedWindow(null, WindowKind.Keyboard, "com.google.android.inputmethod.latin", box(0, 1800, 1600, 2560), false, node("Button", text = "q", clickable = true))
        val out = lines(statusBar, app(node("TextView", text = "Wi-Fi")), tiny, keyboard)
        assertEquals(listOf("App: com.android.settings", "[1] text \"Wi-Fi\"", "Keyboard is open"), out)
    }

    @Test
    fun `a quote inside a label doesn't end the label early`() {
        val out = lines(app(node("TextView", text = "Matthias: He said \"see you\"")))
        assertEquals("[1] text \"Matthias: He said “see you”\"", out.last())
    }

    // ----- windows in front of others -----

    @Test
    fun `elements under the keyboard aren't listed`() {
        // A tap there would land on a key.
        val tree = node(children = arrayOf(
            node("TextView", text = "Subject", box = box(0, 200, 1600, 300)),
            node("Button", text = "Send", clickable = true, box = box(1400, 2300, 1600, 2400)),
        ))
        val keyboard = CapturedWindow(null, WindowKind.Keyboard, "com.google.android.inputmethod.latin", box(0, 1800, 1600, 2560), false, node("Button", text = "q", clickable = true), layer = 5)
        assertEquals(listOf("App: com.android.settings", "[1] text \"Subject\"", "Keyboard is open"), lines(app(tree).copy(layer = 1), keyboard))
    }

    @Test
    fun `an app under the control centre isn't listed`() {
        // Seen on the tablet: the video behind the Control Centre showed its seek bar.
        val video = app(node("SeekBar", description = "3 minutes of 38", box = box(0, 900, 1600, 960)).copy(range = Range(3f, 0f, 38f))).copy(focused = false, layer = 1)
        val panel = CapturedWindow(null, WindowKind.System, "com.android.systemui", screen, true, node("Button", text = "Torch", clickable = true, box = box(100, 100, 300, 300)), layer = 9)
        assertEquals(listOf("Panel: system (notifications, quick settings or lock screen)", "[1] button \"Torch\""), lines(video, panel))
    }

    @Test
    fun `what's behind a dialog is named but not numbered`() {
        val behind = app(node("Button", text = "Delete chat", clickable = true, box = box(100, 100, 600, 200)), title = "Chats").copy(focused = false, layer = 1)
        val dialog = app(node("Button", text = "Cancel", clickable = true, box = box(500, 1300, 800, 1400)), title = "Delete?", box = box(300, 1000, 1300, 1500)).copy(layer = 2)
        assertEquals(
            listOf(
                "App: com.android.settings",
                "Window \"Chats\" (behind the dialog: close the dialog first)",
                "Window \"Delete?\" (popup, focused)",
                "[1] button \"Cancel\"",
            ),
            lines(behind, dialog),
        )
    }

    @Test
    fun `a tall window in the middle is a dialog, not a pane, and pip is a floating video`() {
        val dialog = app(node("TextView", text = "Choose an account"), title = "Accounts", box = box(300, 400, 1300, 2200)).copy(layer = 2)
        val pip = app(node("TextView", text = "Video"), title = "Player", box = box(1100, 1900, 1580, 2200), focused = false).copy(pip = true, layer = 3)
        val out = lines(app(node("TextView", text = "Home"), focused = false).copy(layer = 1), dialog, pip)
        assertTrue(out.toString(), "Window \"Accounts\" (dialog, focused)" in out)
        assertTrue(out.toString(), "Window \"Player\" (floating video)" in out)
    }

    @Test
    fun `a window that was cut off says so`() {
        val out = lines(app(node("TextView", text = "Feed")).copy(cutOff = true))
        assertEquals("(not all of this window was read: too many elements)", out.last())
    }

    @Test
    fun `the notification shade or quick settings is named as a system panel`() {
        val shade = CapturedWindow(null, WindowKind.System, "com.android.systemui", screen, true, node("Button", text = "Control centre", clickable = true))
        assertEquals(
            listOf("Panel: system (notifications, quick settings or lock screen)", "[1] button \"Control centre\""),
            lines(shade),
        )
    }

    @Test
    fun `a wordless tile around one labelled switch is one line`() {
        // From Xiaomi's Control Centre: a clickable, long-clickable box holding a long-press-only switch.
        val tile = ScreenNode(
            className = "FrameLayout", viewId = "qs_tile", box = box(2328, 1124, 2503, 1299), clickable = true, longClickable = true,
            children = listOf(node("FrameLayout", box = box(2346, 1138, 2485, 1277), children = arrayOf(
                // Not marked clickable, but offers a click action: seen on the tablet.
                ScreenNode(className = "Switch", description = "Torch", box = box(2346, 1138, 2485, 1277), clickable = true, markedClickable = false, longClickable = true, checked = false),
            ))),
        )
        assertEquals(listOf("[1] switch \"Torch\" (off, long-press)"), lines(app(tile)).drop(1))
    }

    @Test
    fun `a card with a small button inside stays two lines`() {
        // Merging would label the card "Delete", and tapping it would open the card instead.
        val card = ScreenNode(
            className = "FrameLayout", box = box(0, 0, 800, 400), clickable = true,
            children = listOf(ScreenNode(className = "ImageButton", description = "Delete", box = box(700, 20, 780, 100), clickable = true)),
        )
        val out = lines(app(card)).drop(1)
        assertEquals(2, out.size)
        assertEquals("[2] button \"Delete\"", out[1])
    }

    @Test
    fun `a big tappable child is not merged either`() {
        val box = ScreenNode(
            className = "FrameLayout", box = box(0, 0, 200, 200), clickable = true,
            children = listOf(ScreenNode(className = "Button", text = "Open", box = box(0, 0, 200, 200), clickable = true)),
        )
        assertEquals(2, lines(app(box)).drop(1).size)
    }

    @Test
    fun `numbers map back to elements for actions`() {
        val tree = node("FrameLayout", children = arrayOf(
            node("Button", text = "Open", clickable = true, box = box(90, 547, 562, 733)),
            node("Button", text = "Force stop", clickable = true, box = box(1038, 547, 1510, 733)),
        ))
        val result = ScreenFilter.build(listOf(app(tree)), screen)
        assertEquals("Force stop", result.element(2)?.label)
        assertEquals(box(1038, 547, 1510, 733), result.element(2)?.box)
        assertTrue(result.element(3) == null)
    }
}
