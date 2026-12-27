// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Latest" means the real top. An inbox of made-up test mail, 30 rows,
 * 6 on screen: scrolled far down and asked for the latest, five times from five places.
 */
class ScrollTopTest {

    private val rows = (1..30).map { "Sender $it · Subject $it · ${it}h ago" }

    /** The list as [ScrollTop] sees it: [moves] false for an app that says yes and stays put. */
    private class Inbox(val rows: List<String>, var top: Int, val page: Int = 6, val moves: Boolean = true, val readable: Boolean = true) {
        var scrolls = 0
        var drags = 0
        fun canGoBack() = top > 0
        fun firstRow() = if (readable) rows[top] else null
        fun back() { if (moves) top = maxOf(0, top - page) }
    }

    /** Runs [ScrollTop] to its end; [touchAt]: the looks at which the person touched the screen. */
    private fun run(inbox: Inbox, touchAt: Set<Int> = emptySet(), maxLooks: Int = ScrollTop.MAX_LOOKS): Pair<String, List<ScrollTop.Next>> {
        val st = ScrollTop(maxLooks)
        val seen = mutableListOf<ScrollTop.Next>()
        var look = 0
        while (true) {
            val next = st.next(inbox.canGoBack(), inbox.firstRow(), look++ in touchAt)
            seen.add(next)
            when (next) {
                ScrollTop.Next.Scroll -> { inbox.scrolls++; inbox.back() }
                ScrollTop.Next.Drag -> { inbox.drags++; inbox.back() }
                is ScrollTop.Next.Look -> {}
                is ScrollTop.Next.Done -> return next.result to seen
            }
        }
    }

    @Test
    fun `scrolled far down, asked for the latest five times, it reaches the real top every time`() {
        for (start in listOf(29, 23, 17, 11, 5)) {
            val inbox = Inbox(rows, top = start)
            val (result, _) = run(inbox)
            assertEquals("from $start", ScrollTop.OK, result)
            assertEquals("from $start", 0, inbox.top)
            assertEquals("Sender 1 · Subject 1 · 1h ago", inbox.firstRow())
        }
    }

    @Test
    fun `the top is confirmed only when it can't go back and the first row stopped changing`() {
        val (_, seen) = run(Inbox(rows, top = 5))
        // One scroll gets there; then a look that sees the row settle; only then done.
        assertEquals(listOf(ScrollTop.Next.Scroll, ScrollTop.Next.Look(ScrollTop.SETTLE_MS), ScrollTop.Next.Done(ScrollTop.OK)), seen)
    }

    @Test
    fun `already at the top, it still looks twice before saying so`() {
        val (result, seen) = run(Inbox(rows, top = 0))
        assertEquals(ScrollTop.OK, result)
        assertEquals(2, seen.size)
    }

    @Test
    fun `when the person touches the screen it waits, then checks the position again`() {
        val inbox = Inbox(rows, top = 17)
        val (result, seen) = run(inbox, touchAt = setOf(1))
        assertEquals(ScrollTop.Next.Look(ScrollTop.PAUSE_MS), seen[1])
        assertEquals(ScrollTop.OK, result)
        assertEquals(0, inbox.top)
    }

    @Test
    fun `a list that says yes but never moves is dragged, then said to be unconfirmed, never read`() {
        val inbox = Inbox(rows, top = 12, moves = false)
        val (result, _) = run(inbox)
        assertEquals(ScrollTop.NOT_CONFIRMED, result)
        assertTrue(inbox.drags >= 1)
    }

    @Test
    fun `it can't scroll forever, and rows it can't read can't confirm the top`() {
        val endless = Inbox((1..10_000).map { "Row $it" }, top = 9_999, page = 1)
        assertEquals(ScrollTop.NOT_CONFIRMED, run(endless).first)
        assertTrue(endless.scrolls <= ScrollTop.MAX_LOOKS)
        assertEquals(ScrollTop.NOT_CONFIRMED, run(Inbox(rows, top = 5, readable = false)).first)
    }

    @Test
    fun `goals that ask for the latest one want the top`() {
        for (g in listOf("Open Gmail and read me the subject of my latest email", "What's my newest message?",
                "Read my most recent notification", "read my last email"))
            assertTrue(g, ScrollTop.wantsTop(g))
        for (g in listOf("Scroll up in Settings", "Turn on Wi-Fi", "Last night's photos"))
            assertFalse(g, ScrollTop.wantsTop(g))
    }
}
