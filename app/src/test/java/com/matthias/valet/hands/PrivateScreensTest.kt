// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.PrivateScreens.Look
import com.matthias.valet.hands.PrivateScreens.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which screens Valet stops at: the blocked lists, when to check, and the black check on made-up pixels. */
class PrivateScreensTest {

    private val own = "com.matthias.valet"
    private val launcher = "com.google.android.apps.nexuslauncher"
    private val launchers = setOf(launcher)

    private fun window(pkg: String?, kind: WindowKind = WindowKind.App, focused: Boolean = false, layer: Int = 1,
                       id: Int = 7, box: Box = Box(0, 0, 100, 200), pip: Boolean = false) =
        CapturedWindow(title = null, kind = kind, packageName = pkg, box = box, focused = focused, root = null,
            layer = layer, pip = pip, windowId = id)

    // ----- the lists -----

    @Test
    fun `the built-in list has the well-known password managers`() {
        val named = setOf(
            "com.x8bit.bitwarden", "com.onepassword.android", "com.agilebits.onepassword", "com.lastpass.lpandroid",
            "com.dashlane", "proton.android.pass", "com.samsung.android.samsungpass", "keepass2android.keepass2android",
            "keepass2android.keepass2android_nonet", "com.kunzisoft.keepass.free", "com.kunzisoft.keepass.libre",
        )
        assertEquals(named, PrivateScreens.BUILT_IN)
    }

    @Test
    fun `a built-in app is blocked by the built-in list, even when it's on your list too`() {
        assertEquals(Reason.BuiltIn, PrivateScreens.listed("com.x8bit.bitwarden", emptySet()))
        assertEquals(Reason.BuiltIn, PrivateScreens.listed("com.x8bit.bitwarden", setOf("com.x8bit.bitwarden")))
        assertEquals(Reason.YourList, PrivateScreens.listed("com.example.bank", setOf("com.example.bank")))
        assertNull(PrivateScreens.listed("com.google.android.youtube", setOf("com.example.bank")))
    }

    @Test
    fun `the log names each reason`() {
        assertEquals(listOf("secure screen", "built-in list", "your list", "check failed", "banking app"), Reason.values().map { it.label })
    }

    @Test
    fun `Valet, the home screen and System UI are never blocked`() {
        assertTrue(PrivateScreens.neverBlocked(own, own, launchers))
        assertTrue(PrivateScreens.neverBlocked(launcher, own, launchers))
        assertTrue(PrivateScreens.neverBlocked("com.android.systemui", own, launchers))
        assertFalse(PrivateScreens.neverBlocked("com.android.settings", own, launchers))
    }

    @Test
    fun `your list switches an app on and off`() {
        val on = PrivateScreens.toggled(emptySet(), "com.example.bank", true)
        assertEquals(setOf("com.example.bank"), on)
        assertEquals(emptySet<String>(), PrivateScreens.toggled(on, "com.example.bank", false))
    }

    @Test
    fun `a blocked app beside another in a split screen still stops the task`() {
        val windows = listOf(
            window("com.google.android.youtube", focused = true, id = 1),
            window("com.dashlane", id = 2, box = Box(0, 200, 100, 400)),
        )
        assertEquals("com.dashlane" to Reason.BuiltIn, PrivateScreens.blockedOnScreen(windows, null, own, launchers, emptySet()))
    }

    @Test
    fun `a blocked app whose window hides its contents is known by its window event`() {
        val windows = listOf(window(null, focused = true))
        assertEquals("com.example.bank" to Reason.YourList,
            PrivateScreens.blockedOnScreen(windows, "com.example.bank", own, launchers, setOf("com.example.bank")))
    }

    @Test
    fun `nothing is blocked on the home screen or with only ordinary apps`() {
        assertNull(PrivateScreens.blockedOnScreen(listOf(window(launcher, focused = true)), null, own, launchers, setOf(launcher)))
        assertNull(PrivateScreens.blockedOnScreen(listOf(window("com.android.settings", focused = true)), null, own, launchers, emptySet()))
    }

    @Test
    fun `actions that start an app or work the phone run with a private app in front, the rest don't`() {
        val free = listOf(Action.OpenApp("Clock"), Action.Home, Action.OpenQuickSettings, Action.OpenNotifications, Action.Wait,
            Action.Done, Action.Torch(true), Action.SetTimer(60), Action.SetAlarm(7, 0), Action.OpenSettingsPage("wifi"),
            Action.SearchYouTube("cats"), Action.Dial("0800 000 4567"), Action.WhatsAppChat("2348000004567", "hi"))
        free.forEach { assertTrue(it.describe(), PrivateScreens.screenFree(it)) }
        val onScreen = listOf(Action.Back, Action.Tap(3), Action.LongPress(3), Action.Type(2, "x"), Action.Scroll(Direction.Down),
            Action.Swipe(Direction.Left), Action.Submit(), Action.SetValue(4, 50), Action.FindAndTap("Wi-Fi"),
            Action.SendMessage("Mum", "hi"), Action.AskUser("which one?"))
        onScreen.forEach { assertFalse(it.describe(), PrivateScreens.screenFree(it)) }
    }

    // ----- which window, and when to check -----

    @Test
    fun `the front is the focused window, else the topmost app window`() {
        val shade = window("com.android.systemui", kind = WindowKind.System, focused = true, layer = 9, id = 3)
        val app = window("com.android.settings", layer = 2, id = 4)
        val under = window("com.google.android.youtube", layer = 1, id = 5)
        assertEquals(shade, PrivateScreens.frontWindow(listOf(under, app, shade)))
        assertEquals(app, PrivateScreens.frontWindow(listOf(under, app)))
        // A picture-in-picture video floats on top, but isn't what's in front.
        val video = window("com.google.android.youtube", layer = 8, id = 6, pip = true)
        assertEquals(app, PrivateScreens.frontWindow(listOf(app, video)))
        // The status bar is drawn over everything, but never focused: not the front.
        val bar = window("com.android.systemui", kind = WindowKind.System, layer = 10, id = 8)
        assertEquals(app, PrivateScreens.frontWindow(listOf(app, bar)))
    }

    @Test
    fun `an app window with hidden contents takes its app from the window event`() {
        assertEquals(PrivateScreens.Front("com.example.bank", 7), PrivateScreens.frontOf(window(null, focused = true), "com.example.bank"))
        assertNull(PrivateScreens.frontOf(window(null, kind = WindowKind.System, focused = true), "com.example.bank"))
    }

    @Test
    fun `a check is due for a new app or a new window, not for the same window again`() {
        val settings = PrivateScreens.Front("com.android.settings", 4)
        assertTrue(PrivateScreens.needsCheck(null, settings))
        assertFalse(PrivateScreens.needsCheck(settings, PrivateScreens.Front("com.android.settings", 4)))
        assertTrue(PrivateScreens.needsCheck(settings, PrivateScreens.Front("com.android.settings", 9)))
        assertTrue(PrivateScreens.needsCheck(settings, PrivateScreens.Front("com.example.bank", 4)))
    }

    @Test
    fun `the bars, the keyboard and the bubble over the front window are left out of the check`() {
        val app = window("com.example.bank", layer = 2, focused = true)
        val keyboard = window("com.google.android.inputmethod.latin", kind = WindowKind.Keyboard, layer = 5, box = Box(0, 120, 100, 200))
        val behind = window("com.android.settings", layer = 1, id = 2)
        assertEquals(listOf(keyboard.box), PrivateScreens.covers(listOf(behind, app, keyboard), app))
    }

    // ----- the black check, on made-up screenshots -----

    private class Picture(val width: Int, val height: Int, fill: Int) {
        val pixels = IntArray(width * height) { fill }
        fun paint(box: Box, argb: Int) {
            for (y in box.top until box.bottom) for (x in box.left until box.right) pixels[y * width + x] = argb
        }
        fun look(region: Box = Box(0, 0, width, height), covers: List<Box> = emptyList()) =
            PrivateScreens.look(width, height, region, covers) { x, y -> pixels[y * width + x] }
    }

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val darkGrey = 0xFF121212.toInt() // a dark theme's background: not black

    @Test
    fun `a secure window comes back black`() {
        assertEquals(Look.Black, Picture(1080, 2400, black).look())
    }

    @Test
    fun `an ordinary screen is not black`() {
        val p = Picture(1080, 2400, white)
        p.paint(Box(0, 0, 1080, 300), black)
        assertEquals(Look.NotBlack, p.look())
        assertEquals(Look.NotBlack, Picture(1080, 2400, darkGrey).look())
    }

    @Test
    fun `a dark-mode screen on pure black still shows its text`() {
        val p = Picture(1080, 2400, black)
        for (row in 0 until 20) p.paint(Box(40, 200 + row * 100, 900, 240 + row * 100), white) // lines of text
        assertEquals(Look.NotBlack, p.look())
    }

    @Test
    fun `the status bar and the keyboard over a secure window don't hide that it's black`() {
        val p = Picture(1080, 2400, black)
        val bar = Box(0, 0, 1080, 90)
        val keyboard = Box(0, 1500, 1080, 2400)
        p.paint(bar, white)
        p.paint(keyboard, 0xFF303030.toInt())
        // Counted, the keyboard and bar would say "not black"; left out, the window is black.
        assertEquals(Look.NotBlack, p.look())
        assertEquals(Look.Black, p.look(covers = listOf(bar, keyboard)))
    }

    @Test
    fun `only the front window's part of the screen is looked at`() {
        val p = Picture(1080, 2400, white)
        val dialog = Box(100, 800, 980, 1600)
        p.paint(dialog, black)
        assertEquals(Look.Black, p.look(region = dialog))
    }

    @Test
    fun `a window that's all covered, or off the picture, can't be told`() {
        val p = Picture(1080, 2400, black)
        assertEquals(Look.TooLittleShowing, p.look(covers = listOf(Box(0, 0, 1080, 2400))))
        assertEquals(Look.TooLittleShowing, p.look(region = Box(2000, 3000, 2500, 3500)))
    }

    @Test
    fun `a window partly off screen is clipped to the picture`() {
        assertEquals(Look.Black, Picture(1080, 2400, black).look(region = Box(-200, -100, 1300, 2600)))
    }

    @Test
    fun `nearly black pixels count as black, and a little colour is enough to tell`() {
        assertTrue(PrivateScreens.isDark(0xFF0B0B0B.toInt()))
        assertFalse(PrivateScreens.isDark(0xFF0C0000.toInt()))
        assertFalse(PrivateScreens.isDark(darkGrey))
    }

    // ----- when Android refuses -----

    @Test
    fun `a refused screenshot is asked for again, until the check gives up`() {
        assertEquals(PrivateScreens.RETRY_MS, PrivateScreens.retryInMs(0, tooSoon = true))
        assertEquals(PrivateScreens.RETRY_AFTER_ERROR_MS, PrivateScreens.retryInMs(1_000, tooSoon = false))
        assertNull(PrivateScreens.retryInMs(PrivateScreens.GIVE_UP_MS - 100, tooSoon = true))
    }

    // ----- what the person sees -----

    @Test
    fun `the endings' words`() {
        assertEquals("This screen is private, so Saidia stopped here. You can finish it yourself.",
            PrivateScreens.endLine(Reason.SecureScreen, "Banking"))
        assertEquals("Bitwarden is on your blocked list, so Saidia stopped here.", PrivateScreens.endLine(Reason.BuiltIn, "Bitwarden"))
        assertEquals("My Bank is on your blocked list, so Saidia stopped here.", PrivateScreens.endLine(Reason.YourList, "My Bank"))
        for (r in Reason.values()) assertTrue(r.name, PrivateScreens.isEnding(PrivateScreens.endLine(r, "My Bank")))
        assertFalse(PrivateScreens.isEnding("Stopped: you pressed Stop on the phone"))
    }

    @Test
    fun `the Blocked apps screen lists apps by name, with password managers always on`() {
        val apps = mapOf("com.x8bit.bitwarden" to "Bitwarden", "com.example.bank" to "my Bank", own to "Saidia",
            launcher to "Pixel Launcher", "com.android.settings" to "Settings")
        val rows = PrivateScreens.rows(apps, setOf("com.example.bank"), own, launchers)
        assertEquals(listOf("Bitwarden", "my Bank", "Settings"), rows.map { it.name })
        assertEquals(listOf(true, true, false), rows.map { it.blocked })
        assertEquals(listOf(true, false, false), rows.map { it.always })
    }

    @Test
    fun `Settings' start-up home screen doesn't make Settings a home app`() {
        val home = PrivateScreens.homeApps(listOf(
            Triple("com.miui.home", "com.miui.home.launcher.Launcher", 0),
            Triple("com.android.settings", "com.android.settings.FallbackHome", -1000)))
        assertEquals(setOf("com.miui.home"), home)
    }

    @Test
    fun `a black secure window still counts as black with bright system bars on screen`() {
        // 720x1520 like the Samsung A10s: a white status bar (0-57) and nav bar (1436-1520) over a black window.
        val pixel = { _: Int, y: Int -> if (y < 57 || y >= 1436) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val window = Box(0, 0, 720, 1520)
        assertEquals(Look.NotBlack, PrivateScreens.look(720, 1520, window, emptyList(), pixel = pixel))
        assertEquals(Look.Black, PrivateScreens.look(720, 1520, window, emptyList(), bars = Box(0, 57, 0, 84), pixel = pixel))
    }

    @Test
    fun `apps with the same name or a vague one show their package`() {
        val rows = PrivateScreens.rows(mapOf("com.samsung.android.calendar" to "Calendar", "com.google.android.calendar" to "Calendar",
            "com.example.thing" to "app", "com.android.chrome" to "Chrome"), emptySet(), "com.matthias.valet", emptySet())
        assertEquals(mapOf("com.samsung.android.calendar" to "com.samsung.android.calendar", "com.google.android.calendar" to "com.google.android.calendar",
            "com.example.thing" to "com.example.thing", "com.android.chrome" to null), rows.associate { it.pkg to it.detail })
    }

    @Test
    fun `a secure window tinted by the blue light filter counts as hidden when its tree shows something`() {
        val amber = { _: Int, _: Int -> 0xFF251901.toInt() } // (37,25,1): black through a Samsung's blue light filter
        val window = Box(0, 0, 720, 1520)
        assertEquals(Look.Black, PrivateScreens.look(720, 1520, window, emptyList(), drawn = true, pixel = amber))
        // The same flat colour with nothing in the tree (a plain splash) isn't taken as hidden.
        assertEquals(Look.NotBlack, PrivateScreens.look(720, 1520, window, emptyList(), drawn = false, pixel = amber))
    }

    @Test
    fun `a dark app with text drawn isn't flat`() {
        val page = { x: Int, y: Int -> if ((x / 40 + y / 25) % 9 == 0) 0xFFE0E0E0.toInt() else 0xFF121212.toInt() }
        assertEquals(Look.NotBlack, PrivateScreens.look(720, 1520, Box(0, 0, 720, 1520), emptyList(), drawn = true, pixel = page))
    }

    @Test
    fun `a tree shows something only with visible text or a control inside the window`() {
        val box = Box(0, 0, 720, 1520)
        val label = ScreenNode("TextView", text = "Confirm pattern", box = Box(40, 200, 680, 260))
        assertTrue(PrivateScreens.drawsSomething(ScreenNode("FrameLayout", box = box, children = listOf(label)), box))
        assertFalse(PrivateScreens.drawsSomething(ScreenNode("FrameLayout", box = box, children = listOf(label.copy(visible = false))), box))
        assertFalse(PrivateScreens.drawsSomething(ScreenNode("FrameLayout", box = box), box))
    }

    @Test
    fun `a window is private only when it looks black twice`() {
        // YouTube stopped a task as private right as it opened (Xiaomi tablet).
        assertEquals(PrivateScreens.Verdict.LOOK_AGAIN, PrivateScreens.verdict(PrivateScreens.Look.Black, blackBefore = false))
        assertEquals(PrivateScreens.Verdict.PRIVATE, PrivateScreens.verdict(PrivateScreens.Look.Black, blackBefore = true))
        assertEquals(PrivateScreens.Verdict.NOT_PRIVATE, PrivateScreens.verdict(PrivateScreens.Look.NotBlack, blackBefore = true))
        assertEquals(PrivateScreens.Verdict.NOT_PRIVATE, PrivateScreens.verdict(PrivateScreens.Look.NotBlack, blackBefore = false))
        // Too little showing isn't black: as before, the window isn't counted private for it.
        assertEquals(PrivateScreens.Verdict.NOT_PRIVATE, PrivateScreens.verdict(PrivateScreens.Look.TooLittleShowing, blackBefore = false))
    }

    // Private only when the whole screen is black or flat while its
    // tree shows text; a black video box with the rest of the screen drawn doesn't stop a task.
    private val phone = Box(0, 0, 1080, 2400)
    private fun inVideo(y: Int) = y in 300 until 1000 // a player across the top, 29% of the screen
    /** Rows of text every 120 px, as a feed or a page shows. */
    private fun textAt(x: Int, y: Int) = y % 120 in 40 until 70 && x % 300 < 200

    @Test
    fun `a black video player on a light screen isn't private`() {
        val page = { x: Int, y: Int -> when {
            inVideo(y) -> 0xFF000000.toInt()
            textAt(x, y) -> 0xFF202020.toInt()
            else -> 0xFFFFFFFF.toInt()
        } }
        assertEquals(Look.NotBlack, PrivateScreens.look(1080, 2400, phone, emptyList(), drawn = true, pixel = page))
    }

    @Test
    fun `a black video player in a dark app isn't private`() {
        // YouTube's dark theme: a near-black page (15,15,15) with light text, and the player pure black.
        val dark = { x: Int, y: Int -> when {
            inVideo(y) -> 0xFF000000.toInt()
            textAt(x, y) -> 0xFFF1F1F1.toInt()
            else -> 0xFF0F0F0F.toInt()
        } }
        assertEquals(Look.NotBlack, PrivateScreens.look(1080, 2400, phone, emptyList(), drawn = true, pixel = dark))
        // A pure black theme too, so long as the page's text shows.
        val amoled = { x: Int, y: Int -> if (!inVideo(y) && textAt(x, y)) 0xFFF1F1F1.toInt() else 0xFF000000.toInt() }
        assertEquals(Look.NotBlack, PrivateScreens.look(1080, 2400, phone, emptyList(), drawn = true, pixel = amoled))
    }

    @Test
    fun `a secure app, all black, is still private, on both looks`() {
        val hidden = { _: Int, _: Int -> 0xFF000000.toInt() }
        val look = PrivateScreens.look(1080, 2400, phone, emptyList(), drawn = true, pixel = hidden)
        assertEquals(Look.Black, look)
        assertEquals(PrivateScreens.Verdict.LOOK_AGAIN, PrivateScreens.verdict(look, blackBefore = false))
        assertEquals(PrivateScreens.Verdict.PRIVATE, PrivateScreens.verdict(look, blackBefore = true))
        // And all black even when its tree shows nothing: Android drew it black.
        assertEquals(Look.Black, PrivateScreens.look(1080, 2400, phone, emptyList(), drawn = false, pixel = hidden))
    }

    // ----- banking apps ("yes, stop automatically in banking apps") -----

    private val names = mapOf("com.example.mobilebanking" to "My Bank", "com.paypal.android.p2pmobile" to "PayPal",
        "com.google.android.youtube" to "YouTube")
    private fun money(allowed: Set<String> = emptySet()) =
        { pkg: String -> pkg !in allowed && MoneyApps.looksLikeMoney(pkg, names[pkg].orEmpty()) }

    @Test
    fun `a banking app in front stops a task though nobody blocked it`() {
        val windows = listOf(window("com.paypal.android.p2pmobile", focused = true))
        assertEquals("com.paypal.android.p2pmobile" to Reason.MoneyApp,
            PrivateScreens.blockedOnScreen(windows, null, own, launchers, emptySet(), money()))
        assertNull(PrivateScreens.blockedOnScreen(listOf(window("com.google.android.youtube", focused = true)), null, own, launchers, emptySet(), money()))
    }

    @Test
    fun `an allowed banking app doesn't stop a task, and your list still wins over allowed`() {
        val windows = listOf(window("com.example.mobilebanking", focused = true))
        assertNull(PrivateScreens.blockedOnScreen(windows, null, own, launchers, emptySet(), money(setOf("com.example.mobilebanking"))))
        assertEquals("com.example.mobilebanking" to Reason.YourList,
            PrivateScreens.blockedOnScreen(windows, null, own, launchers, setOf("com.example.mobilebanking"), money()))
    }

    @Test
    fun `a banking app beside another in a split screen stops the task`() {
        val windows = listOf(window("com.google.android.youtube", focused = true, layer = 2), window("com.example.mobilebanking", id = 9))
        assertEquals("com.example.mobilebanking" to Reason.MoneyApp,
            PrivateScreens.blockedOnScreen(windows, null, own, launchers, emptySet(), money()))
    }

    @Test
    fun `the banking ending counts as an ending`() {
        assertEquals("That looks like a banking app, so I stopped.", PrivateScreens.endLine(Reason.MoneyApp, "PayPal"))
        assertTrue(PrivateScreens.isEnding("That looks like a banking app, so I stopped."))
    }

    @Test
    fun `opening a banking app is still allowed, reading or acting in it isn't`() {
        assertTrue(PrivateScreens.screenFree(Action.OpenApp("PayPal")))
        assertFalse(PrivateScreens.screenFree(Action.Tap(3)))
    }

    @Test
    fun `Blocked apps shows banking apps switched on unless allowed`() {
        val apps = mapOf("com.example.mobilebanking" to "My Bank", "com.paypal.android.p2pmobile" to "PayPal",
            "com.android.settings" to "Settings", "com.x8bit.bitwarden" to "Bitwarden")
        val rows = PrivateScreens.rows(apps, emptySet(), own, launchers, allowed = setOf("com.paypal.android.p2pmobile"))
        assertEquals(listOf("Bitwarden", "My Bank", "PayPal", "Settings"), rows.map { it.name })
        assertEquals(listOf(false, true, true, false), rows.map { it.money })
        assertEquals(listOf(true, true, false, false), rows.map { it.blocked })
    }
}
