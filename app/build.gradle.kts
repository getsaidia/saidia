// SPDX-License-Identifier: AGPL-3.0-or-later
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // The code's package stays com.matthias.valet; only the installed app's ID changed (below).
    namespace = "com.matthias.valet"
    compileSdk = 35

    defaultConfig {
        // app.saidia, the full version; Saidia Lite will be app.saidia.lite.
        // Installs beside the old com.matthias.valet as a second app.
        applicationId = "app.saidia"
        minSdk = 26 // Android 8.0: covers almost every phone, and has everything stage 1 needs
        targetSdk = 35
        // Rises with every commit (git's commit count), so a newer build installs over an older one
        // by Xender or a file manager, which refuse an APK with the same versionCode. 1 without git.
        // valet.versionCodeBase (gradle.properties) is added: 0 here, higher in a repository whose
        // history starts again, so its builds are still newer than the ones before it.
        val versionCodeBase = providers.gradleProperty("valet.versionCodeBase").get().trim().toInt()
        versionCode = versionCodeBase + (runCatching {
            providers.exec {
                commandLine("git", "rev-list", "--count", "HEAD")
                isIgnoreExitValue = true
            }.standardOutput.asText.get().trim().toInt()
        }.getOrNull()?.takeIf { it > 0 } ?: 1)
        versionName = "0.1"
        // Valet Cloud's relay: -Pvalet.relayUrl=https://... or ~/.gradle/gradle.properties.
        // Empty: Valet Cloud says plainly it isn't set up in this build. An address, never a key.
        // None by default: a build from the public source has no Valet Cloud, and a fresh install starts
        // on the phone's own model. Valet's own builds set it in ~/.gradle/gradle.properties.
        val relayUrl = (providers.gradleProperty("valet.relayUrl").orNull ?: "").trim().trimEnd('/')
        buildConfigField("String", "VALET_RELAY_URL", "\"$relayUrl\"")
        // Google sign-in's *web* client ID, the one the relay checks:
        // valet.googleClientId in ~/.gradle/gradle.properties. Public, not a key. Empty: no sign-in
        // in this build, and Saidia Cloud works by the install token as before.
        val googleClientId = (providers.gradleProperty("valet.googleClientId").orNull ?: "").trim()
        buildConfigField("String", "VALET_GOOGLE_CLIENT_ID", "\"$googleClientId\"")
        // The build's commit, so testers can say which build they have (PRD "keep testers on one
        // version"): "8ff3d59", "-dirty" when built with uncommitted changes, "unknown" without git.
        val commit = runCatching {
            providers.exec {
                commandLine("git", "describe", "--always", "--dirty", "--abbrev=7", "--match=NeVeRmAtCh")
                isIgnoreExitValue = true
            }.standardOutput.asText.get().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: "unknown"
        buildConfigField("String", "GIT_COMMIT", "\"$commit\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // The signing details live in a file outside this repository; valet.releaseSigning gives its path.
    // Without it, a release build stays unsigned.
    val releaseSigning = providers.gradleProperty("valet.releaseSigning").orNull?.trim()?.takeIf { it.isNotEmpty() }?.let(::file)
    signingConfigs {
        if (releaseSigning?.isFile == true) create("release") {
            val props = Properties()
            releaseSigning.inputStream().use { stream -> props.load(stream) }
            fun need(name: String): String = props.getProperty(name)?.trim()?.takeIf { v -> v.isNotEmpty() }
                ?: throw GradleException("${releaseSigning.name} has no $name") // the name only, never a value
            storeFile = file(need("storeFile"))
            storePassword = need("storePassword")
            keyAlias = need("keyAlias")
            keyPassword = need("keyPassword")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        // Whether Valet tells Android it's an accessibility tool (isAccessibilityTool). Android 16+
        // hides views marked accessibilityDataSensitive from services that aren't: on a Pixel 7
        // Settings' Internet page read as 0 elements without it, 18 with it. Google Play allows the
        // flag only for apps built to help people with disabilities, so it's on for the person's
        // own (debug) builds and off for release, until a store release is decided.
        // Override with -Pvalet.accessibilityTool=true|false.
        val accessibilityTool = providers.gradleProperty("valet.accessibilityTool").orNull
        debug {
            resValue("bool", "valet_accessibility_tool", accessibilityTool ?: "true")
        }
        release {
            isMinifyEnabled = false
            // Phones only: x86_64 is kept in debug for the emulators (ONNX Runtime's x86_64 library alone is 45 MB). Bench
// builds start from this one, so they match.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            // Off for the public release build: Google warns about apps that declare isAccessibilityTool without being
            // built for people with disabilities, and the Play Protect appeal should stay clean. To be
            // looked at again after the appeal. On Android 16+ some views stay hidden from Saidia without it.
            resValue("bool", "valet_accessibility_tool", accessibilityTool ?: "false")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        // Release code (not debuggable, so ART compiles it as a tester's build would be), signed with
        // the debug key so it installs over a debug build: for measuring speed, such as cold start.
        // The accessibility flag as debug, so it behaves like the person's build.
        create("bench") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            resValue("bool", "valet_accessibility_tool", accessibilityTool ?: "true")
        }
    }

    // Release builds skip lint's "vital" pass: lint 31.7.3 crashes inside its own LiveData detector on this
    // Kotlin (IncompatibleClassChangeError), which failed assembleRelease. The tests still run.
    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // The model's system prompt is tools/prompt.md, copied in at build time without its notes, so the desktop test tool
// and the app always send the same words (see promptAssets below).
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/promptAssets"))
    // Bench builds get debug's test receiver, the same files (DUMP-guarded: adb's shell only), so
    // the laptop can start runs for measuring battery and speed on release code.
    sourceSets.getByName("bench") {
        java.srcDir("src/debug/java")
        manifest.srcFile("src/debug/AndroidManifest.xml")
    }

    packaging {
        // ONNX Runtime ships four ABIs: keep 64- and 32-bit ARM (the Samsung A10s runs armeabi-v7a only)
        // and x86_64 for the emulators; 32-bit x86 runs on nothing we test.
        jniLibs { excludes += setOf("lib/x86/**") }
        resources {
            // Licence and index files that several of the Claude SDK's libraries each carry.
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module", "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "/META-INF/{AL2.0,LGPL2.1}")
        }
    }
}

// Only what the model reads goes into the app: tools/prompt.md's <!-- notes --> are for us, and anyone
// can open an APK. The same rule as ModelView.prompt, which the app still applies; PromptAssetTest
// checks that the model's text is the same, byte for byte.
val promptAssets by tasks.registering {
    val source = rootProject.file("tools/prompt.md")
    val packed = layout.buildDirectory.file("generated/promptAssets/prompt.md")
    inputs.file(source)
    outputs.file(packed)
    doLast {
        val text = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(source.readText(), "").trim()
        packed.get().asFile.writeText(text)
    }
}
tasks.named("preBuild") { dependsOn(promptAssets) }
tasks.withType<Test>().configureEach { inputs.files(promptAssets) } // PromptAssetTest reads it

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Jetpack Compose: the BOM picks versions of the compose libraries that work together.
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")

    // Brains (brain/): Claude through Anthropic's official SDK, and Gemma on the phone
    // through Google's LiteRT-LM. Servers and Gemini are plain HTTP, no library.
    implementation("com.anthropic:anthropic-java:3.27.0")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    // "Hey Felix" on the phone (voice/WakeOnnx.kt): ONNX Runtime, MIT licence (its POM, 1.32.0).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    // Google sign-in for Saidia Cloud, used only in brain/GoogleSignInPlay.kt. The androidx ones are
    // Apache-2.0; googleid is under the Android SDK licence (not open source: an F-Droid build
    // would leave these three and that file out).
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Unit tests that run on the laptop, without a phone.
    testImplementation("junit:junit:4.13.2")
    // Android's built-in org.json only works on a phone; this copy lets laptop tests use it.
    testImplementation("org.json:json:20240303")
}

// ShotMaskFixturesTest: made-up test screens for the saved-screenshot blackout.
// -Psaidia.maskFixtures=DIR runs it on DIR's <name>.json + <name>.png pairs (always re-run).
tasks.withType<Test>().configureEach {
    providers.gradleProperty("saidia.maskFixtures").orNull?.let { dir ->
        systemProperty("saidia.maskFixtures", dir)
        outputs.upToDateWhen { false }
    }
}
