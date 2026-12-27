// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePipelineTest {

    /** Dummy stages with the real shapes: 8 mel frames of 32 per 80 ms frame, a 76-frame embedding, 16 embeddings. */
    private class Counts {
        var melCalls = 0; var embedCalls = 0; var classifyCalls = 0
        var lastSamples = 0; var lastWindow = 0; var lastEmbeddings = 0
        var firstMelValue = 0f
    }

    private fun pipeline(c: Counts, format: WakePipeline.Format = WakePipeline.Format()) = WakePipeline(format,
        mel = { s -> c.melCalls++; c.lastSamples = s.size; List(8) { FloatArray(32) { 10f } } },
        embed = { w -> c.embedCalls++; c.lastWindow = w.size; c.firstMelValue = w[0][0]; FloatArray(96) { 1f } },
        classify = { e -> c.classifyCalls++; c.lastEmbeddings = e.size; 0.9f })

    @Test
    fun `the windows fill before any score`() {
        val c = Counts()
        val p = pipeline(c)
        val frame = ShortArray(WakeWord.FRAME)
        // 76 mel frames for the first embedding: 10 audio frames (80 mel); then one every frame; 16 needed.
        val scores = List(30) { p.score(frame) }
        assertEquals(1280 + 480, c.lastSamples)
        assertEquals(76, c.lastWindow)
        assertEquals(3f, c.firstMelValue) // 10 / 10 + 2
        assertTrue(scores.take(24).all { it == 0f })
        assertEquals(0.9f, scores.last())
        assertEquals(16, c.lastEmbeddings)
    }

    @Test
    fun `a reset starts the windows again`() {
        val c = Counts()
        val p = pipeline(c)
        repeat(30) { p.score(ShortArray(WakeWord.FRAME)) }
        p.reset()
        assertEquals(0f, p.score(ShortArray(WakeWord.FRAME)))
    }

    @Test
    fun `format json sets the numbers, and keeps the rest`() {
        val f = WakePipeline.Format.parse("""{"classifier_model": "felix_v1.onnx", "threshold": 0.62, "embedding_step": 4}""")
        assertEquals("felix_v1.onnx", f.classifierModel)
        assertEquals(0.62f, f.threshold!!, 0.0001f)
        assertEquals(4, f.embeddingStep)
        assertEquals(76, f.embeddingWindow)
        assertEquals(WakePipeline.Format(), WakePipeline.Format.parse("not json"))
    }

    @Test
    fun `each embedding's window ends at a frame's end`() {
        // Mel frames numbered as they come: the window must end at the frame's last one (openWakeWord).
        var n = 0f
        val ends = mutableListOf<Float>()
        val p = WakePipeline(WakePipeline.Format(melScale = 1f, melOffset = 0f),
            mel = { List(8) { val k = n++; FloatArray(32) { k } } },
            embed = { w -> ends.add(w.last()[0]); FloatArray(96) },
            classify = { 0f })
        repeat(12) { p.score(ShortArray(WakeWord.FRAME)) }
        // 10 frames give 80 mel frames (0..79): the first window is 4..79, then 12..87, 20..95.
        assertEquals(listOf(79f, 87f, 95f), ends)
    }

    @Test
    fun `the v0 note's trigger rule is one score at 0_5 and a 1_5 s hold-off`() {
        val f = WakePipeline.Format.parse("""{"classifier_model": "hey_felix_v0.onnx", "threshold": 0.5, "trigger_frames": 1, "holdoff_ms": 1500}""")
        val d = f.decision()
        assertEquals(0.5f, d.threshold, 0f)
        assertEquals(1, d.frames)
        assertEquals(1500L, d.debounceMs)
        assertEquals(WakeDecision.DEFAULT_FRAMES, WakePipeline.Format().decision().frames)
        assertEquals("cpu", f.runtime)
        assertEquals("xnnpack", WakePipeline.Format.parse("""{"runtime": "xnnpack"}""").runtime)
    }

    /** Stages whose outputs depend on the audio, so a window in the wrong place changes the score. */
    private fun realistic(format: WakePipeline.Format): WakePipeline = WakePipeline(format,
        mel = { s -> List(8) { f -> FloatArray(32) { b -> (s[(f * 160 + b * 5) % s.size] / 1000f) + b * 0.01f } } },
        embed = { w -> FloatArray(96) { i -> w.withIndex().sumOf { (k, m) -> (m[i % 32] * (k + 1)).toDouble() }.toFloat() / 1000f } },
        classify = { e -> val x = e.withIndex().sumOf { (k, v) -> (v[k % 96] * (k + 1)).toDouble() }.toFloat(); x * x / (1 + x * x) })

    private fun sound(frames: Int, loudFrom: Int = 0, loudTo: Int = frames, seed: Int = 1): List<ShortArray> {
        val r = java.util.Random(seed.toLong())
        return List(frames) { f -> ShortArray(WakeWord.FRAME) { (r.nextGaussian() * (if (f in loudFrom until loudTo) 3000 else 20)).toInt().toShort() } }
    }

    @Test
    fun `with the gate, scores during sound equal continuous running exactly`() {
        val audio = sound(80, loudFrom = 45, loudTo = 70)
        val plain = realistic(WakePipeline.Format())
        val gated = realistic(WakePipeline.Format(gate = true))
        val a = audio.map { plain.score(it) }
        val b = audio.map { gated.score(it) }
        for (i in 45 until 70) assertEquals("frame $i", a[i], b[i], 0f)
        // The quiet stretch cost nothing past the one catch-up: far fewer embedding runs.
        // Plain: one per frame from frame 9 (71). Gated: 15 catch-up at the onset, then one per open frame (sound + hold).
        assertTrue("${gated.embeddingsRun} vs ${plain.embeddingsRun}", gated.embeddingsRun <= 15 + (70 - 45) + 19)
        assertTrue(b.take(45).all { it == 0f })
    }

    @Test
    fun `with the gate and sound all along, nothing changes`() {
        val audio = sound(60).mapIndexed { i, f -> if (i == 0) ShortArray(f.size) { 5 } else f } // a quiet first frame sets the floor
        val plain = realistic(WakePipeline.Format())
        val gated = realistic(WakePipeline.Format(gate = true))
        val a = audio.map { plain.score(it) }
        val b = audio.map { gated.score(it) }
        for (i in 25 until 60) assertEquals("frame $i", a[i], b[i], 0f)
    }

    @Test
    fun `the gate stays shut in a quiet room`() {
        val gated = realistic(WakePipeline.Format(gate = true))
        sound(100, loudFrom = 0, loudTo = 0).forEach { gated.score(it) }
        assertEquals(0L, gated.embeddingsRun)
        assertTrue(WakePipeline.Format.parse("""{"gate": true, "gate_ratio": 1.5}""").let { it.gate && it.gateRatio == 1.5f })
    }

    @Test
    fun `the streaming embedding gives the full window's scores exactly, and resets`() {
        val format = WakePipeline.Format()
        // A stand-in for the streaming model: it sees only the new frames, keeps the rest itself, and
        // makes the same embedding the full model would from the last 76 frames.
        val seen = ArrayDeque<FloatArray>()
        val full = realistic(format)
        val fmt = WakePipeline.Format(embeddingStreaming = true)
        val s2 = WakePipeline(fmt,
            mel = { s -> List(8) { f -> FloatArray(32) { b -> (s[(f * 160 + b * 5) % s.size] / 1000f) + b * 0.01f } } },
            embed = { error("unused") },
            classify = { e -> val x = e.withIndex().sumOf { (k, v) -> (v[k % 96] * (k + 1)).toDouble() }.toFloat(); x * x / (1 + x * x) },
            embedNew = { fresh ->
                seen.addAll(fresh); while (seen.size > 76) seen.removeFirst()
                val w = seen.toList()
                FloatArray(96) { i -> w.withIndex().sumOf { (k, m) -> (m[i % 32] * (k + 1)).toDouble() }.toFloat() / 1000f }
            },
            resetNew = { seen.clear() })
        val audio = sound(60, loudFrom = 20, loudTo = 50)
        val a = audio.map { full.score(it) }
        val b = audio.map { s2.score(it) }
        assertEquals(a, b)
        assertTrue(b.take(24).all { it == 0f } && b[24] != 0f)
        // After a reset, the same again from scratch.
        full.reset(); s2.reset()
        assertEquals(audio.map { full.score(it) }, audio.map { s2.score(it) })
        assertTrue(WakePipeline.Format.parse("""{"embedding_streaming": true}""").embeddingStreaming)
    }

    @Test
    fun `format json picks the mic source, voice recognition by default`() {
        assertEquals("voice_recognition", WakePipeline.Format().audioSource)
        assertEquals("unprocessed", WakePipeline.Format.parse("""{"audio_source": "unprocessed"}""").audioSource)
    }
}
