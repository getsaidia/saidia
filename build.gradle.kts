// SPDX-License-Identifier: AGPL-3.0-or-later
// LiteRT-LM (the on-phone brain) ships Java 25 bytecode, which AGP 8.7's own D8 can't turn into
// Android code: a newer D8/R8 does, with the same AGP.
buildscript {
    repositories { google() }
    dependencies { classpath("com.android.tools:r8:9.6.3") }
}

// Plugin versions for the whole project. Each module applies the ones it needs.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
}
