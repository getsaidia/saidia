// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageFlowTest {

    private val screenBox = Box(0, 0, 1080, 2400)

    private fun el(n: Int, kind: String, label: String, top: Int, text: String? = null, hint: Boolean = false,
                   clickable: Boolean = kind !in setOf("text", "heading"), height: Int = 120, left: Int = 0, right: Int = 1080): ScreenElement {
        val box = Box(left, top, right, top + height)
        return ScreenElement(n, kind, label, emptyList(), box,
            ScreenNode(className = "View", text = text, box = box, clickable = clickable, editable = kind == "text field", showingHint = hint))
    }

    private fun screen(vararg e: ScreenElement) = ScreenText(e.joinToString("\n") { it.describe() }, e.toList())

    private val chatList = screen(
        el(1, "text", "WhatsApp", 80),
        el(2, "button", "Search", 80, left = 900),
        el(3, "list", "", 300, height = 1800),
        el(4, "item", "Sam Lee, on my way, 10:30", 300),
        el(5, "item", "Sam (work), meeting at 3, 09:12", 420),
        el(6, "item", "Samira, thanks!, Yesterday", 540),
        el(7, "item", "Matthias Testerson, See you at 5, Yesterday", 660),
    )

    private fun chat(name: String, boxText: String? = null, vararg bubbles: String) = screen(
        el(1, "button", "Navigate up", 80, right = 120),
        el(2, "item", "$name, online", 80, left = 140, right = 800),
        el(3, "button", "Video call", 80, left = 820, right = 940),
        *bubbles.mapIndexed { i, b -> el(10 + i, "text", b, 400 + 130 * i) }.toTypedArray(),
        el(8, "text field", if (boxText == null) "Message" else boxText, 2200, text = boxText ?: "Message", hint = boxText == null, right = 900),
        el(9, "button", "Send", 2200, left = 920),
    )

    @Test
    fun `names match exactly or as whole-word starts, never inside`() {
        assertTrue(MessageFlow.sameName("Matthias Testerson, See you at 5", "matthias testerson"))
        assertTrue(MessageFlow.sameName("Matthias 🎄", "Matthias"))
        assertFalse(MessageFlow.sameName("Samira", "Sam"))
        assertTrue(MessageFlow.startsWithName("Sam Lee, on my way", "Sam"))
        assertFalse(MessageFlow.startsWithName("Samira, thanks!", "Sam"))
    }

    @Test
    fun `one chat row is opened, several are listed, none names what was seen`() {
        assertEquals(7, (MessageFlow.rows(chatList, screenBox, "Matthias Testerson") as MessageFlow.Rows.One).row.number)
        assertEquals(7, (MessageFlow.rows(chatList, screenBox, "Matthias") as MessageFlow.Rows.One).row.number)
        val sam = MessageFlow.rows(chatList, screenBox, "Sam") as MessageFlow.Rows.Several
        assertEquals(listOf(4, 5), sam.rows.map { it.number }) // never Samira
        assertEquals("failed: 2 chats match \"Sam\": \"Sam Lee\", \"Sam (work)\". Ask which one", MessageFlow.several("Sam", sam.rows))
        val none = MessageFlow.rows(chatList, screenBox, "Busoye") as MessageFlow.Rows.None
        assertEquals(listOf("Sam Lee", "Sam (work)", "Samira"), none.seen)
    }

    @Test
    fun `an exact name beats a longer one starting with it`() {
        val list = screen(el(1, "item", "Sam, hi", 300), el(2, "item", "Sam Lee, yo", 420))
        assertEquals(1, (MessageFlow.rows(list, screenBox, "Sam") as MessageFlow.Rows.One).row.number)
    }

    @Test
    fun `the chat's title is the header, not its buttons, and must match exactly`() {
        val matthias = chat("Matthias Testerson")
        assertEquals(2, MessageFlow.title(matthias, screenBox)?.number)
        assertTrue(MessageFlow.inChat(matthias, screenBox, "Matthias Testerson"))
        assertFalse(MessageFlow.inChat(matthias, screenBox, "Matthias")) // a header only matches in full
        assertFalse(MessageFlow.inChat(chatList, screenBox, "WhatsApp")) // no message box
    }

    @Test
    fun `the message box is the lowest field that isn't search, and Send sits beside it`() {
        val matthias = chat("Matthias Testerson", "hi")
        val box = MessageFlow.messageBox(matthias, screenBox)!!
        assertEquals(8, box.number)
        assertEquals(9, MessageFlow.sendButton(matthias, box)?.number)
        val withSearch = screen(el(1, "text field", "Search", 2000, text = "Search", hint = true), el(2, "button", "Send", 2000, left = 900))
        assertNull(MessageFlow.messageBox(withSearch, screenBox))
    }

    @Test
    fun `the box holds the text, not its placeholder`() {
        assertTrue(MessageFlow.boxHolds(MessageFlow.messageBox(chat("Matthias", "merry christmas"), screenBox)!!, "Merry Christmas"))
        assertFalse(MessageFlow.boxHolds(MessageFlow.messageBox(chat("Matthias"), screenBox)!!, "Message"))
    }

    @Test
    fun `sent means one more copy of the text in the chat`() {
        val before = chat("Matthias", "merry christmas", "merry christmas to you too")
        val after = chat("Matthias", null, "merry christmas to you too", "merry christmas")
        assertEquals(1, MessageFlow.copies(before, "merry christmas")) // the box doesn't count
        assertEquals(2, MessageFlow.copies(after, "merry christmas"))
    }

    @Test
    fun `the hold keeps RiskCheck's form and names the chat and the text`() {
        val hold = MessageFlow.hold("Matthias Testerson", "see you at 5")
        assertTrue(hold, hold.startsWith("failed: not done: this would send \"see you at 5\" to the chat \"Matthias Testerson\""))
        assertTrue(hold.endsWith("must OK it first"))
    }

    @Test
    fun `send_message reads, and its step count can't be set from outside`() {
        assertEquals(Action.SendMessage("Matthias", "hi"), ActionParser.parse("""{"action":"send_message","name":"Matthias","text":"hi","step":4}"""))
        assertEquals(Action.SendMessage("Matthias", "hi", confirmed = true),
            ActionParser.parse("""{"action":"send_message","name":"Matthias","text":"hi","confirmed":true}"""))
    }

    @Test
    fun `cancel reads, never together with confirmed, and every outcome says not sent`() {
        assertEquals(Action.SendMessage("Matthias", "hi", cancel = true),
            ActionParser.parse("""{"action":"send_message","name":"Matthias","text":"hi","cancel":true}"""))
        assertEquals(Action.SendMessage("Matthias", "hi"), ActionParser.parse("""{"action":"send_message","name":"Matthias","text":"hi","cancel":"yes"}"""))
        val both = org.junit.Assert.assertThrows(ActionParser.BadAction::class.java) {
            ActionParser.parse("""{"action":"send_message","name":"Matthias","text":"hi","cancel":true,"confirmed":true}""")
        }
        assertEquals("\"cancel\" and \"confirmed\" can't both be set", both.message)
        for (r in listOf(MessageFlow.cleared("Matthias"), MessageFlow.notInChat("Matthias"), MessageFlow.LEFT_ALONE)) assertTrue(r, r.startsWith("ok: not sent"))
        assertTrue(MessageFlow.STILL_THERE.startsWith("failed: not sent"))
        assertEquals("send_message \"Matthias\" \"hi\"", Action.SendMessage("Matthias", "hi", cancel = true).copy(cancel = false).describe())
    }

    // ----- Google Messages, as seen on the emulator (evals/emulator-cases/sendmsg-f4e6e3c) -----

    private val messagesChat = screen(
        el(2, "button", "6:00 AM, Texting with Test (SMS/MMS)", 140, left = 200, right = 880, height = 80),
        el(4, "button", "Test B said  hello from test b  ., 1 minute", 600),
        el(7, "text field", "Text message", 2200, text = null, hint = true, right = 800),
        el(10, "button", "Navigate up", 140, right = 120),
        el(11, "button", "Test B", 140, left = 140, right = 600),
        el(12, "button", "Make a call", 140, left = 820, right = 940),
        el(13, "button", "Search", 140, left = 940),
    )

    @Test
    fun `Messages' header is found by the exact name even when other top-bar buttons come first`() {
        assertEquals(11, MessageFlow.title(messagesChat, screenBox, "Test B")?.number)
        assertTrue(MessageFlow.inChat(messagesChat, screenBox, "Test B"))
        assertFalse(MessageFlow.inChat(messagesChat, screenBox, "Test")) // "Texting with Test" is no match
        assertTrue(MessageFlow.inOtherChat(messagesChat, screenBox, "Robin Sampleton"))
        assertFalse(MessageFlow.inOtherChat(messagesChat, screenBox, "Test B"))
    }

    @Test
    fun `Go back is never a chat's title`() {
        val search = screen(el(10, "button", "Go back", 100, right = 120),
            el(11, "text field", "Search messages", 100, left = 140, text = "Test B Test B"))
        assertNull(MessageFlow.title(search, screenBox))
    }

    @Test
    fun `filter chips in a carousel are never chats, and rows beat chips`() {
        val searchPage = screen(
            el(1, "text", "People", 300),
            el(2, "button", "Robin Sampleton", 420),
            el(5, "carousel", "", 700, height = 150),
            el(6, "item", "Starred", 700, right = 300),
            el(7, "item", "Images", 700, left = 320, right = 600),
            el(9, "item", "Robin Sampleton, hello from robin, 2 min", 1000),
        )
        assertEquals(9, (MessageFlow.rows(searchPage, screenBox, "Robin Sampleton") as MessageFlow.Rows.One).row.number)
        val none = MessageFlow.rows(searchPage, screenBox, "Nobody Here") as MessageFlow.Rows.None
        assertEquals(listOf("Robin Sampleton"), none.seen) // not "Starred", "Images"
    }

    @Test
    fun `the new-chat button and its To field are found`() {
        val list = screen(el(2, "item", "Search conversations", 100), el(6, "item", "hello from test b, 1 min", 500),
            el(7, "button", "Start chat", 2100))
        assertEquals(7, MessageFlow.newChatButton(list)?.number)
        val newChat = screen(el(1, "button", "Navigate up", 100, right = 120),
            el(2, "text field", "Type name, phone number, or email", 260, text = null, hint = true))
        assertEquals(2, MessageFlow.recipientField(newChat)?.number)
        assertNull(MessageFlow.messageBox(newChat, screenBox)) // the To field isn't where the message goes
    }

    // ----- Google Messages' new-chat view, from the retest of 4e0e1fd -----

    private fun newChat(toText: String?, pickerRows: List<String>, box: Boolean) = screen(
        el(1, "button", "Navigate up", 100, right = 120),
        el(2, "text field", "Type a name, phone number, or email", 260, text = toText, hint = toText == null),
        *pickerRows.mapIndexed { i, r -> el(3 + i, "button", r, 420 + 130 * i) }.toTypedArray(),
        *(if (box) arrayOf(
            el(20, "button", "Test B said  hello from test b  ., Long press to react, Now", 1500),
            el(21, "text field", "Text message", 2200, text = null, hint = true, right = 900),
        ) else emptyArray()),
    )

    @Test
    fun `the new-chat view counts as the chat only once the contact is picked`() {
        // After the pick: To holds the name, the contact list is gone, the message box is there.
        val picked = newChat("Test B", emptyList(), box = true)
        assertTrue(MessageFlow.inNewChat(picked, screenBox, "Test B"))
        assertTrue(MessageFlow.chatOpen(picked, screenBox, "Test B"))
        assertFalse(MessageFlow.inOtherChat(picked, screenBox, "Test B"))
        // Before the pick: the typed name is in To too, but the contact list is still open.
        assertFalse(MessageFlow.inNewChat(newChat("Test B", listOf("Test B, 5556, Mobile"), box = true), screenBox, "Test B"))
        assertFalse(MessageFlow.inNewChat(newChat("Test B", listOf("Test B, 5556, Mobile"), box = false), screenBox, "Test B"))
        // Someone else in To, or only part of the name, or nothing.
        assertFalse(MessageFlow.inNewChat(newChat("Robin Sampleton", emptyList(), box = true), screenBox, "Robin"))
        assertFalse(MessageFlow.inNewChat(newChat("Test B, Robin", emptyList(), box = true), screenBox, "Test B"))
        assertFalse(MessageFlow.inNewChat(newChat(null, emptyList(), box = true), screenBox, "Test B"))
    }

    @Test
    fun `contact rows in the To list, exact names win, two Robins are listed`() {
        val robins = newChat("Robin", listOf("Robin Sampleton, (555) 555-0101, Mobile", "Robin Mockridge, (555) 555-0102, Mobile"), box = false)
        val r = MessageFlow.rows(robins, screenBox, "Robin") as MessageFlow.Rows.Several
        assertEquals(listOf("Robin Sampleton, (555) 555-0101, Mobile", "Robin Mockridge, (555) 555-0102, Mobile"), r.rows.map { it.label })
        val tb = newChat("Test B", listOf("Test B, 5556, Mobile"), box = false)
        assertEquals(3, (MessageFlow.rows(tb, screenBox, "Test B") as MessageFlow.Rows.One).row.number)
    }

    @Test
    fun `with a new-chat screen available, a list row only starting with the name doesn't open`() {
        val list = screen(el(5, "item", "Robin Sampleton, hello from robin, Just now", 500), el(6, "item", "hello from robin mockridge, Just now", 620))
        assertTrue(MessageFlow.rows(list, screenBox, "Robin", exactOnly = true) is MessageFlow.Rows.None)
        assertTrue(MessageFlow.rows(list, screenBox, "Robin") is MessageFlow.Rows.One) // without a new-chat screen, as before
        assertTrue(MessageFlow.rows(list, screenBox, "Robin Sampleton", exactOnly = true) is MessageFlow.Rows.One)
    }

    @Test
    fun `a single contact only starting with the name is named, not picked`() {
        val toList = newChat("Robin", listOf("Robin Sampleton, (555) 555-0101, Mobile", "Test B, 5556, Mobile"), box = false)
        val r = MessageFlow.rows(toList, screenBox, "Robin") as MessageFlow.Rows.One
        assertFalse(MessageFlow.sameName(r.row.label, "Robin"))
        assertTrue(MessageFlow.sameName(r.row.label, "Robin Sampleton"))
        assertEquals("failed: no contact called \"Robin\"; the only close match is \"Robin Sampleton\". Ask if that's who they mean",
            MessageFlow.onlyClose("Robin", r.row))
    }

    @Test
    fun `a chat titled with their number is theirs too, matched on its last nine digits`() {
        // Made-up numbers. WhatsApp titles a chat the link opened with the number when it has no name for it.
        assertTrue(MessageFlow.sameChat("+234 800 000 4567", "Matthias", "2348000004567"))
        assertTrue(MessageFlow.sameChat("Matthias, online", "Matthias", null))
        assertFalse(MessageFlow.sameChat("+234 800 001 9999", "Matthias", "2348000004567"))
        assertFalse(MessageFlow.sameChat("Bola 800 000 4567", "Matthias", "2348000004567")) // a name with digits isn't a number
        assertFalse(MessageFlow.sameChat("4567", "Matthias", "2348000004567")) // too few digits to tell
        assertFalse(MessageFlow.sameChat("+234 800 000 4567", "Matthias", null))
    }
}
