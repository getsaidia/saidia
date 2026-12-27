// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A wake library that kills the app does it once at most (x86_64 emulator: 14 starts, 14 crashes). */
class WakeGuardTest {
    /** Keeps only what was written when a crash could come next: commit() at once, apply() maybe never. */
    private class Disk : SharedPreferences {
        val saved = mutableMapOf<String, Any?>()
        override fun getBoolean(key: String, d: Boolean) = saved[key] as? Boolean ?: d
        override fun edit() = object : SharedPreferences.Editor {
            val todo = mutableListOf<() -> Unit>()
            override fun putBoolean(k: String, v: Boolean) = apply { todo += { saved[k] = v } }
            override fun remove(k: String) = apply { todo += { saved.remove(k) } }
            override fun commit(): Boolean { todo.forEach { it() }; return true }
            override fun apply() { if (!crashing) commit() }
            override fun putString(k: String, v: String?) = this
            override fun putStringSet(k: String, v: MutableSet<String>?) = this
            override fun putInt(k: String, v: Int) = this
            override fun putLong(k: String, v: Long) = this
            override fun putFloat(k: String, v: Float) = this
            override fun clear() = this
        }
        var crashing = false
        override fun getAll() = saved
        override fun getString(k: String, d: String?) = d
        override fun getStringSet(k: String, d: MutableSet<String>?) = d
        override fun getInt(k: String, d: Int) = d
        override fun getLong(k: String, d: Long) = d
        override fun getFloat(k: String, d: Float) = d
        override fun contains(k: String) = k in saved
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val disk = Disk().apply { saved["on"] = true }
    private val guard get() = WakeGuard(disk)

    @Before fun fresh() = WakeGuard.newProcess()

    @Test
    fun `a crash while loading turns it off at the next start, and says so once`() {
        disk.crashing = true
        guard.loading()
        disk.crashing = false
        WakeGuard.newProcess() // it died there
        assertTrue(guard.recover("on"))
        assertEquals(false, disk.saved["on"])
        assertTrue(guard.couldntStart)
        assertTrue(guard.tellOnce())
        assertFalse(guard.tellOnce())
        assertFalse(guard.recover("on")) // and only then
    }

    @Test
    fun `a load that works leaves nothing, and the switch stays on`() {
        guard.loading()
        guard.done()
        WakeGuard.newProcess()
        assertFalse(guard.recover("on"))
        assertEquals(true, disk.saved["on"])
        assertFalse(guard.couldntStart)
    }

    @Test
    fun `a load still going on in this process isn't taken for a crash`() {
        guard.loading()
        assertFalse(guard.recover("on"))
        assertEquals(true, disk.saved["on"])
    }

    @Test
    fun `turning it on again clears the line`() {
        guard.loading(); WakeGuard.newProcess(); guard.recover("on")
        guard.tryAgain()
        assertFalse(guard.couldntStart)
        assertFalse(guard.tellOnce())
    }

    @Test
    fun `the library waits for the app to open, and not at all later`() {
        assertEquals(5_000L, WakeGuard.waitMs(0))
        assertEquals(3_800L, WakeGuard.waitMs(1_200))
        assertEquals(0L, WakeGuard.waitMs(60_000))
    }

    /** The listener can't run here, so its code is checked: the library is only touched on its own thread, between the two marks. */
    @Test
    fun `the library is loaded in one place, under the marker`() {
        val code = java.io.File("src/main/java/com/matthias/valet/voice/WakeWord.kt").readText()
        assertEquals(1, Regex("""scorerFactory\(""").findAll(code).count())
        val load = code.substringAfter("private fun load(app: Context)").substringBefore("/** Called by [VoiceSession] as it ends")
        assertTrue(load.indexOf("guard.loading()") in 0 until load.indexOf("scorerFactory("))
        assertTrue(load.indexOf("scorerFactory(") < load.indexOf("guard.done()"))
        assertTrue("Thread({ load(app)" in code)
    }
}
