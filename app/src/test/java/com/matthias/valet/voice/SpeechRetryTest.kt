// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.SpeechChoice.Recogniser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechRetryTest {

    @Test
    fun `the phone's recogniser with no offline model is asked again online, once`() {
        assertTrue(SpeechChoice.retryOnline(Recogniser.DEFAULT_ASK_FIRST, offline = true, SpeechChoice.ERROR_LANGUAGE_UNAVAILABLE))
        assertTrue(SpeechChoice.retryOnline(Recogniser.DEFAULT_ASK_FIRST, offline = true, SpeechChoice.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertFalse(SpeechChoice.retryOnline(Recogniser.DEFAULT_ASK_FIRST, offline = false, SpeechChoice.ERROR_LANGUAGE_UNAVAILABLE))
    }

    @Test
    fun `the on-device recogniser never goes online, and other errors aren't retried`() {
        assertFalse(SpeechChoice.retryOnline(Recogniser.ON_DEVICE, offline = true, SpeechChoice.ERROR_LANGUAGE_UNAVAILABLE))
        assertFalse(SpeechChoice.retryOnline(Recogniser.DEFAULT_ASK_FIRST, offline = true, 7)) // ERROR_NO_MATCH
    }
}

class SpeechFallbackTest {
    private val unsupported = SpeechChoice.ERROR_LANGUAGE_NOT_SUPPORTED

    @Test
    fun `an English variant the phone's model lacks tries US English on the phone first`() {
        assertEquals(SpeechChoice.Fallback.TRY_EN_US, SpeechChoice.fallback(Recogniser.ON_DEVICE, unsupported, "en-NG", defaultOk = false, defaultAvailable = true))
    }

    @Test
    fun `then the phone's speech service, only if the person agreed, else a plain question`() {
        assertEquals(SpeechChoice.Fallback.PHONE_SERVICE, SpeechChoice.fallback(Recogniser.ON_DEVICE, unsupported, "en-US", defaultOk = true, defaultAvailable = true))
        assertEquals(SpeechChoice.Fallback.ASK_FOR_PHONE_SERVICE, SpeechChoice.fallback(Recogniser.ON_DEVICE, unsupported, "en-US", defaultOk = false, defaultAvailable = true))
        assertEquals(SpeechChoice.Fallback.ASK_FOR_PHONE_SERVICE, SpeechChoice.fallback(Recogniser.ON_DEVICE, unsupported, "yo-NG", defaultOk = false, defaultAvailable = true))
        assertEquals(SpeechChoice.Fallback.NONE, SpeechChoice.fallback(Recogniser.ON_DEVICE, unsupported, "en-US", defaultOk = true, defaultAvailable = false))
    }

    @Test
    fun `other errors and the phone's own recogniser have no language fallback`() {
        assertEquals(SpeechChoice.Fallback.NONE, SpeechChoice.fallback(Recogniser.ON_DEVICE, 7, "en-NG", defaultOk = true, defaultAvailable = true))
        assertEquals(SpeechChoice.Fallback.NONE, SpeechChoice.fallback(Recogniser.DEFAULT_ASK_FIRST, unsupported, "en-NG", defaultOk = true, defaultAvailable = true))
    }

    @Test
    fun `the question names the phone's language`() {
        assertTrue(SpeechChoice.askPhoneService("en-NG").contains("English (Nigeria)"))
    }
}

class VoiceCheckTest {
    private fun check(installed: List<String>?, supported: List<String>? = emptyList(), pending: List<String>? = emptyList(),
                      wanted: String = "en-NG", ok: Boolean = false, available: Boolean = true) =
        SpeechChoice.check(Recogniser.ON_DEVICE, wanted, installed, supported, pending, ok, available)

    @Test
    fun `the phone's own language on the phone just works`() {
        assertEquals(SpeechChoice.Ready.READY, check(listOf("en-NG", "en-US")).ready)
        assertEquals(SpeechChoice.Ready.READY, check(installed = null).ready) // can't tell before Android 13: try
    }

    @Test
    fun `a missing model that can be downloaded is downloaded`() {
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.DOWNLOADING, "en-NG"), check(emptyList(), supported = listOf("en-NG")))
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.DOWNLOADING, "en-NG"), check(emptyList(), pending = listOf("en-NG")))
    }

    @Test
    fun `with the phone's speech service allowed, it listens at once while the model downloads`() {
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.PHONE_SERVICE, "en-NG", fetch = "en-NG"), check(emptyList(), supported = listOf("en-NG"), ok = true))
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.PHONE_SERVICE, "en-NG", fetch = "en-US"), check(listOf("fr-FR"), pending = listOf("en-US"), ok = true))
        // No phone service on this phone: wait for the model, as before.
        assertEquals(SpeechChoice.Ready.DOWNLOADING, check(emptyList(), supported = listOf("en-NG"), ok = true, available = false).ready)
        assertNull(SpeechChoice.checkLine(check(emptyList(), supported = listOf("en-NG"), ok = true), "en-NG"))
    }

    @Test
    fun `else another English on the phone, then one that can be downloaded`() {
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.OTHER_LANGUAGE, "en-GB"), check(listOf("en-US", "en-GB", "fr-FR")))
        assertEquals(SpeechChoice.Check(SpeechChoice.Ready.DOWNLOADING, "en-US"), check(listOf("fr-FR"), supported = listOf("de-DE", "en-US")))
    }

    @Test
    fun `else the phone's speech service with the person's OK, else no voice`() {
        assertEquals(SpeechChoice.Ready.ASK_PHONE_SERVICE, check(listOf("fr-FR")).ready)
        assertEquals(SpeechChoice.Ready.PHONE_SERVICE, check(listOf("fr-FR"), ok = true).ready)
        assertEquals(SpeechChoice.Ready.NONE, check(listOf("fr-FR"), available = false).ready)
        assertEquals(SpeechChoice.Ready.ASK_PHONE_SERVICE,
            SpeechChoice.check(Recogniser.DEFAULT_ASK_FIRST, "en-NG", null, null, null, defaultOk = false, defaultAvailable = true).ready)
        assertEquals(SpeechChoice.Ready.NONE, SpeechChoice.check(Recogniser.NONE, "en-NG", null, null, null, true, true).ready)
    }

    @Test
    fun `the lines say it plainly, with language names`() {
        val other = SpeechChoice.checkLine(SpeechChoice.Check(SpeechChoice.Ready.OTHER_LANGUAGE, "en-GB"), "en-NG")!!
        assertTrue(other.contains("English (Nigeria)") && other.contains("English (United Kingdom)"))
        assertEquals(null, SpeechChoice.checkLine(SpeechChoice.Check(SpeechChoice.Ready.READY, "en-NG"), "en-NG"))
        assertTrue(SpeechChoice.checkLine(SpeechChoice.Check(SpeechChoice.Ready.NONE, "en-NG"), "en-NG")!!.contains("type"))
    }
}

class StartLanguageTest {
    @Test
    fun `listening starts in the language the check found on the phone`() {
        assertEquals("en-US", SpeechChoice.startLanguage(SpeechChoice.Check(SpeechChoice.Ready.OTHER_LANGUAGE, "en-US")))
        assertEquals("en-NG", SpeechChoice.startLanguage(SpeechChoice.Check(SpeechChoice.Ready.READY, "en-NG")))
    }

    @Test
    fun `nothing on the phone to start in means ask again at the tap`() {
        assertEquals(null, SpeechChoice.startLanguage(SpeechChoice.Check(SpeechChoice.Ready.DOWNLOADING, "en-NG")))
        assertEquals(null, SpeechChoice.startLanguage(SpeechChoice.Check(SpeechChoice.Ready.ASK_PHONE_SERVICE, "en-NG")))
    }

    @Test
    fun `a recogniser that wasn't ready isn't a miss, and no speech is`() {
        for (code in listOf(8, 10, 11)) org.junit.Assert.assertTrue("$code", SpeechChoice.notReady(code))
        for (code in listOf(6, 7, 12, 13)) org.junit.Assert.assertFalse("$code", SpeechChoice.notReady(code)) // timeout, no match, language
    }
}
