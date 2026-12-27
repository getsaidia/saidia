// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

/**
 * The first-run flow from the sign-up research ("Saidia sign up and onboarding flow", "The recommended flow, screen by screen"), as drawn in the redesign mockup.
 * The order follows the report's numbering; Home (its screen 9) is the app's own Home screen.
 *
 * Plain Kotlin, no Android, so the order and the "Finish setup" rules are unit-tested.
 */
enum class FirstRunStep {
    Welcome,            // 1: the logo, one line, Get started
    Where,              // 2: "Use on this phone only" or "Use Saidia Cloud"
    SignIn,             // 2a, cloud only: Google sign-in, in builds that have it ([FirstRunFlow.SIGN_IN_READY])
    CloudAgreement,     // 2b, cloud only: the agreement before any screen text goes to the cloud
    Setup,              // 3: one checklist of what every task needs; its rows open the parts below
    HowItWorks,         // part: the prominent disclosure, I agree / Not now
    RestrictedSettings, // part: direct-download builds on Android 13+ only, behind [FirstRunFlow.DIRECT_DOWNLOAD_BUILD]
    Accessibility,      // part
    Hear,               // part: microphone, then notifications
    FirstTask,          // 4: the flashlight, then a practice Stop
    AskFirst,           // 5: a practice approval card
}

object FirstRunFlow {

    /** Whether this build has Google sign-in: a relay and a client ID. Without, the step is skipped. */
    val SIGN_IN_READY: Boolean get() = com.matthias.valet.brain.CloudAccount.IN_BUILD

    /**
     * Screen 4, "Allow restricted settings", exists only if Valet ships as a direct download.
     * On for the GitHub download. This is that build only: whether a
     * store build ships, and with what, is still open.
     */
    const val DIRECT_DOWNLOAD_BUILD = true

    /** The stores whose installs Android 13+ doesn't guard with "restricted settings". */
    val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.market", "com.heytap.market", "com.oppo.market", "com.bbk.appstore", "com.amazon.venezia")

    fun fromStore(installer: String?): Boolean = installer != null && installer in STORES

    /** The steps this phone sees, in order. */
    fun steps(
        sdk: Int,
        fromStore: Boolean,
        signInReady: Boolean = SIGN_IN_READY,
        directDownload: Boolean = DIRECT_DOWNLOAD_BUILD,
    ): List<FirstRunStep> = FirstRunStep.entries.filter {
        when (it) {
            FirstRunStep.SignIn -> signInReady
            FirstRunStep.RestrictedSettings -> directDownload && sdk >= 33 && !fromStore
            else -> true
        }
    }

    /**
     * The setup checklist's parts ([FirstRunStep.Setup]): each is opened from a row and comes back
     * to the checklist, so the walk through the flow skips them (every basic a task needs, set up in one place before Home).
     */
    val SETUP_PARTS = setOf(FirstRunStep.HowItWorks, FirstRunStep.RestrictedSettings, FirstRunStep.Accessibility,
        FirstRunStep.Hear)

    /**
     * The step after [step], or null when the next thing is Home. A part goes on to the next part
     * of its row (the disclosure, then restricted settings where needed, then the switch), else
     * back to the checklist; the checklist goes on past its parts.
     */
    fun next(step: FirstRunStep, steps: List<FirstRunStep>): FirstRunStep? {
        when (step) {
            FirstRunStep.HowItWorks -> return if (FirstRunStep.RestrictedSettings in steps) FirstRunStep.RestrictedSettings else FirstRunStep.Accessibility
            FirstRunStep.RestrictedSettings -> return FirstRunStep.Accessibility
            FirstRunStep.Accessibility, FirstRunStep.Hear -> return FirstRunStep.Setup
            else -> {}
        }
        val walk = steps.filter { it !in SETUP_PARTS }
        val i = walk.indexOf(step)
        return if (i < 0) walk.firstOrNull { it > step } else walk.getOrNull(i + 1)
    }

    /** The cloud-only steps, which "Use on this phone only" skips. */
    val CLOUD_ONLY = setOf(FirstRunStep.SignIn, FirstRunStep.CloudAgreement)

    /**
     * The step after the choice on screen 2: the cloud's steps, or straight past them for the
     * phone. [signedIn]: someone already is, so signing in is skipped.
     */
    fun afterChoice(cloud: Boolean, steps: List<FirstRunStep>, signedIn: Boolean = false): FirstRunStep? {
        var s = next(FirstRunStep.Where, steps)
        while (s != null && ((!cloud && s in CLOUD_ONLY) || (signedIn && s == FirstRunStep.SignIn))) s = next(s, steps)
        return s
    }

    /**
     * The step before [step], or null on the first one (Back then leaves the app, as usual).
     * [cloud]: Valet Cloud was chosen; otherwise Back skips the cloud-only steps. [signedIn]:
     * Back skips signing in, which is done.
     */
    fun previous(step: FirstRunStep, steps: List<FirstRunStep>, cloud: Boolean = true, signedIn: Boolean = false): FirstRunStep? {
        if (step in SETUP_PARTS) return FirstRunStep.Setup // a part: back to the checklist
        val walk = steps.filter { it !in SETUP_PARTS }
        var i = walk.indexOf(step) - 1
        while (i >= 0 && ((!cloud && walk[i] in CLOUD_ONLY) || (signedIn && walk[i] == FirstRunStep.SignIn))) i--
        return if (i < 0) null else walk[i]
    }

    /**
     * What a checklist row opens: for "use your phone", the disclosure until it's agreed, then
     * restricted settings where needed, then the switch.
     */
    fun phoneRowOpens(agreed: Boolean, steps: List<FirstRunStep>): FirstRunStep = when {
        !agreed -> FirstRunStep.HowItWorks
        FirstRunStep.RestrictedSettings in steps -> FirstRunStep.RestrictedSettings
        else -> FirstRunStep.Accessibility
    }

    /**
     * The checklist's Continue: the brain is ready (an agreed cloud, or the phone's model there or
     * on its way: the practice task needs no model), and the disclosure is agreed and the switch
     * on. The microphone isn't needed: typing works too.
     */
    fun setupDone(brainReady: Boolean, agreed: Boolean, accessibilityOn: Boolean): Boolean =
        brainReady && agreed && accessibilityOn

    /**
     * Where Valet opens. [seen]: the person reached Home through the flow (finished, or "Not now"
     * on screen 3). [agreed]: the disclosure was agreed, by this flow or by the old setup screen.
     * [saved]: the step the flow was on when the app last closed. Null means Home.
     */
    fun opensAt(seen: Boolean, agreed: Boolean, saved: FirstRunStep?): FirstRunStep? = when {
        seen -> null
        agreed && saved == null -> null // agreed on the old setup screen: no first run for them
        else -> saved ?: FirstRunStep.Welcome
    }

    /** What's left, for Home's "Finish setup" card. */
    enum class Left { Brain, SignIn, Agree, Accessibility, KeepRunning }

    /**
     * [keepRunningNeeded]: Android stopped Valet in the background ([KeepRunning]); battery is asked only then.
     * [brainReady]: Valet has an AI it may use: the phone's, or a cloud the person agreed to (ruling 1).
     * Not ready after "Not now" on a phone that can't run the model: the choice comes back first.
     * [signInNeeded]: Saidia Cloud is the AI, agreed to, and nobody is signed in (or it lapsed).
     */
    fun leftToDo(agreed: Boolean, accessibilityOn: Boolean, backgroundAllowed: Boolean, keepRunningNeeded: Boolean,
                 brainReady: Boolean = true, signInNeeded: Boolean = false): List<Left> = buildList {
        if (!brainReady) add(Left.Brain)
        else if (signInNeeded) add(Left.SignIn)
        if (!agreed) add(Left.Agree)
        if (!accessibilityOn) add(Left.Accessibility)
        if (!backgroundAllowed && keepRunningNeeded) add(Left.KeepRunning)
    }

    /** Whether the row (the first of [left]) already says what the brain needs, so Home's "Not ready" line doesn't too. */
    fun rowSaysBrain(left: List<Left>): Boolean = left.firstOrNull().let { it == Left.Brain || it == Left.SignIn }

    /**
     * The steps a "Finish setup" row opens, after which Valet goes back to Home: only what that
     * row needs, not the whole flow again. Empty for a row that opens Android's own dialog
     * instead (keep running). The disclosure always comes first: Play requires it before the
     * accessibility switch, and Valet needs the switch for any task.
     */
    fun cardSteps(left: Left, agreed: Boolean, accessibilityOn: Boolean, steps: List<FirstRunStep>): List<FirstRunStep> {
        if (left == Left.KeepRunning) return emptyList()
        if (left == Left.SignIn) return listOf(FirstRunStep.SignIn)
        // The checklist, with its parts (each comes back to it), and the choice first if no AI is set.
        return buildList {
            if (left == Left.Brain) addAll(steps.filter { it == FirstRunStep.Where || it in CLOUD_ONLY })
            add(FirstRunStep.Setup)
            addAll(steps.filter { it in SETUP_PARTS })
        }
    }

    /**
     * What the mic or Start must finish first, or null: the brain or the agreement, then the
     * accessibility switch, which every task needs. Before, the mic with the switch off showed
     * only a small note and said nothing ("Can you hear me" got no response). Not signing in ([Left.SignIn]): Saidia
     * does the flashlight, opening apps
     * or the battery itself, and only a task that needs the model asks for it.
     */
    fun setupFirst(left: List<Left>, canStart: Boolean): Left? =
        if (!canStart) left.firstOrNull { it == Left.Brain || it == Left.Agree } ?: left.firstOrNull { it == Left.Accessibility }
        else left.firstOrNull { it == Left.Accessibility }

    /** Said and shown when the mic or Start is used before setup is done ([setupFirst]). Draft. */
    const val SETUP_FIRST = "Saidia isn’t set up yet. Let’s finish setup first."

    /** A task can start only once the disclosure is agreed; until then Home's Start brings it back. */
    fun canStartTask(agreed: Boolean, brainReady: Boolean = true) = agreed && brainReady

    // ----- what the person said on the practice screens -----

    private fun words(heard: String) = heard.lowercase().replace(Regex("[^a-z' ]"), " ").split(' ').filter { it.isNotBlank() }

    /** Screen 7: the person asked for the flashlight (or the torch, or "the light"). */
    fun asksForFlashlight(heard: String): Boolean = words(heard).any { it == "flashlight" || it == "torch" || it == "light" }

    /** Screen 7's practice Stop: "stop", "stop it", "Felix, stop". */
    fun saysStop(heard: String): Boolean = "stop" in words(heard)

    /** Screen 8: "Send Hi to myself", or anything with "send" in it. */
    fun asksToSend(heard: String): Boolean {
        val w = words(heard)
        // "Send Hi to myself" was heard as "say hi to myself" (Google's speech service, a Nigerian English speaker): a message word aimed at "myself" counts too.
        return "send" in w || (w.any { it in SEND_LIKE } && ("myself" in w || "me" in w))
    }

    private val SEND_LIKE = setOf("say", "said", "text", "message", "tell", "sent")

    /** Screen 8's practice card, answered by voice: true for send, false for cancel, null otherwise. */
    fun practiceAnswer(heard: String): Boolean? {
        val w = words(heard)
        return when {
            "don't" in w || "dont" in w || "cancel" in w || "no" in w -> false
            "send" in w || "yes" in w -> true
            else -> null
        }
    }
}
