// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import org.json.JSONObject
import java.io.File

/**
 * Gemma 4 (E2B, or E4B on phones with the memory) running inside the app with Google's LiteRT-LM: nothing leaves the phone.
 * The reply is held to the same reply schema as Ollama's (LiteRT-LM's JSON response format).
 *
 * Loading takes about 9-20 s on the tablet's GPU, so the engine is loaded
 * once ([load]) and kept while the app runs tasks. If the GPU can't run it, it falls back to
 * the CPU (slower: ~22 s a step instead of ~10 s). Only arm64 phones: the library has no
 * code for x86 emulators.
 */
class PhoneBrain(private val context: Context, private val modelFile: File) : Brain {

    @Volatile private var engine: Engine? = null
    @Volatile var backend: String? = null
        private set

    override val label get() = labelFor(modelFile.name, backend)
    override val where = Brain.Where.PHONE

    /** [E2B] or [E4B], from the file's name. */
    val modelId: String get() = MODELS.values.firstOrNull { it.fileName == modelFile.name }?.id ?: E2B

    /** Loads the model if it isn't yet; blocking, ~9-20 s. Throws [BrainOffline] if it can't. */
    @Synchronized
    fun load() {
        if (engine != null) return
        if (!modelFile.isFile) throw ModelMissing()
        engine = try {
            start(Backend.GPU()).also { backend = "GPU" }
        } catch (e: Exception) { // LiteRtLmJniException, or a GPU the library doesn't support
            try {
                start(Backend.CPU()).also { backend = "CPU" }
            } catch (e2: Exception) {
                throw BrainOffline("Gemma wouldn't load on this phone (${e2.message ?: e.message})", e2)
            }
        }
    }

    private fun start(backend: Backend): Engine =
        Engine(EngineConfig(modelPath = modelFile.path, backend = backend, cacheDir = context.cacheDir.path)).also { it.initialize() }

    @Synchronized
    override fun ask(system: String, user: String, schema: JSONObject): Reply {
        load()
        val started = System.nanoTime()
        val config = ConversationConfig(
            systemInstruction = Contents.of(system),
            samplerConfig = SamplerConfig(1, 1.0, 1.0, 0), // top-k 1: always the likeliest word, as temperature 0 on Ollama
            maxOutputToken = MAX_OUTPUT_TOKENS,
            thinkingConfig = ThinkingConfig(false),
            enableResponseFormat = true,
        )
        val text = try {
            engine!!.createConversation(config).use { conversation ->
                val message = conversation.sendMessage(user, responseFormat = ResponseFormat.json(schema.toString()))
                message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
            }
        } catch (e: Exception) {
            throw BrainOffline("Gemma failed on this step (${e.message ?: e.javaClass.simpleName})", e)
        }
        return Reply(text, (System.nanoTime() - started) / 1e9)
    }

    @Synchronized
    override fun close() {
        engine?.close()
        engine = null
        backend = null
    }

    companion object {
        /** The label runs with this brain are logged under; [backend] once the engine has loaded. */
        fun labelFor(fileName: String, backend: String? = null) = "on-phone $fileName" + (backend?.let { " ($it)" } ?: "")

        /** One reply is about 33 tokens; this only stops a runaway. */
        const val MAX_OUTPUT_TOKENS = 256

        /** The models the phone can run: E2B ("Private") on any 8 GB phone, E4B ("Private, larger") on 10 GB and up. */
        const val E2B = "e2b"
        const val E4B = "e4b"

        /** One Gemma model file for LiteRT-LM, from Hugging Face (litert-community, not gated). */
        class Model(val id: String, val fileName: String, val bytes: Long, val minBytes: Long, val sizeText: String) {
            val url get() = "https://huggingface.co/litert-community/gemma-4-${fileName.removePrefix("gemma-4-").removeSuffix(".litertlm")}-litert-lm/resolve/main/$fileName"
        }

        /**
         * [Model.minBytes]: not an exact size, since revisions differ (the AI Edge Gallery's copy
         * of E2B is 2,588,147,712 bytes), and any Gemma 4 E2B/E4B .litertlm works.
         */
        val MODELS = mapOf(
            E2B to Model(E2B, "gemma-4-E2B-it.litertlm", 2_481_831_936L, 2_000_000_000L, "2.4 GB"),
            E4B to Model(E4B, "gemma-4-E4B-it.litertlm", 3_490_000_000L, 3_000_000_000L, "3.5 GB"),
        )

        /** RAM below this hides E4B: PokeClaw lists it for 10 GB phones (its tier is really 12 GB). */
        const val E2B_MIN_RAM = 3_400_000_000L // a "4 GB" phone reports about 3.6 GB
        const val E4B_MIN_RAM = 9_500_000_000L // a "10 GB" phone reports a little under 10 GB

        fun model(id: String): Model = MODELS[id] ?: MODELS.getValue(E2B)

        // E2B's, as before E4B was offered.
        const val MODEL_NAME = "gemma-4-E2B-it.litertlm"
        const val MODEL_URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$MODEL_NAME"
        const val MODEL_BYTES = 2_481_831_936L

        /** The model file is there and big enough to be the whole model. */
        fun looksComplete(file: File) = file.isFile && file.length() > (MODELS.values.firstOrNull { it.fileName == file.name }?.minBytes ?: 2_000_000_000L)

        /**
         * Where the app keeps the file: its own folder on shared storage, which `adb push`
         * can write to without root (Android/data/app.saidia/files/).
         */
        fun modelFile(context: Context, id: String = E2B): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, model(id).fileName)

        /**
         * Whether this phone can run a model at all: LiteRT-LM ships for 64-bit ARM only (the APK
         * has no armeabi-v7a litertlm library), and E2B's 2.5 GB file needs room beside the
         * phone's own apps. A Samsung A10s (32-bit, 2 GB) was offered it.
         */
        fun canRunOnPhone(context: Context): Boolean {
            if ("arm64-v8a" !in android.os.Build.SUPPORTED_ABIS) return false
            val info = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
            return info.totalMem >= E2B_MIN_RAM
        }

        /** Whether this phone has the memory for E4B. */
        fun canRunE4B(context: Context): Boolean {
            val info = android.app.ActivityManager.MemoryInfo()
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
            return info.totalMem >= E4B_MIN_RAM
        }
    }
}
