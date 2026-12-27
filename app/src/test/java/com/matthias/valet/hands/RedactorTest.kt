// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.sameJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Kotlin Redactor against tools/redact.py's own answers (tools/redact_kotlin_cases.py writes them). */
class RedactorTest {

    private val cases = JSONObject(javaClass.getResource("/redact/cases.json")!!.readText())

    private fun strings(a: JSONArray) = (0 until a.length()).map { if (a.isNull(it)) null else a.getString(it) }

    @Test
    fun `every text redacts exactly as redact py does, stand-in numbers included`() {
        val all = cases.getJSONArray("texts")
        for (i in 0 until all.length()) {
            val c = all.getJSONObject(i)
            val r = Redactor(strings(c.getJSONArray("words")).filterNotNull())
            val texts = strings(c.getJSONArray("texts"))
            assertEquals("case ${i + 1}", strings(c.getJSONArray("expected")), texts.map { r.text(it) })
        }
    }

    @Test
    fun `every regression screen redacts exactly as redact py does`() {
        val all = cases.getJSONArray("screens")
        assertTrue(all.length() >= 3)
        for (i in 0 until all.length()) {
            val c = all.getJSONObject(i)
            val raw = JSONObject(javaClass.getResource("/regression/screens/${c.getString("file")}")!!.readText()).getJSONObject("raw")
            val before = raw.toString()
            assertEquals(c.getString("file"), strings(c.getJSONArray("texts")), Redactor.textsIn(raw))
            val red = Redactor(strings(c.getJSONArray("words")).filterNotNull()).raw(raw)
            assertTrue("${c.getString("file")}: differs from redact.py", sameJson(red, c.getJSONObject("expected")))
            assertEquals("the original is untouched", before, raw.toString())
        }
    }

    @Test
    fun `redact py's own self-test`() {
        val r = Redactor(listOf("Matthias Testerson", "Matthias"))
        assertEquals("<PRIVATE_1>, call <PHONE_1>", r.text("Matthias Testerson, call +44 7700 900123"))
        assertEquals("<PRIVATE_2> said hi", r.text("matthias said hi"))
        assertEquals("Your code is <NUMBER_1>", r.text("Your code is 482913"))
        assertEquals("Mail me: <EMAIL_1>", r.text("Mail me: a.b@example.com"))
        assertEquals("10:42", r.text("10:42"))
        assertEquals("Your code is <NUMBER_1> again", r.text("Your code is 482913 again"))
        val raw = JSONObject("""{"windows":[{"title":"Chat with Matthias","root":{"class":"X","text":"Matthias: hi","children":[{"class":"Y","desc":"Call Matthias"}]}}]}""")
        val red = r.raw(raw)
        assertFalse(red.toString(), red.toString().contains("Matthias"))
        assertEquals("Matthias: hi", raw.getJSONArray("windows").getJSONObject(0).getJSONObject("root").getString("text"))
        assertEquals(null, r.text(null))
    }

    @Test
    fun `a private word inside an email, a link or a phone number leaves nothing of it, one stand-in`() {
        val r = Redactor(listOf("Matthias", "0101"))
        assertEquals("<EMAIL_1>, <PRIVATE_1>", r.text("matthias@example.com, Matthias"))
        assertEquals("<URL_1>", r.text("https://matthias.example/x"))
        assertEquals("Call <PRIVATE_1> on <PHONE_1>", r.text("Call Matthias on +1 555 555 0101"))
        assertEquals("matthias@example.com", r.restore("<EMAIL_1>"))
    }
}
