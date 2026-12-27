// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The saved copy of a screenshot, with private details blacked out. The model gets the screenshot
 * whole; the run keeps (and so shares or sends) a copy with solid black boxes. For every brain,
 * since the saved copy can be shared either way.
 *
 * What's blacked out: emails, links, phone numbers, long numbers,
 * passwords, people's names, message and email text, notifications, typed text, card and account
 * details, codes, addresses, photos of people; and device names, the person's own and others' nearby
 * ("block it"). Where Saidia can't find the private details (a
 * screen whose text is thin: a web page, a game, a picture), no picture is saved at all ([decide]).
 *
 * Its limits: only the screen's text and element types are looked at. Text drawn inside an image
 * on a screen that otherwise reads well isn't found. The boxes come from the step's screen read,
 * just before the screenshot: a screen that moved in between can shift them.
 */
object ShotMask {

    private const val BLACK = 0xFF000000.toInt()

    /** What each box was for, counted in the run's log ("masked": {"names": 3, …}). */
    enum class Kind(val key: String) {
        Password("passwords"), Typed("typed"), Pattern("emails_links_numbers"), PrivateWord("private_words"),
        Name("names"), Message("messages"), Notification("notifications"), Account("accounts"), Code("codes"),
        Address("addresses"), Photo("photos"), Device("devices"),
    }

    data class Found(val box: Box, val kind: Kind)

    /**
     * What decides the boxes, read on the phone: [peopleApp] says whether a package is a messaging,
     * email, phone, contacts, social or gallery app; [contactNames] are the saved contacts' names
     * (empty without contacts access); [hides] is the Redactor's rule (emails, links, numbers, the
     * person's private words).
     */
    class Rules(
        val peopleApp: (String) -> Boolean,
        val contactNames: Collection<String> = emptyList(),
        val hides: (String) -> Boolean,
    ) {
        private val names: List<Regex> = contactNames.flatMap { full ->
            val parts = full.trim().split(Regex("\\s+")).filter { it.length >= 3 && it.lowercase() !in NOT_NAMES }
            (listOf(full.trim()).filter { it.length >= 3 } + parts)
        }.distinct().sortedByDescending { it.length }
            .map { Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) }

        fun namesIn(s: String) = names.any { it.containsMatchIn(s) }
    }

    /** The saved copy's plan: no picture at all ([keep] false), or these boxes. */
    data class Decision(val keep: Boolean, val boxes: List<Found>) {
        val counts: Map<String, Int> get() = boxes.groupingBy { it.kind.key }.eachCount()
    }

    /**
     * The plan for [windows] (a [screenW]×[screenH] screen) whose text for the model was [screenText]:
     * no picture when that text is thin ([thin]), else the boxes [boxes] finds.
     */
    fun decide(windows: List<CapturedWindow>, screenW: Int, screenH: Int, screenText: String?, rules: Rules): Decision {
        if (thin(windows, screenW, screenH, screenText)) return Decision(false, emptyList())
        return Decision(true, boxes(windows, rules))
    }

    /**
     * Whether Saidia can't find the private details here: the model's text is nearly empty
     * (ScreenshotRule's own measure: fewer than 4 numbered elements), or a web view, video or
     * drawing surface covers a quarter of the screen with hardly any readable text of its own inside
     * it: the page's content alone, not its title or the browser's bar (a page whose text is all in pictures or a canvas).
     */
    fun thin(windows: List<CapturedWindow>, screenW: Int, screenH: Int, screenText: String?): Boolean {
        if (screenText.isNullOrBlank() || NUMBERED.findAll(screenText).count() < THIN) return true
        val area = screenW.toLong() * screenH
        fun opaque(n: ScreenNode): Boolean {
            val surface = SURFACES.any { n.className.endsWith(it) }
            if (surface && n.visible && n.box.width.toLong() * n.box.height * 4 >= area && contentText(n) < CONTENT_CHARS) return true
            return n.children.any(::opaque)
        }
        return windows.filter { it.kind == WindowKind.App }.any { w -> w.root?.let(::opaque) == true }
    }

    /** The boxes to black out, in screen pixels. */
    fun boxes(windows: List<CapturedWindow>, rules: Rules): List<Found> {
        val out = mutableListOf<Found>()
        for (w in windows) {
            val root = w.root ?: continue
            val pkg = w.packageName.orEmpty()
            val people = rules.peopleApp(pkg)
            val shade = w.kind == WindowKind.System && pkg == "com.android.systemui"
            val screenWords = allText(root).joinToString(" ").lowercase()
            val codes = CODE_WORDS.containsMatchIn(screenWords)
            val money = MONEY_WORDS.containsMatchIn(screenWords)
            if (w.kind == WindowKind.Keyboard) { suggestions(root, out); continue }
            if (DEVICE_SCREEN.containsMatchIn(screenWords)) deviceLists(root, out)
            walk(root, null, inNotification = false, inPage = false, people, shade, codes, money, rules, w.box, out)
        }
        return out
    }

    private fun walk(n: ScreenNode, parent: ScreenNode?, inNotification: Boolean, inPage: Boolean, people: Boolean, shade: Boolean,
                     codes: Boolean, money: Boolean, rules: Rules, window: Box, out: MutableList<Found>) {
        val note = inNotification || (shade && NOTIFICATION.containsMatchIn((n.viewId ?: "") + " " + n.className))
        val page = inPage || n.className.endsWith("WebView")
        // A picture bigger than an icon in a web page: photos of people, or text Saidia can't read.
        val kind = if (page && image(n) && big(n.box, window)) Kind.Photo else kindOf(n, parent, note, people, codes, money, rules, window)
        kind?.let { if (n.visible && !n.box.isEmpty) out.add(Found(n.box, it)) }
        n.children.forEach { walk(it, n, note, page, people, shade, codes, money, rules, window, out) }
    }

    /**
     * The keyboard's suggestion strip repeats what's being typed ("tower"): every key-sized word that
     * isn't a key of its own (a letter, a digit, Shift, Space, …) is boxed as typed text.
     */
    private fun suggestions(n: ScreenNode, out: MutableList<Found>) {
        val words = listOfNotNull(n.text.takeUnless { n.showingHint }, n.description).map { it.trim() }.filter { it.isNotEmpty() }
        if (n.visible && !n.box.isEmpty && words.any { w -> w.codePointCount(0, w.length) > 1 && w.lowercase() !in KEYS }) out.add(Found(n.box, Kind.Typed))
        n.children.forEach { suggestions(it, out) }
    }

    /** Why [n] is blacked out, or null. */
    private fun kindOf(n: ScreenNode, parent: ScreenNode?, inNotification: Boolean, people: Boolean,
                       codes: Boolean, money: Boolean, rules: Rules, window: Box): Kind? {
        if (n.password) return Kind.Password
        val words = listOfNotNull(n.text.takeUnless { n.showingHint }, n.description, n.stateDescription, n.error)
            .filter { it.isNotBlank() }
        if (n.editable && !n.showingHint && !n.text.isNullOrBlank()) return Kind.Typed
        if (words.any(rules.hides) || words.any { BARE_LINK.containsMatchIn(it) }) return Kind.Pattern
        if (words.any(rules::namesIn)) return Kind.Name
        if (inNotification && words.isNotEmpty()) return Kind.Notification
        if (codes && words.any { CODE.containsMatchIn(it) }) return Kind.Code
        if (money && words.any { MONEY.containsMatchIn(it) }) return Kind.Account
        if (words.any(::address)) return Kind.Address
        if (words.any { DEVICE_NAME.containsMatchIn(it) } || labelled(n, parent, DEVICE_LABEL)) return Kind.Device
        if (labelledPrivate(n, parent)) return Kind.Account
        if (people) {
            if (words.isNotEmpty() && !control(n, words)) return Kind.Message
            if (words.isEmpty() && image(n) && big(n.box, window)) return Kind.Photo
        }
        return null
    }

    /** The value right after its label in the same parent ("Device name", then "Busoye's Pixel"). */
    private fun labelled(n: ScreenNode, parent: ScreenNode?, label: Regex): Boolean {
        val siblings = parent?.children ?: return false
        val i = siblings.indexOf(n)
        if (i <= 0 || n.text.isNullOrBlank()) return false
        val before = siblings[i - 1].text ?: return false
        return before.length <= 40 && label.matches(before.trim())
    }

    /**
     * The rows of a device list, after its header ("Paired devices", "Available devices", …) until
     * the next header: every text in them but the list's own buttons ("Pair new device").
     */
    private fun deviceLists(n: ScreenNode, out: MutableList<Found>) {
        var inList = false
        for (c in n.children) {
            val texts = allText(c).map { it.trim() }.filter { it.isNotEmpty() }
            when {
                texts.size == 1 && DEVICE_HEADER.matches(texts[0]) -> inList = true
                texts.size == 1 && c.heading -> inList = false
                inList -> boxTexts(c, out)
                else -> deviceLists(c, out)
            }
        }
    }

    private fun boxTexts(n: ScreenNode, out: MutableList<Found>) {
        val words = listOfNotNull(n.text.takeUnless { n.showingHint }, n.description).map { it.trim() }.filter { it.isNotEmpty() }
        if (n.visible && !n.box.isEmpty && words.isNotEmpty() && words.none { DEVICE_UI.matches(it) }) out.add(Found(n.box, Kind.Device))
        n.children.forEach { boxTexts(it, out) }
    }

    /** A field or value whose own label, hint or id says card, CVV, expiry, IBAN, account number or address. */
    private fun labelledPrivate(n: ScreenNode, parent: ScreenNode?): Boolean {
        val own = listOfNotNull(n.hint, n.viewId, n.description).joinToString(" ")
        if ((n.editable || !n.text.isNullOrBlank()) && PRIVATE_LABEL.containsMatchIn(own)) return true
        // A value right after its label in the same parent: "Account number" then "0123…".
        val siblings = parent?.children ?: return false
        val i = siblings.indexOf(n)
        if (i <= 0 || n.text.isNullOrBlank()) return false
        val label = siblings[i - 1].text ?: return false
        return label.length <= 40 && PRIVATE_LABEL.containsMatchIn(label)
    }

    /** The app's own controls keep their words: buttons, tabs, switches, headings, and short menu words. */
    private fun control(n: ScreenNode, words: List<String>): Boolean {
        if (CONTROLS.any { n.className.endsWith(it) }) return true
        if (n.heading && words.all { it.lowercase().trim() in UI_WORDS }) return true
        return words.all { it.lowercase().trim().trimEnd('.', '…') in UI_WORDS }
    }

    private fun image(n: ScreenNode) = n.className.endsWith("ImageView") || n.className.endsWith("Image")

    /** Bigger than an icon: at least an eighth of the window's width on its shorter side. */
    private fun big(b: Box, window: Box) = minOf(b.width, b.height) * 8 >= window.width

    /** How many characters of readable text [n]'s content holds: its children's, not its own title; pictures' labels don't count. */
    private fun contentText(n: ScreenNode): Int = n.children.sumOf { c ->
        (if (image(c) || c.showingHint) 0 else c.text?.trim()?.length ?: 0) + contentText(c)
    }

    private fun allText(n: ScreenNode): List<String> =
        listOfNotNull(n.text.takeUnless { n.showingHint }, n.description) + n.children.flatMap(::allText)

    /** [boxes] from a [fullW]×[fullH] screen onto the [w]×[h] shrunk picture, rounded outwards so nothing peeks out. */
    fun scaled(boxes: List<Box>, fullW: Int, fullH: Int, w: Int, h: Int): List<Box> = boxes.map { b ->
        Box(Math.floorDiv(b.left * w, fullW), Math.floorDiv(b.top * h, fullH),
            -Math.floorDiv(-b.right * w, fullW), -Math.floorDiv(-b.bottom * h, fullH))
    }

    /** A copy of [pixels] ([w]×[h], ARGB) with [boxes] painted solid black, and how many fell on the picture. */
    fun painted(pixels: IntArray, w: Int, h: Int, boxes: List<Box>): Pair<IntArray, Int> {
        val out = pixels.copyOf()
        var n = 0
        for (b in boxes) {
            val l = b.left.coerceIn(0, w); val r = b.right.coerceIn(0, w)
            val t = b.top.coerceIn(0, h); val bt = b.bottom.coerceIn(0, h)
            if (r <= l || bt <= t) continue
            n++
            for (y in t until bt) java.util.Arrays.fill(out, y * w + l, y * w + r, BLACK)
        }
        return out to n
    }

    private const val THIN = 4
    /** Less readable page text than this in a big web view or surface: Saidia can't check the page. */
    private const val CONTENT_CHARS = 40
    // A link with no https:// or www.: a domain and a path ("example.org/invite/velvet-pelicans").
    private val BARE_LINK = Regex("(?<![\\p{L}\\p{N}@._-])[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.\\p{L}{2,}/[^\\s]*")
    /** The keyboard's own keys, which stay readable (letters and digits are single characters). */
    private val KEYS = setOf("shift", "delete", "space", "enter", "emoji button", "voice input", "symbol keyboard", "more features",
        "switch input method", "back", "?123", "abc", "123", "=\\<", "go", "done", "next", "search", "send", "caps lock", "backspace",
        "clipboard", "settings", "language", "next language", "keyboard", "hide keyboard", "close", "microphone", "handwriting",
        "translate", "gif", "stickers", "one-handed mode", "floating keyboard", "theme", "resize", "undo", "redo", "paste")
    private val NUMBERED = Regex("(?m)^\\[\\d+] ")
    private val SURFACES = listOf("WebView", "SurfaceView", "TextureView", "GLSurfaceView", "VideoView", "Canvas")
    private val CONTROLS = listOf("Button", "ImageButton", "Switch", "CheckBox", "RadioButton", "ToggleButton", "TabView", "Tab", "Chip", "SeekBar")
    private val NOTIFICATION = Regex("notification|heads_?up|ExpandableNotificationRow", RegexOption.IGNORE_CASE)
    private val CODE_WORDS = Regex("\\b(code|otp|verification|verify|pin|passcode|one[- ]time)\\b")
    private val CODE = Regex("(?<!\\d)\\d{4,8}(?!\\d)")
    private val MONEY_WORDS = Regex("\\b(balance|account|card|wallet|iban|sort code|routing)\\b")
    private val MONEY = Regex("(\\p{Sc}\\s?\\d)|(\\d[\\d.,]*\\s?\\p{Sc})|(\\b[A-Z]{3}\\s?\\d[\\d.,]*\\b)")
    private val PRIVATE_LABEL = Regex("card ?number|cvv|cvc|security code|expir|iban|account ?(number|no)|routing|sort code|address|postcode|zip ?code",
        RegexOption.IGNORE_CASE)
    // A house number, capitalised name words and a street word ("12 Allen Avenue", "4b Marina Rd"):
    // capitals only, so "Order 12 is on its way" isn't one. International, best effort.
    private val STREET = Regex("\\b\\d{1,5}[a-z]?,?\\s+(?:\\p{Lu}[\\p{L}'-]*\\s+){0,4}(Street|St\\.?|Road|Rd\\.?|Avenue|Ave\\.?|Close|Crescent|Lane|Ln\\.?|Drive|Dr\\.?|Way|Boulevard|Blvd|Court|Ct\\.?|Place|Pl\\.?|Square|Terrace|Highway|Hwy)(?![\\p{L}])")
    // A UK-style postcode, capitals only ("SW1A 1AA"): lower case is ordinary words.
    private val POSTCODE = Regex("\\b[A-Z]{1,2}\\d[A-Z\\d]? ?\\d[A-Z]{2}\\b")
    private fun address(s: String) = STREET.containsMatchIn(s) || POSTCODE.containsMatchIn(s)
    /** Device screens: Settings' About and Bluetooth, hotspot, Quick Share, casting, Find My Device. */
    private val DEVICE_SCREEN = Regex("bluetooth|paired devices|available devices|device name|hotspot|quick share|nearby share|" +
        "cast|find my device|connected devices|nearby devices|phone name")
    /** A device list's header. */
    private val DEVICE_HEADER = Regex("(paired|available|connected|saved|nearby|other|previously connected|my|media) devices|" +
        "devices|available networks|cast to|nearby", RegexOption.IGNORE_CASE)
    /** A device list's own words, which stay readable. */
    private val DEVICE_UI = Regex("pair new device|see all|connection preferences|scan|refresh|settings|more settings|" +
        "connected|not connected|saved|paired|connecting…?|disconnected|active|ready to pair|stop|turn on.*|turn off.*", RegexOption.IGNORE_CASE)
    /** A label whose value is a device's name. */
    private val DEVICE_LABEL = Regex("(device|phone|tablet|hotspot|wi-fi hotspot|network|bluetooth|computer) name|visible as|" +
        "visible to other devices as|name", RegexOption.IGNORE_CASE)
    // "Busoye's Pixel", "Busoyes Pixel", "Taylor’s AirPods": a capitalised possessive and a device word.
    private val DEVICE_NAME = Regex("\\p{Lu}[\\p{L}-]*(?:['’]s|s|['’])\\s+(?:[\\p{L}\\p{N}-]+\\s+)?" +
        "(?:(?i)pixel|iphone|ipad|ipod|galaxy|airpods|buds|earbuds|macbook|mac|imac|phone|tablet|laptop|pc|computer|watch|" +
        "headphones|headset|speaker|tv|echo|redmi|xiaomi|poco|oneplus|oppo|vivo|tecno|infinix|nokia|moto|huawei|honor|" +
        "kindle|fire|chromebook|car|hotspot|band|fitbit|switch|playstation|xbox)(?![\\p{L}])")
    /** Words that aren't someone's name even in a contact's ("Mum Home", "Dad Work"). */
    private val NOT_NAMES = setOf("home", "work", "mobile", "office", "main", "other", "the", "and", "mum", "dad", "new")
    /** The short words people apps use for their own menus and tabs: they stay readable. */
    private val UI_WORDS = setOf(
        "chats", "chat", "calls", "call", "status", "updates", "communities", "community", "search", "inbox", "contacts",
        "favorites", "favourites", "recents", "recent", "keypad", "voicemail", "messages", "message", "settings", "new chat",
        "archived", "starred", "groups", "group", "camera", "photos", "albums", "library", "sharing", "for you", "all",
        "unread", "sent", "drafts", "spam", "trash", "bin", "outbox", "primary", "promotions", "social", "compose",
        "reply", "reply all", "forward", "more options", "more", "back", "navigate up", "menu", "today", "yesterday",
        "send", "attach", "emoji", "voice message", "video call", "voice call", "new message", "start chat",
        "type a message", "message", "add contact", "create contact", "edit", "delete", "share", "copy", "done", "ok", "cancel",
    )
}
