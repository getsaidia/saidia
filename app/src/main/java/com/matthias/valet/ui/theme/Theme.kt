// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Every colour the Valet screens use, named by role. Values come from the
 * "Saidia app screens" design canvas (light row and dark row).
 */
@Immutable
data class ValetColors(
    val background: Color,
    val surface: Color,
    val ink: Color,            // main text
    val muted: Color,          // secondary text
    val line: Color,           // card borders
    val divider: Color,        // lines between rows
    val chipBorder: Color,
    val segmentTrack: Color,   // background of the Cloud / On-device switch
    val accent: Color,         // filled buttons, dots, the V mark
    val onAccent: Color,
    val accentInk: Color,      // accent used as text or icon on the background
    val accentSoft: Color,     // tinted circle behind a check
    val accentSoftInk: Color,
    val warnSoft: Color,       // amber: anything that needed your OK
    val warnInk: Color,
    val warnBorder: Color,
    val warnRow: Color,
    val neutralSoft: Color,    // grey circle for "stopped"
    val noteBackground: Color, // the safety note box
    val noteBorder: Color,
    val noteInk: Color,
    val strong: Color,         // the dark "New task" button
    val onStrong: Color,
    val stop: Color,
    val onStop: Color,         // text and icons on [stop]: never onAccent, which is dark in dark mode
)

private val Accent = Color(0xFF1D6B57)

val LightValetColors = ValetColors(
    background = Color(0xFFF5F6F4),
    surface = Color(0xFFFFFFFF),
    ink = Color(0xFF16181B),
    muted = Color(0xFF5B6168),
    line = Color(0xFFE2E5E2),
    divider = Color(0xFFEEF0EE),
    chipBorder = Color(0xFFD5D9D5),
    segmentTrack = Color(0xFFE9ECE9),
    accent = Accent,
    onAccent = Color.White,
    accentInk = Accent,
    accentSoft = Color(0xFFE3F0EB),
    accentSoftInk = Color(0xFF14503F),
    warnSoft = Color(0xFFFCEFD9),
    warnInk = Color(0xFF8A4205),
    warnBorder = Color(0xFFF1D7AD),
    warnRow = Color(0xFFFDF5E6),
    neutralSoft = Color(0xFFECEEEC),
    noteBackground = Color(0xFFECEFEB),
    noteBorder = Color(0xFFDDE2DC),
    noteInk = Color(0xFF3D4349),
    strong = Color(0xFF16181B),
    onStrong = Color.White,
    stop = Color(0xFFC62828),
    onStop = Color.White,
)

val DarkValetColors = ValetColors(
    background = Color(0xFF111312),
    surface = Color(0xFF1B1E1D),
    ink = Color(0xFFECEEEC),
    muted = Color(0xFFA3AAB1),
    line = Color(0xFF2C302E),
    divider = Color(0xFF262A28),
    chipBorder = Color(0xFF3A3F3D),
    segmentTrack = Color(0xFF232726),
    // Filled buttons: #1D6B57 was 2.93:1 against this background; #0B241C on #6CC4A6 is 7.9:1.
    // Light mode keeps white on #1D6B57 (6.4:1).
    accent = Color(0xFF6CC4A6),
    onAccent = Color(0xFF0B241C),
    accentInk = Color(0xFF6CC4A6),
    accentSoft = Color(0xFF17332A),
    accentSoftInk = Color(0xFF8FD6BC),
    warnSoft = Color(0xFF3A2A12),
    warnInk = Color(0xFFF2B866),
    warnBorder = Color(0xFF5A4322),
    warnRow = Color(0xFF2A2112),
    neutralSoft = Color(0xFF242827),
    noteBackground = Color(0xFF222625),
    noteBorder = Color(0xFF333836),
    noteInk = Color(0xFFC3C8CD),
    strong = Color(0xFFECEEEC),
    onStrong = Color(0xFF16181B),
    stop = Color(0xFFC62828),
    onStop = Color.White,
)

/**
 * Type styles. The design uses Space Grotesk for headings and Inter for text;
 * until those font files are added under res/font, the phone's default sans is used.
 */
object ValetType {
    private val Heading = FontFamily.Default
    private val Body = FontFamily.Default

    val wordmark = TextStyle(fontFamily = Heading, fontWeight = FontWeight.SemiBold, fontSize = 23.sp, letterSpacing = (-0.02).em)
    val title = TextStyle(fontFamily = Heading, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.02).em)
    val bigTitle = title.copy(fontSize = 30.sp, lineHeight = 36.sp)
    val input = TextStyle(fontFamily = Body, fontSize = 17.sp, lineHeight = 24.sp)
    val bodyLarge = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 22.sp)
    val body = TextStyle(fontFamily = Body, fontSize = 15.sp, lineHeight = 21.sp)
    val rowTitle = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
    val rowStrong = rowTitle.copy(fontWeight = FontWeight.SemiBold)
    val small = TextStyle(fontFamily = Body, fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontFamily = Body, fontSize = 12.sp, lineHeight = 16.sp)
    val sectionLabel = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.06.em)
    val button = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    val chip = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 14.sp)
    val code = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
}

val LocalValetColors = staticCompositionLocalOf { LightValetColors }

/** Read the current colours anywhere inside [ValetTheme]: `Valet.colors.ink`. */
object Valet {
    val colors: ValetColors
        @Composable get() = LocalValetColors.current
}

/** Follows the phone's light/dark setting. */
@Composable
fun ValetTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkValetColors else LightValetColors
    // Material components (buttons, text cursor, ripples) read this scheme.
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.ink,
            surface = colors.surface, onSurface = colors.ink,
            outline = colors.chipBorder,
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.ink,
            surface = colors.surface, onSurface = colors.ink,
            outline = colors.chipBorder,
        )
    }
    CompositionLocalProvider(LocalValetColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
