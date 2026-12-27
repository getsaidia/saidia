// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.ValetCharacter
import com.matthias.valet.data.Valets
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.ValetPortrait
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/**
 * "Choose your valet": a grid of the 12 characters. Picking one saves it at once.
 * Shown after Setup on first launch, and from Settings any time later.
 *
 * @param firstRun true during first launch: shows Continue and Skip for now
 *   instead of a back arrow and Done.
 */
@Composable
fun ChooseValetScreen(
    chosen: ValetCharacter?,
    firstRun: Boolean,
    onChoose: (ValetCharacter) -> Unit,
    onFinish: () -> Unit,
) {
    val c = Valet.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!firstRun) {
            IconButton(onClick = onFinish, modifier = Modifier.padding(start = 0.dp)) {
                Icon(painterResource(R.drawable.ic_arrow_back), "Back", tint = c.ink, modifier = Modifier.size(22.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Choose your Saidia", style = ValetType.title, color = c.ink)
            Text(
                "Pick who appears in Saidia. Only you decide this, and you can change it any time in Settings.",
                style = ValetType.body,
                color = c.muted,
            )
        }

        // The robot and the 12 people form one group of choices, so a screen reader
        // treats them as a single set of radio buttons.
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RobotOption(selected = chosen?.id == Valets.robot.id, onClick = { onChoose(Valets.robot) })

            // A plain 3-column grid. LazyVerticalGrid can't sit inside a scrolling Column,
            // and with 12 items there is nothing to gain from lazy loading.
            Valets.all.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { valet ->
                        ValetTile(
                            valet = valet,
                            selected = valet.id == chosen?.id,
                            onClick = { onChoose(valet) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        if (firstRun) {
            BigButton("Continue", onClick = onFinish)
            if (chosen == null) {
                TextButton(onClick = onFinish, modifier = Modifier.align(Alignment.CenterHorizontally).height(44.dp)) {
                    Text("Skip for now", style = ValetType.chip, color = c.accentInk)
                }
            }
        } else {
            BigButton("Done", onClick = onFinish)
        }
    }
}

/** "Use the robot": a full-width row above the grid, for people who'd rather not have a person. */
@Composable
private fun RobotOption(selected: Boolean, onClick: () -> Unit) {
    val c = Valet.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(if (selected) c.accentSoft else c.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.line, shape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ValetPortrait(Valets.robot, Modifier.size(52.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Use the robot", style = ValetType.rowStrong, color = c.ink)
            Text("The default. No person shown.", style = ValetType.small, color = c.muted)
        }
        if (selected) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, tint = c.onAccent, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** One square picture. The chosen one gets an accent ring and a check badge. */
@Composable
private fun ValetTile(valet: ValetCharacter, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Valet.colors
    val tileShape = RoundedCornerShape(percent = 22)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(tileShape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = valet.label },
    ) {
        ValetPortrait(valet, Modifier.fillMaxSize(), tileShape)
        if (selected) {
            Box(Modifier.fillMaxSize().border(3.dp, c.accent, tileShape))
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(c.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_check), null, tint = c.onAccent, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Preview(name = "Choose your valet, first run", widthDp = 390, heightDp = 844)
@Composable
private fun ChooseValetFirstRunPreview() {
    ValetTheme(dark = false) { ChooseValetScreen(null, firstRun = true, onChoose = {}, onFinish = {}) }
}

@Preview(name = "Choose your valet, from Settings, dark", widthDp = 390, heightDp = 844)
@Composable
private fun ChooseValetSettingsPreview() {
    ValetTheme(dark = true) { ChooseValetScreen(Valets.all[8], firstRun = false, onChoose = {}, onFinish = {}) }
}
