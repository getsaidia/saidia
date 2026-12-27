// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotMaskTest {

    private fun hides(s: String) = Redactor(listOf("Gift Mfano")).text(s) != s
    private val rules = ShotMask.Rules({ it in PeopleApps.LISTED }, listOf("Matthias Testerson", "Mina", "Mum Home"), ::hides)

    private fun window(vararg nodes: ScreenNode, pkg: String = "com.example.mail", kind: WindowKind = WindowKind.App) = CapturedWindow(
        title = "w", kind = kind, packageName = pkg, box = Box(0, 0, 1000, 2000), focused = true,
        root = ScreenNode("FrameLayout", box = Box(0, 0, 1000, 2000), children = nodes.toList()))

    private fun text(t: String, y: Int, cls: String = "TextView") = ScreenNode(cls, text = t, box = Box(100, y, 900, y + 60))
    private fun kinds(vararg w: CapturedWindow) = ShotMask.boxes(w.toList(), rules).map { it.kind }
    private fun masked(vararg w: CapturedWindow) = ShotMask.boxes(w.toList(), rules).map { it.box }

    @Test fun `an email, a private word and a password field are boxed, ordinary text isn't`() {
        val email = text("matthias.testerson@example.com", 200)
        val word = text("From Gift Mfano", 300)
        val password = ScreenNode("EditText", text = "\u2022\u2022\u2022\u2022", password = true, box = Box(100, 400, 900, 480))
        val plain = text("Inbox", 0)
        val hint = ScreenNode("EditText", text = "name@example.com", showingHint = true, box = Box(100, 500, 900, 560))
        assertEquals(listOf(email.box, word.box, password.box), masked(window(email, word, password, plain, hint)))
    }

    @Test fun `typed text is boxed in any app, a hint isn't`() {
        val typed = ScreenNode("EditText", text = "jollof near me", editable = true, box = Box(0, 100, 1000, 180))
        val hint = ScreenNode("EditText", text = "Search", showingHint = true, editable = true, box = Box(0, 200, 1000, 280))
        assertEquals(listOf(ShotMask.Kind.Typed), kinds(window(typed, hint, pkg = "com.android.chrome")))
    }

    @Test fun `a saved contact's name is boxed anywhere, as a whole word only`() {
        val name = text("Lunch with Matthias tomorrow", 100)
        val mina = text("Mina sent a photo", 200)
        val open = text("Minaret views from the hotel", 300)
        val home = text("Home", 400) // a contact "Mum Home": "Home" alone isn't a name
        assertEquals(listOf(name.box, mina.box), masked(window(name, mina, open, home, pkg = "com.android.chrome")))
    }

    @Test fun `in a people app every text but its own controls is boxed, and photos bigger than an icon`() {
        val tab = text("Chats", 0)
        val button = ScreenNode("Button", text = "New chat", box = Box(800, 1800, 1000, 1900))
        val row = text("See you at 6", 300)
        val title = text("Hana", 200)
        val photo = ScreenNode("ImageView", box = Box(0, 600, 400, 1000))
        val icon = ScreenNode("ImageView", box = Box(0, 0, 60, 60))
        val found = ShotMask.boxes(listOf(window(tab, button, row, title, photo, icon, pkg = "com.whatsapp")), rules)
        assertEquals(listOf(row.box, title.box, photo.box), found.map { it.box })
        assertEquals(listOf(ShotMask.Kind.Message, ShotMask.Kind.Message, ShotMask.Kind.Photo), found.map { it.kind })
        // The same words in Settings stay readable.
        assertEquals(emptyList<Box>(), masked(window(row, title, photo, pkg = "com.android.settings")))
    }

    @Test fun `notifications in the shade are boxed, quick settings tiles aren't`() {
        val row = ScreenNode("FrameLayout", viewId = "com.android.systemui:id/expandableNotificationRow", box = Box(0, 600, 1000, 800),
            children = listOf(text("Hana", 620), text("Are you coming?", 680)))
        val tile = ScreenNode("Switch", text = "Wi-Fi", box = Box(0, 100, 250, 250))
        val shade = window(row, tile, pkg = "com.android.systemui", kind = WindowKind.System)
        assertEquals(listOf(ShotMask.Kind.Notification, ShotMask.Kind.Notification), kinds(shade))
    }

    @Test fun `codes are boxed only on a screen about codes, amounts only on a screen about an account`() {
        val code = text("482913", 300)
        assertEquals(listOf(code.box), masked(window(text("Your verification code", 200), code, pkg = "com.android.chrome")))
        assertEquals(emptyList<Box>(), masked(window(text("Order 12 is on its way", 200), pkg = "com.android.chrome")))
        val balance = text("\u20a6250,000.00", 300)
        assertEquals(listOf(balance.box), masked(window(text("Available balance", 200), balance, pkg = "com.example.wallet")))
        assertEquals(emptyList<Box>(), masked(window(text("Rice \u20a612,500", 200), pkg = "com.example.shop")))
    }

    @Test fun `addresses and labelled account details are boxed, look-alikes aren't`() {
        val street = text("Deliver to 12 Allen Avenue, Ikeja", 100)
        val postcode = text("London SW1A 1AA", 200)
        val year = text("Order 12 is on its way", 300)
        assertEquals(listOf(street.box, postcode.box), masked(window(street, postcode, year, pkg = "com.example.shop")))
        val label = text("Account name", 400)
        val accountLabel = text("Account number", 500)
        val value = text("NG-AB12", 560)
        val parent = ScreenNode("LinearLayout", box = Box(0, 400, 1000, 640), children = listOf(label, accountLabel, value))
        assertEquals(listOf(value.box), masked(window(parent, pkg = "com.example.shop")))
    }

    @Test fun `a thin screen, or a big web page with no text, keeps no picture`() {
        val numbered = (1..6).joinToString("\n") { "[$it] button \"b$it\"" }
        val rich = window(text("Hello", 100))
        assertTrue(ShotMask.decide(listOf(rich), 1000, 2000, numbered, rules).keep)
        assertFalse(ShotMask.decide(listOf(rich), 1000, 2000, "[1] button \"Back\"", rules).keep)
        assertFalse(ShotMask.decide(listOf(rich), 1000, 2000, null, rules).keep)
        val web = window(ScreenNode("WebView", box = Box(0, 200, 1000, 1800)))
        assertFalse(ShotMask.decide(listOf(web), 1000, 2000, numbered, rules).keep)
        val readableWeb = window(ScreenNode("WebView", box = Box(0, 200, 1000, 1800), children = listOf(text("Jollof rice: wash the rice, fry the tomato base, then simmer", 300))))
        assertTrue(ShotMask.decide(listOf(readableWeb), 1000, 2000, numbered, rules).keep)
    }

    @Test fun `the keyboard's suggestions are boxed as typed text, its keys aren't`() {
        val tower = ScreenNode("FrameLayout", description = "tower", box = Box(115, 1517, 387, 1633))
        val emoji = ScreenNode("FrameLayout", description = "emoji \uD83D\uDDFC", box = Box(693, 1517, 965, 1633))
        val keys = listOf("q", "1", "Shift", "Delete", "Space", "Enter", "Voice input", "?123").mapIndexed { i, k ->
            ScreenNode("FrameLayout", description = k, box = Box(i * 100, 1700, i * 100 + 90, 1800)) }
        val kb = window(*(listOf(tower, emoji) + keys).toTypedArray(), pkg = "com.google.android.inputmethod.latin", kind = WindowKind.Keyboard)
        val found = ShotMask.boxes(listOf(kb), rules)
        assertEquals(listOf(tower.box, emoji.box), found.map { it.box })
        assertTrue(found.all { it.kind == ShotMask.Kind.Typed })
    }

    @Test fun `a link with no https or www is boxed, a plain word with a dot isn't`() {
        val link = text("Invite link: example.org/invite/velvet-pelicans", 100)
        val plain = text("Version 2.4 is out. Thanks.", 200)
        assertEquals(listOf(link.box), masked(window(link, plain, pkg = "com.android.chrome")))
    }

    @Test fun `a big picture in a web page is boxed, a small icon isn't`() {
        val photo = ScreenNode("Image", description = "This image isn't labeled.", box = Box(42, 317, 1042, 918))
        val icon = ScreenNode("Image", box = Box(42, 950, 90, 998))
        val words = text("A long article about the bake sale and who came along", 1000)
        val web = window(ScreenNode("WebView", text = "Image", box = Box(0, 275, 1000, 1900), children = listOf(photo, icon, words)),
            pkg = "com.android.chrome")
        assertEquals(listOf(photo.box), masked(web))
    }

    @Test fun `a web page whose only text is its title, or a picture's label, keeps no picture`() {
        val numbered = (1..6).joinToString("\n") { "[$it] button \"b$it\"" }
        val canvas = window(ScreenNode("WebView", text = "Game", box = Box(0, 275, 1000, 1900)), pkg = "com.android.chrome")
        assertFalse(ShotMask.decide(listOf(canvas), 1000, 2000, numbered, rules).keep)
        val card = window(ScreenNode("WebView", text = "Image", box = Box(0, 275, 1000, 1900), children = listOf(
            ScreenNode("Image", description = "This image isn't labeled.", text = "This image isn't labeled. Open the More Options menu", box = Box(42, 317, 1042, 918)))),
            pkg = "com.android.chrome")
        assertFalse(ShotMask.decide(listOf(card), 1000, 2000, numbered, rules).keep)
        val article = window(ScreenNode("WebView", text = "Local news", box = Box(0, 275, 1000, 1900), children = listOf(
            text("Fernhill bake sale raises record sum for the school roof", 324))), pkg = "com.android.chrome")
        assertTrue(ShotMask.decide(listOf(article), 1000, 2000, numbered, rules).keep)
    }

    @Test fun `device names are boxed - after their label, in device lists, and as someone's device anywhere`() {
        fun row(vararg t: String) = ScreenNode("LinearLayout", box = Box(0, 0, 1000, 100),
            children = t.mapIndexed { i, x -> ScreenNode("TextView", text = x, box = Box(0, i * 40, 1000, i * 40 + 40)) })
        val name = row("Device name", "Busoyes Pixel")
        val model = row("Model", "sdk_gphone64_x86_64")
        val about = window(ScreenNode("RecyclerView", box = Box(0, 0, 1000, 2000), children = listOf(name, model)), pkg = "com.android.settings")
        assertEquals(listOf(name.children[1].box), masked(about))
        val paired = row("Paired devices")
        val buds = row("JBL Flip 5", "Connected")
        val pairNew = row("Pair new device")
        val bt = window(ScreenNode("RecyclerView", box = Box(0, 0, 1000, 2000), children = listOf(paired, buds, pairNew)),
            pkg = "com.android.settings")
        assertEquals(listOf(buds.children[0].box), masked(bt))
        val chat = text("Taylor’s AirPods are in the car", 100)
        val plain = text("Women's Health weekly", 200)
        assertEquals(listOf(chat.box), masked(window(chat, plain, pkg = "com.android.chrome")))
    }

    @Test fun `the saved copy has a black box at the email's bounds, and the sent one none`() {
        val email = text("matthias.testerson@example.com", 200).copy(box = Box(100, 200, 600, 260))
        val (w, h) = 100 to 200
        val sent = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val boxes = ShotMask.scaled(masked(window(email)), 1000, 2000, w, h)
        assertEquals(listOf(Box(10, 20, 60, 26)), boxes)
        val (saved, n) = ShotMask.painted(sent, w, h, boxes)
        assertEquals(1, n)
        for (y in 0 until h) for (x in 0 until w) {
            val inBox = x in 10 until 60 && y in 20 until 26
            assertEquals("saved ($x,$y)", if (inBox) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), saved[y * w + x])
        }
        assertTrue("the sent picture is untouched", sent.all { it == 0xFFFFFFFF.toInt() })
    }

    @Test fun `boxes are rounded outwards and clipped to the picture`() {
        assertEquals(listOf(Box(0, 0, 2, 2)), ShotMask.scaled(listOf(Box(1, 1, 11, 11)), 1000, 1000, 100, 100))
        val (_, n) = ShotMask.painted(IntArray(4), 2, 2, listOf(Box(-5, -5, 1, 1), Box(5, 5, 9, 9)))
        assertEquals(1, n)
    }
}
