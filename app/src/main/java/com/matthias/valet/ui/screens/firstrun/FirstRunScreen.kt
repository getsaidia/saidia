// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun

// WORDING. The texts are agreed wording; a line that reads wrong in use can still change. Screen 8 is a practice
// card. Screen 4
// and the sign-in step (SignInWords) weren't shown and are still drafts: they carry the "Draft wording"
// tag in debug builds ([Page]'s draft). None of this is text the model sees.

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.matthias.valet.BuildConfig
import com.matthias.valet.R
import com.matthias.valet.brain.SignInWords
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.Pill
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import com.matthias.valet.voice.SpeechInput
import com.matthias.valet.voice.Voice
import kotlinx.coroutines.delay

/** The first task as the flow sees it: is it running, and how did it end ("done", "failed", "stopped"). */
data class FirstTaskState(val running: Boolean = false, val ended: String? = null, val message: String = "")

/** Where Valet's switch is on this phone, for screen 5's picture. */
data class AccessPath(
    val maker: String,             // "Samsung", or "your phone"
    val heading: String?,          // the Accessibility page's heading for apps; null when not known for this maker
    val restrictedHint: Boolean,   // Android 13+ and not from a store: the switch may be greyed out
)

/**
 * The first run, one step at a time. The caller keeps [step] (and saves it, so a trip to
 * Android's settings or a restart resumes it); [onStep] moves on, null meaning Home.
 */
@Composable
fun FirstRunScreen(
    step: FirstRunStep,
    steps: List<FirstRunStep>,
    onStep: (FirstRunStep?) -> Unit,
    helper: Boolean,
    onHelper: (Boolean) -> Unit,
    accessibilityOn: Boolean,
    notificationsOn: Boolean,
    path: AccessPath,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onAskHelper: () -> Unit,
    onAllowNotifications: () -> Unit,
    task: FirstTaskState,
    onRunFirstTask: (SpeechInput.Heard?) -> String?, // null: started; else why it couldn't start
    onStopTask: () -> Unit,
    onTorchOff: () -> Unit = {}, // turns the flashlight off again ("Turn off the flashlight", a Valet shortcut)
    where: WhereChoice = WhereChoice(),
    agreed: Boolean = false, // the disclosure ("How Saidia works") is agreed
) {
    val next = { onStep(FirstRunFlow.next(step, steps)) }
    // Back goes one screen back, past the cloud's screens when the phone was chosen; on Welcome it leaves the app as usual.
    val back = FirstRunFlow.previous(step, steps, where.cloud, where.signedIn)
    BackHandler(enabled = back != null) { onStep(back) }

    when (step) {
        FirstRunStep.Welcome -> Welcome(
            onStart = { onHelper(false); next() },
            onForSomeone = { onHelper(true); next() },
        )
        FirstRunStep.Where -> WhereItRuns(where,
            onPhone = { where.onPhone(); onStep(FirstRunFlow.afterChoice(cloud = false, steps)) },
            onCloud = { where.onCloud(); onStep(FirstRunFlow.afterChoice(cloud = true, steps, where.signedIn)) },
            onNotNow = onNotNow)
        FirstRunStep.SignIn -> SignInStep(where.phoneCanRun, onSignedIn = next,
            other = if (where.phoneCanRun) SignInWords.PHONE_INSTEAD to { where.onPhone(); onStep(FirstRunFlow.afterChoice(cloud = false, steps)) }
                else "Not now" to onNotNow)
        FirstRunStep.Setup -> SetupChecklist(where, agreed, accessibilityOn,
            onPhoneRow = { onStep(FirstRunFlow.phoneRowOpens(agreed, steps)) },
            onHearRow = { onStep(FirstRunStep.Hear) },
            onContinue = next)
        FirstRunStep.CloudAgreement -> CloudAgreementScreen(
            onAgree = { where.onAgreeCloud(); next() },
            // A phone that can't run the model: Not now, to Home, with nothing agreed and no task possible yet.
            other = if (where.phoneCanRun) CloudAgreement.PHONE_INSTEAD to { where.onPhone(); next() } else "Not now" to onNotNow)
        FirstRunStep.HowItWorks -> HowItWorks(helper, where.cloud, onAgree = { onAgree(); next() }, onNotNow = onNotNow)
        FirstRunStep.RestrictedSettings -> RestrictedSettings(accessibilityOn, path.heading, onOpenAccessibility, onOpenAppInfo, onContinue = next)
        FirstRunStep.Accessibility -> Accessibility(path, helper, accessibilityOn, onOpenAccessibility, onOpenAppInfo, onAskHelper, onContinue = next)
        FirstRunStep.Hear -> Hear(helper, notificationsOn, onAllowNotifications, onContinue = next)
        FirstRunStep.FirstTask -> FirstTask(accessibilityOn, task, onRunFirstTask, onStopTask, onTorchOff,
            onTurnOn = { onStep(if (FirstRunStep.RestrictedSettings in steps) FirstRunStep.RestrictedSettings else FirstRunStep.Accessibility) },
            onContinue = next)
        FirstRunStep.AskFirst -> AskFirst(onDone = next)
    }
}

// ----- the screens -----

/**
 * Screen 1: the logo, one line on what Saidia does, and that it's an AI, before it asks for
 * anything. Draft wording.
 */
@Composable
private fun Welcome(onStart: () -> Unit, onForSomeone: () -> Unit) {
    val c = Valet.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    // "I'm 18 or older" first: neither way on until it's ticked.
    var adult by rememberSaveable { mutableStateOf(!AgeCheck.due(context)) }
    Page(
        title = "",
        header = false, // the big logo below is the page's only one (no logo twice)
        draft = true,
        bottom = {
            AgeTick(adult) { adult = it }
            BigButton("Get started", onClick = { AgeCheck.confirm(context); onStart() }, enabled = adult)
            // Always there, so nothing moves under a finger when the box is ticked (emulator: a tap aimed at Get started hit the
// link that had just appeared). Off until ticked.
            LinkButton("I'm setting this up for someone", onClick = { AgeCheck.confirm(context); onForSomeone() }, enabled = adult)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ValetMark(132.dp, wave = true)
            Text("Saidia", style = ValetType.wordmark, color = c.ink, modifier = Modifier.semantics { heading() })
            Text(WELCOME_LINE, style = ValetType.bodyLarge, color = c.ink, textAlign = TextAlign.Center)
            Text("Saidia is an AI assistant.", style = ValetType.small, color = c.muted, textAlign = TextAlign.Center)
        }
    }
}

/** "I'm 18 or older" with its box; the whole line ticks it. */
@Composable
private fun AgeTick(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp)
            .toggleable(value = on, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Text(AgeCheck.LINE, style = ValetType.body, color = Valet.colors.ink)
    }
}

/**
 * Once, for an install set up before the tick existed: the same tick, and Continue on only once
 * it's given ([AgeCheck]). Back leaves the app, as on Welcome.
 */
@Composable
fun AgeConfirmScreen(onConfirmed: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var adult by rememberSaveable { mutableStateOf(false) }
    Page(
        title = AgeCheck.CONFIRM_TITLE,
        draft = true,
        bottom = {
            AgeTick(adult) { adult = it }
            BigButton("Continue", onClick = { AgeCheck.confirm(context); onConfirmed() }, enabled = adult)
        },
    ) {}
}

/** Screen 1's line. Draft. */
internal const val WELCOME_LINE = "Tell your phone what to do, by voice or typing. Saidia does it for you and asks before it sends, calls or pays."

/**
 * Screen 2's choice and what it needs to know: [cloud], Valet Cloud is the brain now; whether
 * this phone can run the on-phone model, and whether this build has Valet Cloud's relay.
 */
data class WhereChoice(
    val cloud: Boolean = false,
    val phoneCanRun: Boolean = true,
    val cloudReady: Boolean = true,
    val modelSize: String = "2.6 GB",
    val modelId: String = com.matthias.valet.brain.PhoneBrain.E2B,
    val cloudAgreed: Boolean = false,
    val signedIn: Boolean = false, // to Saidia Cloud, in a build with sign-in
    val onPhone: () -> Unit = {},
    val onCloud: () -> Unit = {},
    val onAgreeCloud: () -> Unit = {},
)

/**
 * Screen 2: how Saidia thinks. The two choices weigh the same.
 * Saidia Cloud needs a Google account, asked for next, on
 * [FirstRunStep.SignIn]; a build without sign-in goes on without one. Draft wording.
 */
@Composable
private fun WhereItRuns(where: WhereChoice, onPhone: () -> Unit, onCloud: () -> Unit, onNotNow: () -> Unit) {
    val c = Valet.colors
    Page(title = "How should Saidia think?", number = 2, draft = true, bottom = {
        // No choice this phone can take, or one the person doesn't want: Home, with nothing chosen.
        if (!where.phoneCanRun) LinkButton("Not now", onNotNow)
    }) {
        if (where.cloudReady) ChoiceCard(R.drawable.ic_cloud,
            if (FirstRunFlow.SIGN_IN_READY) "Sign in for Saidia Cloud" else "Use Saidia Cloud",
            "Faster and better at long tasks. The text on your screen goes online. You'll see what's sent before you agree.", onCloud)
        // A build from the public source has no relay.
        else Warn("Saidia Cloud isn't available in this copy of Saidia. Use the phone's own model, or add your own server or API key in Advanced.")
        // A phone that can't run the model still sees the choice, dimmed, with why.
        if (where.phoneCanRun) ChoiceCard(R.drawable.ic_shield, "Use on this phone only",
            "Nothing leaves your phone, and no account. Slower, for simple tasks. Needs a ${where.modelSize} download on Wi-Fi.", onPhone)
        else ChoiceCard(R.drawable.ic_shield, "Use on this phone only", com.matthias.valet.ui.screens.PHONE_CANT_RUN, null)
        Text("You can switch later in Settings.", style = ValetType.small, color = c.muted)
    }
}

/** One of screen 2's choices: a card that is its own button, the same for both, so neither is pushed. */
@Composable
private fun ChoiceCard(@DrawableRes icon: Int, title: String, text: String, onClick: (() -> Unit)?) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(1.5.dp, if (onClick != null) c.accent else c.muted.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
            .background(c.surface)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClickLabel = title, onClick = onClick) else it.alpha(0.6f) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, tint = c.accentInk, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = ValetType.rowStrong, color = c.ink)
            Text(text, style = ValetType.small, color = c.muted)
        }
        if (onClick != null) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.accentInk, modifier = Modifier.size(18.dp))
    }
}

/**
 * Screen 3: every basic a task needs, in one place, before Home.
 * Each row opens its own step, which comes back here, and ticks when done. The speech
 * line is told here, once ([com.matthias.valet.voice.PhoneSpeech]): never a question at mic time.
 * Draft wording.
 */
@Composable
private fun SetupChecklist(
    where: WhereChoice,
    agreed: Boolean,
    accessibilityOn: Boolean,
    onPhoneRow: () -> Unit,
    onHearRow: () -> Unit,
    onContinue: () -> Unit,
) {
    val c = Valet.colors
    val context = LocalContext.current
    val micOn = granted(context, Manifest.permission.RECORD_AUDIO)
    var model by remember { mutableStateOf<com.matthias.valet.ui.screens.PhoneDownload.Status?>(null) }
    if (!where.cloud) LaunchedEffect(where.modelId) {
        while (true) { model = com.matthias.valet.ui.screens.PhoneDownload.status(context, where.modelId); delay(1000) }
    }
    val brainReady = if (where.cloud) where.cloudAgreed else model.let {
        it is com.matthias.valet.ui.screens.PhoneDownload.Status.Here ||
            it is com.matthias.valet.ui.screens.PhoneDownload.Status.Downloading ||
            it is com.matthias.valet.ui.screens.PhoneDownload.Status.WaitingForWiFi
    }
    val phoneDone = agreed && accessibilityOn
    val done = FirstRunFlow.setupDone(brainReady, agreed, accessibilityOn)

    Page(title = "Get Saidia ready", number = 3, draft = true, bottom = {
        when {
            done -> BigButton("Continue", onClick = onContinue)
            !phoneDone -> BigButton("Let Saidia use your phone", onClick = onPhoneRow)
            // Only the brain is left: on this phone, its download (Saidia Cloud was agreed on the screen before).
            !where.cloud -> BigButton("Download Saidia's AI", onClick = { com.matthias.valet.ui.screens.PhoneDownload.start(context, where.modelId) })
        }
    }) {
        Text("What every task needs. Tap a row to set it up.", style = ValetType.body, color = c.muted)
        ValetCard {
            if (where.cloud) {
                CheckRow(R.drawable.ic_cloud, "Saidia Cloud", if (where.cloudAgreed) "Agreed: what's sent is listed in Settings" else "Not agreed yet", where.cloudAgreed)
            } else {
                val m = model
                CheckRow(R.drawable.ic_shield, "Saidia's AI on this phone", when (m) {
                    is com.matthias.valet.ui.screens.PhoneDownload.Status.Here -> "Downloaded"
                    is com.matthias.valet.ui.screens.PhoneDownload.Status.Downloading -> "Downloading: ${m.percent}% of ${where.modelSize}. You can go on meanwhile."
                    is com.matthias.valet.ui.screens.PhoneDownload.Status.WaitingForWiFi -> "Waiting for Wi-Fi (${m.percent}%). You can go on meanwhile."
                    com.matthias.valet.ui.screens.PhoneDownload.Status.Failed -> "The download failed. Tap to try again."
                    com.matthias.valet.ui.screens.PhoneDownload.Status.Missing -> "Tap to download it (${where.modelSize}, on Wi-Fi)"
                    null -> "Checking…"
                }, m is com.matthias.valet.ui.screens.PhoneDownload.Status.Here,
                    onClick = if (m == com.matthias.valet.ui.screens.PhoneDownload.Status.Failed || m == com.matthias.valet.ui.screens.PhoneDownload.Status.Missing)
                        ({ com.matthias.valet.ui.screens.PhoneDownload.start(context, where.modelId) }) else null)
            }
            RowDivider()
            CheckRow(R.drawable.ic_hand, "Let Saidia use your phone",
                when { phoneDone -> "On: Saidia can see and tap your screen"; agreed -> "Turn on Saidia in Accessibility"; else -> "Read how it works, then turn it on" },
                phoneDone, onClick = if (phoneDone) null else onPhoneRow)
            RowDivider()
            CheckRow(R.drawable.ic_mic, "Let Saidia hear you",
                if (!micOn) "Allow the microphone, or type instead"
                else if (where.cloud) com.matthias.valet.voice.PhoneSpeech.CLOUD_LINE
                else com.matthias.valet.voice.PhoneSpeech.ON_PHONE_LINE,
                micOn, onClick = onHearRow)
        }
    }
}

/** One row of the setup checklist: a tick when done, else a chevron to its step. */
@Composable
private fun CheckRow(@DrawableRes icon: Int, title: String, text: String, done: Boolean, onClick: (() -> Unit)? = null) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(role = Role.Button, onClickLabel = title, onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, tint = c.accentInk, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = ValetType.rowStrong, color = c.ink)
            Text(text, style = ValetType.small, color = c.muted)
        }
        if (done) Box(Modifier.size(26.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), "Done", tint = c.onAccent, modifier = Modifier.size(16.dp))
        } else if (onClick != null) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/** Screen 2b, after "Sign in for cloud": the agreement before any screen text goes to the cloud ([CloudAgreement]). */
@Composable
private fun CloudAgreementScreen(onAgree: () -> Unit, other: Pair<String, () -> Unit>) {
    Page(title = CloudAgreement.TITLE, number = 2,
        bottom = { TwoButtons(other.first, other.second, CloudAgreement.AGREE, onAgree) }) {
        if (!FirstRunFlow.SIGN_IN_READY) Text(CloudAgreement.NO_SIGN_IN_YET, style = ValetType.body, color = Valet.colors.muted)
        ValetCard {
            CloudAgreement.POINTS.forEachIndexed { i, (icon, text) ->
                if (i > 0) RowDivider()
                Point(icon, text)
            }
        }
    }
}

/**
 * Screen 2a, cloud only: Continue with Google, for a Saidia Cloud account ([CloudAccount]). Every
 * state keeps the other way out: this phone only, or Not now where the phone can't run the model.
 * Draft wording ([SignInWords]).
 */
@Composable
private fun SignInStep(phoneCanRun: Boolean, onSignedIn: () -> Unit, other: Pair<String, () -> Unit>) {
    val c = Valet.colors
    val signIn = com.matthias.valet.ui.screens.rememberSignInTry()
    Page(title = SignInWords.TITLE, number = 2, draft = true, bottom = {
        if (signIn.noGoogle) BigButton(other.first, onClick = other.second)
        else {
            BigButton(when { signIn.working -> SignInWords.WORKING; signIn.problem != null -> SignInWords.TRY_AGAIN; else -> SignInWords.BUTTON },
                onClick = { signIn.start(onSignedIn) })
            if (!signIn.working) LinkButton(other.first, other.second)
        }
    }) {
        if (signIn.noGoogle) Warn(if (phoneCanRun) SignInWords.NO_GOOGLE else SignInWords.NO_GOOGLE_NO_PHONE)
        else {
            signIn.problem?.let { Warn(it) }
            Text(SignInWords.WHY, style = ValetType.body, color = c.ink)
            ValetCard {
                Point(R.drawable.ic_shield, SignInWords.PRIVACY)
                RowDivider()
                Point(R.drawable.ic_eye, SignInWords.NOTHING_YET)
            }
        }
    }
}

/**
 * Screen 3: the prominent disclosure Play requires, and the permission primer, in one. [cloud]:
 * Valet Cloud was chosen and agreed on screen 2, so the cloud gets one reminder line here; the
 * agreement itself is screen 2b's ([CloudAgreement]).
 */
@Composable
private fun HowItWorks(helper: Boolean, cloud: Boolean, onAgree: () -> Unit, onNotNow: () -> Unit) {
    Page(
        title = "How Saidia works",
        number = 3,
        bottom = { TwoButtons("Not now", onNotNow, "I agree", onAgree) },
    ) {
        if (helper) Text("Read this together with the person who'll use Saidia.", style = ValetType.body, color = Valet.colors.muted)
        ValetCard {
            Point(R.drawable.ic_eye, "Saidia reads the text on your screen, including messages, names and notifications, to know what to tap.")
            RowDivider()
            if (cloud) Point(R.drawable.ic_cloud, "You chose Saidia Cloud, so that text goes online to decide each step. You can switch in Settings.")
            else Point(R.drawable.ic_shield, "You chose this phone, so that text stays on it. You can switch in Settings.")
            RowDivider()
            Point(R.drawable.ic_hand, "Saidia always asks before it sends, calls, deletes or pays.")
            RowDivider()
            // Only what the code does today: ScreenFilter shows a password box as "filled". Banking
            // apps aren't blocked yet (only blacked-out screenshots are held back), so no banking
            // line until a real block exists.
            Point(R.drawable.ic_close, "It never sees what you type in password boxes.")
            RowDivider()
            Point(R.drawable.ic_stop, "Say \u201cStop\u201d or tap Stop at any time.")
        }
    }
}

/**
 * What Android shows when it blocks the switch, in each version's own words: Android 13 and 14 open
 * a "Restricted setting" dialog; Android 15 greys the entry out with "Controlled by Restricted
 * Setting" and its dialog is titled "App was denied access" (seen on an Android 15 emulator).
 */
internal const val RESTRICTED_HINT = "Saidia looks greyed out. Tap it: you may see \u201cRestricted setting\u201d, \u201cControlled by Restricted Setting\u201d " +
    "or \u201cApp was denied access\u201d. That's the block. Tap OK and come back here."

/**
 * Screen 4's parts. Android offers "Allow restricted settings" in App info's menu only after the
 * person has tapped Saidia's greyed entry in Accessibility and seen the block once (seen on an Android 15 emulator:
 * going to App info first, there was no menu to tap). So the block
 * first, then App info. Where the menu is already there, the first part does no harm.
 */
enum class RestrictedPart { SeeBlock, Allow, Done }

/** The person pressed "Open Accessibility" on screen 4 once: part 2 from then on. */
private const val KEY_BEEN_TO_ACCESSIBILITY = "restricted_been_to_accessibility"

/** Which part shows: done once the service is on; else the block until the person has been to Accessibility. */
fun restrictedPart(accessibilityOn: Boolean, beenToAccessibility: Boolean) = when {
    accessibilityOn -> RestrictedPart.Done
    beenToAccessibility -> RestrictedPart.Allow
    else -> RestrictedPart.SeeBlock
}

/** Screen 4: "Allow restricted settings", for a direct download on Android 13+ (behind [FirstRunFlow.DIRECT_DOWNLOAD_BUILD]). Draft wording. */
@Composable
private fun RestrictedSettings(accessibilityOn: Boolean, heading: String?, onOpenAccessibility: () -> Unit, onOpenAppInfo: () -> Unit, onContinue: () -> Unit) {
    // Kept on the phone, not only in this screen: someone who comes back through the app's icon or
    // Recents, to a screen Android made afresh, still gets part 2 (seen on an Android 15 emulator).
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("valet", android.content.Context.MODE_PRIVATE)
    var been by rememberSaveable { mutableStateOf(prefs.getBoolean(KEY_BEEN_TO_ACCESSIBILITY, false)) }
    val part = restrictedPart(accessibilityOn, been)
    Page(
        title = "One extra step",
        number = 3,
        draft = true,
        bottom = {
            when (part) {
                RestrictedPart.Done -> BigButton("Continue", onClick = onContinue)
                RestrictedPart.SeeBlock -> BigButton("Open Accessibility", onClick = {
                    been = true; prefs.edit().putBoolean(KEY_BEEN_TO_ACCESSIBILITY, true).apply(); onOpenAccessibility() })
                RestrictedPart.Allow -> {
                    BigButton("Open App info", onClick = onOpenAppInfo)
                    LinkButton("I've done it", onContinue)
                    LinkButton("No \u22ee in App info? Open Accessibility again", onOpenAccessibility)
                }
            }
        },
    ) {
        when (part) {
            RestrictedPart.Done -> Text("That's done: Saidia is on.", style = ValetType.body, color = Valet.colors.ink)
            RestrictedPart.SeeBlock -> {
                Text("Android blocks this step for apps that don't come from an app store. First, let it show you the block:", style = ValetType.body, color = Valet.colors.ink)
                PathPicture("1 of 2 \u00b7 In Accessibility", AccessSteps.seeBlock(heading))
                Warn(RESTRICTED_HINT)
            }
            RestrictedPart.Allow -> {
                Text("Now Android lets you allow it:", style = ValetType.body, color = Valet.colors.ink)
                PathPicture("2 of 2 \u00b7 In App info", AccessSteps.ALLOW)
                Warn("Then come back here and tap \u201cI've done it\u201d.")
            }
        }
    }
}

/** Screen 5: the one step that leaves the app. Valet checks the switch when the person comes back. */
@Composable
private fun Accessibility(
    path: AccessPath,
    helper: Boolean,
    on: Boolean,
    onOpen: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onAskHelper: () -> Unit,
    onContinue: () -> Unit,
) {
    val c = Valet.colors
    var again by rememberSaveable { mutableStateOf(false) }
    // Switched on while this screen was open: say so, then move on by itself.
    var wasOff by rememberSaveable { mutableStateOf(!on) }
    LaunchedEffect(on) { if (on && wasOff) { delay(2000); wasOff = false; onContinue() } }
    val heading = path.heading ?: "Downloaded apps (or Installed apps)"

    Page(
        title = "Let Saidia see and tap your screen",
        number = 3,
        bottom = {
            if (on) BigButton("Continue", onClick = onContinue)
            else {
                BigButton("Open Settings", onClick = onOpen)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LinkButton("Didn't find it? Show me again", { again = true; onOpen() })
                    if (!helper) LinkButton("Ask my helper", onAskHelper)
                }
            }
        },
    ) {
        if (on) Done("Done. Saidia can see and tap your screen.")
        else Text(AccessSteps.WHY, style = ValetType.body, color = c.ink)
        PathPicture("On ${path.maker}, after \u201cOpen Settings\u201d", AccessSteps.turnOn(path.heading), switchAt = AccessSteps.switchRow(path.heading))
        if (again) {
            ValetCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Step by step", style = ValetType.rowStrong, color = c.ink)
                    listOf(
                        "Open Settings, then Accessibility. Search for \u201cAccessibility\u201d if you don't see it.",
                        "Scroll down to $heading. The phone's own features come first.",
                        "Tap Saidia, then switch it on.",
                        "Android warns you. Tap Allow, then come back here.",
                    ).forEachIndexed { i, s -> Text("${i + 1}. $s", style = ValetType.small, color = c.ink) }
                }
            }
        }
        // Before the amber note, so its link is never the last thing below the fold (seen on an Android 15 emulator).
        if (path.restrictedHint && !on) {
            Text("Switch greyed out, or \u201cApp was denied access\u201d? Android guards apps installed from the web: open App info, tap \u22ee, then Allow restricted settings.",
                style = ValetType.small, color = c.muted)
            LinkButton("Open App info", onOpenAppInfo, start = true)
        }
        Warn("Android will warn that Saidia can see your screen and act for you. That's what lets it help.")
    }
}

/** Screen 6: the microphone, checked by saying "Hello Felix" (the voice name), then notifications for Stop. */
@Composable
private fun Hear(helper: Boolean, notificationsOn: Boolean, onAllowNotifications: () -> Unit, onContinue: () -> Unit) {
    val c = Valet.colors
    val context = LocalContext.current
    val ears = rememberEars()
    var handedOver by rememberSaveable { mutableStateOf(!helper) }
    var micOn by remember { mutableStateOf(granted(context, Manifest.permission.RECORD_AUDIO)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    var heard by rememberSaveable { mutableStateOf<String?>(null) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micOn = it; refused = !it }

    Page(
        title = "Let Saidia hear you",
        number = 3,
        bottom = {
            when {
                !handedOver -> BigButton("They have it", onClick = { handedOver = true })
                !micOn -> { BigButton("Allow the microphone", onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }); LinkButton("Skip for now", onContinue) }
                else -> { BigButton("Continue", onClick = onContinue); if (heard == null) LinkButton("Skip for now", onContinue) }
            }
        },
    ) {
        if (!handedOver) {
            Text("Hand the phone to them now.", style = ValetType.bodyLarge, color = c.ink)
            Text("The rest is for them: their voice, their first task.", style = ValetType.body, color = c.muted)
            return@Page
        }
        if (!micOn) {
            Text("Saidia listens only when you tap the mic, or right after it asks you something.", style = ValetType.body, color = c.ink)
            if (refused) Text("Without the microphone, you can still type. You can allow it later in Android's settings.", style = ValetType.small, color = c.muted)
            return@Page
        }
        // Only the phone's speech service can hear this person: it's used, and said once.
        ears.told?.let { Text(it, style = ValetType.small, color = c.muted) }
        if (heard != null) Done("I heard you: \u201c$heard\u201d")
        else Text("Now say \u201cHello ${com.matthias.valet.voice.VoiceName.current(androidx.compose.ui.platform.LocalContext.current)}\u201d.", style = ValetType.bodyLarge, color = c.ink)
        MicButton(ears) { ears.listen { h -> if (h.text.isNotBlank()) heard = h.text } }
        if (!notificationsOn && Build.VERSION.SDK_INT >= 33) {
            Spacer(Modifier.height(4.dp))
            Text("One more: allow notifications, so Stop is always in your notification shade while Saidia works.", style = ValetType.body, color = c.ink)
            LinkButton("Allow notifications", onAllowNotifications, start = true)
        }
    }
}

/** Screen 7: a harmless, visible first task, then a practice Stop. */
@Composable
private fun FirstTask(
    accessibilityOn: Boolean,
    task: FirstTaskState,
    onRun: (SpeechInput.Heard?) -> String?,
    onStop: () -> Unit,
    onTorchOff: () -> Unit,
    onTurnOn: () -> Unit,
    onContinue: () -> Unit,
) {
    val c = Valet.colors
    val context = LocalContext.current
    val ears = rememberEars()
    val micOn = granted(context, Manifest.permission.RECORD_AUDIO)
    var started by rememberSaveable { mutableStateOf(false) }
    var stopped by rememberSaveable { mutableStateOf(false) } // the practice Stop
    var note by remember { mutableStateOf("") }
    var torchOff by rememberSaveable { mutableStateOf(false) }
    // The flashlight goes off when the person moves on, if they haven't turned it off already.
    val moveOn = { if (started && task.ended == "done" && !torchOff) { torchOff = true; onTorchOff() }; onContinue() }
    val ended = task.ended.takeIf { started && !task.running }
    // The practice Stop, said or tapped, also turns the flashlight off: people expected it to (seen on a Redmi).
    val practiceStop = { stopped = true; ears.cancel(); if (!torchOff) { torchOff = true; onTorchOff() } }
    val run = { heard: SpeechInput.Heard? ->
        val refused = onRun(heard)
        started = refused == null
        note = if (refused != null) "Saidia couldn't start: $refused" else ""
    }

    Page(
        title = "Your first task",
        number = 4,
        bottom = {
            when {
                ended == "done" && stopped -> BigButton("Continue", onClick = moveOn)
                ended == "done" -> { BigButton("Stop", onClick = practiceStop, container = c.stop, content = c.onStop); LinkButton("Skip", moveOn) }
                task.running && started -> BigButton("Stop", onClick = onStop, container = c.stop, content = c.onStop)
                !accessibilityOn -> { BigButton("Turn it on", onClick = onTurnOn); LinkButton("Skip for now", onContinue) }
                ended != null -> { BigButton("Try again", onClick = { run(null) }); LinkButton("Skip for now", onContinue) }
                else -> { BigButton("Do it for me", onClick = { run(null) }); LinkButton("Skip for now", onContinue) }
            }
        },
    ) {
        when {
            !accessibilityOn -> Text("Saidia can't tap yet. Let it see and tap your screen first.", style = ValetType.body, color = c.ink)
            ended == "done" && stopped -> {
                Done("That's it. Say \u201cStop\u201d or tap Stop whenever Saidia is working, and it stops at once.")
                Text("The flashlight is off.", style = ValetType.small, color = c.muted)
            }
            ended == "done" -> {
                Done("It worked! ${task.message}")
                Text("Now say \u201cStop\u201d, to practise stopping Saidia.", style = ValetType.bodyLarge, color = c.ink)
                if (micOn) {
                    MicButton(ears) { note = ""; ears.listen { h -> if (FirstRunFlow.saysStop(h.text)) practiceStop() else note = "I heard \u201c${h.text}\u201d. Say \u201cStop\u201d." } }
                    LaunchedEffect(Unit) { ears.listen { h -> if (FirstRunFlow.saysStop(h.text)) practiceStop() } }
                }
            }
            task.running && started -> Text("Saidia is turning on the flashlight\u2026", style = ValetType.bodyLarge, color = c.ink)
            ended != null -> Text("That didn't work. ${task.message}", style = ValetType.body, color = c.ink)
            else -> {
                Said("Try saying: \u201cTurn on the flashlight\u201d", R.drawable.ic_mic)
                if (micOn) MicButton(ears) {
                    note = ""
                    ears.listen { h ->
                        if (FirstRunFlow.asksForFlashlight(h.text)) run(h)
                        else note = "I heard \u201c${h.text}\u201d. Try \u201cTurn on the flashlight\u201d."
                    }
                }
            }
        }
        if (note.isNotEmpty() && ended == null) Text(note, style = ValetType.small, color = c.muted)
    }
}

/**
 * Screen 8: how Valet asks first. A practice card: nothing is sent. 
 */
@Composable
private fun AskFirst(onDone: () -> Unit) {
    val c = Valet.colors
    val context = LocalContext.current
    val ears = rememberEars()
    val micOn = granted(context, Manifest.permission.RECORD_AUDIO)
    var card by rememberSaveable { mutableStateOf(false) }
    var answer by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var note by remember { mutableStateOf("") }
    /** The card's answer was listened for (or couldn't be): once that listen is over, the card says so. */
    var asked by remember { mutableStateOf(false) }
    val showCard = {
        card = true
        // As the real card does: say the read-back, then listen for the answer, a while longer than
        // the recogniser alone: people didn't know the card wanted an answer.
        val listening = micOn && Voice.sayThen(context, PRACTICE_QUESTION) {
            asked = true
            ears.listen(com.matthias.valet.voice.SpeechChoice.ANSWER_MS) { h -> FirstRunFlow.practiceAnswer(h.text)?.let { answer = it } }
        }
        if (!listening) asked = true
    }
    val voiceOver = asked && !ears.listening && !ears.starting && !ears.thinking

    Page(
        title = "See how Saidia asks first",
        number = 5,
        bottom = {
            if (answer != null) BigButton("Go to Home", onClick = onDone)
            else if (!card) { BigButton("Show me", onClick = showCard); LinkButton("Skip for now", onDone) }
        },
    ) {
        when {
            answer == true -> Done("You chose Send. This was practice, so nothing left your phone. Saidia asks like this every time before it sends, calls, deletes or pays.")
            answer == false -> Done("Nothing was sent. Saidia does nothing risky without your OK.")
            card -> PracticeCard(voiceOver, onSend = { ears.cancel(); answer = true }, onDont = { ears.cancel(); answer = false })
            else -> {
                Said("Try: \u201cSend Hi to myself\u201d", R.drawable.ic_mic)
                Text("Practice only: nothing is sent.", style = ValetType.small, color = c.muted)
                if (micOn) MicButton(ears) {
                    note = ""
                    ears.listen { h -> if (FirstRunFlow.asksToSend(h.text)) showCard() else note = "I heard \u201c${h.text}\u201d. Try \u201cSend Hi to myself\u201d." }
                }
                if (note.isNotEmpty()) Text(note, style = ValetType.small, color = c.muted)
            }
        }
    }
}

// The question ends by saying what to answer, and once Valet stops listening the card says so.
private const val PRACTICE_QUESTION = "Send Hi to yourself? Say send, or cancel."
private const val NOT_LISTENING = "Not listening: tap Send or Don't send"

/** The approval card, drawn as the overlay draws it, for practice. [voiceOver]: Valet isn't listening for the answer any more. */
@Composable
private fun PracticeCard(voiceOver: Boolean, onSend: () -> Unit, onDont: () -> Unit) {
    val c = Valet.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).border(1.5.dp, c.warnBorder, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ValetMark(32.dp)
            Column {
                Text("Send this message?", style = ValetType.rowStrong, color = c.ink)
                Text("To yourself \u00b7 practice", style = ValetType.caption, color = c.muted)
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.background).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("To: You", style = ValetType.small, color = c.muted)
            Text("Hi", style = ValetType.bodyLarge, color = c.ink)
        }
        Text(if (voiceOver) NOT_LISTENING else "Say \u201csend\u201d or \u201cyes\u201d, or \u201ccancel\u201d", style = ValetType.caption, color = c.muted)
        TwoButtons("Don't send", onDont, "Send", onSend)
    }
}

// ----- parts -----

/** Each first-run screen: the mark, the draft tag, a scrolling middle, and its buttons at the bottom. */
@Composable
private fun Page(
    title: String,
    number: Int? = null,
    draft: Boolean = false, // wording not yet approved: a "Draft wording" tag in debug builds
    wave: Boolean = false, // the welcome page: the robot waves
    header: Boolean = true, // the small logo and name at the top; Welcome has its own, big
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Valet.colors
    Column(Modifier.fillMaxSize().background(c.background).padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)) {
        Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            if (header) {
                ValetMark(28.dp, wave = wave)
                Spacer(Modifier.width(8.dp))
                Text("Saidia", style = ValetType.wordmark.copy(fontSize = ValetType.wordmark.fontSize * (18f / 23f)), color = c.ink, modifier = Modifier.weight(1f))
            } else Spacer(Modifier.weight(1f))
            if (draft) DraftTag()
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (title.isNotEmpty()) Text(title, style = ValetType.title, color = c.ink, modifier = Modifier.semantics { heading() })
            content()
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally, content = bottom)
    }
}

/** Shown in debug builds on a screen whose wording isn't agreed yet. */
@Composable
private fun DraftTag() {
    if (BuildConfig.DEBUG) Pill("Draft wording", Valet.colors.warnSoft, Valet.colors.warnInk, height = 24.dp)
}

@Composable
private fun Point(@DrawableRes icon: Int, text: String) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, tint = c.ink, modifier = Modifier.padding(top = 2.dp).size(20.dp))
        Text(text, style = ValetType.body, color = c.ink)
    }
}

/** A line the person says or hears, in a soft bubble. */
@Composable
private fun Said(text: String, @DrawableRes icon: Int) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.accentSoft).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), null, tint = c.accentSoftInk, modifier = Modifier.size(16.dp))
        Text(text, style = ValetType.body, color = c.accentSoftInk)
    }
}

@Composable
private fun Done(text: String) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.accentSoft).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_check), null, tint = c.accentSoftInk, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = ValetType.body, color = c.accentSoftInk)
    }
}

@Composable
private fun Warn(text: String) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.warnSoft).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_alert), null, tint = c.warnInk, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Text(text, style = ValetType.small, color = c.warnInk)
    }
}

/**
 * The path to a switch, drawn as numbered rows ending in the switch. A stand-in for the report's
 * per-maker pictures: real screenshots for each maker are still to be taken.
 */
@Composable
private fun PathPicture(label: String, steps: List<String>, switchAt: Int? = null) {
    val c = Valet.colors
    ValetCard(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = ValetType.caption, color = c.muted, modifier = Modifier.padding(start = 14.dp, top = 10.dp))
        steps.forEachIndexed { i, step ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = ValetType.caption.copy(fontWeight = FontWeight.Bold), color = c.accentSoftInk)
                }
                // Each row is the whole instruction; the row that is a switch on the phone is drawn with one.
                Text(step, style = ValetType.body, color = c.ink, modifier = Modifier.weight(1f))
                if (i == switchAt) Box(Modifier.width(36.dp).height(20.dp).clip(RoundedCornerShape(10.dp)).background(c.accent), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.padding(2.dp).size(16.dp).clip(CircleShape).background(c.onAccent))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * The big round mic. Before the first tap it says whether voice can work here ([Ears.check]); after
 * a tap, "Getting ready…" until the mic is really open, then a steady "Listening… speak now" with
 * a tone. No red: a mic that failed at once used to flash red, and the person held it down waiting
 * for it to go red. Tap, or hold while speaking and let go.
 */
@Composable
private fun MicButton(ears: Ears, onTap: () -> Unit) {
    val c = Valet.colors
    val check = ears.check
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (check == null) { Text("Checking voice\u2026", style = ValetType.small, color = c.muted); return@Column }
        if (!ears.canListen) {
            Text(ears.line().orEmpty(), style = ValetType.small, color = c.ink, textAlign = TextAlign.Center)
            when (check.ready) {
                com.matthias.valet.voice.SpeechChoice.Ready.DOWNLOADING -> LinkButton("Check again", { ears.precheck() })
                else -> {}
            }
            return@Column
        }
        ears.line()?.let { Text(it, style = ValetType.small, color = c.muted, textAlign = TextAlign.Center) }
        val state = com.matthias.valet.ui.micState(ears.listening, ears.starting, ears.thinking, com.matthias.valet.voice.Voice.speakingNow)
        val label = if (ears.listening) "Stop listening" else "Speak"
        com.matthias.valet.ui.MicOrb(
            state, com.matthias.valet.voice.Mic.level, 104.dp,
            button = Modifier
                .semantics { role = Role.Button; onClick(label) { onTap(); true } }
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        val pressedAt = System.currentTimeMillis()
                        onTap()
                        // Held while speaking: it listens until let go, like a walkie-talkie, with no
                        // early end on a pause and no second start sound (Samsung).
                        ears.holding(true)
                        val released = tryAwaitRelease()
                        ears.holding(false)
                        if (released && System.currentTimeMillis() - pressedAt > HOLD_MS && (ears.listening || ears.starting)) ears.stop()
                    })
                },
        )
        Text(
            when {
                state == com.matthias.valet.ui.MicState.Listening && ears.words.isEmpty() -> "Listening\u2026 speak now"
                state == com.matthias.valet.ui.MicState.Thinking -> "Thinking\u2026"
                ears.words.isNotEmpty() -> "\u201c${ears.words}\u201d"
                ears.starting -> "Getting ready\u2026"
                ears.note.isNotEmpty() -> ears.note
                else -> "Tap and speak, or hold while you speak"
            },
            style = if (ears.listening) ValetType.rowTitle else ValetType.small,
            color = if (ears.listening) c.accentInk else c.muted, textAlign = TextAlign.Center,
        )
    }
}

private const val HOLD_MS = 600L

@Composable
private fun TwoButtons(left: String, onLeft: () -> Unit, right: String, onRight: () -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = onLeft, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(26.dp),
            border = BorderStroke(1.dp, c.chipBorder),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = c.surface, contentColor = c.ink),
        ) { Text(left, style = ValetType.button, textAlign = TextAlign.Center) }
        Button(
            onClick = onRight, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
        ) { Text(right, style = ValetType.button, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun LinkButton(text: String, onClick: () -> Unit, @DrawableRes icon: Int? = null, start: Boolean = false, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = if (start) 0.dp else 8.dp, vertical = 4.dp),
        modifier = Modifier.height(44.dp)) {
        if (icon != null) { Icon(painterResource(icon), null, tint = Valet.colors.accentInk, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, style = ValetType.chip.copy(fontWeight = FontWeight.SemiBold), color = if (enabled) Valet.colors.accentInk else Valet.colors.muted)
    }
}

private fun granted(context: android.content.Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

// ----- previews -----

private val PREVIEW_PATH = AccessPath("Samsung", "Installed apps", restrictedHint = false)

@Composable
private fun PreviewStep(step: FirstRunStep, dark: Boolean = false, on: Boolean = false, task: FirstTaskState = FirstTaskState()) {
    ValetTheme(dark = dark) {
        FirstRunScreen(step, FirstRunStep.entries, {}, false, {}, on, true, PREVIEW_PATH, {}, {}, {}, {}, {}, {}, task, { null }, {})
    }
}

@Preview(name = "1 Welcome", widthDp = 390, heightDp = 844) @Composable private fun WelcomePreview() = PreviewStep(FirstRunStep.Welcome)
@Preview(name = "2 Choose", widthDp = 390, heightDp = 844) @Composable private fun ChoosePreview() = PreviewStep(FirstRunStep.Where)
@Preview(name = "2a Sign in", widthDp = 390, heightDp = 844) @Composable private fun SignInPreview() = PreviewStep(FirstRunStep.SignIn)
@Preview(name = "3 Setup", widthDp = 390, heightDp = 844) @Composable private fun SetupPreview() = PreviewStep(FirstRunStep.Setup)
@Preview(name = "3 How Saidia works", widthDp = 390, heightDp = 844) @Composable private fun HowPreview() = PreviewStep(FirstRunStep.HowItWorks)
@Preview(name = "5 Accessibility, dark", widthDp = 390, heightDp = 844) @Composable private fun AccessPreview() = PreviewStep(FirstRunStep.Accessibility, dark = true)
@Preview(name = "7 First task, done", widthDp = 390, heightDp = 844) @Composable private fun TaskPreview() =
    PreviewStep(FirstRunStep.FirstTask, on = true, task = FirstTaskState(ended = "done", message = "The flashlight is on."))
@Preview(name = "8 Asks first", widthDp = 390, heightDp = 844) @Composable private fun AskPreview() = PreviewStep(FirstRunStep.AskFirst)
