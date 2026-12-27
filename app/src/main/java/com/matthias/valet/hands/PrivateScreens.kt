// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * Screens Valet neither reads nor acts in. A task stops before such a
 * screen's text goes to the brain or the tools' link, and before any action in it:
 *
 * - Apps on a blocked list: a short built-in list of password managers, and the person's own
 *   list (Settings > Blocked apps). Checked by package, on every Android version; on Android
 *   8 to 10 it's the only protection, since a screenshot can't be taken there.
 * - On Android 11 and later, a window that forbids screenshots. Its app's developer sets
 *   FLAG_SECURE on the window, and Android draws that window black in any screenshot. So when a
 *   new app or window comes to the front during a task, Valet takes one test screenshot and
 *   looks whether the window's part of it is nearly all black ([look]).
 *
 * a screen is private only when the whole of it is black, or one
 * flat colour while its tree shows text. A black part, such as a video player with the rest of the
 * screen drawn, doesn't stop a task: [look] needs 99.5% of the window to be black or flat. A
 * window that looks hidden is looked at again before it counts ([CONFIRM_MS]).
 *
 * A private screen isn't the end of a task by itself: only what would read or act in it stops.
 * Actions that don't touch the screen ([screenFree]) still run, so "turn on the flashlight" or
 * "what's my battery" works with a password manager in front.
 *
 * Valet itself, the home screen and System UI (the shade, Quick Settings) are never blocked.
 * This is the plain logic; the service runs it (ValetAccessibilityService.whenAllowed).
 */
object PrivateScreens {

    /** Why a screen counts as private, in the words the run log uses. */
    enum class Reason(val label: String) {
        SecureScreen("secure screen"),
        BuiltIn("built-in list"),
        YourList("your list"),
        /** Android kept refusing the test screenshot: Valet can't tell, so it doesn't go on. */
        NoAnswer("check failed"),
        /**
         * Its name or package looks like banking or payments ([MoneyApps]), and the person hasn't
         * allowed it: a task stops in it, blocked or not ("yes, stop automatically in banking apps"). Opening one is
         * still fine; reading or acting in it isn't.
         */
        MoneyApp("banking app"),
    }

    /**
     * Password managers, blocked on every phone whatever the person's list says.
     * Some have two packages: an old and a new app, or a version without internet.
     */
    val BUILT_IN: Set<String> = setOf(
        "com.x8bit.bitwarden",                 // Bitwarden
        "com.onepassword.android",             // 1Password
        "com.agilebits.onepassword",           // 1Password (older app)
        "com.lastpass.lpandroid",              // LastPass
        "com.dashlane",                        // Dashlane
        "proton.android.pass",                 // Proton Pass
        "com.samsung.android.samsungpass",     // Samsung Pass
        "keepass2android.keepass2android",     // KeePass2Android
        "keepass2android.keepass2android_nonet",
        "com.kunzisoft.keepass.free",          // KeePassDX
        "com.kunzisoft.keepass.libre",
    )

    const val SYSTEM_UI = "com.android.systemui"

    /**
     * The real home screen apps among Android's HOME activities. Settings has one too
     * (FallbackHome, priority -1000, shown only while the phone starts up): counted as a home
     * screen, all of Settings went unchecked, and its secure Confirm pattern screen was read
     * and sent (Samsung A10s).
     */
    fun homeApps(activities: List<Triple<String, String, Int>>): Set<String> =
        activities.filter { (_, name, priority) -> priority > -1000 && !name.endsWith(".FallbackHome") }
            .map { it.first }.toSet()

    /** Valet itself, the home screen and System UI: never blocked, never checked. */
    fun neverBlocked(pkg: String, ownPackage: String, launchers: Set<String>): Boolean =
        pkg == ownPackage || pkg == SYSTEM_UI || pkg in launchers

    /**
     * Which list blocks [pkg], or null. The built-in list wins, so its apps always say so; then the
     * person's list; then a banking app ([money]: [MoneyApps] by its name, and not allowed).
     */
    fun listed(pkg: String, yourList: Set<String>, money: (String) -> Boolean = { false }): Reason? = when {
        pkg in BUILT_IN -> Reason.BuiltIn
        pkg in yourList -> Reason.YourList
        money(pkg) -> Reason.MoneyApp
        else -> null
    }

    /** The person's list with [pkg] switched [on] or off. */
    fun toggled(yourList: Set<String>, pkg: String, on: Boolean): Set<String> = if (on) yourList + pkg else yourList - pkg

    /**
     * Whether [action] runs without reading or touching the screen in front: it starts an app or
     * a system page, or works the phone itself. Such actions still run while a private app is in
     * front. Back isn't one: it goes to the app in front. Taps, typing,
     * scrolls, find_and_tap and send_message all work on the screen.
     */
    fun screenFree(action: Action): Boolean = Commands.traits(action).screenFree

    // ----- which window is in front -----

    /** The window in front, as far as the check goes: its app, and Android's id for the window. */
    data class Front(val pkg: String, val windowId: Int)

    /**
     * The window in front: the focused one (an app, or a system panel such as the shade), else
     * the topmost app window. A picture-in-picture video floats over everything but isn't it.
     */
    fun frontWindow(windows: List<CapturedWindow>): CapturedWindow? =
        windows.firstOrNull { it.focused && (it.kind == WindowKind.App || it.kind == WindowKind.System) }
            ?: windows.filter { it.kind == WindowKind.App && !it.pip }.maxByOrNull { it.layer }

    /**
     * [window] as a [Front]. An app window whose contents Android hides from Valet has no
     * package: then the app named by its last window event ([fallbackPackage]) is used.
     */
    fun frontOf(window: CapturedWindow, fallbackPackage: String?): Front? {
        val pkg = window.packageName ?: fallbackPackage?.takeIf { window.kind == WindowKind.App } ?: return null
        return Front(pkg, window.windowId)
    }

    /**
     * Whether the front needs a check: its app changed, or another window of it came to the
     * front, since the last window found not private ([checked]). Not every step: one check per new app or window.
     */
    fun needsCheck(checked: Front?, now: Front): Boolean = checked != now

    /**
     * A blocked app with a window on screen: its package and which list. Every app window
     * counts, not only the front one, so a split screen can't show a password manager beside
     * the app Valet works in.
     */
    fun blockedOnScreen(windows: List<CapturedWindow>, fallbackPackage: String?, ownPackage: String,
                        launchers: Set<String>, yourList: Set<String>, money: (String) -> Boolean = { false }): Pair<String, Reason>? {
        val front = frontWindow(windows)?.let { frontOf(it, fallbackPackage) }?.pkg
        val apps = windows.filter { it.kind == WindowKind.App }.mapNotNull { it.packageName } + listOfNotNull(front)
        for (pkg in apps.distinct()) {
            if (neverBlocked(pkg, ownPackage, launchers)) continue
            listed(pkg, yourList, money)?.let { return pkg to it }
        }
        return null
    }

    /**
     * The parts of the screen drawn over [window]: the status and navigation bars, the keyboard,
     * Valet's own bubble. They aren't secure, so they show even over a secure window, and are
     * left out of the black check.
     */
    fun covers(windows: List<CapturedWindow>, window: CapturedWindow): List<Box> =
        windows.filter { it !== window && it.layer > window.layer }.map { it.box }

    // ----- the black check -----

    enum class Look {
        /** The window's part of the screenshot is nearly all black: Android hid a secure window. */
        Black,
        NotBlack,
        /** Too little of the window shows to tell (something covers it): the check can't say. */
        TooLittleShowing,
    }

    /** Points across each side of the window: 64 x 64, about 4,000 pixels, a few milliseconds. */
    const val GRID = 64
    /** Fewer visible points than this and the check can't tell. */
    const val MIN_SEEN = 400
    /** The share of dark points that means black: the same as ScreenCapture.mostlyBlack. */
    const val BLACK_SHARE = 0.995

    /** A pixel too dark to be anything drawn: Android fills a hidden window with black. */
    fun isDark(argb: Int): Boolean {
        val r = (argb shr 16) and 0xff
        val g = (argb shr 8) and 0xff
        val b = argb and 0xff
        return r < 12 && g < 12 && b < 12
    }

    /**
     * Whether [region] (the front window's box) of a [width] x [height] screenshot is nearly
     * all black, leaving out what [covers] it. [pixel] reads one pixel as ARGB. Only a grid of
     * points is read: no copy is shrunk, encoded or kept. A dark-mode screen still has text and
     * icons in it, which are far more than the half a percent allowed.
     */
    /**
     * [region] without the status bar, the navigation bar and a camera cutout ([bars]: their
     * sizes at the left, top, right and bottom). Android never blacks those out, so on a
     * full-screen secure window they made the screenshot look not black: the Samsung A10s's
     * Confirm pattern screen passed as not private.
     */
    fun inside(region: Box, bars: Box, width: Int, height: Int): Box =
        Box(maxOf(region.left, bars.left), maxOf(region.top, bars.top),
            minOf(region.right, width - bars.right), minOf(region.bottom, height - bars.bottom))

    /** How close a sample's brightness must be to the window's usual one to count as the same flat colour. */
    const val FLAT_BAND = 3

    /** Brightness 0-255 from an ARGB pixel. */
    fun luma(argb: Int): Int = (((argb shr 16) and 0xff) * 299 + ((argb shr 8) and 0xff) * 587 + (argb and 0xff) * 114) / 1000

    /**
     * Whether [root] shows anything inside [box]: visible text, a description, or a control.
     * A window drawn as one flat colour while its tree has such things in it is hidden from
     * screenshots, whatever the colour.
     */
    fun drawsSomething(root: ScreenNode?, box: Box): Boolean {
        if (root == null) return false
        fun walk(n: ScreenNode): Boolean {
            if (!n.visible) return false
            val inBox = n.box.right > box.left && n.box.left < box.right && n.box.bottom > box.top && n.box.top < box.bottom &&
                n.box.right > n.box.left && n.box.bottom > n.box.top
            if (inBox && (!n.text.isNullOrBlank() || !n.description.isNullOrBlank() || n.clickable || n.editable)) return true
            return n.children.any { walk(it) }
        }
        return walk(root)
    }

    /**
     * [drawn]: the window's tree shows text or controls ([drawsSomething]). A secure window comes
     * back as one flat colour, black, or tinted by the blue light filter or night light: on a
     * Samsung A10s with its filter on, Confirm pattern was all (37,25,1), not black.
     * So flat counts as hidden when the tree shows something there; plain black
     * counts as hidden on its own, as before.
     */
    fun look(width: Int, height: Int, region: Box, covers: List<Box>, grid: Int = GRID, bars: Box = Box(0, 0, 0, 0),
             drawn: Boolean = false, pixel: (x: Int, y: Int) -> Int): Look {
        val within = inside(region, bars, width, height)
        val left = within.left.coerceIn(0, width)
        val right = within.right.coerceIn(0, width)
        val top = within.top.coerceIn(0, height)
        val bottom = within.bottom.coerceIn(0, height)
        if (right <= left || bottom <= top) return Look.TooLittleShowing
        var seen = 0
        var dark = 0
        val lumas = IntArray(256)
        for (row in 0 until grid) {
            // The middle of each grid cell, so the window's edges aren't what's sampled.
            val y = top + ((bottom - top).toLong() * (2 * row + 1) / (2 * grid)).toInt()
            for (col in 0 until grid) {
                val x = left + ((right - left).toLong() * (2 * col + 1) / (2 * grid)).toInt()
                if (covers.any { it.contains(x, y) }) continue
                seen++
                val p = pixel(x, y)
                if (isDark(p)) dark++
                lumas[luma(p)]++
            }
        }
        val minSeen = minOf(MIN_SEEN, grid * grid / 10)
        if (seen < minSeen) return Look.TooLittleShowing
        if (dark >= seen * BLACK_SHARE) return Look.Black
        if (!drawn) return Look.NotBlack
        val usual = lumas.indices.maxByOrNull { lumas[it] } ?: return Look.NotBlack
        val near = (maxOf(0, usual - FLAT_BAND)..minOf(255, usual + FLAT_BAND)).sumOf { lumas[it] }
        return if (near >= seen * BLACK_SHARE) Look.Black else Look.NotBlack
    }

    // ----- when Android refuses the screenshot -----

    /** Android allows a screenshot only so often (ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT): wait this long and ask again. */
    const val RETRY_MS = 400L
    /** After an error other than "too soon": a moment's wait, then again. */
    const val RETRY_AFTER_ERROR_MS = 600L
    /** The check gives up after this long without an answer, and the task stops. */
    const val GIVE_UP_MS = 10_000L
    /** A test screenshot that hasn't answered in this long counts as refused. */
    const val SHOT_TIMEOUT_MS = 3_000L

    /**
     * A black look is checked once more this much later; only black twice is private. An app
     * just opened can still show its flat launch screen while its tree already has text: YouTube
     * stopped a task at step 1 as private, right as it opened (Xiaomi tablet). A
     * secure window stays black; until the second look answers, nothing is read or done.
     */
    const val CONFIRM_MS = 800L

    /** A black look older than this doesn't count as the first of two. */
    const val CONFIRM_WITHIN_MS = 5_000L

    /** What a [look] decides, given whether the window looked black before ([blackBefore]). */
    enum class Verdict { PRIVATE, LOOK_AGAIN, NOT_PRIVATE }

    fun verdict(look: Look, blackBefore: Boolean): Verdict = when {
        look != Look.Black -> Verdict.NOT_PRIVATE
        blackBefore -> Verdict.PRIVATE
        else -> Verdict.LOOK_AGAIN
    }

    /**
     * How long to wait before asking Android again, [elapsedMs] into the check; null: give up.
     * The check is never skipped: until it answers, the screen's text
     * isn't sent and nothing is done in it.
     */
    fun retryInMs(elapsedMs: Long, tooSoon: Boolean): Long? {
        val wait = if (tooSoon) RETRY_MS else RETRY_AFTER_ERROR_MS
        return if (elapsedMs + wait >= GIVE_UP_MS) null else wait
    }

    // ----- what the person sees and hears -----

    /** The words every ending here shares, so the bubble shows the line as it is. */
    private const val STOPPED_HERE = "stopped here."

    const val SECURE_LINE = "This screen is private, so Saidia stopped here. You can finish it yourself."

    /** The task's last line when it stops for [reason]; [app] is the app's name. */
    fun endLine(reason: Reason, app: String): String = when (reason) {
        Reason.SecureScreen -> SECURE_LINE
        Reason.BuiltIn, Reason.YourList -> "$app is on your blocked list, so Saidia stopped here."
        Reason.NoAnswer -> "Saidia couldn't check whether this screen is private, so it stopped here. You can finish it yourself."
        Reason.MoneyApp -> MONEY_LINE
    }

    /** Draft. */
    const val MONEY_LINE = "That looks like a banking app, so I stopped."

    /** Whether [message] is one of [endLine]'s lines. */
    fun isEnding(message: String): Boolean =
        message == SECURE_LINE || message == SECURE_LINE.replace("Saidia", "Valet") || message.endsWith(" is on your blocked list, so Saidia $STOPPED_HERE") || message.endsWith(" is on your blocked list, so Valet $STOPPED_HERE") ||
            message.startsWith("Saidia couldn't check whether this screen is private") || message.startsWith("Valet couldn't check whether this screen is private") ||
            message == MONEY_LINE

    // ----- the Blocked apps screen -----

    /**
     * One app on the Blocked apps screen: [always] for the built-in password managers, whose switch
     * can't be turned off; [money] for one that looks like banking ([MoneyApps]), stopped in unless
     * allowed; [blocked]: whether a task stops in it. [detail]: the package, shown when the name
     * alone can't tell the app apart.
     */
    data class AppRow(val pkg: String, val name: String, val blocked: Boolean, val always: Boolean, val detail: String? = null,
                      val money: Boolean = false)

    /**
     * The rows for the home screen's apps ([apps]: package to name), by name. Valet itself and
     * the home screen aren't listed: they can't be blocked.
     */
    fun rows(apps: Map<String, String>, yourList: Set<String>, ownPackage: String, launchers: Set<String>,
             allowed: Set<String> = emptySet()): List<AppRow> {
        val shown = apps.filterKeys { !neverBlocked(it, ownPackage, launchers) }
        // Two apps called "Calendar", or one called just "app", on a Samsung A10s.
        val counts = shown.values.groupingBy { it.trim().lowercase() }.eachCount()
        return shown.map { (pkg, name) ->
            val unclear = name.isBlank() || name.trim().equals("app", ignoreCase = true) || (counts[name.trim().lowercase()] ?: 0) > 1
            val money = pkg !in BUILT_IN && MoneyApps.looksLikeMoney(pkg, name)
            AppRow(pkg, name.ifBlank { pkg }, blocked = listed(pkg, yourList) { money && it !in allowed } != null,
                always = pkg in BUILT_IN, detail = pkg.takeIf { unclear }, money = money)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}
