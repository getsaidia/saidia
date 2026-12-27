// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** "See each step": what the model got at each step, and the screenshots sent, from the run's own files. */
class RunStepsTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun start(redacted: Boolean, stored: String? = null) = JSONObject().put("type", "start").put("goal", "Message Matthias")
        .put("redacted", redacted).apply { stored?.let { put("stored", it) } }.toString()
    private fun step(userText: String?, screen: String?, shot: String? = null) = JSONObject().put("type", "step")
        .put("screen", screen ?: JSONObject.NULL).apply { userText?.let { put("user_text", it) }; shot?.let { put("screenshot", it) } }.toString()

    @Test
    fun `a redacted run shows each step's text hidden as it was sent, with the same stand-ins`() {
        val d = RunSteps.details(listOf(start(true), step("Goal: Message Matthias\n[1] Matthias, testerson@example.com", "raw"),
            step("Goal: Message Matthias\n[2] Send to Matthias", "raw", "2026-12-26T09-00-00/screen-002.jpg")), listOf("Matthias"))
        assertEquals(2, d.size)
        assertFalse(d[0].text!!.contains("Matthias"))
        assertFalse(d[0].text!!.contains("example.com"))
        // One stand-in for Matthias over the whole run.
        val standIn = Regex("<PRIVATE_\\d+>").find(d[0].text!!)!!.value
        assertTrue(d[1].text!!.contains(standIn))
        assertTrue(d[0].sentToModel)
        assertNull(d[0].screenshot)
        assertEquals("2026-12-26T09-00-00/screen-002.jpg", d[1].screenshot)
    }

    @Test
    fun `See each step hides an email holding a private word whole, as it is now sent`() {
        val d = RunSteps.details(listOf(start(true), step("[1] Matthias, matthias@example.com", "raw"), step("[2] Reply to matthias@example.com", "raw")), listOf("Matthias"))
        assertEquals("[1] <PRIVATE_1>, <EMAIL_1>", d[0].text)
        assertEquals("[2] Reply to <EMAIL_1>", d[1].text)
    }

    @Test
    fun `a step's approval cards come with its detail`() {
        val card = JSONObject().put("title", "Saidia wants to send this message").put("answer", "allowed").put("by", "tap")
        val withCard = JSONObject(step("text", null)).put("cards", org.json.JSONArray().put(card)).toString()
        val d = RunSteps.details(listOf(start(false), step("first", null), withCard), emptyList())
        assertEquals(emptyList<String>(), d[0].cards)
        assertEquals(listOf("You approved: Saidia wants to send this message"), d[1].cards)
    }

    @Test
    fun `a log kept as sent is shown as it is, never hidden a second time`() {
        val sent = "[1] <PRIVATE_1>, <EMAIL_1>; Matthias's 2nd line"
        val d = RunSteps.details(listOf(start(true, "as_sent"), step(sent, "raw")), listOf("Matthias"))
        assertEquals(sent, d[0].text)
    }

    @Test
    fun `a screenshot saved with private details blacked out says so`() {
        val masked = JSONObject(step("x", "y", "a/screen-001.jpg")).put("screenshot_saved", "masked").put("masked_boxes", 3).toString()
        val plain = JSONObject(step("x", "y", "a/screen-002.jpg")).put("screenshot_saved", "as_sent").toString()
        val d = RunSteps.details(listOf(start(false, "as_sent"), masked, plain, step("x", "y", "a/screen-003.jpg")), emptyList())
        assertTrue(d[0].masked)
        assertFalse(d[1].masked)
        assertFalse(d[2].masked)
    }

    @Test
    fun `a step whose picture wasn't saved says so, with no picture`() {
        val none = JSONObject(step("x", "y")).put("screenshot_saved", "none")
            .put("screenshot_not_saved", com.matthias.valet.brain.TaskLoop.PICTURE_NOT_SAVED)
            .put("screenshot_sent", JSONObject().put("bytes", 51234).put("width", 720).put("height", 1600)).toString()
        val d = RunSteps.details(listOf(start(false, "as_sent"), none, step("x", "y", "a/screen-002.jpg"), step("x", "y")), emptyList())
        assertTrue(d[0].pictureNotSaved); assertEquals(null, d[0].screenshot); assertFalse(d[0].masked)
        assertFalse(d[1].pictureNotSaved)
        assertFalse(d[2].pictureNotSaved) // no picture at all (an older run, or none sent): nothing to say
    }

    @Test
    fun `a masked picture names what was blacked out, most first, never the private-words list`() {
        val m = JSONObject(step("x", "y", "a/screen-001.jpg")).put("screenshot_saved", "masked").put("masked_boxes", 9)
            .put("masked", JSONObject().put("names", 3).put("messages", 5).put("private_words", 1).put("photos", 0)).toString()
        val d = RunSteps.details(listOf(start(false, "as_sent"), m), emptyList())
        assertEquals(mapOf("names" to 3, "messages" to 5, "private_words" to 1, "photos" to 0), d[0].maskedKinds)
        assertEquals("Blacked out in this saved copy: messages and names.", RunSteps.maskedLine(d[0].maskedKinds))
        assertEquals("Blacked out in this saved copy: typed text.", RunSteps.maskedLine(mapOf("typed" to 1)))
        assertEquals("Blacked out in this saved copy: device names and names.", RunSteps.maskedLine(mapOf("devices" to 2, "names" to 1)))
        assertEquals(null, RunSteps.maskedLine(mapOf("private_words" to 2)))
        assertEquals(null, RunSteps.maskedLine(emptyMap()))
    }

    @Test
    fun `a local run shows the text as is, and Saidia's own steps show the screen it read`() {
        val d = RunSteps.details(listOf(start(false), step("Goal: Message Matthias", "raw"), step(null, "Battery 80%"), step(null, null)), listOf("Matthias"))
        assertEquals("Goal: Message Matthias", d[0].text)
        assertEquals("Battery 80%", d[1].text)
        assertFalse(d[1].sentToModel)
        assertNull(d[2].text)
    }

    @Test
    fun `a screenshot comes from the run's folder, else from its zip, never from outside sessions`() {
        val sessions = tmp.newFolder("sessions")
        val bytes = byteArrayOf(1, 2, 3)
        File(sessions, "a").mkdirs(); File(sessions, "a/screen-001.jpg").writeBytes(bytes)
        assertArrayEquals(bytes, RunSteps.shot(sessions, "a/screen-001.jpg"))
        // Only the zip: written by RunShare from a copy of the run.
        val elsewhere = tmp.newFolder("copy")
        File(elsewhere, "b.jsonl").writeText(start(false) + "\n")
        File(elsewhere, "b").mkdirs(); File(elsewhere, "b/screen-004.jpg").writeBytes(bytes)
        val shared = tmp.newFolder("shared-runs")
        RunShare.zip(elsewhere, "b", File(shared, "saidia-run-b.zip"))
        assertArrayEquals(bytes, RunSteps.shot(sessions, "b/screen-004.jpg", shared))
        assertNull(RunSteps.shot(sessions, "b/screen-005.jpg", shared))
        assertNull(RunSteps.shot(sessions, "../secret/screen-001.jpg"))
        assertNull(RunSteps.details(listOf(start(false), step("x", "y", "../../x/screen-001.jpg")), emptyList())[0].screenshot)
    }
}
