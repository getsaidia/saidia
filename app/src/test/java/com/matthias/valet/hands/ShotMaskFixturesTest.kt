// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The saved-screenshot blackout on made-up test screens. For each <name>.json
 * (DUMP_SCREEN's capture) with its <name>.png (the shrunk screenshot) in the folder given by
 * -Psaidia.maskFixtures=DIR, writes <name>.saved.json: {"width","height","saved","masked","kinds","boxes":[[l,t,r,b],…]}
 * ("saved": false means no picture is kept: tools/mask_fixtures.py writes no .saved.png). DIR/contacts.txt,
 * if there, holds the test phone's made-up contacts, one per line.
 * the black boxes in the picture's pixels, exactly as ShotMask works them out on the phone. Then
 * tools/mask_fixtures.py paints them (solid black, as ShotMask.painted) into <name>.saved.png.
 * (Unit tests here can't decode images: Android's library has no javax.imageio.) Without the
 * property this does nothing.
 */
class ShotMaskFixturesTest {

    @Test fun `each test screen gets the boxes a run would black out`() {
        val dir = System.getProperty("saidia.maskFixtures")?.takeIf { it.isNotBlank() }?.let(::File)
        assumeTrue("no -Psaidia.maskFixtures folder", dir?.isDirectory == true)
        // The made-up contacts on the test phone, one per line (DIR/contacts.txt), as the phone reads its own.
        val contacts = File(dir, "contacts.txt").takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        rules = ShotMask.Rules({ it in PeopleApps.LISTED || it in AOSP_DEFAULTS }, contacts) { s -> Redactor().text(s) != s }
        val screens = dir!!.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith(".saved.json") && f.name != "manifest.json" }!!.sortedBy { it.name }
        var done = 0
        for (json in screens) {
            val base = json.name.removeSuffix(".json")
            val png = File(dir, "$base.png").takeIf { it.isFile } ?: continue
            val (w, h) = pngSize(png.readBytes())
            val o = JSONObject(json.readText())
            val dump = ScreenDump.fromJson(o)
            // The model's text when the dump has it; an older dump only says whether it was thin.
            val text = if (o.has("text")) o.optString("text") else if (o.optBoolean("thin")) "" else FULL
            val plan = ShotMask.decide(dump.windows, dump.screenWidth, dump.screenHeight, text, rules)
            val boxes = ShotMask.scaled(plan.boxes.map { it.box }, dump.screenWidth, dump.screenHeight, w, h)
            val (_, masked) = ShotMask.painted(IntArray(w * h), w, h, boxes)
            File(dir, "$base.saved.json").writeText(JSONObject().put("width", w).put("height", h).put("saved", plan.keep)
                .put("masked", masked).put("kinds", JSONObject(plan.counts as Map<*, *>))
                .put("boxes", JSONArray(boxes.map { JSONArray(listOf(it.left, it.top, it.right, it.bottom)) })).toString())
            done++
        }
        println("ShotMaskFixturesTest: $done screens in $dir")
        assertEquals("every .json needs its .png", screens.size, done)
    }

    @Test fun `a PNG's size is read from its header`() {
        val header = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82, 0, 0, 2, 0, 0, 0, 4, 87)
        assertEquals(512 to 1111, pngSize(header))
    }

    /** Width and height from the PNG's IHDR, the first chunk. */
    private fun pngSize(b: ByteArray): Pair<Int, Int> {
        fun int(at: Int) = ((b[at].toInt() and 255) shl 24) or ((b[at + 1].toInt() and 255) shl 16) or ((b[at + 2].toInt() and 255) shl 8) or (b[at + 3].toInt() and 255)
        require(b.size >= 24 && b[1] == 'P'.code.toByte() && b[12] == 'I'.code.toByte()) { "not a PNG" }
        return int(16) to int(20)
    }

    private lateinit var rules: ShotMask.Rules

    /** The emulator's default SMS and Phone apps, which the phone finds through Android's roles. */
    private val AOSP_DEFAULTS = setOf("com.google.android.apps.messaging", "com.google.android.dialer", "com.android.messaging")

    /** Stands in for a dump's text when it only says the screen wasn't thin: enough numbered elements. */
    private val FULL = (1..6).joinToString("\n") { "[$it] text" }
}
