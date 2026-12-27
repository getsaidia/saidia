// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.ReadAloud.Choice
import com.matthias.valet.voice.ReadAloud.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a model's answer is read aloud: the rule's order, and what can only block speech. */
class ReadAloudTest {

    private val private = ReadAloud.Situation(silent = false, locked = false, talkBack = false, safeSource = false,
        byVoice = false, privateRoute = false, choice = Choice.ASK, style = ReadAloud.Style.NATURAL) // the Natural tests; Ask first below
    private val jordan = "Jordan says see you at 6."

    private val askFirst = private.copy(style = ReadAloud.Style.ASK_FIRST)

    @Test
    fun `Ask first is the default and asks even for chat and safe apps`() {
        assertEquals(ReadAloud.Style.ASK_FIRST, ReadAloud.Style.of(null))
        assertEquals(ReadAloud.Style.ASK_FIRST, ReadAloud.Situation(silent = false, locked = false, talkBack = false, safeSource = true,
            byVoice = true, privateRoute = false, choice = Choice.ASK).style)
        val chat = askFirst.copy(safeSource = true, byVoice = true, source = ReadAloud.HOME_SCREEN)
        assertEquals(Plan.Ask(ReadAloud.HOME_SCREEN), ReadAloud.plan("A haiku has three lines.", chat))
        assertEquals(Plan.Ask("Settings"), ReadAloud.plan("Bluetooth is on.", chat.copy(source = "Settings")))
        assertEquals("Done. It's from your home screen. Want me to read it?", VoiceLines.forAnswer(Plan.Ask(ReadAloud.HOME_SCREEN)))
    }

    @Test
    fun `in both styles codes, the lock, Silent and Never hold`() {
        for (style in ReadAloud.Style.entries) {
            val s = private.copy(style = style, safeSource = true)
            assertEquals(style.name, Plan.Withheld, ReadAloud.plan("Your code is 482913", s))
            assertEquals(style.name, Plan.Quiet, ReadAloud.plan(jordan, s.copy(silent = true)))
            assertEquals(style.name, Plan.Locked, ReadAloud.plan(jordan, s.copy(safeSource = false, locked = true)))
            assertEquals(style.name, Plan.Point(offerRead = false, source = "Gmail"),
                ReadAloud.plan(jordan, s.copy(safeSource = false, choice = Choice.NEVER, source = "Gmail")))
        }
        // Ask first: even a safe app's answer is private on a locked phone.
        assertEquals(Plan.Locked, ReadAloud.plan("Bluetooth is on.", askFirst.copy(safeSource = true, locked = true)))
    }

    @Test
    fun `the source is what Valet saw, named for each style`() {
        val names = mapOf("com.whatsapp" to "WhatsApp", "com.android.settings" to "Settings")
        val label = { p: String -> names[p] }
        assertEquals(ReadAloud.HOME_SCREEN, ReadAloud.sourceName(emptyList(), ReadAloud.Style.ASK_FIRST, false, label))
        assertEquals(ReadAloud.HOME_SCREEN, ReadAloud.sourceName(listOf(com.matthias.valet.BuildConfig.APPLICATION_ID), ReadAloud.Style.ASK_FIRST, false, label))
        assertEquals("Settings", ReadAloud.sourceName(listOf("com.android.settings"), ReadAloud.Style.ASK_FIRST, false, label))
        assertEquals("WhatsApp", ReadAloud.sourceName(listOf("com.android.settings", "com.whatsapp"), ReadAloud.Style.ASK_FIRST, false, label))
        assertEquals("Quick Settings", ReadAloud.sourceName(listOf("com.android.systemui"), ReadAloud.Style.ASK_FIRST, true, label))
        assertEquals("your notifications", ReadAloud.sourceName(listOf("com.android.systemui"), ReadAloud.Style.ASK_FIRST, false, label))
        // Natural asks only about private apps, so it names only those.
        assertEquals("WhatsApp", ReadAloud.sourceName(listOf("com.whatsapp", "com.android.settings"), ReadAloud.Style.NATURAL, false, label))
        assertNull(ReadAloud.sourceName(listOf("com.android.settings"), ReadAloud.Style.NATURAL, false, label))
    }

    @Test
    fun `the order is silent, a code, TalkBack, a safe answer, then locked`() {
        assertEquals(Plan.Quiet, ReadAloud.plan(jordan, private.copy(silent = true, locked = true)))
        assertEquals(Plan.ToTalkBack, ReadAloud.plan(jordan, private.copy(talkBack = true, safeSource = true)))
        assertEquals(Plan.Speak("Bluetooth is on."), ReadAloud.plan("Bluetooth is on.", private.copy(safeSource = true)))
        // An ordinary answer may be said on a locked phone; a private one never.
        assertEquals(Plan.Speak("Bluetooth is on."), ReadAloud.plan("Bluetooth is on.", private.copy(safeSource = true, locked = true)))
        assertEquals(Plan.Locked, ReadAloud.plan(jordan, private.copy(locked = true, byVoice = true, privateRoute = true, choice = Choice.HEADPHONES)))
    }

    @Test
    fun `chat is said aloud, a run that opened nothing is chat`() {
        assertTrue(ReadAloud.safeSource(emptyList(), shadeRead = false))
        val chat = private.copy(safeSource = ReadAloud.safeSource(emptyList(), shadeRead = false))
        assertEquals(Plan.Speak("A haiku has three lines."), ReadAloud.plan("A haiku has three lines.", chat))
    }

    @Test
    fun `a private answer says where it's from and asks, spoken or typed`() {
        assertEquals(Plan.Ask("WhatsApp"), ReadAloud.plan(jordan, private.copy(byVoice = true, source = "WhatsApp")))
        assertEquals(Plan.Ask(null), ReadAloud.plan(jordan, private))
        // Never: no question, and no Read it on screen.
        assertEquals(Plan.Point(offerRead = false, source = "Gmail"),
            ReadAloud.plan(jordan, private.copy(byVoice = true, choice = Choice.NEVER, source = "Gmail")))
    }

    @Test
    fun `a login code is never read, not on headphones nor from a safe app`() {
        for (a in listOf("Your verification code is 482913.", "The WhatsApp code is 123-456", "OTP: 4821", "Your sign-in code: 55 1290 no, it's 551290", "829104")) {
            assertTrue(a, ReadAloud.loginCode(a))
            assertEquals(a, Plan.Withheld, ReadAloud.plan(a, private.copy(safeSource = true, byVoice = true, privateRoute = true, choice = Choice.HEADPHONES)))
        }
        for (a in listOf("Battery is at 82%.", "Your alarm is set for 6:30.", "It's 2026.", "Bluetooth is on.", "The meeting is at 1400 in room 2"))
            assertFalse(a, ReadAloud.loginCode(a))
    }

    @Test
    fun `headphones read without asking only when chosen, asked by voice, and the sound is private`() {
        val phones = private.copy(byVoice = true, privateRoute = true, choice = Choice.HEADPHONES)
        assertEquals(Plan.Speak(jordan), ReadAloud.plan(jordan, phones))
        assertEquals(Plan.Ask(), ReadAloud.plan(jordan, phones.copy(privateRoute = false)))
        assertEquals(Plan.Ask(), ReadAloud.plan(jordan, phones.copy(byVoice = false)))
        assertEquals(Plan.Ask(), ReadAloud.plan(jordan, phones.copy(choice = Choice.ASK)))
        // Never wins over headphones.
        assertEquals(Plan.Point(offerRead = false), ReadAloud.plan(jordan, phones.copy(choice = Choice.NEVER)))
    }

    @Test
    fun `a safe source with private-looking text is treated as private`() {
        val safe = private.copy(safeSource = true)
        for (a in listOf("Your Wi-Fi password is on the card: call 0800 000 0199", "Write to matthias@example.com",
                "See https://example.com/x")) {
            assertTrue(a, ReadAloud.vetoed(a))
            assertEquals(a, Plan.Ask(), ReadAloud.plan(a, safe))
        }
        for (a in listOf("Bluetooth is on.", "Your alarm is set for 6:30.", "Dark mode is off", "Battery saver turns on at 15%")) {
            assertFalse(a, ReadAloud.vetoed(a))
        }
    }

    @Test
    fun `only the short list of apps counts as safe, and never the shade`() {
        assertTrue(ReadAloud.safeSource(listOf("com.android.settings", com.matthias.valet.BuildConfig.APPLICATION_ID), shadeRead = false))
        assertFalse(ReadAloud.safeSource(listOf("com.android.settings"), shadeRead = true))
        assertFalse(ReadAloud.safeSource(listOf("com.android.settings", "com.whatsapp"), shadeRead = false))
        assertFalse(ReadAloud.safeSource(listOf("com.android.systemui"), shadeRead = false))
        assertFalse(ReadAloud.safeSource(listOf("com.google.android.apps.nexuslauncher"), shadeRead = false))
    }

    @Test
    fun `Quick Settings is safe only when the model opened it and never the notifications`() {
        val run = listOf("com.android.systemui", "com.android.settings")
        assertTrue(ReadAloud.safeSource(run, shadeRead = false, quickSettings = true))
        assertFalse(ReadAloud.safeSource(run, shadeRead = false, quickSettings = false))
        assertFalse(ReadAloud.safeSource(run, shadeRead = true, quickSettings = true))
    }

    @Test
    fun `long answers are clipped and the rest is pointed at`() {
        val long = (1..60).joinToString(" ") { "word$it" }
        val said = ReadAloud.clip(long)
        assertTrue(said.startsWith("word1 word2"))
        assertTrue(said.endsWith("The rest is on screen."))
        assertFalse(said.contains("word41"))
        assertEquals("Dark mode is on.", ReadAloud.clip("  Dark mode is on. "))
    }

    @Test
    fun `yes and no`() {
        for (y in listOf("yes", "Yeah", "yes please", "sure", "go ahead", "read it", "okay")) assertEquals(y, true, ReadAloud.yesOrNo(y))
        for (n in listOf("no", "No thanks", "not now", "don't", "nope", "stop")) assertEquals(n, false, ReadAloud.yesOrNo(n))
        assertNull(ReadAloud.yesOrNo("what time is it"))
        assertEquals(false, ReadAloud.yesOrNo("no, don't read it"))
    }

    @Test
    fun `the setting defaults to Ask first`() {
        assertEquals(Choice.ASK, Choice.of(null))
        assertEquals(Choice.ASK, Choice.of("something old"))
        assertEquals(Choice.HEADPHONES, Choice.of("headphones"))
    }

    @Test
    fun `what's said never quotes a private answer unasked`() {
        assertEquals("Done. Want me to read it?", VoiceLines.forAnswer(Plan.Ask()))
        assertEquals("Done. It's from WhatsApp. Want me to read it?", VoiceLines.forAnswer(Plan.Ask("WhatsApp")))
        assertEquals("Done", VoiceLines.forAnswer(Plan.Point(false)))
        assertEquals("Done. It's from Gmail", VoiceLines.forAnswer(Plan.Point(false, "Gmail")))
        assertEquals("Done. It has a code in it, so I won't read it aloud", VoiceLines.forAnswer(Plan.Withheld))
        assertEquals("Done. Unlock your phone to see the answer", VoiceLines.forAnswer(Plan.Locked))
        assertNull(VoiceLines.forAnswer(Plan.ToTalkBack))
        assertNull(VoiceLines.forAnswer(Plan.Quiet))
        assertEquals("Bluetooth is on.", VoiceLines.forAnswer(Plan.Speak("Bluetooth is on.")))
        val lead = VoiceLines.countLead(3)
        assertEquals("You have 3 notifications. Want me to read the summary?", VoiceLines.forAnswer(Plan.Ask(), lead, notifications = true))
        assertEquals("You have 1 notification", VoiceLines.countLead(1))
        // No more "The answer is on screen" (ruling 5).
        assertEquals("Done", VoiceLines.forOutcome("done", shown = true))
    }

    @Test fun `an inbox row is read straight out with its sender, anything else asks and names the sender`() {
        val row = askFirst.copy(source = "TechCabal", listRow = true)
        assertEquals(ReadAloud.Plan.Speak("It's from TechCabal: Your weekly digest"), ReadAloud.plan("Your weekly digest", row))
        // No sender matched: just the subject.
        assertEquals(ReadAloud.Plan.Speak("Your weekly digest"), ReadAloud.plan("Your weekly digest", row.copy(source = null)))
        // The answer already starts with the sender: not twice.
        assertEquals(ReadAloud.Plan.Speak("TechCabal: Your weekly digest"), ReadAloud.plan("TechCabal: Your weekly digest", row))
        // The lock, a login code, Never, and private-looking text still win.
        assertEquals(ReadAloud.Plan.Locked, ReadAloud.plan("Your weekly digest", row.copy(locked = true)))
        assertEquals(ReadAloud.Plan.Withheld, ReadAloud.plan("Your login code is 482193", row))
        assertEquals(ReadAloud.Plan.Point(offerRead = false, source = "TechCabal"),
            ReadAloud.plan("Your weekly digest", row.copy(choice = ReadAloud.Choice.NEVER)))
        assertEquals(ReadAloud.Plan.Ask("TechCabal"), ReadAloud.plan("Call me on 0800 000 4567", row))
        // An opened email or a chat asks, naming the sender.
        val body = askFirst.copy(source = "TechCabal")
        assertEquals(ReadAloud.Plan.Ask("TechCabal"), ReadAloud.plan("Your weekly digest", body))
        assertEquals("Done. It's from TechCabal. Want me to read it?", VoiceLines.forAnswer(ReadAloud.Plan.Ask("TechCabal")))
        assertEquals("Done. Want me to read it?", VoiceLines.forAnswer(ReadAloud.Plan.Ask(null)))
    }

    @Test fun `with no sender, only a place is named, never an app`() {
        assertEquals(ReadAloud.HOME_SCREEN, ReadAloud.sourceName(emptyList(), ReadAloud.Style.ASK_FIRST, false) { null })
        assertEquals(null, ReadAloud.sourceName(listOf("com.google.android.gm"), ReadAloud.Style.ASK_FIRST, false) { null })
    }

    @Test
    fun `a chat answer is said in full in every style, locked too, but never silent, to TalkBack or with a code`() {
        val chat = private.copy(style = ReadAloud.Style.ASK_FIRST, chat = true)
        val joke = "Why did the phone wear glasses? It lost its contacts."
        assertEquals(ReadAloud.Plan.Speak(joke), ReadAloud.plan(joke, chat))
        assertEquals(ReadAloud.Plan.Speak(joke), ReadAloud.plan(joke, chat.copy(locked = true)))
        assertEquals(ReadAloud.Plan.Speak(joke), ReadAloud.plan(joke, chat.copy(choice = Choice.NEVER)))
        assertEquals(ReadAloud.Plan.Quiet, ReadAloud.plan(joke, chat.copy(silent = true)))
        assertEquals(ReadAloud.Plan.ToTalkBack, ReadAloud.plan(joke, chat.copy(talkBack = true)))
        assertEquals(ReadAloud.Plan.Withheld, ReadAloud.plan("Your code is 482913", chat))
        // Not chat: Ask first still asks.
        assertTrue(ReadAloud.plan(joke, private.copy(style = ReadAloud.Style.ASK_FIRST)) is ReadAloud.Plan.Ask)
    }

}

class CloudAgreementLinesTest {
    @Test
    fun `a run stopped before the cloud agreement says so, not that the model was out of reach`() {
        assertEquals("The cloud needs your OK first. Open Saidia to give it", VoiceLines.forOutcome("cloud_not_agreed"))
        assertEquals("Didn\u2019t finish \u00b7 the cloud needs your OK first",
            com.matthias.valet.data.RunLogs.detail(com.matthias.valet.data.RunStatus.Failed, "cloud_not_agreed", 0, "0:00"))
    }

}

class FlashlightLineTest {
    @Test
    fun `the flashlight says which way it went`() {
        val on = org.json.JSONObject().put("action", "shortcut").put("name", "torch").put("on", true)
        val off = org.json.JSONObject().put("action", "shortcut").put("name", "torch").put("on", false)
        assertEquals("Flashlight on", VoiceLines.forOutcome("pattern", on))
        assertEquals("Flashlight off", VoiceLines.forOutcome("pattern", off))
    }

}
