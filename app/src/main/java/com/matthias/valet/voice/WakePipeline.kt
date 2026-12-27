// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import org.json.JSONObject

/**
 * The "Hey Felix" model's three stages, chained over a stream of 80 ms frames, as
 * openWakeWord does it: audio → mel spectrogram frames → speech embeddings → one score. Kept apart
 * from ONNX Runtime ([WakeOnnx] runs the real models) so the windows and buffers are tested with
 * dummy stages. Only numbers are kept, never the sound: the last few mel frames and embeddings.
 */
class WakePipeline(
    private val format: Format,
    /** Raw samples (as floats, int16 scale) → mel frames, each [Format.melBins] wide. */
    private val mel: (FloatArray) -> List<FloatArray>,
    /** [Format.embeddingWindow] mel frames → one embedding. */
    private val embed: (List<FloatArray>) -> FloatArray,
    /** [Format.classifierWindow] embeddings → a score, 0 to 1. */
    private val classify: (List<FloatArray>) -> Float,
    /**
     * With [Format.embeddingStreaming]: one frame's [Format.embeddingStep] new mel frames → the
     * embedding of the window ending there (the model keeps the rest as state), in place of [embed].
     */
    private val embedNew: ((List<FloatArray>) -> FloatArray)? = null,
    /** Clears [embedNew]'s state, at a [reset]. */
    private val resetNew: () -> Unit = {},
) {

    /** The shapes and numbers that tie the stages together; the model's note sets them (format.json). */
    data class Format(
        val melModel: String = "melspectrogram.onnx",
        val embeddingModel: String = "embedding_model.onnx",
        val classifierModel: String = "hey_felix.onnx",
        /** Samples of the previous frame fed again with each frame, so the mel frames run on without a gap. */
        val melContext: Int = 480,
        val melBins: Int = 32,
        /** Applied to each mel value: v * melScale + melOffset (openWakeWord: /10 + 2). */
        val melScale: Float = 0.1f,
        val melOffset: Float = 2f,
        val embeddingWindow: Int = 76,
        /** Mel frames between embeddings (one 80 ms frame is 8 at a 10 ms hop). */
        val embeddingStep: Int = 8,
        val classifierWindow: Int = 16,
        /** The score at which it counts ([WakeDecision]); null: its default. */
        val threshold: Float? = null,
        /** Scores in a row at or above [threshold] for one hit; null: [WakeDecision]'s default. */
        val triggerFrames: Int? = null,
        /** After a hit, how long further hits are ignored; null: [WakeDecision]'s default. */
        val holdoffMs: Long? = null,
        /** "cpu" (ONNX Runtime's own kernels) or "xnnpack" (its XNNPACK provider; same results, maybe faster). */
        val runtime: String = "cpu",
        /**
         * Skip the embedding model (91% of the work) while the sound is quiet, and catch up from the
         * mel buffer when it opens: the same scores as running continuously whenever there's sound. Needs
         * [embeddingStep] mel frames per audio frame.
         */
        val gate: Boolean = false,
        /** The gate opens when a frame's RMS is above the noise floor times this. Low: a quiet "Hey Felix" must open it. */
        val gateRatio: Float = 2f,
        /** How long the gate stays open after the last loud frame. */
        val gateHoldMs: Long = 1_500L,
        /**
         * The embedding model is the streaming one: it takes only each
         * frame's new mel frames and keeps state, the same embeddings for about a quarter of the CPU.
         * Every frame must go through it, so the gate is not used with it.
         */
        val embeddingStreaming: Boolean = false,
        /** [WakeGain] before the model: a quiet voice brought up toward [gainTargetDbfs]; silence and steady noise left alone. */
        val gain: Boolean = false,
        val gainTargetDbfs: Float = -15f,
        val gainMaxDb: Float = 20f,
        val gainMinSnrDb: Float = 10f,
        /**
         * The mic source: "voice_recognition" (default; the phone may filter it for speech), "mic", or
         * "unprocessed" (raw, where the phone supports it; else "mic"). 1–2 kHz was all but missing in missed tries
         * on a Xiaomi tablet: this tells whether the
         * phone's processing takes it out.
         */
        val audioSource: String = "voice_recognition",
    ) {
        /** The trigger rule this model's note asks for. */
        fun decision() = WakeDecision(threshold ?: WakeDecision.DEFAULT_THRESHOLD,
            triggerFrames?.takeIf { it > 0 } ?: WakeDecision.DEFAULT_FRAMES,
            holdoffMs?.takeIf { it >= 0 } ?: WakeDecision.DEFAULT_DEBOUNCE_MS)

        companion object {
            /** From format.json beside the models; any field left out keeps its default. */
            fun parse(json: String?): Format {
                val d = Format()
                val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return d
                return Format(
                    melModel = o.optString("mel_model", d.melModel),
                    embeddingModel = o.optString("embedding_model", d.embeddingModel),
                    classifierModel = o.optString("classifier_model", d.classifierModel),
                    melContext = o.optInt("mel_context_samples", d.melContext),
                    melBins = o.optInt("mel_bins", d.melBins),
                    melScale = o.optDouble("mel_scale", d.melScale.toDouble()).toFloat(),
                    melOffset = o.optDouble("mel_offset", d.melOffset.toDouble()).toFloat(),
                    embeddingWindow = o.optInt("embedding_window", d.embeddingWindow),
                    embeddingStep = o.optInt("embedding_step", d.embeddingStep),
                    classifierWindow = o.optInt("classifier_window", d.classifierWindow),
                    threshold = if (o.has("threshold")) o.optDouble("threshold").toFloat() else null,
                    triggerFrames = if (o.has("trigger_frames")) o.optInt("trigger_frames") else null,
                    holdoffMs = if (o.has("holdoff_ms")) o.optLong("holdoff_ms") else null,
                    runtime = o.optString("runtime", d.runtime),
                    gate = o.optBoolean("gate", d.gate),
                    gateRatio = o.optDouble("gate_ratio", d.gateRatio.toDouble()).toFloat(),
                    gateHoldMs = o.optLong("gate_hold_ms", d.gateHoldMs),
                    embeddingStreaming = o.optBoolean("embedding_streaming", d.embeddingStreaming),
                    gain = o.optBoolean("gain", d.gain),
                    gainTargetDbfs = o.optDouble("gain_target_dbfs", d.gainTargetDbfs.toDouble()).toFloat(),
                    gainMaxDb = o.optDouble("gain_max_db", d.gainMaxDb.toDouble()).toFloat(),
                    gainMinSnrDb = o.optDouble("gain_min_snr_db", d.gainMinSnrDb.toDouble()).toFloat(),
                    audioSource = o.optString("audio_source", d.audioSource),
                )
            }
        }
    }

    private val context = FloatArray(format.melContext)
    private val mels = ArrayDeque<FloatArray>()
    /** Mel frames kept: one embedding window, or with the gate enough for all [Format.classifierWindow] windows. */
    private val keepMels = if (format.gate) format.embeddingWindow + (format.classifierWindow - 1) * format.embeddingStep
        else format.embeddingWindow
    /** Embeddings, oldest first, each with the mel frame count ([melsSeen]) its window ends at. */
    private val embeddings = ArrayDeque<Pair<Long, FloatArray>>()
    private var sinceEmbedding = 0
    private var melsSeen = 0L
    private var floor = -1.0
    private var openFrames = 0
    private val holdFrames = (format.gateHoldMs / 80).toInt().coerceAtLeast(1)

    /** How many times the embedding model ran since the start: what the gate saves. */
    var embeddingsRun = 0L
        private set

    /** The gate: is this frame loud against the noise floor, or within the hold after one that was? */
    private fun open(frame: ShortArray): Boolean {
        var sum = 0.0
        for (v in frame) sum += v.toDouble() * v
        val rms = kotlin.math.sqrt(sum / frame.size.coerceAtLeast(1))
        val loud = floor >= 0 && rms > maxOf(floor, 1.0) * format.gateRatio
        // The floor drops at once to a quieter frame and rises slowly (about 2.5% a second).
        floor = when { floor < 0 || rms < floor -> rms; else -> floor * 1.002 }
        openFrames = if (loud) holdFrames else maxOf(0, openFrames - 1)
        return openFrames > 0
    }

    private fun embedAt(end: Long): FloatArray {
        val start = (end - format.embeddingWindow - (melsSeen - mels.size)).toInt()
        embeddingsRun++
        return embed(mels.subList(start, start + format.embeddingWindow))
    }

    private val streaming = format.embeddingStreaming && embedNew != null
    private val gainStage = if (format.gain) WakeGain(format.gainTargetDbfs, format.gainMaxDb, format.gainMinSnrDb) else null

    /** One frame of audio; the score once the windows are full, 0 before (and while the gate is shut). */
    fun score(input: ShortArray): Float {
        val frame = gainStage?.apply(input) ?: return scoreFrame(input)
        // The gained copy is sound too: cleared once scored, as the listener clears its own frame.
        try { return scoreFrame(frame) } finally { frame.fill(0) }
    }

    private fun scoreFrame(frame: ShortArray): Float {
        val open = streaming || !format.gate || open(frame)
        val samples = FloatArray(context.size + frame.size)
        context.copyInto(samples)
        for (i in frame.indices) samples[context.size + i] = frame[i].toFloat()
        // The end of this frame is the next one's context.
        if (context.isNotEmpty()) samples.copyInto(context, 0, samples.size - context.size, samples.size)
        val fresh = mel(samples)
        samples.fill(0f)
        if (streaming) {
            val scaled = fresh.map { m -> FloatArray(m.size) { m[it] * format.melScale + format.melOffset } }
            melsSeen += scaled.size
            embeddingsRun++
            val e = embedNew!!(scaled)
            // Valid once a whole window has gone in: the same frame the full model first runs at.
            if (melsSeen >= format.embeddingWindow) {
                embeddings.addLast(melsSeen to e)
                while (embeddings.size > format.classifierWindow) embeddings.removeFirst()
            }
            if (embeddings.size < format.classifierWindow) return 0f
            return classify(embeddings.map { it.second }).coerceIn(0f, 1f)
        }
        for (m in fresh) {
            mels.addLast(FloatArray(m.size) { m[it] * format.melScale + format.melOffset })
            while (mels.size > keepMels) mels.removeFirst()
            sinceEmbedding++
            melsSeen++
        }
        if (!format.gate || fresh.size != format.embeddingStep) {
            if (format.gate) embeddings.clear() // a frame that isn't one step: the gate's windows no longer line up
            // One embedding per frame, over the last [embeddingWindow] mel frames up to this frame's end,
            // as openWakeWord does: never a window ending mid-frame.
            if (mels.size >= format.embeddingWindow && sinceEmbedding >= format.embeddingStep) {
                sinceEmbedding = 0
                embeddings.addLast(melsSeen to embedAt(melsSeen))
                while (embeddings.size > format.classifierWindow) embeddings.removeFirst()
            }
        } else {
            if (!open) return 0f
            // The windows continuous running would hold now, oldest first: those already made are kept,
            // the ones skipped while the gate was shut are made from the mel buffer.
            val ends = (format.classifierWindow - 1 downTo 0).map { melsSeen - it.toLong() * format.embeddingStep }
                .filter { it >= format.embeddingWindow && it - format.embeddingWindow >= melsSeen - mels.size }
            val have = embeddings.associate { it.first to it.second }
            embeddings.clear()
            for (end in ends) embeddings.addLast(end to (have[end] ?: embedAt(end)))
            sinceEmbedding = 0
        }
        if (embeddings.size < format.classifierWindow) return 0f
        return classify(embeddings.map { it.second }).coerceIn(0f, 1f)
    }

    /** After a pause: no half-heard word carries over. */
    fun reset() {
        context.fill(0f)
        mels.clear()
        embeddings.clear()
        sinceEmbedding = 0
        melsSeen = 0
        floor = -1.0
        openFrames = 0
        gainStage?.reset()
        resetNew()
    }
}
