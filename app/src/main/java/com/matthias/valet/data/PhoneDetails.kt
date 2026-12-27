// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The phone a run ran on, for reproducing a bug: the
 * run's start record carries it as "phone", and the end record lists the version of each app the
 * run was in ("apps"). Nothing personal: no serial, IMEI, Android ID, account, carrier or number.
 * Shown as one line ([line]) under a run's summary; tools/show-session.py and tools/runs.py print it.
 */
object PhoneDetails {

    /** The "phone" object, read now. */
    fun of(context: Context): JSONObject {
        val res = context.resources
        val metrics = res.displayMetrics
        val (w, h) = screenSize(context) ?: (metrics.widthPixels to metrics.heightPixels)
        val locale = res.configuration.locales[0] ?: Locale.getDefault()
        val skin = skin(::prop, samsungPlatform())
        return JSONObject()
            .put("manufacturer", Build.MANUFACTURER).put("brand", Build.BRAND).put("model", Build.MODEL)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("skin", skin?.first ?: JSONObject.NULL).put("skin_version", skin?.second ?: JSONObject.NULL)
            .put("screen", JSONObject().put("width", minOf(w, h)).put("height", maxOf(w, h))
                .put("dpi", metrics.densityDpi).put("font_scale", res.configuration.fontScale.toDouble()))
            .put("locale", locale.toLanguageTag()).put("language", locale.getDisplayLanguage(Locale.ENGLISH))
            .put("clock_24h", android.text.format.DateFormat.is24HourFormat(context))
    }

    /** The version of each app in [packages], as {"package", "version", "code"}; not installed: left out. */
    fun apps(context: Context, packages: Collection<String>): JSONArray {
        val pm = context.packageManager
        val out = JSONArray()
        for (p in packages.toSortedSet()) {
            val info = runCatching { pm.getPackageInfo(p, 0) }.getOrNull() ?: continue
            out.put(JSONObject().put("package", p).put("version", info.versionName ?: JSONObject.NULL)
                .put("code", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()))
        }
        return out
    }

    /**
     * The maker's skin and its version, from system properties ([prop]) and Samsung's
     * SEM_PLATFORM_INT ([samsung]); null for a phone without one Saidia knows (stock Android, Pixel).
     */
    fun skin(prop: (String) -> String?, samsung: Int?): Pair<String, String?>? {
        fun p(name: String) = prop(name)?.trim()?.takeIf { it.isNotEmpty() }
        // "OS3.0" → 3, "OS1.0.5" → 1.0.5
        p("ro.mi.os.version.name")?.let { return "HyperOS" to it.removePrefix("OS").replace(Regex("(\\.0)+$"), "") }
        // "V140" → 14, "V125" → 12.5, "V12" → 12
        p("ro.miui.ui.version.name")?.let { val v = it.removePrefix("V")
            return "MIUI" to if (v.length == 3 && v.all(Char::isDigit)) v.take(2) + (if (v[2] != '0') ".${v[2]}" else "") else v }
        samsung?.takeIf { it >= 90000 }?.let { v -> val x = v - 90000; return "One UI" to "${x / 10000}.${(x % 10000) / 100}" }
        p("ro.build.version.oplusrom")?.let { return "ColorOS" to it.removePrefix("V") }
        p("ro.build.version.opporom")?.let { return "ColorOS" to it.removePrefix("V") }
        p("ro.vivo.os.version")?.let { return (p("ro.vivo.os.name") ?: "Funtouch OS") to it }
        p("ro.build.version.emui")?.let { return "EMUI" to it.substringAfter('_') }
        p("ro.tranos.type")?.let { return it to p("ro.tranos.version") }
        return null
    }

    /** "Xiaomi 2509BRP2DG · Android 16 (HyperOS 3) · English"; null without a phone object. */
    fun line(phone: JSONObject?): String? {
        phone ?: return null
        val maker = phone.optString("manufacturer").trim().replaceFirstChar { it.titlecase(Locale.ROOT) }
        val model = phone.optString("model").trim()
        val device = if (model.lowercase().startsWith(maker.lowercase())) model else "$maker $model".trim()
        val skin = phone.optString("skin").takeIf { it.isNotBlank() && !phone.isNull("skin") }
            ?.let { s -> " (" + listOfNotNull(s, phone.optString("skin_version").takeIf { it.isNotBlank() && !phone.isNull("skin_version") }).joinToString(" ") + ")" }.orEmpty()
        val android = phone.optString("android").takeIf { it.isNotBlank() }?.let { "Android $it$skin" }
        val language = phone.optString("language").takeIf { it.isNotBlank() }
        return listOfNotNull(device.ifEmpty { null }, android, language).joinToString(" \u00b7 ").ifEmpty { null }
    }

    private fun prop(name: String): String? = runCatching {
        val p = ProcessBuilder("getprop", name).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().use { it.readText() }.also { p.waitFor() }
    }.getOrNull()

    private fun samsungPlatform(): Int? = runCatching { Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null) }.getOrNull()

    private fun screenSize(context: Context): Pair<Int, Int>? = runCatching {
        if (Build.VERSION.SDK_INT < 30) return null
        val b = context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        b.width() to b.height()
    }.getOrNull()
}
