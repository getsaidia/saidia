// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer

/**
 * Runs the "Hey Felix" models on the phone with ONNX Runtime (MIT), one CPU thread: the
 * [WakeWord.Scorer] behind [WakeWord.scorerFactory]. The model files and format.json sit in the
 * app's own folder ([WakeWord.modelDir], pushed by tools/push-wake-model.sh); they're not in the
 * repository until their licence is signed off. No file there: no scorer, and the switch says
 * the wake word isn't installed.
 *
 * Each model's input name and shape are read from the model itself, so only the numbers that tie
 * them together come from format.json ([WakePipeline.Format]).
 */
class WakeOnnx private constructor(
    private val env: OrtEnvironment,
    private val mel: OrtSession,
    private val embedding: OrtSession,
    private val classifier: OrtSession,
    val format: WakePipeline.Format,
    /** The runtime the sessions actually use: "xnnpack" only if it loaded. */
    val runtime: String,
    /** The classifier file's SHA-256 as it was loaded (test build only). */
    val sha256: String? = null,
) : WakeWord.Scorer {

    /** Nanoseconds spent in each model since the start: for the debug file check's breakdown. */
    val stageNanos = LongArray(3)
    private inline fun <T> timed(stage: Int, block: () -> T): T {
        val t = System.nanoTime()
        return block().also { stageNanos[stage] += System.nanoTime() - t }
    }

    private val pipeline = WakePipeline(format, { timed(0) { runMel(it) } }, { timed(1) { runEmbedding(it) } },
        { timed(2) { runClassifier(it) } },
        embedNew = if (format.embeddingStreaming) { f -> timed(1) { runEmbeddingNew(f) } } else null, resetNew = ::clearState)

    /** The streaming embedding model's state inputs (state_0…), with their shapes and current values. */
    private val stateNames: List<String> = if (!format.embeddingStreaming) emptyList()
        else embedding.inputNames.filter { it.startsWith("state_") }.sortedBy { it.removePrefix("state_").toIntOrNull() ?: 0 }
    private val stateShapes: Map<String, LongArray> = stateNames.associateWith {
        (embedding.inputInfo.getValue(it).info as ai.onnxruntime.TensorInfo).shape
    }
    private val state: MutableMap<String, FloatArray> = stateNames.associateWith {
        FloatArray(stateShapes.getValue(it).fold(1L) { a, b -> a * b }.toInt())
    }.toMutableMap()

    private fun clearState() { for (v in state.values) v.fill(0f) }

    /** Streaming embedding: the frame's new mel frames ([1, 8, 32]) and the state → one embedding; the state moves on. */
    private fun runEmbeddingNew(frames: List<FloatArray>): FloatArray {
        val flat = FloatArray(frames.size * format.melBins)
        frames.forEachIndexed { i, f -> f.copyInto(flat, i * format.melBins) }
        val inputs = HashMap<String, OnnxTensor>()
        try {
            inputs["mel_new"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), longArrayOf(1, frames.size.toLong(), format.melBins.toLong()))
            for (n in stateNames) inputs[n] = OnnxTensor.createTensor(env, FloatBuffer.wrap(state.getValue(n)), stateShapes.getValue(n))
            embedding.run(inputs).use { result ->
                for (n in stateNames) {
                    val b = (result.get("new_$n").get() as OnnxTensor).floatBuffer
                    val next = FloatArray(b.remaining()).also { b.get(it) }
                    state[n] = next
                }
                val b = (result.get("embedding").get() as OnnxTensor).floatBuffer
                return FloatArray(b.remaining()).also { b.get(it) }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    override fun score(frame: ShortArray): Float = pipeline.score(frame)

    /** How often the embedding model ran: the gate's saving, for the debug file check. */
    val embeddingsRun get() = pipeline.embeddingsRun

    override fun reset() = pipeline.reset()

    override val threshold: Float? get() = format.threshold

    override fun decision() = format.decision()

    override val audioSource: String get() = format.audioSource

    /** Mel: [1, n] samples → frames of [WakePipeline.Format.melBins]. */
    private fun runMel(samples: FloatArray): List<FloatArray> {
        val out = run(mel, samples, longArrayOf(1, samples.size.toLong()))
        val bins = format.melBins
        return (0 until out.size / bins).map { f -> out.copyOfRange(f * bins, f * bins + bins) }
    }

    /** Embedding: the window of mel frames, in the model's own input shape ([1, 76, 32, 1]). */
    private fun runEmbedding(frames: List<FloatArray>): FloatArray {
        val flat = FloatArray(frames.size * format.melBins)
        frames.forEachIndexed { i, f -> f.copyInto(flat, i * format.melBins) }
        return run(embedding, flat, shapeFor(embedding, flat.size))
    }

    /** Classifier: the window of embeddings ([1, 16, 96]) → its one score. */
    private fun runClassifier(embeddings: List<FloatArray>): Float {
        val width = embeddings.first().size
        val flat = FloatArray(embeddings.size * width)
        embeddings.forEachIndexed { i, e -> e.copyInto(flat, i * width) }
        return run(classifier, flat, shapeFor(classifier, flat.size)).last()
    }

    /** The model's input shape, with its free dimensions (-1) filled so it holds [count] values. */
    private fun shapeFor(session: OrtSession, count: Int): LongArray {
        val info = session.inputInfo.values.first().info as ai.onnxruntime.TensorInfo
        val shape = info.shape.copyOf()
        val fixed = shape.filter { it > 0 }.fold(1L) { a, b -> a * b }
        val free = shape.indexOfFirst { it <= 0 }
        if (free >= 0) {
            shape[free] = count / fixed
            for (i in free + 1 until shape.size) if (shape[i] <= 0) shape[i] = 1
        }
        return shape
    }

    private fun run(session: OrtSession, values: FloatArray, shape: LongArray): FloatArray {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { result ->
                val t = result.get(0) as OnnxTensor
                val b = t.floatBuffer
                return FloatArray(b.remaining()).also { b.get(it) }
            }
        }
    }

    override fun close() {
        runCatching { mel.close() }
        runCatching { embedding.close() }
        runCatching { classifier.close() }
    }

    companion object {
        /** The scorer from [dir], or null if a model file is missing or won't load; [runtime] overrides format.json's. */
        fun from(dir: File, runtime: String? = null, gate: Boolean? = null, formatFile: String = "format.json"): WakeOnnx? {
            val format = WakePipeline.Format.parse(File(dir, formatFile).takeIf { it.isFile }?.readText())
                .let { f -> runtime?.let { f.copy(runtime = it) } ?: f }
                .let { f -> gate?.let { f.copy(gate = it) } ?: f }
            val files = listOf(format.melModel, format.embeddingModel, format.classifierModel).map { File(dir, it) }
            if (files.any { !it.isFile }) return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                // Never ONNX Runtime's telemetry: nothing leaves the phone before the wake word. Its startup
                // component is removed in the manifest too; refuse to run if this can't be turned off.
                env.setTelemetry(false)
                fun options(xnnpack: Boolean) = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(1); setInterOpNumThreads(1)
                    addConfigEntry("session.intra_op.allow_spinning", "0") // no busy-waiting between frames
                    if (xnnpack) addXnnpack(mapOf("intra_op_num_threads" to "1"))
                }
                val sha = java.security.MessageDigest.getInstance("SHA-256").digest(files[2].readBytes()).joinToString("") { "%02x".format(it) }
                val want = format.runtime == "xnnpack"
                val sessions = if (want) runCatching { files.map { env.createSession(it.path, options(true)) } }.getOrNull() else null
                val (m, e, c) = sessions ?: files.map { env.createSession(it.path, options(false)) }
                WakeOnnx(env, m, e, c, format, if (sessions != null) "xnnpack" else "cpu", sha)
            }.getOrNull()
        }
    }
}
