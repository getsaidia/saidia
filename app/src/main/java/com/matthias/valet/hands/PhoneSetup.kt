// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

/**
 * The phone set-up that stops Android killing Valet: one list of steps for this phone's maker and Android
 * version, each opening the maker's own screen where there is one. Switching anything on is
 * always the person's own tap; Valet only opens the right page.
 *
 * Plain data, so it can be tested on the laptop; MainActivity turns a [Target] into an intent
 * and falls back to Valet's App info page when a maker's screen isn't there.
 */
object PhoneSetup {

    /** Samsung's Device care, which holds its battery settings. */
    private const val SAMSUNG_DEVICE_CARE = "com.samsung.android.lool"

    sealed class Target {
        /** A maker's own screen; [extras] are its string extras (the package is added as "{pkg}"). */
        data class Screen(val pkg: String, val cls: String, val extras: Map<String, String> = emptyMap()) : Target()
        /** Valet's App info page in Android's settings. */
        data object AppInfo : Target()
        /** Android's battery settings. */
        data object Battery : Target()
    }

    /** [targets] are tried in order; the last resort is always [Target.AppInfo]. Null: read and do it by hand. */
    data class Step(val id: String, val title: String, val detail: String, val targets: List<Target>?)

    fun maker(manufacturer: String, brand: String = ""): String {
        val m = "$manufacturer $brand".lowercase()
        return when {
            listOf("xiaomi", "redmi", "poco").any { it in m } -> "xiaomi"
            "samsung" in m -> "samsung"
            listOf("huawei", "honor").any { it in m } -> "huawei"
            listOf("oppo", "realme", "oneplus").any { it in m } -> "oppo"
            "vivo" in m || "iqoo" in m -> "vivo"
            else -> "other"
        }
    }

    /**
     * Where Valet is on this phone's Accessibility page, which lists the system's own features
     * first and apps further down, under a heading each maker names differently. Seen on a
     * device: Samsung One UI 3 (Android 11, "Installed services", A10s, 24 Dec). From Android's
     * own wording, not yet seen: stock Android 12+ "Downloaded apps", 9-11 "Downloaded services";
     * Samsung One UI 4+ "Installed apps". Not checked: the rest, which get the two usual names.
     */
    fun accessibilityWhere(manufacturer: String, brand: String, sdk: Int): String {
        val under = accessibilityHeading(manufacturer, brand, sdk)
        return if (under != null) "In Accessibility, open $under, then Saidia, and switch it on."
        else "In Accessibility, Saidia is under Downloaded apps or Installed apps (the name depends on the phone)."
    }

    /** The heading Valet is under on this phone's Accessibility page ([accessibilityWhere]); null when not known for this maker. */
    fun accessibilityHeading(manufacturer: String, brand: String, sdk: Int): String? = when (maker(manufacturer, brand)) {
        "samsung" -> if (sdk <= 30) "Installed services" else "Installed apps"
        "other" -> if (sdk >= 31) "Downloaded apps" else "Downloaded services"
        else -> null
    }

    /**
     * The steps for this phone. [sdk]: Android's API level. [accessibilityOn]: when it's off on
     * Android 13+, a sideloaded Valet may first need "Allow restricted settings".
     */
    fun steps(manufacturer: String, brand: String, sdk: Int, accessibilityOn: Boolean): List<Step> {
        val steps = mutableListOf<Step>()
        if (!accessibilityOn && sdk >= 33) steps += Step(
            "restricted", "If Saidia\u2019s switch is greyed out",
            "Android 13 and later guard apps installed outside the Play Store. Open App info, tap \u22ee, then " +
                "Allow restricted settings, and switch Saidia on again.",
            listOf(Target.AppInfo),
        )
        when (maker(manufacturer, brand)) {
            "xiaomi" -> {
                steps += Step(
                    "autostart", "Autostart",
                    "Turn Autostart on for Saidia, so the phone lets it start again after a restart or a clean-up.",
                    listOf(Target.Screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                )
                steps += Step(
                    "battery_saver", "Battery saver: No restrictions",
                    "Under Battery saver, choose No restrictions for Saidia.",
                    listOf(Target.Screen("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                        mapOf("package_name" to "{pkg}", "package_label" to "Saidia"))),
                )
                steps += Step(
                    "lock_recents", "Lock Saidia in recent apps",
                    "Open recent apps, press and hold Saidia, and tap the lock. Clear all then leaves Saidia running.",
                    null,
                )
            }
            "samsung" -> steps += Step(
                "never_sleeping", "Never sleeping apps",
                "In Battery, open Background usage limits, then Never sleeping apps, and add Saidia.",
                // Device care's Battery page, which has Background usage limits. Android's battery
                // intent opens Samsung's usage graphs instead, and Back from there leads out
                // (Galaxy A10s, Android 11).
                listOf(Target.Screen(SAMSUNG_DEVICE_CARE, "com.samsung.android.sm.battery.ui.BatteryActivity"), Target.Battery),
            )
            "huawei" -> steps += Step(
                "app_launch", "App launch: manage manually",
                "Find Saidia, switch it to Manage manually, and leave all three switches on.",
                listOf(Target.Screen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            )
            "oppo" -> steps += Step(
                "background", "Allow background activity",
                "In App info, open Battery usage and allow background activity for Saidia.",
                listOf(Target.AppInfo),
            )
            "vivo" -> steps += Step(
                "background", "Allow high background power use",
                "In App info, open Battery and allow Saidia high background power consumption.",
                listOf(Target.AppInfo),
            )
        }
        return steps
    }
}
