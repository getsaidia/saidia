// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import com.matthias.valet.data.ValetCharacter
import com.matthias.valet.data.Valets
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.imageResource
import com.matthias.valet.R
import com.matthias.valet.data.RunStatus
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType

/** The valet this person picked, or null before they pick. Provided once in MainActivity. */
val LocalChosenValet = staticCompositionLocalOf<ValetCharacter?> { null }

/**
 * The round mark used next to the name, on the Done screen and later on the
 * floating bar and Ask sheet. Shows the person's chosen valet; until they
 * choose one, the neutral robot valet.
 */
@Composable
fun ValetMark(size: Dp = 32.dp, wave: Boolean = false) {
    val chosen = LocalChosenValet.current
    val valet = chosen ?: Valets.robot
    ValetPortrait(
        // [wave]: the welcome page and a "Done" ending show the robot waving; a person who picked
        // a human sees that human as usual.
        valet = if (wave && valet.id == Valets.robot.id) Valets.robotWaving else valet,
        modifier = Modifier.size(size),
        shape = CircleShape,
        contentDescription = if (chosen != null) "Your Saidia" else "Saidia",
        faceOnly = size < FACE_BELOW,
    )
}

/** Under this a helper's whole picture doesn't read, so marks show the head ([ValetCharacter.face]). */
val FACE_BELOW = 48.dp

/**
 * A valet's picture. The images are square with no corners of their own (the robot since the brand handoff, the people still have white corners baked in until they're redrawn), so they are always clipped: a circle for small marks, rounded corners (about 22% of
 * the width) for tiles.
 */
@Composable
fun ValetPortrait(
    valet: ValetCharacter,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(percent = 22),
    contentDescription: String? = null,
    faceOnly: Boolean = false,
) {
    Image(
        painter = if (!faceOnly) painterResource(valet.image) else {
            val bitmap = androidx.compose.ui.graphics.ImageBitmap.imageResource(valet.image)
            androidx.compose.runtime.remember(bitmap, valet.face) {
                val f = valet.face
                val side = (bitmap.width * f.size).toInt().coerceIn(1, minOf(bitmap.width, bitmap.height))
                val x = (bitmap.width * f.left).toInt().coerceIn(0, bitmap.width - side)
                val y = (bitmap.height * f.top).toInt().coerceIn(0, bitmap.height - side)
                androidx.compose.ui.graphics.painter.BitmapPainter(bitmap,
                    androidx.compose.ui.unit.IntOffset(x, y), androidx.compose.ui.unit.IntSize(side, side))
            }
        },
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(shape),
    )
}

/** Small upper-case heading above a group: TRY, RECENT, MODEL. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = ValetType.sectionLabel, color = Valet.colors.muted, modifier = modifier)
}

/** White rounded box with a thin border; rows go inside. */
@Composable
fun ValetCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Valet.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(16.dp)),
        content = content,
    )
}

@Composable
fun RowDivider() {
    HorizontalDivider(thickness = 1.dp, color = Valet.colors.divider)
}

/** 28 dp circle with an icon: green check, grey stop or amber alert. */
@Composable
fun StatusCircle(status: RunStatus) {
    val c = Valet.colors
    val (bg, fg, icon, iconSize) = when (status) {
        RunStatus.Done -> Quad(c.accentSoft, c.accentInk, R.drawable.ic_check, 15.dp)
        RunStatus.Stopped -> Quad(c.neutralSoft, c.muted, R.drawable.ic_stop, 13.dp)
        RunStatus.Failed -> Quad(c.warnSoft, c.warnInk, R.drawable.ic_alert, 15.dp)
    }
    Box(Modifier.size(28.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = fg, modifier = Modifier.size(iconSize))
    }
}

/**
 * A small dot in the status's colour, before a status line: the status shown, not shouted. A done
 * run Saidia couldn't check ([checked] false) is a hollow green ring: done, but not the filled dot
 * of a checked one (the status line says "Done · not checked").
 */
@Composable
fun StatusDot(status: RunStatus, checked: Boolean = true) {
    val c = Valet.colors
    val color = when (status) {
        RunStatus.Done -> c.accent
        RunStatus.Stopped -> c.muted
        RunStatus.Failed -> c.warnInk
    }
    if (status == RunStatus.Done && !checked) Box(Modifier.size(8.dp).clip(CircleShape).border(1.5.dp, color, CircleShape))
    else Box(Modifier.size(8.dp).clip(CircleShape).background(color))
}

private data class Quad(val bg: Color, val fg: Color, @DrawableRes val icon: Int, val size: Dp)

/** The grey box with a shield that states the safety rules. */
@Composable
fun SafetyNote(text: String, modifier: Modifier = Modifier) {
    val c = Valet.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.noteBackground)
            .border(1.dp, c.noteBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_shield), null, tint = c.ink, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(text, style = ValetType.small, color = c.noteInk)
    }
}

/** Small rounded label: "7 steps", "On", "1 OK from you". */
@Composable
fun Pill(
    text: String,
    background: Color,
    content: Color,
    border: Color? = null,
    @DrawableRes icon: Int? = null,
    height: Dp = 28.dp,
) {
    Row(
        modifier = Modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(background)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(height / 2)) else Modifier)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), null, tint = content, modifier = Modifier.size(13.dp))
        Text(text, style = ValetType.small, color = content)
    }
}

/** Full-width 52 dp button at the bottom of a screen. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = Valet.colors.accent,
    content: Color = Valet.colors.onAccent,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(26.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    ) {
        Text(text, style = ValetType.button, textAlign = TextAlign.Center)
    }
}

/** 44 dp outlined pill button: suggestions, Yes / No. */
@Composable
fun ChipButton(text: String, onClick: () -> Unit, selected: Boolean = false) {
    val c = Valet.colors
    OutlinedButton(
        onClick = onClick,
        // Says which chip is chosen to Android, so screen readers (and Valet's own model) know it.
        modifier = Modifier.height(44.dp).semantics { this.selected = selected },
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) c.accent else c.chipBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) c.accentSoft else c.surface,
            contentColor = c.ink,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
    ) {
        Text(text, style = ValetType.chip)
    }
}
