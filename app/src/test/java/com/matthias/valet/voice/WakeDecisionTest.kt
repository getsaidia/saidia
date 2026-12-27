// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeDecisionTest {

    /** The frames (80 ms apart) at which a hit comes. */
    private fun hits(d: WakeDecision, scores: List<Float>) = scores.mapIndexedNotNull { i, s -> i.takeIf { d.offer(s, i * 80L) } }

    @Test
    fun `two frames over the threshold are one hit`() {
        assertEquals(listOf(3), hits(WakeDecision(), listOf(0.1f, 0.2f, 0.6f, 0.7f, 0.9f, 0.8f, 0.1f)))
    }

    @Test
    fun `one loud frame alone is no hit`() {
        assertEquals(emptyList<Int>(), hits(WakeDecision(), listOf(0.1f, 0.9f, 0.1f, 0.9f, 0.2f)))
    }

    @Test
    fun `after a hit it waits before another`() {
        val loud = List(60) { 0.9f } // 4.8 s of a high score
        // A hit at frame 1, then 2 s (25 frames) of quiet, then frame 27 is the second.
        assertEquals(listOf(1, 27, 53), hits(WakeDecision(), loud))
    }

    @Test
    fun `a reset forgets a half-heard word`() {
        val d = WakeDecision()
        d.offer(0.9f, 0)
        d.reset()
        assertEquals(false, d.offer(0.9f, 80))
        assertEquals(true, d.offer(0.9f, 160))
    }
}

/** Saidia woke by itself about 1 s after every quiet ending (Xiaomi tablet). */
class WakeFreshTest {
    private val name = ShortArray(WakeWord.FRAME) { 9_000 }
    private val quiet = ShortArray(WakeWord.FRAME)

    /** The real windows, with stages that score high while any of the name is still in them. */
    private fun scorer(format: WakePipeline.Format) = object : WakeWord.Scorer {
        val pipeline = WakePipeline(format,
            mel = { s -> List(8) { FloatArray(32) { if (s.last() > 5_000f) 1f else 0f } } },
            embed = { w -> FloatArray(96) { w.maxOf { m -> m[0] } } },
            classify = { e -> if (e.any { it[0] > 2.05f }) 0.9f else 0f })
        override fun score(frame: ShortArray) = pipeline.score(frame)
        override fun reset() = pipeline.reset()
        override fun close() {}
    }

    private class Ear(val s: WakeWord.Scorer, val d: WakeDecision) {
        var now = 0L
        fun hear(frame: ShortArray, times: Int): Int = (1..times).count { now += 80; d.offer(s.score(frame), now) }
    }

    @Test
    fun `without a fresh start the old name wakes it again, with one it doesn't`() {
        for (format in listOf(WakePipeline.Format(), WakePipeline.Format(gate = true))) for (fresh in listOf(false, true)) {
            val s = scorer(format)
            val d = WakeDecision(threshold = 0.0197f, frames = 1, debounceMs = 1_500)
            val ear = Ear(s, d)
            val f = WakeFresh(s, d, null)
            f.opened(0)
            ear.hear(quiet, 40)
            assertEquals(1, ear.hear(name, 6))
            // The turn: its mic is closed here for 11 s, then this listener opens again.
            if (fresh) f.closed()
            ear.now += 11_000
            if (fresh) f.opened(ear.now)
            val again = ear.hear(quiet, 60)
            // The gate stays shut in a quiet room, so there only the first check says anything.
            if (fresh) assertEquals("$format", 0, again) else if (!format.gate) assertEquals(1, again.coerceAtMost(1))
            // The name said again is still heard.
            assertEquals("$format", 1, ear.hear(name, 6))
        }
    }

    @Test
    fun `opening alone is enough, however the mic was closed`() {
        val s = scorer(WakePipeline.Format())
        val d = WakeDecision(threshold = 0.0197f, frames = 1, debounceMs = 1_500)
        val ear = Ear(s, d)
        ear.hear(quiet, 40)
        assertEquals(1, ear.hear(name, 6))
        ear.now += 11_000
        WakeFresh(s, d, null).opened(ear.now)
        assertEquals(0, ear.hear(quiet, 60))
    }

    @Test
    fun `no hit in the first 2 s, whatever the model scores, then as usual`() {
        val d = WakeDecision(threshold = 0.5f, frames = 1, debounceMs = 1_500)
        val always = object : WakeWord.Scorer { override fun score(frame: ShortArray) = 0.9f; override fun close() {} }
        WakeFresh(always, d, null).opened(10_000)
        assertEquals(false, d.offer(0.9f, 11_920))
        assertEquals(true, d.offer(0.9f, 12_000))
    }

    @Test
    fun `the held sound goes too`() {
        val b = OneBreath()
        repeat(10) { b.frame(name, false) }
        val d = WakeDecision()
        val s = scorer(WakePipeline.Format())
        WakeFresh(s, d, b).closed()
        assertEquals(0, b.size)
    }

    /** The listener itself can't run here, so its code is checked: every mic it opens starts fresh, and every one it closes is cleared. */
    @Test
    fun `the listener starts fresh each time it opens the mic`() {
        val code = java.io.File("src/main/java/com/matthias/valet/voice/WakeWord.kt").readText()
        assertEquals(1, Regex("""record = open\(""").findAll(code).count())
        assertEquals(true, Regex("""record = open\([^\n]*\n\s*fresh\.opened\(""").containsMatchIn(code))
        assertEquals(3, Regex("""release\(\); record = null""").findAll(code).count())
        assertEquals(3, Regex("""release\(\); record = null;?\s*(?://[^\n]*\n\s*)?fresh\.closed\(\)""").findAll(code).count())
    }
}

class WakeWordOnDeviceTest {
    /** "Nothing leaves the phone before the wake word": the listening path has no network code at all. */
    @org.junit.Test
    fun `the wake word's code never touches the network`() {
        val dir = java.io.File("src/main/java/com/matthias/valet/voice")
        val files = dir.listFiles { f -> f.name.startsWith("Wake") }!!.toList()
        org.junit.Assert.assertTrue(files.map { it.name }.toString(), files.size >= 2)
        val net = Regex("java\\.net|okhttp|HttpURLConnection|Socket|URL\\(|ktor|retrofit|Valet(?:Cloud|Relay)|Brain\\(|\\.ask\\(|upload", RegexOption.IGNORE_CASE)
        for (f in files) org.junit.Assert.assertNull(f.name, net.find(f.readText())?.value)
    }

    /** ONNX Runtime's library starts Microsoft telemetry at every app start unless the manifest removes it. */
    @org.junit.Test
    fun `ONNX Runtime's telemetry is removed and switched off`() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        org.junit.Assert.assertTrue(Regex("""android:name="ai\.onnxruntime\.TelemetryInitializer"\s+android:authorities="[^"]+"\s+tools:node="remove"""").containsMatchIn(manifest))
        org.junit.Assert.assertTrue(java.io.File("src/main/java/com/matthias/valet/voice/WakeOnnx.kt").readText().contains("setTelemetry(false)"))
    }

    /** EmojiCompat's startup font download through Google Play services stays removed. */
    @org.junit.Test
    fun `EmojiCompat's startup font fetch is removed`() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        org.junit.Assert.assertTrue(Regex("""android:name="androidx\.emoji2\.text\.EmojiCompatInitializer"\s+tools:node="remove"""").containsMatchIn(manifest))
    }
}
