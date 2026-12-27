// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkillsTest {

    /** Every skill file the app ships (unit tests run in the app module's folder). */
    private val book = File("src/main/assets/skills").listFiles { f -> f.name.endsWith(".json") }!!
        .sortedBy { it.name }.map { Skills.parse(it.readText()) }

    private fun el(n: Int, kind: String, label: String, states: List<String> = emptyList()) =
        ScreenElement(n, kind, label, states, Box(0, n * 100, 1000, n * 100 + 90), ScreenNode(className = "View", box = Box(0, 0, 1, 1)))

    private fun screen(vararg e: ScreenElement) = ScreenText(e.joinToString("\n") { it.describe() }, e.toList())

    @Test
    fun `every shipped skill parses`() {
        assertTrue(book.isNotEmpty())
        assertTrue(book.any { it.id == "settings_search" })
    }

    @Test
    fun `a request picks the skill and fills its blanks`() {
        val use = Skills.match(book, "please find the screen timeout setting")!!
        assertEquals("settings_search", use.skill.id)
        assertEquals(mapOf("query" to "screen timeout"), use.blanks)
        assertEquals(mapOf("query" to "dark mode"), Skills.match(book, "search settings for dark mode")!!.blanks)
        assertNull(Skills.match(book, "how do I find the wifi setting"))
        assertNull(Skills.match(book, "find the wifi setting and turn it off"))
    }

    @Test
    fun `steps find their element by what it is, exactly one`() {
        val s = book.first { it.id == "settings_search" }
        val tapSearch = s.steps[1]
        val one = screen(el(1, "button", "Search settings"), el(2, "item", "Wi-Fi"))
        assertEquals(1, (Skills.find(tapSearch.match!!, one) as Skills.Found.One).element.number)
        val none = screen(el(1, "item", "Wi-Fi"))
        assertEquals(Skills.Found.None, Skills.find(tapSearch.match!!, none))
        val two = screen(el(1, "button", "Search settings"), el(2, "text field", "Search"))
        assertTrue(Skills.find(tapSearch.match!!, two) is Skills.Found.Several)
        val typeStep = s.steps[2]
        val focused = screen(el(4, "text field", "id: input", listOf("focused")))
        val e = (Skills.find(typeStep.match!!, focused) as Skills.Found.One).element
        assertEquals(Action.Type(4, "screen timeout"), Skills.actionFor(typeStep, e, mapOf("query" to "screen timeout")))
    }

    @Test
    fun `expects and checks match blanks literally`() {
        val s = book.first { it.id == "settings_search" }
        val blanks = mapOf("query" to "a+b (test)")
        assertTrue(Skills.expectHolds(s.steps[2], screen(el(1, "item", "Results for a+b (test)")), blanks))
        assertTrue(!Skills.expectHolds(s.steps[2], screen(el(1, "item", "aab test")), blanks))
        val checks = Skills.checksFor(Skills.Use(s, blanks))
        assertTrue(checks.getJSONObject(0).getString("expect").contains("\\Qa+b (test)\\E"))
    }

    @Test
    fun `a skill runs step by step, skipping an app already in front`() {
        val use = Skills.match(book, "find the screen timeout setting")!!
        val home = screen(el(1, "icon", "Settings"))
        assertEquals(Skills.Next.Run(0, Action.OpenApp("Settings", fresh = true)), Skills.next(use, -1, home, "com.miui.home"))
        // Already in Settings: open_app is skipped, the search button is tapped.
        val settings = screen(el(1, "button", "Search settings"), el(2, "item", "Wi-Fi"))
        assertEquals(Skills.Next.Run(1, Action.Tap(1)), Skills.next(use, -1, settings, "com.android.settings"))
        assertEquals(Skills.Next.Run(1, Action.Tap(1)), Skills.next(use, 0, settings, "com.android.settings"))
        val searching = screen(el(3, "text field", "Search settings", listOf("focused")))
        assertEquals(Skills.Next.Run(2, Action.Type(3, "screen timeout")), Skills.next(use, 1, searching, "com.android.settings"))
        val results = screen(el(3, "text field", "screen timeout", listOf("focused")), el(4, "item", "Screen timeout"))
        assertEquals(Skills.Next.Finished, Skills.next(use, 2, results, "com.android.settings"))
    }

    @Test
    fun `search already open from last time goes straight to typing`() {
        // Found on the tablet: Xiaomi's Settings reopens on its search page, the old words in the box.
        val use = Skills.match(book, "find the dark mode setting")!!
        val leftOpen = screen(el(8, "text field", "id: input", listOf("contains \"screen timeout\"", "focused")), el(9, "button", "Cancel"))
        assertEquals(Skills.Next.Run(2, Action.Type(8, "dark mode")), Skills.next(use, 0, leftOpen, "com.android.settings"))
        assertNull(Skills.match(book, "where is the battery setting")) // a question: the model's
    }

    @Test
    fun `Settings left on a page without Search is opened again on its main page`() {
        // Found on a Pixel 7 (Android 17): Settings came back on its Internet page, which has no
        // Search, and every other name skipped open_app because Settings was in front.
        val use = Skills.match(book, "find the screen timeout setting")!!
        val internet = screen(el(1, "button", "Navigate up"), el(2, "switch", "Wi-Fi", listOf("on")))
        assertEquals(Skills.Next.Run(0, Action.OpenApp("Settings", fresh = true)), Skills.next(use, -1, internet, "com.android.settings"))
        // A page that hides its contents reads as nothing at all: opened again too.
        assertEquals(Skills.Next.Run(0, Action.OpenApp("Settings", fresh = true)), Skills.next(use, -1, screen(), "com.android.settings"))
        // Last name's results, the box no longer focused and holding the old words: opened again.
        val oldResults = screen(el(3, "text field", "screen timeout"), el(4, "item", "Screen saver"))
        assertEquals(Skills.Next.Run(0, Action.OpenApp("Settings", fresh = true)), Skills.next(use, -1, oldResults, "com.android.settings"))
        // The Search button alone isn't enough when another app is in front.
        val elsewhere = screen(el(1, "button", "Search"))
        assertEquals(Skills.Next.Run(0, Action.OpenApp("Settings", fresh = true)), Skills.next(use, -1, elsewhere, "com.whatsapp"))
        // A Pixel's search page belongs to Settings Intelligence: the last name's box is typed over.
        val pixelSearch = screen(el(5, "text field", "screen timeout", listOf("focused")))
        assertEquals(Skills.Next.Run(2, Action.Type(5, "screen timeout")),
            Skills.next(use, -1, pixelSearch, "com.google.android.settings.intelligence"))
        // The fresh open reads the same in the model's history.
        assertEquals("open_app Settings", Action.OpenApp("Settings", fresh = true).describe())
    }

    @Test
    fun `skip_if takes one element or a list, and skip_if_in with it needs both`() {
        val one = Skills.parse("""{"id":"x","triggers":["^x$"],"steps":[{"do":"tap","match":{"label":"Go"},"skip_if":{"label":"Done"}}]}""")
        assertEquals(1, one.steps[0].skipIf.size)
        val use = Skills.Use(one, emptyMap())
        assertEquals(Skills.Next.Finished, Skills.next(use, -1, screen(el(1, "button", "Done")), null))
        assertEquals(Skills.Next.Run(0, Action.Tap(1)), Skills.next(use, -1, screen(el(1, "button", "Go")), null))
        val inApp = Skills.parse("""{"id":"y","triggers":["^y$"],"steps":[{"do":"open_app","name":"A","skip_if_in":"a"}]}""")
        assertEquals(Skills.Next.Finished, Skills.next(Skills.Use(inApp, emptyMap()), -1, screen(), "a"))
        assertEquals(Skills.Next.Run(0, Action.OpenApp("A")), Skills.next(Skills.Use(inApp, emptyMap()), -1, screen(), "b"))
    }

    @Test
    fun `a skill hands over when a step doesn't fit, with the usual path`() {
        val use = Skills.match(book, "find the screen timeout setting")!!
        // Settings opened, but on a page with no search button.
        val subPage = screen(el(1, "button", "Navigate up"), el(2, "item", "Brightness"))
        val none = Skills.next(use, 0, subPage, "com.android.settings") as Skills.Next.Handover
        assertEquals("for step 2 of 3 (tap), nothing on screen fits", none.why)
        val two = screen(el(1, "button", "Search settings"), el(2, "text field", "Search"))
        assertTrue((Skills.next(use, 0, two, "com.android.settings") as Skills.Next.Handover).why.contains("2 elements fit"))
        // The tap ran, but no focused text field came up.
        val after = Skills.next(use, 1, screen(el(1, "item", "Wi-Fi")), "com.android.settings") as Skills.Next.Handover
        assertEquals("after step 2 of 3 (tap), the screen didn't show what it should", after.why)
        assertEquals("Saidia: a skill tried this and stopped: x. The usual path is open Settings → tap Search → type the words.",
            Skills.handoverNote(use, "x"))
    }

    @Test
    fun `the words in the search box alone aren't results`() {
        // Found on the tablet: Xiaomi has no "screen timeout", and the box holding the words passed the check.
        val use = Skills.match(book, "find the screen timeout setting")!!
        val check = GoalChecks.parse(Skills.checksFor(use)).single()
        val noResults = screen(el(5, "text field", "id: input", listOf("contains \"screen timeout\"", "focused")), el(6, "button", "Clear"))
        assertTrue(!check.expect.containsMatchIn(noResults.text))
        val results = screen(el(5, "text field", "id: input", listOf("focused")), el(8, "item", "Display/Screen timeout"))
        assertTrue(check.expect.containsMatchIn(results.text))
    }

    @Test
    fun `a result only counts when it's named the setting, not when it mentions the word`() {
        // Pixel 7: "sleep" found Bedtime mode, whose line mentions sleep,
        // and the run said "Found it as Sleep", though the Pixel's setting is "Screen timeout".
        val use = Skills.match(book, "find the sleep setting")!!
        val check = GoalChecks.parse(Skills.checksFor(use)).single()
        val pixel = screen(el(2, "text field", "Search settings", listOf("contains \"sleep\"", "focused")),
            el(5, "item", "Bedtime mode, Digital Wellbeing > Bedtime mode, sleep schedule"),
            el(6, "item", "Data and access, Health Connect, sleep and more"))
        assertFalse(check.expect.containsMatchIn(pixel.text))
        assertTrue(check.expect.containsMatchIn(screen(el(7, "item", "Sleep, After 1 minute of inactivity")).text)) // Xiaomi
        assertTrue(check.expect.containsMatchIn(screen(el(7, "item", "Display > Sleep")).text))
        assertTrue(check.expect.containsMatchIn(screen(el(7, "text", "Display \u203a Sleep")).text))
        assertFalse(check.expect.containsMatchIn(screen(el(7, "item", "Sleeping apps")).text))
    }

    @Test
    fun `a result's name can come before or after its path, as a whole part of the label`() {
        // Samsung (One UI 3) puts the path first: "Display, Screen timeout"; the Pixel puts it after.
        val use = Skills.match(book, "find the screen timeout setting")!!
        val check = GoalChecks.parse(Skills.checksFor(use)).single()
        fun passes(kind: String, label: String) = check.expect.containsMatchIn(screen(el(5, kind, label)).text)
        assertTrue(passes("button", "Display, Screen timeout")) // Samsung A10s
        assertTrue(passes("item", "Screen timeout, Display")) // Pixel
        assertTrue(passes("item", "Display/Screen timeout"))
        assertFalse(passes("item", "Display, Screen timeout settings"))
        assertFalse(passes("item", "Lock screen timeout, Security"))
        assertFalse(passes("text", "Top hits (1)"))
    }

    @Test
    fun `a search for another name passes on a result named any of the setting's names`() {
        // Samsung A10s: "sleep" found "Display, Screen timeout", the setting the person asked for.
        val check = GoalChecks.parse(Skills.checksFor(Skills.match(book, "find the sleep setting")!!)).single()
        assertTrue(check.expect.containsMatchIn(screen(el(6, "item", "Display, Screen timeout")).text))
        assertTrue(check.expect.containsMatchIn(screen(el(6, "item", "Sleep, After 1 minute")).text))
        assertFalse(check.expect.containsMatchIn(screen(el(6, "item", "Bedtime mode, Digital Wellbeing")).text))
    }

    @Test
    fun `a skill can never carry confirmed or do something unknown`() {
        val bad = """{"id":"x","triggers":["^x$"],"steps":[{"do":"tap","confirmed":true,"match":{"label":"Send"}}]}"""
        assertTrue(runCatching { Skills.parse(bad) }.isFailure)
        val unknown = """{"id":"x","triggers":["^x$"],"steps":[{"do":"shortcut"}]}"""
        assertTrue(runCatching { Skills.parse(unknown) }.isFailure)
    }
}
