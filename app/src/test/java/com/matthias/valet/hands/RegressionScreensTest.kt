// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs every saved screen test (tools/regress.py screen): renders the saved raw screen with
 * today's ScreenFilter and checks the lines that must, or must not, appear. Each one is a real
 * case from a recording, so a change that breaks it fails here, before any phone.
 */
class RegressionScreensTest {

    private fun fixtures(): List<File> {
        val dir = javaClass.classLoader?.getResource("regression/screens")?.let { File(it.toURI()) } ?: return emptyList()
        return dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
    }

    @Test
    fun `every saved screen still renders as expected`() {
        val failures = mutableListOf<String>()
        for (file in fixtures()) {
            val t = JSONObject(file.readText())
            val (windows, screen, apps) = RawScreen.fromJson(t.getJSONObject("raw").toString())
            val text = ScreenFilter.build(windows, screen, appName = { apps[it] }).text
            val expect = t.getJSONArray("expect").let { a -> (0 until a.length()).map { a.getString(it) } }
            val reject = t.getJSONArray("reject").let { a -> (0 until a.length()).map { a.getString(it) } }
            expect.filter { it !in text }.forEach { failures += "${t.getString("name")}: missing $it" }
            reject.filter { it in text }.forEach { failures += "${t.getString("name")}: shows $it" }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
