// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens.firstrun



import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType
import com.matthias.valet.ui.screens.firstrun.FirstRunFlow.Left

/**
 * Home's "Finish setup" row: what the first run left undone. "Not now" on screen 3 lands here,
 * and the row brings the disclosure back, as Play's disclosure rules need. One row, naming only
 * the next thing to do, so Home stays quiet.
 */
@Composable
fun FinishSetupCard(left: List<Left>, onRow: (Left) -> Unit, modifier: Modifier = Modifier, phoneCanRun: Boolean = true) {
    val next = left.firstOrNull() ?: return
    val c = Valet.colors
    val title = when (next) {
        // Ruling 1: on a phone that can't run the model, the cloud is the only way.
        Left.Brain -> if (phoneCanRun) "Choose where Saidia's AI runs" else "This phone needs Saidia Cloud: tap to turn it on"
        Left.SignIn -> com.matthias.valet.brain.SignInWords.HOME_ROW // draft
        Left.Agree -> "Read how Saidia works"
        Left.Accessibility -> "Let Saidia see and tap your screen"
        Left.KeepRunning -> "Keep Saidia running in the background"
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.warnSoft)
            .clickable(onClickLabel = title) { onRow(next) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (left.size > 1) "Finish setup \u00b7 ${left.size} left" else "Finish setup", style = ValetType.caption, color = c.warnInk)
            Text(title, style = ValetType.rowTitle, color = c.ink)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.warnInk, modifier = Modifier.size(18.dp))
    }
}

@Preview(name = "Finish setup", widthDp = 390)
@Composable
private fun FinishSetupPreview() {
    ValetTheme { FinishSetupCard(listOf(Left.Agree, Left.KeepRunning), {}) }
}
