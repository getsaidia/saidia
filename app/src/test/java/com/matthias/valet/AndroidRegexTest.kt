// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Regex features the JVM accepts but Android's ICU engine throws on. Unit tests run on the
 * JVM, so a pattern using them passes here and crashes on the phone (the redactor's `(?U)`
 * crashed every cloud task on a Xiaomi tablet). Spell classes out instead:
 * `\p{L}\p{N}_` for `\w`, `\p{Nd}` for `\d`.
 */
class AndroidRegexTest {

    @Test
    fun `no app source uses regex flags Android rejects`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val banned = listOf("(?U)", "(?u)", "UNICODE_CHARACTER_CLASS", "Pattern.CANON_EQ")
        val found = root.walk().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .flatMap { f ->
                f.readLines().withIndex().filter { (_, line) ->
                    val code = line.substringBefore("//").trimStart()
                    !code.startsWith("*") && !code.startsWith("/*") && banned.any { it in code }
                }.map { (i, line) -> "${f.relativeTo(root)}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertEquals("Android's regex engine throws on these:\n" + found.joinToString("\n"), emptyList<String>(), found)
    }
}
