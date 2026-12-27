// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

import com.matthias.valet.ui.screens.firstrun.FirstRunFlow.Left
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.AskFirst
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.Accessibility
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.FirstTask
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.Hear
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.HowItWorks
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.RestrictedSettings
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.SignIn
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.Welcome
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.Where
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.CloudAgreement
import com.matthias.valet.ui.screens.firstrun.FirstRunStep.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunFlowTest {

    @Test
    fun `a build without a client ID skips sign-in, and the GitHub download shows restricted settings`() {
        assertEquals(listOf(Welcome, Where, CloudAgreement, Setup, HowItWorks, RestrictedSettings, Accessibility, Hear, FirstTask, AskFirst), FirstRunFlow.steps(sdk = 35, fromStore = false, signInReady = false))
        assertTrue(FirstRunFlow.DIRECT_DOWNLOAD_BUILD) // the GitHub build
    }

    @Test
    fun `sign-in comes after the cloud choice once it is ready, before the agreement`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = true, signInReady = true)
        assertEquals(listOf(Welcome, Where, SignIn, CloudAgreement, Setup), steps.take(5))
        assertEquals(SignIn, FirstRunFlow.afterChoice(cloud = true, steps))
        assertEquals(Setup, FirstRunFlow.afterChoice(cloud = false, steps))
    }

    @Test
    fun `the phone skips the cloud's screens, both ways`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = false, signInReady = false)
        assertEquals(CloudAgreement, FirstRunFlow.afterChoice(cloud = true, steps))
        assertEquals(Setup, FirstRunFlow.afterChoice(cloud = false, steps))
        assertEquals(CloudAgreement, FirstRunFlow.previous(Setup, steps, cloud = true))
        assertEquals(Where, FirstRunFlow.previous(Setup, steps, cloud = false))
        assertEquals(Where, FirstRunFlow.previous(CloudAgreement, steps, cloud = true))
    }

    @Test
    fun `restricted settings only for a direct download on Android 13 and later`() {
        assertTrue(RestrictedSettings in FirstRunFlow.steps(sdk = 33, fromStore = false, directDownload = true, signInReady = false))
        assertFalse(RestrictedSettings in FirstRunFlow.steps(sdk = 32, fromStore = false, directDownload = true, signInReady = false))
        assertFalse(RestrictedSettings in FirstRunFlow.steps(sdk = 35, fromStore = true, directDownload = true, signInReady = false))
        // It comes right before the accessibility switch it unblocks.
        val steps = FirstRunFlow.steps(sdk = 34, fromStore = false, directDownload = true, signInReady = false)
        assertEquals(Accessibility, FirstRunFlow.next(RestrictedSettings, steps))
    }

    @Test
    fun `a store install is told apart from a sideload`() {
        assertTrue(FirstRunFlow.fromStore("com.android.vending"))
        assertFalse(FirstRunFlow.fromStore(null))
        assertFalse(FirstRunFlow.fromStore("com.google.android.packageinstaller"))
    }

    @Test
    fun `next and previous walk the steps and end at Home`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = false, signInReady = false)
        assertEquals(Where, FirstRunFlow.next(Welcome, steps))
        assertNull(FirstRunFlow.next(AskFirst, steps))
        assertNull(FirstRunFlow.previous(Welcome, steps))
        assertEquals(Welcome, FirstRunFlow.previous(Where, steps))
        // A step this phone skips moves on to the next one it has.
        assertEquals(CloudAgreement, FirstRunFlow.next(SignIn, steps))
    }

    @Test
    fun `a new install opens on Welcome and resumes where it stopped`() {
        assertEquals(Welcome, FirstRunFlow.opensAt(seen = false, agreed = false, saved = null))
        assertEquals(Accessibility, FirstRunFlow.opensAt(seen = false, agreed = true, saved = Accessibility))
    }

    @Test
    fun `Home once the flow was seen, or the old setup screen was agreed`() {
        assertNull(FirstRunFlow.opensAt(seen = true, agreed = false, saved = HowItWorks)) // Not now
        assertNull(FirstRunFlow.opensAt(seen = false, agreed = true, saved = null)) // an existing install
    }

    @Test
    fun `Finish setup lists what is left`() {
        assertEquals(listOf(Left.Agree, Left.Accessibility, Left.KeepRunning), FirstRunFlow.leftToDo(false, false, false, keepRunningNeeded = true))
        assertEquals(listOf(Left.KeepRunning), FirstRunFlow.leftToDo(true, true, false, keepRunningNeeded = true))
        assertTrue(FirstRunFlow.leftToDo(true, true, true, keepRunningNeeded = true).isEmpty())
    }

    @Test
    fun `battery is asked only once Android has stopped Valet`() {
        assertEquals(listOf(Left.Agree, Left.Accessibility), FirstRunFlow.leftToDo(false, false, false, keepRunningNeeded = false))
        assertTrue(FirstRunFlow.leftToDo(true, true, false, keepRunningNeeded = false).isEmpty())
    }

    @Test
    fun `stopped means connected once, never shut down, and not connected now`() {
        assertTrue(KeepRunning.stopped(seenConnected = true, shutDown = false, connected = false))
        assertFalse(KeepRunning.stopped(seenConnected = false, shutDown = false, connected = false)) // never connected yet: still setting up
        assertFalse(KeepRunning.stopped(seenConnected = true, shutDown = true, connected = false)) // the person switched it off
        assertFalse(KeepRunning.stopped(seenConnected = true, shutDown = false, connected = true))
    }

    @Test
    fun `a Finish setup row opens the setup checklist, whose phone row starts with the disclosure`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = false, directDownload = false, signInReady = false)
        assertEquals(listOf(Setup, HowItWorks, Accessibility, Hear), FirstRunFlow.cardSteps(Left.Agree, agreed = false, accessibilityOn = false, steps))
        assertEquals(Setup, FirstRunFlow.cardSteps(Left.Accessibility, agreed = true, accessibilityOn = false, steps).first())
        assertTrue(FirstRunFlow.cardSteps(Left.KeepRunning, agreed = false, accessibilityOn = false, steps).isEmpty()) // Android's own dialog
        assertEquals(HowItWorks, FirstRunFlow.phoneRowOpens(agreed = false, steps))
        assertEquals(Accessibility, FirstRunFlow.phoneRowOpens(agreed = true, steps))
        val direct = FirstRunFlow.steps(sdk = 35, fromStore = false, directDownload = true, signInReady = false)
        assertEquals(RestrictedSettings, FirstRunFlow.phoneRowOpens(agreed = true, direct))
    }

    @Test
    fun `each part of the checklist comes back to it, and the checklist goes on to practice, or Home from a card`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = false, directDownload = false, signInReady = false)
        assertEquals(Accessibility, FirstRunFlow.next(HowItWorks, steps)) // agreed: on to the switch
        assertEquals(Setup, FirstRunFlow.next(Accessibility, steps))
        assertEquals(Setup, FirstRunFlow.next(Hear, steps))
        assertEquals(Setup, FirstRunFlow.previous(HowItWorks, steps))
        assertEquals(FirstTask, FirstRunFlow.next(Setup, steps))
        assertEquals(Setup, FirstRunFlow.previous(FirstTask, steps))
        val card = FirstRunFlow.cardSteps(Left.Agree, agreed = false, accessibilityOn = false, steps)
        assertNull(FirstRunFlow.next(Setup, card))
        assertNull(FirstRunFlow.previous(Setup, card))
    }

    @Test
    fun `the checklist's Continue needs the brain, the disclosure and the switch, not the mic`() {
        assertTrue(FirstRunFlow.setupDone(brainReady = true, agreed = true, accessibilityOn = true))
        assertFalse(FirstRunFlow.setupDone(brainReady = false, agreed = true, accessibilityOn = true))
        assertFalse(FirstRunFlow.setupDone(brainReady = true, agreed = false, accessibilityOn = true))
        assertFalse(FirstRunFlow.setupDone(brainReady = true, agreed = true, accessibilityOn = false))
    }

    @Test
    fun `no task before the disclosure is agreed`() {
        assertFalse(FirstRunFlow.canStartTask(agreed = false))
        assertTrue(FirstRunFlow.canStartTask(agreed = true))
    }

    @Test
    fun `the practice screens hear what was meant`() {
        assertTrue(FirstRunFlow.asksForFlashlight("Turn on the flashlight"))
        assertTrue(FirstRunFlow.asksForFlashlight("torch on please"))
        assertFalse(FirstRunFlow.asksForFlashlight("call my mother"))
        assertTrue(FirstRunFlow.saysStop("Stop!"))
        assertTrue(FirstRunFlow.saysStop("Valet, stop it"))
        assertFalse(FirstRunFlow.saysStop("start"))
        assertTrue(FirstRunFlow.asksToSend("Send Hi to myself"))
        assertFalse(FirstRunFlow.asksToSend("say hi"))
        assertTrue(FirstRunFlow.asksToSend("say hi to myself")) // heard on the Samsung for "Send Hi to myself"
        assertTrue(FirstRunFlow.asksToSend("text hi to me"))
        assertTrue(FirstRunFlow.asksToSend("message hi to myself"))
        assertFalse(FirstRunFlow.asksToSend("hi to myself"))
    }

    @Test
    fun `the practice card takes send or yes, and cancel`() {
        assertEquals(true, FirstRunFlow.practiceAnswer("send"))
        assertEquals(true, FirstRunFlow.practiceAnswer("Yes."))
        assertEquals(false, FirstRunFlow.practiceAnswer("don't send"))
        assertEquals(false, FirstRunFlow.practiceAnswer("cancel"))
        assertNull(FirstRunFlow.practiceAnswer("hmm"))
    }
}

class SwitchReturnTest {
    @Test
    fun `Valet comes back only while it waits for its switch`() {
        assertTrue(SwitchReturn.shouldReturn(until = 2_000, now = 1_000))
        assertFalse(SwitchReturn.shouldReturn(until = 2_000, now = 3_000)) // waited too long ago
        assertFalse(SwitchReturn.shouldReturn(until = 0, now = 1_000)) // never sent to Settings
    }

    @Test
    fun `with no AI Valet may use, the choice comes back first, then the rest`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = false, directDownload = false, signInReady = false)
        assertEquals(listOf(Left.Brain, Left.Agree, Left.Accessibility),
            FirstRunFlow.leftToDo(false, false, true, keepRunningNeeded = false, brainReady = false))
        assertEquals(listOf(Where, CloudAgreement, Setup, HowItWorks, Accessibility, Hear),
            FirstRunFlow.cardSteps(Left.Brain, agreed = false, accessibilityOn = false, steps))
        assertEquals(Where, FirstRunFlow.cardSteps(Left.Brain, agreed = true, accessibilityOn = true, steps).first())
        assertFalse(FirstRunFlow.canStartTask(agreed = true, brainReady = false))
        assertTrue(FirstRunFlow.canStartTask(agreed = true))
    }

    @Test
    fun `the mic or Start before setup goes to what's missing, the switch included`() {
        assertEquals(FirstRunFlow.Left.Accessibility, FirstRunFlow.setupFirst(listOf(FirstRunFlow.Left.Accessibility), canStart = true))
        assertEquals(FirstRunFlow.Left.Agree, FirstRunFlow.setupFirst(listOf(FirstRunFlow.Left.Agree, FirstRunFlow.Left.Accessibility), canStart = false))
        assertEquals(FirstRunFlow.Left.Brain, FirstRunFlow.setupFirst(listOf(FirstRunFlow.Left.Brain, FirstRunFlow.Left.Agree, FirstRunFlow.Left.Accessibility), canStart = false))
        assertEquals(null, FirstRunFlow.setupFirst(listOf(FirstRunFlow.Left.KeepRunning), canStart = true))
        assertEquals(null, FirstRunFlow.setupFirst(emptyList(), canStart = true))
    }

    @Test
    fun `someone already signed in skips signing in, both ways`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = true, signInReady = true)
        assertEquals(CloudAgreement, FirstRunFlow.afterChoice(cloud = true, steps, signedIn = true))
        assertEquals(Where, FirstRunFlow.previous(CloudAgreement, steps, signedIn = true))
        assertEquals(SignIn, FirstRunFlow.previous(CloudAgreement, steps, signedIn = false))
        assertEquals(CloudAgreement, FirstRunFlow.next(SignIn, steps))
    }

    @Test
    fun `Home asks for sign-in on its own row, which goes straight back to Home`() {
        val steps = FirstRunFlow.steps(sdk = 35, fromStore = true, signInReady = true)
        val left = FirstRunFlow.leftToDo(true, true, true, keepRunningNeeded = false, signInNeeded = true)
        assertEquals(listOf(Left.SignIn), left)
        // The mic and Start still work: the flashlight needs no account.
        assertNull(FirstRunFlow.setupFirst(left, FirstRunFlow.canStartTask(agreed = true, brainReady = true)))
        val card = FirstRunFlow.cardSteps(Left.SignIn, agreed = true, accessibilityOn = true, steps)
        assertEquals(listOf(SignIn), card)
        assertNull(FirstRunFlow.next(SignIn, card))
        assertNull(FirstRunFlow.afterChoice(cloud = false, card))
        assertNull(FirstRunFlow.previous(SignIn, card))
    }

    @Test
    fun `an AI not chosen or agreed yet comes before signing in to it`() {
        assertEquals(listOf(Left.Brain), FirstRunFlow.leftToDo(true, true, true, keepRunningNeeded = false, brainReady = false, signInNeeded = true))
    }

    @Test fun `Home doesn't say twice what the brain needs`() {
        fun left(brainReady: Boolean, signInNeeded: Boolean) =
            FirstRunFlow.leftToDo(agreed = true, accessibilityOn = true, backgroundAllowed = false, keepRunningNeeded = true, brainReady = brainReady, signInNeeded = signInNeeded)
        assertTrue(FirstRunFlow.rowSaysBrain(left(brainReady = false, signInNeeded = true)))
        assertTrue(FirstRunFlow.rowSaysBrain(left(brainReady = true, signInNeeded = true)))
        // The row is about something else, or there's none: a brain that can't run still gets its own line.
        assertFalse(FirstRunFlow.rowSaysBrain(left(brainReady = true, signInNeeded = false)))
        assertFalse(FirstRunFlow.rowSaysBrain(emptyList()))
    }

    @Test fun `the Brain screen says nothing to set up only when that's so`() {
        val nothing = "Nothing to set up"
        assertTrue(com.matthias.valet.ui.screens.valetCloudLine(null, signInNeeded = false).startsWith(nothing))
        assertFalse(nothing in com.matthias.valet.ui.screens.valetCloudLine(null, signInNeeded = true))
        assertTrue(com.matthias.valet.ui.screens.valetCloudLine("No relay", signInNeeded = true).startsWith("No relay. "))
    }

    /** Android 15 (emulator): App info has no menu until the block was seen once in Accessibility. */
    @Test
    fun `restricted settings, the block is seen in Accessibility before App info`() {
        assertEquals(RestrictedPart.SeeBlock, restrictedPart(accessibilityOn = false, beenToAccessibility = false))
        assertEquals(RestrictedPart.Allow, restrictedPart(accessibilityOn = false, beenToAccessibility = true))
        assertEquals(RestrictedPart.Done, restrictedPart(accessibilityOn = true, beenToAccessibility = false))
        assertTrue("App was denied access" in RESTRICTED_HINT && "Controlled by Restricted Setting" in RESTRICTED_HINT)
    }
}
