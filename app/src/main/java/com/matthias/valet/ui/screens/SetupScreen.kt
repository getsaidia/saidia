// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.matthias.valet.hands.PhoneSetup
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.OutlinedButton
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.RunStatus
import com.matthias.valet.data.ValetCharacter
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.Pill
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SafetyNote
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.StatusCircle
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/**
 * Screen 1 on the canvas: what Valet does, which model it uses, and the two
 * permissions it needs. Shown on first launch and from Settings.
 */
@Composable
fun SetupScreen(
    accessibilityOn: Boolean,
    backgroundAllowed: Boolean,
    onTurnOnAccessibility: () -> Unit,
    onAllowBackground: () -> Unit,
    onContinue: () -> Unit,
    // During first setup only, "I understand, continue" closes Settings; afterwards a back arrow does (no first-run
// button in everyday Settings).
    firstSetup: Boolean = true,
    chosenValet: ValetCharacter? = null,
    onChooseValet: (() -> Unit)? = null, // null hides the "Your valet" row (first run picks it next)
    notificationsOn: Boolean = true, // false only on Android 13+ until the person allows them
    onAllowNotifications: () -> Unit = {},
    // Saidia's notification access (the listener): optional, for "What are my notifications?" and the play check.
    notificationAccessOn: Boolean = true,
    onAllowNotificationAccess: () -> Unit = {},
    keepRunning: List<PhoneSetup.Step> = emptyList(), // this phone maker's steps (hands/PhoneSetup.kt)
    onOpenStep: (PhoneSetup.Step) -> Unit = {},
    brainLabel: String = "Ollama \u00b7 qwen2.5:14b", // which brain picks the steps (brain/BrainSettings.kt)
    onOpenBrain: () -> Unit = {},
    onOpenPeople: (() -> Unit)? = null, // null hides the People row (first run)
    onOpenBlocked: (() -> Unit)? = null, // null hides the Blocked apps row (first run)
    accessibilityWhere: String? = null, // where Valet is on this phone's Accessibility page (PhoneSetup)
    onOpenAdvanced: (() -> Unit)? = null, // null hides the Advanced row (first run)
    // Settings > Voice: spoken updates and reading private answers (moved from Home's footer).
    silent: Boolean = false,
    onSilentChange: ((Boolean) -> Unit)? = null, // null hides both rows (first run)
    readChoice: String = "Ask first",
    onReadChoice: () -> Unit = {},
) {
    val c = Valet.colors
    val checks = listOf(accessibilityOn, backgroundAllowed, notificationsOn)
    val onCount = checks.count { it }
    val total = checks.size

    // Settings in sections, as phone Settings apps do: a list of categories, each opening its own
    // page (one long list didn't look good). Every row is
    // still here, in the section it belongs to; section titles are drafts.
    var section by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = section != null) { section = null }
    val permissionsPill: @Composable () -> Unit = {
        if (onCount == total) {
            Pill("Permissions \u00b7 $total of $total on", c.accentSoft, c.accentSoftInk, icon = R.drawable.ic_check, height = 26.dp)
        } else {
            Pill("Permissions \u00b7 $onCount of $total on", c.warnSoft, c.warnInk, icon = R.drawable.ic_alert, height = 26.dp)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val open = section
        if (open != null) {
            SectionHeader(open, onBack = { section = null })
            when (open) {
                SettingsSections.VOICE -> ValetCard {
                    val voiceContext = androidx.compose.ui.platform.LocalContext.current
                    var voiceName by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.matthias.valet.voice.VoiceName.current(voiceContext)) }
                    VoiceNameRow(voiceName) { voiceName = it }
                    if (onSilentChange != null) {
                        RowDivider()
                        // A switch that shows its state, and a caption that says what on and off do: the
                        // footer's "Turn off" read as neither (a Xiaomi tablet). Off still
                        // speaks back to a spoken request ("when you speak it should speak back").
                        SpokenUpdatesRow(on = !silent) { on -> onSilentChange(!on) }
                        // Shown with spoken updates off too: a spoken request's answer may still be read.
                        RowDivider()
                        VoiceSettingRow("Read private answers aloud", readChoice, "Change", onReadChoice)
                        RowDivider()
                        WakeWordRow(voiceName)
                        // Keep talking ("Listen again after each answer") stays on Home's dock for now; moved here, it would be one more
// switch row in this card.
                    }
                }
                SettingsSections.BRAIN -> ValetCard { BrainRow(brainLabel, onOpenBrain) }
                SettingsSections.PEOPLE -> if (onOpenPeople != null) ValetCard {
                    PeopleRow(onOpenPeople)
                    RowDivider()
                    // Moved here from the People screen, where it was hard to find:
                    // on by default, for WhatsApp and texts alike.
                    TidyMessagesRow()
                }
                SettingsSections.PRIVACY -> {
                    Text("Saidia works your phone the way you would. Here is exactly what that means.", style = ValetType.body, color = c.muted)
                    ValetCard {
                        ExplainRow(R.drawable.ic_eye, "Reads your screen", "Text and buttons on screen, only while a task runs.")
                        RowDivider()
                        ExplainRow(R.drawable.ic_hand, "Taps, types and scrolls", "One step at a time. Pause or stop at any moment.")
                        RowDivider()
                        ExplainRow(R.drawable.ic_cloud, "Sends screen text off-device", "Only with a cloud brain (Saidia Cloud, Gemini, Claude). Phone numbers, emails, links and long numbers are removed first.")
                    }
                    if (onOpenBlocked != null) ValetCard {
                        BlockedRow("Blocked apps", "Saidia stops if one of these comes to the front", onOpenBlocked)
                        RowDivider()
                        // Home suggests it once; this row keeps it.
                        BlockedRow(BankingSuggestion.TITLE, BankingSuggestion.WHY, onOpenBlocked)
                        // The training choice ("Use runs I send to improve Saidia") joins this card when
                        // it's released.
                    }
                    // "Send runs to the Saidia team": its own card, only where Saidia Cloud is set up and signed in (the row draws
// nothing otherwise).
                    // improving = RunSend.training(context) once the training choice is in.
                    val context = androidx.compose.ui.platform.LocalContext.current
                    if (androidx.compose.runtime.remember { com.matthias.valet.data.RunSend.cloudReady(context) }) ValetCard { TeamRunsSetting() }
                    SafetyNote("Saidia asks before it sends, deletes or posts, and stops at payments.") // approved, decision 16
                    SafetyNote(com.matthias.valet.data.RunCleanup.SETTINGS_LINE)
                }
                SettingsSections.PERMISSIONS -> {
                    permissionsPill()
                    ValetCard {
                        PermissionRow("Accessibility service",
                            if (accessibilityOn || accessibilityWhere == null) "Lets Saidia read and tap" else "Lets Saidia read and tap. $accessibilityWhere",
                            accessibilityOn, onTurnOnAccessibility)
                        RowDivider()
                        PermissionRow("Run in the background", "Battery optimisation off", backgroundAllowed, onAllowBackground)
                        RowDivider()
                        PermissionRow("Notifications", "Shows Stop while Saidia works", notificationsOn, onAllowNotifications)
                        RowDivider()
                        // Optional, so never a warning (off on a Xiaomi tablet, and they didn't know). Draft wording.
                        PermissionRow(READ_NOTIFICATIONS, READ_NOTIFICATIONS_WHY, notificationAccessOn, onAllowNotificationAccess, optional = true)
                    }
                    if (keepRunning.isNotEmpty()) {
                        SectionLabel("Keep Saidia running")
                        ValetCard {
                            keepRunning.forEachIndexed { i, step ->
                                if (i > 0) RowDivider()
                                SetupStepRow(step, onOpenStep)
                            }
                        }
                    }
                }
                SettingsSections.ABOUT -> {
                    // PRD track I: one plain row for everything technical, with the PRD's note.
                    if (onOpenAdvanced != null) ValetCard {
                        Row(
                            Modifier.fillMaxWidth().clickable(onClick = onOpenAdvanced).padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text("Advanced", style = ValetType.rowTitle, color = c.ink)
                                Text(ADVANCED_NOTE, style = ValetType.caption, color = c.muted)
                            }
                            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    // Which build this is, for testers to quote (PRD "keep testers on one version").
                    Text("Version ${com.matthias.valet.AppVersion.label}", style = ValetType.caption, color = c.muted)
                }
            }
            return@Column
        }

        Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!firstSetup) androidx.compose.material3.IconButton(onClick = onContinue) {
                Icon(painterResource(R.drawable.ic_arrow_back), "Back", tint = c.ink, modifier = Modifier.size(22.dp))
            }
            ValetMark(28.dp)
            Spacer(Modifier.width(8.dp))
            Text("Saidia", style = ValetType.wordmark.copy(fontSize = ValetType.wordmark.fontSize * (18f / 23f)), color = c.ink, modifier = Modifier.weight(1f))
            permissionsPill()
        }

        if (onChooseValet != null) ValetCard { YourValetRow(chosenValet, onChooseValet) }

        ValetCard {
            SettingsSections.visible(people = onOpenPeople != null, about = true).forEachIndexed { i, title ->
                if (i > 0) RowDivider()
                SectionRow(title, SettingsSections.icon(title),
                    warn = title == SettingsSections.PERMISSIONS && onCount < total, onClick = { section = title })
            }
        }

        if (firstSetup) {
            Spacer(Modifier.height(4.dp))
            BigButton("I understand, continue", onClick = onContinue)
        }
    }
}

/** The optional notification-access row. Drafts. */
const val READ_NOTIFICATIONS = "Read notifications"
const val READ_NOTIFICATIONS_WHY = "Optional. For \u201cWhat are my notifications?\u201d, and to check what\u2019s playing"

/** The Settings sections, in order. Titles are drafts. */
object SettingsSections {
    const val VOICE = "Voice and wake word"
    const val BRAIN = "Brain and usage"
    const val PEOPLE = "People and messages"
    const val PRIVACY = "Privacy and safety"
    const val PERMISSIONS = "Permissions"
    const val ABOUT = "About"

    /** The sections to list: People only where Saidia offers it (not on the first run). */
    fun visible(people: Boolean, about: Boolean): List<String> =
        listOfNotNull(VOICE, BRAIN, PEOPLE.takeIf { people }, PRIVACY, PERMISSIONS, ABOUT.takeIf { about })

    @DrawableRes
    fun icon(title: String): Int = when (title) {
        VOICE -> R.drawable.ic_mic
        BRAIN -> R.drawable.ic_cloud
        PEOPLE -> R.drawable.ic_hand
        PRIVACY -> R.drawable.ic_shield
        PERMISSIONS -> R.drawable.ic_check
        else -> R.drawable.ic_settings
    }
}

/** One section on Settings' first page: its icon and title; a warning icon when it needs the person. */
@Composable
private fun SectionRow(title: String, @DrawableRes icon: Int, warn: Boolean, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, tint = c.accent, modifier = Modifier.size(20.dp))
        Text(title, style = ValetType.rowTitle, color = c.ink, modifier = Modifier.weight(1f))
        if (warn) Icon(painterResource(R.drawable.ic_alert), null, tint = c.warnInk, modifier = Modifier.size(18.dp))
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/** A section page's top: back to the list, and the section's title. */
@Composable
private fun SectionHeader(title: String, onBack: () -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_arrow_back), "Back to Settings", tint = c.ink, modifier = Modifier.size(22.dp))
        }
        Text(title, style = ValetType.rowStrong, color = c.ink)
    }
}

/** Shows the chosen valet (or the plain mark) and opens the picker. */
@Composable
private fun YourValetRow(chosen: ValetCharacter?, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ValetMark(40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(if (chosen != null) "Your Saidia" else "Choose your Saidia", style = ValetType.rowTitle, color = c.ink)
            Text(if (chosen != null) "Tap to change" else "Pick who appears in Saidia", style = ValetType.caption, color = c.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ExplainRow(@DrawableRes icon: Int, title: String, body: String) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, tint = c.ink, modifier = Modifier.padding(top = 2.dp).size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = ValetType.rowStrong, color = c.ink)
            Text(body, style = ValetType.small, color = c.muted)
        }
    }
}

/**
 * "Voice name": what you call the assistant ("Hey Felix, call Mum"), from [VoiceName.CHOICES],
 * or a name of the person's own. The app itself
 * stays Saidia. Draft wording.
 */
@Composable
private fun VoiceNameRow(name: String, onName: (String) -> Unit) {
    val c = Valet.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    var typing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    fun pick(choice: String) {
        com.matthias.valet.voice.VoiceName.set(context, choice)
        com.matthias.valet.voice.WakeWordSetting.nameChanged(context, choice)
        onName(choice)
    }
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Choose the voice name") { open = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("Voice name", style = ValetType.rowTitle, color = c.ink)
                Text(if (com.matthias.valet.voice.WakeWordSetting.hasModel(name)) "Say \u201cHey $name\u201d before a request, or just say it"
                    else "After you tap the mic, you can start with \u201c$name\u201d or just say your request.", style = ValetType.caption, color = c.muted)
            }
            Text(name, style = ValetType.rowStrong, color = c.ink)
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            com.matthias.valet.voice.VoiceName.CHOICES.forEach { choice ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(choice) }, onClick = {
                    pick(choice)
                    open = false
                })
            }
            androidx.compose.material3.DropdownMenuItem(text = { Text("Your own name\u2026") }, onClick = { open = false; typing = true })
        }
    }
    if (typing) {
        var typed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        val problem = com.matthias.valet.voice.VoiceName.problem(typed)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text("Your own name") },
            text = {
                androidx.compose.material3.OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true,
                    label = { Text("Voice name") }, supportingText = { Text(if (typed.isBlank()) "One word, letters only" else problem ?: "") },
                    isError = typed.isNotBlank() && problem != null)
            },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = problem == null, onClick = { pick(typed.trim()); typing = false }) { Text("Save") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { typing = false }) { Text("Cancel") } },
        )
    }
}

/**
 * "Hey Felix": off by default; on only after the microphone and
 * the consent line ([WakeWordSetting.CONSENT]). Turned on here, while Saidia
 * is in front, because that's when Android lets the voice session start. With a voice name that
 * has no wake model it can't be turned on, and says why ([WakeWordSetting.hasModel]). Draft wording.
 */
@Composable
private fun WakeWordRow(name: String) {
    val c = Valet.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val state by com.matthias.valet.voice.WakeWord.state.collectAsState()
    var asking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var refused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // The notification is the always-on mic's indicator: no notifications, no "Hey Felix".
    val askNotice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { _ ->
        if (com.matthias.valet.voice.WakeWordSetting.indicatorAllowed(context)) asking = true else refused = true
    }
    fun afterMic() {
        val wakeSetting = com.matthias.valet.voice.WakeWordSetting
        when {
            wakeSetting.indicatorAllowed(context) -> asking = true
            android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                askNotice.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else -> refused = true // turned off in Android's settings: the caption says why
        }
    }
    val askMic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted -> if (granted) afterMic() }
    val on = state != com.matthias.valet.voice.WakeWord.State.Off
    val hasModel = com.matthias.valet.voice.WakeWordSetting.hasModel(name)
    val canHear = androidx.compose.runtime.remember { com.matthias.valet.voice.WakeWordSetting.canHear(context) }
    val installed = hasModel && canHear && state != com.matthias.valet.voice.WakeWord.State.NoModel
    fun change(want: Boolean) {
        if (!want) { com.matthias.valet.voice.WakeWord.setEnabled(context, false); return }
        val mic = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        refused = false
        if (mic) afterMic() else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = on, enabled = installed || on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = ::change)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(com.matthias.valet.voice.WakeWordSetting.title(name), style = ValetType.rowTitle, color = c.ink)
            Text(com.matthias.valet.voice.WakeWordSetting.IN_TESTING, style = ValetType.caption, color = c.warnInk)
            val noticeOff = !on && (refused || com.matthias.valet.voice.WakeWordSetting.offForNotice)
            val couldntStart = !on && androidx.compose.runtime.remember(state) { com.matthias.valet.voice.WakeWord.guard(context).couldntStart }
            Text(if (!hasModel) com.matthias.valet.voice.WakeWordSetting.noModelFor(name)
                else if (!canHear) com.matthias.valet.voice.WakeWordSetting.needsSpeech(android.os.Build.VERSION.SDK_INT)
                else if (couldntStart) com.matthias.valet.voice.WakeWordSetting.COULDNT_START
                else if (noticeOff) com.matthias.valet.voice.WakeWordSetting.NEEDS_NOTICE else com.matthias.valet.voice.WakeWordSetting.caption(state),
                style = ValetType.caption, color = if (noticeOff || couldntStart) c.warnInk else c.muted)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = null, enabled = installed || on)
    }
    if (asking) androidx.compose.material3.AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(com.matthias.valet.voice.WakeWordSetting.CONSENT_TITLE) },
        text = { Text(com.matthias.valet.voice.WakeWordSetting.consentShown()) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                asking = false; com.matthias.valet.voice.WakeWordSetting.offForNotice = false
                com.matthias.valet.voice.WakeWordSetting.agreed(context) // before it starts: it decides whether sound is held
                com.matthias.valet.voice.WakeWord.setEnabled(context, true)
            }) {
                Text(com.matthias.valet.voice.WakeWordSetting.TURN_ON)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { asking = false }) { Text(com.matthias.valet.voice.WakeWordSetting.NOT_NOW) }
        },
    )
}

/** One Voice setting: what it is, how it's set now, and the tap that changes it. */
@Composable
private fun VoiceSettingRow(title: String, now: String, action: String, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(now, style = ValetType.caption, color = c.muted)
        }
        Text(action, style = ValetType.chip, color = c.ink)
    }
}

/** "Spoken updates", as a switch; the caption says what on and off do whatever its state. */
@Composable
private fun SpokenUpdatesRow(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(SPOKEN_UPDATES, style = ValetType.rowTitle, color = c.ink)
            Text(SPOKEN_UPDATES_CAPTION, style = ValetType.caption, color = c.muted)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = null)
    }
}

const val SPOKEN_UPDATES = "Spoken updates"
/** Draft. */
const val SPOKEN_UPDATES_CAPTION = "Saidia says what it\u2019s doing. When off, it speaks only when you speak to it."

/** Which brain picks the steps; opens the brain settings. */
@Composable
private fun BrainRow(label: String, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = ValetType.rowTitle, color = c.ink)
            Text("On this phone or Saidia Cloud", style = ValetType.caption, color = c.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * "Tidy my messages" (PersonRequest's tidying): the example shows exactly what changes, so the
 * person can choose.
 */
@Composable
private fun TidyMessagesRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val people = androidx.compose.runtime.remember { com.matthias.valet.people.PhonePeople(context) }
    var tidy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(people.tidyMessages) }
    Toggle(TIDY_TITLE, if (tidy) TIDY_ON else TIDY_OFF, tidy) { tidy = it; people.setTidyMessages(it) }
}

const val TIDY_TITLE = "Tidy my messages"
const val TIDY_ON = "\u201ctell Mum to call me\u201d sends \u201cPlease call me\u201d. Also a capital first letter, and \u201ci\u201d as \u201cI\u201d."
const val TIDY_OFF = "Off: your words go as you said them. \u201ctell Mum to call me\u201d sends \u201ccall me\u201d."

/** Opens the People screen: who "my mother" is. */
@Composable
private fun PeopleRow(onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("Who “my mother” is", style = ValetType.rowTitle, color = c.ink)
            Text("See, change and delete the contacts Saidia links to", style = ValetType.caption, color = c.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/** Opens the Blocked apps screen: apps Valet stops at (PrivateScreens). */
@Composable
private fun BlockedRow(title: String, subtitle: String, onClick: () -> Unit) {
    val c = Valet.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(subtitle, style = ValetType.caption, color = c.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/** A permission with its live state. When it's off, the row offers a button to fix it. */
@Composable
private fun PermissionRow(title: String, subtitle: String, on: Boolean, onFix: () -> Unit, optional: Boolean = false) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // An optional one that's off is grey, not a warning.
        StatusCircle(if (on) RunStatus.Done else if (optional) RunStatus.Stopped else RunStatus.Failed)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(subtitle, style = ValetType.caption, color = c.muted)
        }
        if (on) {
            Pill("On", c.accentSoft, c.accentSoftInk, height = 24.dp)
        } else {
            Button(
                onClick = onFix,
                modifier = Modifier.height(44.dp),
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
            ) { Text("Turn on", style = ValetType.chip.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center) }
        }
    }
}

/** One step of this phone's set-up: what to do, and Open for the maker's own screen when there is one. */
@Composable
private fun SetupStepRow(step: PhoneSetup.Step, onOpen: (PhoneSetup.Step) -> Unit) {
    val c = Valet.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(step.title, style = ValetType.rowTitle, color = c.ink)
            Text(step.detail, style = ValetType.caption, color = c.muted)
        }
        if (step.targets != null) {
            OutlinedButton(
                onClick = { onOpen(step) },
                modifier = Modifier.height(44.dp),
                shape = RoundedCornerShape(22.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                border = BorderStroke(1.dp, c.chipBorder),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = c.surface, contentColor = c.ink),
            ) { Text("Open", style = ValetType.chip.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center) }
        }
    }
}

@Preview(name = "Setup, light, nothing on yet", widthDp = 390, heightDp = 844)
@Composable
private fun SetupLightPreview() {
    ValetTheme(dark = false) { SetupScreen(false, true, {}, {}, {}) }
}

@Preview(name = "Setup, dark, all on", widthDp = 390, heightDp = 844)
@Composable
private fun SetupDarkPreview() {
    ValetTheme(dark = true) { SetupScreen(true, true, {}, {}, {}, chosenValet = null, onChooseValet = {}) }
}
