// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class TypeCheckTest {

    @Test
    fun `a field showing exactly what was typed is ok`() {
        assertEquals("ok", TypeCheck.result("on my way", "on my way", showingHint = false))
        assertEquals("ok (tapped, then typed)", TypeCheck.result("hi", "hi", false, "ok (tapped, then typed)"))
    }

    @Test
    fun `a field that ignored the text fails`() {
        // Android said yes, but the box is empty: the model mustn't go on to press Send.
        assertEquals("failed: the field still looks empty: it didn't take the text", TypeCheck.result("hi", "", false))
        assertEquals("failed: the field still looks empty: it didn't take the text", TypeCheck.result("hi", null, false))
    }

    @Test
    fun `a field showing only its placeholder counts as empty`() {
        assertEquals("failed: the field still looks empty: it didn't take the text", TypeCheck.result("hi", "Message", showingHint = true))
    }

    @Test
    fun `a field that reformatted the text says what it shows`() {
        assertEquals("ok, but the field shows \"+44 7700 900123\"", TypeCheck.result("07700900123", "+44 7700 900123", false))
    }

    @Test
    fun `spaces at the ends don't count as a difference`() {
        assertEquals("ok", TypeCheck.result("weather ", "weather", false))
    }

    @Test
    fun `clearing a field is ok when it's empty`() {
        assertEquals("ok", TypeCheck.result("", "", false))
        assertEquals("ok", TypeCheck.result("", "Search", showingHint = true))
    }

    @Test
    fun `long field text is shortened and quotes don't break the line`() {
        val shown = "He said \"" + "x".repeat(100) + " the end"
        val result = TypeCheck.result("y", shown, false)
        assertEquals("ok, but the field shows \"He said '" + "x".repeat(21) + "…" + "x".repeat(12) + " the end\"", result)
    }
}

class ClipTest {
    @Test
    fun `short text is kept whole`() {
        assertEquals("on my way", Clip.headTail("on my way", 5, 5))
    }

    @Test
    fun `long text keeps its start and end`() {
        assertEquals("abc…xyz", Clip.headTail("abcdefghijklmnopqrstuvwxyz", 3, 3))
    }

    @Test
    fun `line breaks become spaces`() {
        assertEquals("one two", Clip.headTail("one\ntwo", 10, 10))
    }

    @Test
    fun `quotes inside a label become curly so the label still ends at a straight quote`() {
        assertEquals("\"He said “see you” at 5\"", Clip.quoted("He said \"see you\" at 5"))
        assertEquals("\"Wi-Fi\"", Clip.quoted("Wi-Fi"))
        assertEquals("\"6“ screen\"", Clip.quoted("6\" screen"))
    }
}
