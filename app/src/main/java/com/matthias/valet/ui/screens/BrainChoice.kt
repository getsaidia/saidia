// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.matthias.valet.brain.BrainSettings
import com.matthias.valet.brain.Tasks
import com.matthias.valet.brain.ValetCloudModels
import com.matthias.valet.ui.screens.firstrun.CloudAgreement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The chosen brain, shared by the Brain screen (the three ordinary choices) and the Advanced
 * screen (the developer ones), so both pick the same way: a cloud brain only after the cloud
 * agreement, asked in [CloudAgreementDialog].
 */
internal class BrainChoice(val s: BrainSettings) {
    var kind by mutableStateOf(s.kind)
    var phoneModel by mutableStateOf(s.phoneModel)
    var valetModel by mutableStateOf(s.valetModel)
    var models by mutableStateOf(ValetCloudModels.list(s.valetModelsJson))
    var cloudAgreed by mutableStateOf(s.cloudAgreed)
    /** A cloud choice waiting for the agreement. */
    var askCloud by mutableStateOf<Mode?>(null)
    /** Called after a change, so a screen can clear what depended on the old choice (its test line). */
    var onPicked: () -> Unit = {}

    val carefulModel get() = ValetCloudModels.careful(models)
    val mode: Mode get() = Mode.of(kind, phoneModel, careful = carefulModel != null && carefulModel?.id == valetModel)

    fun pick(m: Mode) {
        if (s.isCloud(m.kind) && !cloudAgreed) { askCloud = m; return }
        val newModel = Mode.valetModelFor(m, models, valetModel)
        if (m == mode && (newModel == null || newModel == valetModel)) return
        if (m != mode) Tasks.unloadPhoneBrain() // frees Gemma's memory; a phone mode loads it again on the next task
        kind = m.kind; s.kind = m.kind
        m.phoneModel?.let { phoneModel = it; s.phoneModel = it }
        newModel?.let { valetModel = it; s.valetModel = it }
        onPicked()
    }

    fun agreeToCloud(on: Boolean) { s.cloudAgreed = on; cloudAgreed = on }

    fun chooseValetModel(id: String) { valetModel = id; s.valetModel = id }
}

@Composable
internal fun rememberBrainChoice(context: Context = LocalContext.current): BrainChoice {
    val choice = remember { BrainChoice(BrainSettings(context)) }
    LaunchedEffect(Unit) { choice.models = withContext(Dispatchers.IO) { ValetCloudModels.refresh(choice.s) } }
    return choice
}

/** The cloud agreement before a cloud brain is first picked, or the switch turned back on. */
@Composable
internal fun CloudAgreementDialog(choice: BrainChoice) {
    val wanted = choice.askCloud ?: return
    AlertDialog(
        onDismissRequest = { choice.askCloud = null },
        title = { Text(CloudAgreement.TITLE) },
        text = { Text(CloudAgreement.DIALOG_TEXT) },
        confirmButton = {
            TextButton(onClick = { choice.agreeToCloud(true); choice.askCloud = null; choice.pick(wanted) }) { Text(CloudAgreement.AGREE) }
        },
        dismissButton = { TextButton(onClick = { choice.askCloud = null }) { Text("Not now") } },
    )
}
