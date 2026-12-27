// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.matthias.valet.hands.Redactor
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Which brain the app uses, and how to reach it, kept on the phone. API keys are encrypted
 * with a key that never leaves Android's Keystore ([KeyVault]).
 *
 * The kinds:
 * - ollama: Ollama on a machine you run. The dev route is the laptop over USB:
 *   `adb reverse tcp:11435 tcp:11435`, and on the laptop an SSH tunnel to the desktop's
 *   Ollama, so the phone's 127.0.0.1:11435 reaches it. Over Tailscale, the desktop's address.
 * - openai: any server with OpenAI's chat completions API (a private server, llama.cpp,
 *   vLLM, LM Studio, or a provider). Say whether it's yours or a company's ([openAiIsCloud]).
 * - valet: Valet Cloud, Gemini through Valet's own relay, with no key on the phone; the
 *   default on a fresh install. Treated as Gemini for privacy: hidden private text, screenshots.
 * - gemini, claude: the companies' APIs, with your key (developers, under "More").
 * - phone: Gemma 4 inside the app: E2B ("On this phone") or E4B ("On this phone, larger", for
 *   developers), [phoneModel].
 */
class BrainSettings(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("brain", Context.MODE_PRIVATE)
    private val vault = KeyVault(prefs)

    var kind: String
        get() = prefs.getString("kind", null) ?: firstKind().also { prefs.edit().putString("kind", it).apply() }
        set(v) = prefs.edit().putString("kind", v).apply()

    /** The kind for an install that never saved one, decided once ([initialKind]) and then kept. */
    private fun firstKind(): String = initialKind(
        brainSettingsSaved = prefs.all.keys.any { it != "install_token" },
        consented = app.getSharedPreferences("valet", Context.MODE_PRIVATE).getBoolean("consent_given", false),
        relayInBuild = com.matthias.valet.BuildConfig.VALET_RELAY_URL.isNotBlank(),
    )

    /** Valet Cloud's relay, from the build; empty when this build has none. */
    val relayUrl: String get() = relayUrlOverride ?: com.matthias.valet.BuildConfig.VALET_RELAY_URL

    /** Who is signed in to Saidia Cloud, in builds that have sign-in. */
    val account = CloudAccount(app)

    /** Why Saidia Cloud can't be used by whoever is (or isn't) signed in; null when it can. */
    fun signInProblem(): String? = CloudAccount.problem(account.state)

    /** The daily limit and the count left, forgotten when someone signs in or out: they were the old account's. */
    internal fun forgetAllowance() = prefs.edit().remove("cap_until").remove("cap_line").remove("cap_code")
        .remove("left_count").remove("left_at").apply()

    /** What the team lists a test phone by: the account once signed in, before that this install ([TesterId]). */
    fun testerId(): String = account.accountId?.takeIf { CloudAccount.IN_BUILD } ?: TesterId.of(installToken())

    /** Valet Cloud's daily cap, once reached: until when, and the relay's line ([GeminiBrain.CapMemory]). */
    private val capMemory = object : GeminiBrain.CapMemory {
        override fun get(): Pair<Long, String>? = prefs.getLong("cap_until", 0L).takeIf { it > 0 }
            ?.let { it to (prefs.getString("cap_line", null) ?: return null) }
        override fun set(untilMs: Long, message: String) =
            prefs.edit().putLong("cap_until", untilMs).putString("cap_line", message).apply()
        override fun left(count: Int, atMs: Long) = prefs.edit().putInt("left_count", count).putLong("left_at", atMs).apply()
        override fun code(): String? = prefs.getString("cap_code", null)
        override fun setCode(code: String?) = prefs.edit().putString("cap_code", code).apply()
    }

    /**
     * "N left today · resets at 1:00 tonight" for the Brain screen, from Saidia Cloud's last answer;
     * null before the first request, and once the count's UTC day has ended (it reset since).
     */
    fun leftTodayLine(now: java.time.ZonedDateTime, is24Hour: Boolean): String? {
        if (!prefs.contains("left_at")) return null
        return leftLine(prefs.getInt("left_count", 0), prefs.getLong("left_at", 0L), now, is24Hour)
    }

    /**
     * This install's random token for Valet Cloud, made on first use and kept: the relay counts
     * each install's requests by it until the person signs in. Not tied to the person or the phone.
     */
    fun installToken(): String = tokenOf(prefs.getString("install_token", null)) { prefs.edit().putString("install_token", it).apply() }

    /** Valet Cloud's model, one of the relay's list ([ValetCloudModels]). */
    var valetModel by text("valet_model", GeminiBrain.DEFAULT_MODEL, blankIsDefault = true)
    /** The relay's last model list, as it sent it ([ValetCloudModels]); empty until it has answered. */
    var valetModelsJson by text("valet_models", "")

    var ollamaUrl by text("ollama_url", DEV_URL)
    var ollamaModel by text("ollama_model", "qwen2.5:14b", blankIsDefault = true)
    var openAiUrl by text("openai_url", "")
    var openAiModel by text("openai_model", "")
    /** Whether the OpenAI-compatible server is a company's (redacted, and said so) or the person's own. */
    var openAiIsCloud: Boolean
        get() = prefs.getBoolean("openai_cloud", false)
        set(v) = prefs.edit().putBoolean("openai_cloud", v).apply()
    /** Blank means the PRD's cloud model, Gemini 3.5 Flash-Lite (an empty box used to fail the task). */
    var geminiModel by text("gemini_model", GeminiBrain.DEFAULT_MODEL, blankIsDefault = true)
    /** Which Gemma runs on the phone: [PhoneBrain.E2B] or [PhoneBrain.E4B]. */
    var phoneModel by text("phone_model", PhoneBrain.E2B, blankIsDefault = true)
    var claudeModel by text("claude_model", ClaudeBrain.DEFAULT_MODEL, blankIsDefault = true)
    var claudeEffort by text("claude_effort", "low", blankIsDefault = true)
    /** How many steps a task may take. */
    /**
     * Home's brain chip ("Cloud" / "On this phone"), off by default: a developer option in Advanced
     * ("let it be in developer options so people can use it").
     */
    var showChip: Boolean
        get() = prefs.getBoolean("show_chip", false)
        set(v) = prefs.edit().putBoolean("show_chip", v).apply()

    var stepLimit: Int
        get() = prefs.getInt("step_limit", TaskLoop.DEFAULT_STEPS)
        set(v) = prefs.edit().putInt("step_limit", v).apply()

    /**
     * Whether to hide private text (emails, links, phone numbers, long numbers, and [privateWords])
     * before a screen leaves the phone. On by default for a company's servers; the person can
     * turn it off there, or on for their own server.
     */
    fun redacts(kind: String = this.kind): Boolean = prefs.getBoolean("redact_$kind", isCloud(kind))
    fun setRedacts(kind: String, on: Boolean) = prefs.edit().putBoolean("redact_$kind", on).apply()

    /**
     * The person agreed that screen text may go to a company's servers (clear agreement before any screen text goes
     * to the cloud). The first run's
     * choice always writes it. Never written: an install from before that choice, whose screen 3
     * ("How Saidia works") had the cloud line, so its agreement there counts.
     */
    var cloudAgreed: Boolean
        get() = if (prefs.contains("cloud_agreed")) prefs.getBoolean("cloud_agreed", false)
            else app.getSharedPreferences("valet", Context.MODE_PRIVATE).getBoolean("consent_given", false)
        set(v) = prefs.edit().putBoolean("cloud_agreed", v).apply()

    /** Names and words to hide as well, one per line (people, places). */
    var privateWords by text("private_words", "")

    /**
     * Whether a brain that can look at images gets a screenshot when the screen's text isn't
     * enough (ScreenshotRule). On by default: the person agreed to it for their own phones.
     * A screenshot can't have private text hidden, which the Brain screen says.
     */
    fun sendsScreenshots(kind: String = this.kind): Boolean = prefs.getBoolean("screenshots_$kind", true)
    fun setSendsScreenshots(kind: String, on: Boolean) = prefs.edit().putBoolean("screenshots_$kind", on).apply()

    fun key(kind: String): String? = vault.get("key_$kind")
    fun setKey(kind: String, key: String?) = vault.put("key_$kind", key?.trim()?.takeIf { it.isNotEmpty() })
    fun hasKey(kind: String) = prefs.contains("key_$kind")

    /** A short name for the Home screen: "Ollama · qwen2.5:14b (laptop over USB)". */
    fun label(kind: String = this.kind): String = when (kind) {
        OLLAMA -> "Ollama \u00b7 $ollamaModel" + if (ollamaUrl == DEV_URL) " (laptop over USB)" else ""
        OPENAI -> "$openAiModel on your server"
        VALET -> "Saidia Cloud \u00b7 Gemini ${GeminiBrain.shortName(valetModel)}"
        GEMINI -> "Gemini, your key \u00b7 ${GeminiBrain.shortName(geminiModel)}"
        CLAUDE -> "Claude \u00b7 $claudeModel"
        // The Brain screen's names for it.
        else -> if (phoneModel == PhoneBrain.E4B) "On this phone, larger \u00b7 Gemma 4 E4B" else "On this phone \u00b7 Gemma 4 E2B"
    }

    /**
     * The label a run with this brain is logged under, the same as the brain's own [Brain.label],
     * known before the brain is made (a quick run may never make it). The training export
     * matches labels from the start ("gemini <model>"), so the two must never differ.
     */
    fun runLabel(kind: String = this.kind): String = when (kind) {
        OLLAMA -> OllamaBrain.labelFor(ollamaModel, ollamaUrl)
        OPENAI -> OpenAiCompatibleBrain.labelFor(openAiModel, openAiUrl)
        VALET -> GeminiBrain.labelFor(valetModel, viaRelay = true)
        GEMINI -> GeminiBrain.labelFor(geminiModel, viaRelay = false)
        CLAUDE -> ClaudeBrain.labelFor(claudeModel, claudeEffort)
        PHONE -> PhoneBrain.labelFor(PhoneBrain.model(phoneModel).fileName)
        else -> kind
    }

    /** For Home's status line: where each step's screen text goes with this brain. */
    fun where(): String = when {
        kind == PHONE -> "On this phone \u00b7 nothing leaves it"
        kind == OLLAMA && ollamaUrl == DEV_URL -> "Laptop over USB \u00b7 screen text goes to your server"
        isCloud(kind) -> "Cloud \u00b7 screen text leaves phone" + (if (redacts(kind)) ", private text hidden" else "") +
            if (takesScreenshots(kind) && sendsScreenshots(kind)) ", screenshots when needed" else ""
        else -> "Your server \u00b7 screen text goes to it"
    }

    /** Whether this kind of brain is a company's servers. */
    fun isCloud(kind: String) = isCloudKind(kind, openAiIsCloud)

    /**
     * The cloud brain to offer for one run ("Switch to cloud", "Try with Gemini?"): Valet Cloud
     * when this build has it, else Gemini when a key is saved; null when neither can run.
     */
    fun cloudKind(): String? = when {
        !cloudAgreed -> null // never offered before the person agreed (ruling 1)
        problem(VALET) == null -> VALET
        hasKey(GEMINI) -> GEMINI
        else -> null
    }

    /** Whether this kind can be sent a screenshot (Gemini, directly or through Valet Cloud). */
    fun takesScreenshots(kind: String) = screenshotKind(kind)

    /**
     * Why this kind can't run a model step as it's set up, in plain words; null when it can (or
     * can't be told without trying: a server's address may still be wrong). Home's Ready line
     * uses it, so it never says Ready for a brain that can't work.
     */
    fun problem(kind: String = this.kind): String? = if (isCloud(kind) && !cloudAgreed) CLOUD_NOT_AGREED else when (kind) {
        VALET -> relayProblem(relayUrl) ?: signInProblem()
        GEMINI -> if (!hasKey(GEMINI)) "Cloud needs your Gemini API key" else null
        CLAUDE -> if (!hasKey(CLAUDE)) "Claude needs an Anthropic API key" else null
        OLLAMA -> if (ollamaUrl.isBlank()) "Your server's address is missing" else null
        OPENAI -> if (openAiUrl.isBlank()) "The server's address is missing" else null
        else -> null
    }

    /**
     * The brain these settings describe ([kind]: another kind, for one run; [cloudModel]: another
     * Saidia Cloud model, for one run, never saved); throws [BrainOffline] when something it needs is missing.
     */
    fun create(kind: String = this.kind, cloudModel: String = valetModel): Brain = if (isCloud(kind) && !cloudAgreed) throw CloudNotAgreed(CLOUD_NOT_AGREED) else when (kind) {
        OLLAMA -> OllamaBrain(need(ollamaUrl, "the server's address"), need(ollamaModel, "the model's name"))
        OPENAI -> OpenAiCompatibleBrain(need(openAiUrl, "the server's address"), need(openAiModel, "the model's name"), key(OPENAI),
            if (openAiIsCloud) Brain.Where.CLOUD else Brain.Where.OWN_SERVER)
        VALET -> {
            val url = relayUrl.takeIf { it.isNotBlank() } ?: throw BrainOffline(VALET_NOT_SET_UP + ".")
            signInProblem()?.let { throw SignInNeeded("$it.") }
            GeminiBrain(cloudModel, key = "", relay = GeminiBrain.Relay(url, installToken(), account.relaySession()), capMemory = capMemory)
        }
        GEMINI -> GeminiBrain(geminiModel, key(GEMINI)?.takeIf { it.isNotBlank() }
            ?: throw BrainOffline("Cloud mode needs your Gemini API key: get a free one at aistudio.google.com/apikey and paste it on the Brain screen."))
        CLAUDE -> ClaudeBrain(need(claudeModel, "the model's name"), need(key(CLAUDE), "an Anthropic API key"), claudeEffort)
        PHONE -> PhoneBrain(app, PhoneBrain.modelFile(app, phoneModel))
        else -> throw BrainOffline("unknown brain \"$kind\"")
    }

    /** A fresh redactor for one task when this brain redacts, else null. */
    fun redactorFor(kind: String = this.kind): Redactor? = if (redacts(kind)) Redactor(privateWords.lines().map { it.trim() }.filter { it.isNotEmpty() }) else null

    private fun need(v: String?, what: String): String = v?.takeIf { it.isNotBlank() } ?: throw BrainOffline("Brain settings: $what is missing")

    /**
     * A text setting. [blankIsDefault]: an emptied box means the default, which its grey hint
     * shows (an empty Ollama model was saved as "" and the task failed on it). Not for
     * addresses: an empty address quietly becoming the USB dev route would mislead.
     */
    private fun text(key: String, default: String, blankIsDefault: Boolean = false) = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): String {
            val v = prefs.getString(key, default) ?: default
            return if (blankIsDefault && v.isBlank()) default else v
        }
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) =
            prefs.edit().putString(key, value.trim()).apply()
    }

    companion object {
        const val OLLAMA = "ollama"
        const val OPENAI = "openai"
        const val GEMINI = "gemini"
        const val VALET = "valet"

        
        const val CLOUD_NOT_AGREED = "The cloud needs your OK first. Open Saidia's Brain settings to agree, or choose On this phone."

        const val VALET_NOT_SET_UP = "Saidia Cloud isn't set up in this build yet: it has no relay address"

        /** For tests: the relay address in place of the build's. */
        @Volatile var relayUrlOverride: String? = null

        /**
         * The kind an install starts with when it never saved one: Valet Cloud on a fresh
         * install; Ollama, the old default, on one that already had brain settings or got past
         * the first screen, so an existing install never changes under the person.
         */
        /** A build with no relay ([relayInBuild] false, as from the public source) starts on the phone's own model. */
        fun initialKind(brainSettingsSaved: Boolean, consented: Boolean, relayInBuild: Boolean = true): String = when {
            brainSettingsSaved || consented -> OLLAMA
            relayInBuild -> VALET
            else -> PHONE
        }

        /** The install's token: the saved one, else a new random one, saved through [save] once. */
        fun tokenOf(saved: String?, save: (String) -> Unit): String =
            saved?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString().also(save)

        /** Whether [kind] is a company's servers: then private text is hidden by default ([redacts]). */
        /** [leftTodayLine]'s rule, testable: [count] as of [atMs], if that was today in UTC. Draft wording. */
        fun leftLine(count: Int, atMs: Long, now: java.time.ZonedDateTime, is24Hour: Boolean): String? {
            val day = { ms: Long -> java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
            if (day(atMs) != day(now.toInstant().toEpochMilli())) return null
            return "$count left today \u00b7 resets at ${CloudFailure.resetWhen(now, java.time.ZoneOffset.UTC, is24Hour)}"
        }

        fun isCloudKind(kind: String, openAiIsCloud: Boolean) =
            kind == VALET || kind == GEMINI || kind == CLAUDE || (kind == OPENAI && openAiIsCloud)

        /** Whether [kind] can be sent a screenshot: Gemini, directly or through Valet Cloud. */
        fun screenshotKind(kind: String) = kind == GEMINI || kind == VALET

        /** Why Valet Cloud can't run with this relay address; null when it has one. */
        fun relayProblem(url: String): String? = if (url.isBlank()) VALET_NOT_SET_UP else null
        const val CLAUDE = "claude"
        const val PHONE = "phone"

        /** The dev route: the laptop over USB (`adb reverse tcp:11435 tcp:11435`), tunnelled on to the desktop's Ollama. */
        const val DEV_URL = "http://127.0.0.1:11435"
    }
}

/**
 * Secrets in SharedPreferences, encrypted with an AES key kept in Android's Keystore: the key
 * can't be read out of the phone, so a copy of the app's files doesn't give the API keys away.
 */
internal class KeyVault(private val prefs: android.content.SharedPreferences) {

    fun put(name: String, secret: String?) {
        if (secret == null) return prefs.edit().remove(name).apply()
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(secret.toByteArray())
        prefs.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? {
        val sealed = prefs.getString(name, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES)) }
            String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES))
        }.getOrNull() // a key from before a reinstall can't be opened: it's as if none was saved
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "valet-brain-keys"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
