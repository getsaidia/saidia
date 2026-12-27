// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/**
 * Saidia won't open, or stays out of, apps whose names look like banking (PrivateScreens.Reason. MoneyApp), and a
 * bank with an unusual name can be added. Home shows it
 * once after the first run, as one row in the Finish setup row's place; Settings keeps it under
 * Privacy. Agreed wording: it replaces "Check your banking
 * apps", which sounded as if Saidia had done something to the bank app.
 */
object BankingSuggestion {
    const val TITLE = "Your bank apps are off limits to Saidia"
    const val WHY = "See which apps it won\u2019t open, or add one it missed."
    const val CAPTION = "Suggestion"
    const val NOT_NOW = "Not now"
}

/** Home's one-time row: tap to open Blocked apps, or X for not now. Either way it doesn't come back. */
@Composable
fun BankingSuggestionCard(onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) =
    SuggestionCard(BankingSuggestion.TITLE, BankingSuggestion.WHY, onOpen, onDismiss, modifier)

/**
 * "Let Saidia check what's playing" (notification access is optional and asked for only when a task needs it). Shown
 * once, after a play request ran with
 * Saidia's notification access off: without it, the play check can only read the screen. On Home and
 * on that run's page; Turn on opens Android's notification-access screen.
 */
object MediaCheckSuggestion {
    const val TITLE = "Let Saidia check what\u2019s playing"
    const val WHY = "Optional. Turn on notification access, and Saidia can tell which song is playing when you ask for music."
    /** Saved once it was opened or dismissed: it doesn't come back. */
    const val KEY_ASKED = "media_check_asked"

    /** Whether to ask now: after a play request ([goal]), with access off, and never asked before. */
    fun due(goal: String?, accessOn: Boolean, asked: Boolean): Boolean =
        !accessOn && !asked && goal != null && com.matthias.valet.hands.PlayCheck.target(goal) != null
}

/** A one-time suggestion row: tap to act, or X for not now. */
@Composable
fun SuggestionCard(title: String, why: String, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val c = Valet.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.accentSoft)
            .clickable(onClickLabel = title, onClick = onOpen)
            .padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(BankingSuggestion.CAPTION, style = ValetType.caption, color = c.accentSoftInk)
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(why, style = ValetType.caption, color = c.muted)
        }
        IconButton(onClick = onDismiss) {
            Icon(painterResource(R.drawable.ic_close), BankingSuggestion.NOT_NOW, tint = c.muted, modifier = Modifier.size(18.dp))
        }
    }
}

@Preview(name = "Banking suggestion", widthDp = 390)
@Composable
private fun BankingSuggestionPreview() {
    ValetTheme { BankingSuggestionCard({}, {}) }
}
