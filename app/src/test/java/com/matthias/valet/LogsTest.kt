// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Nothing personal reaches the system log in a release build (the release APK did). */
class LogsTest {
    private val written = mutableListOf<String>()
    private val realSink = Logs.sink
    private val realDebug = Logs.debug

    @After
    fun restore() { Logs.sink = realSink; Logs.debug = realDebug }

    @Test
    fun `a release build writes status lines and drops content lines, without building them`() {
        Logs.sink = { _, tag, line -> written += "$tag: $line" }
        Logs.debug = false
        var built = false
        Logs.content("Valet") { built = true; "[4] item \"Mum, running late\"" }
        Logs.status("Valet", "Screen settled after 412 ms")
        Logs.warn("Valet", "screenshot failed: error 3")
        assertEquals(listOf("Valet: Screen settled after 412 ms", "Valet: screenshot failed: error 3"), written)
        assertEquals(false, built)
    }

    @Test
    fun `a debug build writes content lines too`() {
        Logs.sink = { _, tag, line -> written += "$tag: $line" }
        Logs.debug = true
        Logs.content("Valet") { ">>> tap [4]" }
        assertEquals(listOf("Valet: >>> tap [4]"), written)
    }

    @Test
    fun `an exception is named by its class alone in release, with its message in debug`() {
        val e = java.io.IOException("/data/user/0/app.saidia/files/sessions/x.jsonl: open failed")
        Logs.debug = false
        assertEquals("IOException", Logs.why(e))
        Logs.debug = true
        assertEquals("IOException: /data/user/0/app.saidia/files/sessions/x.jsonl: open failed", Logs.why(e))
    }

    /** A status line never carries an exception's message itself. */
    @Test
    fun `no status line interpolates an exception message`() {
        val main = sequenceOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val bad = Regex("""Logs\.(status|warn)\(.*(\.message|localizedMessage|\.stackTraceToString)""")
        val found = main.walkTopDown().filter { it.extension == "kt" && it.name != "Logs.kt" }
            .flatMap { f -> f.readLines().filter { bad.containsMatchIn(it) }.map { "${f.name}: ${it.trim().take(90)}" } }.toList()
        assertTrue("Use Logs.why(e):\n" + found.joinToString("\n"), found.isEmpty())
    }

    /** The lint: every log line goes through [Logs], where content is debug-only. */
    @Test
    fun `no file in the app writes to the system log except through Logs`() {
        val main = sequenceOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val direct = Regex("""\bLog\.(v|d|i|w|e|wtf|println)\(|\bSystem\.(out|err)\.print|\bprintStackTrace\(|(?<![.\w])println\(""")
        val found = main.walkTopDown().filter { it.extension == "kt" && it.name != "Logs.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val code = line.substringBefore("//")
                if (direct.containsMatchIn(code)) "${f.name}:${i + 1}: ${line.trim().take(90)}" else null
            }
        }.toList()
        assertTrue("Write to the log through Logs.status (no content) or Logs.content (debug only):\n" + found.joinToString("\n"), found.isEmpty())
    }

    /** The accessibility service's lines hold the screen: its own writer must be the content kind. */
    @Test
    fun `the service's screen lines are content, and only named status lines are written in release`() {
        val main = sequenceOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val service = File(main, "com/matthias/valet/hands/ValetAccessibilityService.kt").readText()
        assertTrue(service.contains("Logs.content(TAG, priority) { line }"))
        val status = Regex("""sayStatus\(Log\.[A-Z]+, (.{0,60})""").findAll(service).map { it.groupValues[1] }.toList()
        // Each is a timing or a state. A new one must be added here on purpose, after checking it holds no content.
        val allowed = listOf("when {", "\"Slow screen read: ", "\"Private check took \$elapsed ms\")", "\"Action took ", "\"Accessibility service connected\")", "\"Accessibility service stopped\")")
        for (s in status) assertTrue("sayStatus with an unlisted line: $s", allowed.any { s.startsWith(it) })
        assertEquals(6, status.size)
    }
}
