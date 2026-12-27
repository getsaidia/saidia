// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.matthias.valet.data.RunSend
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType

/**
 * Settings > Privacy and safety: "Send runs to the Saidia team" (any signed-in Saidia Cloud user may send runs,
 * after opting in). Off by default. Turning it
 * on first shows what a run holds ([TeamRunsWords.EXPLAIN]); only after "Turn on" does Send show
 * on run pages, and the person still picks each run. Share to any app is separate and always
 * there. Shown only where Saidia Cloud is set up and signed in. [improving]: the state of "Use runs I send to
 * improve Saidia", shown in the explanation when given
 * ("improve", not "training").
 * All its words are consent text (see [TeamRunsWords]).
 */
@Composable
fun TeamRunsSetting(modifier: Modifier = Modifier, improving: Boolean? = null) {
    val context = LocalContext.current
    if (!remember { RunSend.cloudReady(context) }) return
    val c = Valet.colors
    var on by remember { mutableStateOf(RunSend.optedIn(context)) }
    var explaining by rememberSaveable { mutableStateOf(false) }
    if (explaining) {
        AlertDialog(
            onDismissRequest = { explaining = false },
            title = { Text(TeamRunsWords.EXPLAIN_TITLE) },
            text = { Text(TeamRunsWords.EXPLAIN + (improving?.let { " " + TeamRunsWords.improveState(it) } ?: "")) },
            confirmButton = { TextButton(onClick = { explaining = false; RunSend.setOptedIn(context, true); on = true }) { Text(TeamRunsWords.TURN_ON) } },
            dismissButton = { TextButton(onClick = { explaining = false }) { Text(TeamRunsWords.NOT_NOW) } },
        )
    }
    Row(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(TeamRunsWords.TITLE, style = ValetType.rowTitle, color = c.ink)
            Text(if (on) TeamRunsWords.ON else TeamRunsWords.OFF, style = ValetType.caption, color = c.muted)
        }
        Switch(checked = on, onCheckedChange = { want ->
            if (want) explaining = true else { RunSend.setOptedIn(context, false); on = false }
        })
    }
}

/**
 * The switch's words, consent text. The explanation (EXPLAIN_TITLE, EXPLAIN, improveState, TURN_ON, NOT_NOW), TITLE,
 * OFF and ON are agreed wording: change none of it without the maintainers' yes. The phone's "display settings" are
 * [com.matthias.valet.data.PhoneDetails]. DELETED_WITH_THE_RUN is
 * approved too.
 */
object TeamRunsWords {
    const val TITLE = "Send runs to the Saidia team"
    const val OFF = "Off. When it\u2019s on, you can send a run from its page, one at a time."
    const val ON = "On. Send shows on each run\u2019s page; nothing goes until you tap it."
    const val EXPLAIN_TITLE = "Before you turn this on"
    /** Agreed wording: part of [EXPLAIN]. */
    const val DELETED_WITH_THE_RUN = "If you delete a run yourself, the copy you sent to the team is deleted too. " +
        "Runs your phone clears automatically keep their sent copy for up to 90 days."
    const val EXPLAIN = "A run is the record of one task: what you asked, each screen Saidia read, screenshots if you " +
        "leave them in, what it did, and your phone\u2019s model, Android version and display settings. " +
        "Screens can show other people\u2019s names and messages.\n\n" +
        // No "If “Use runs I send to improve Saidia” is on…" sentence: this build has no such switch.
        "Nothing is sent until you open a run and tap Send. We use it to fix problems. " +
        "Runs are kept for 90 days at most. " + DELETED_WITH_THE_RUN

    /** After [EXPLAIN], where the caller knows the training switch's state (RunSend.training). */
    fun improveState(on: Boolean) = if (on) "That\u2019s on now." else "That\u2019s off now."
    const val TURN_ON = "Turn on"
    const val NOT_NOW = "Not now"
}
