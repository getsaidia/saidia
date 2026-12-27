// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.ui.theme.Valet

/**
 * What the mic is doing, shown so the person knows within a second without reading (the PRD's
 * "Showing that it's listening"). Colour is never the only sign: each state moves differently,
 * has its own words under it, and the start of listening and of thinking each have a sound.
 */
enum class MicState { Ready, Starting, Listening, Thinking, Speaking }

/** The state from what's going on, in order of what the person most needs to know. */
fun micState(listening: Boolean, starting: Boolean, thinking: Boolean, speaking: Boolean): MicState = when {
    listening -> MicState.Listening
    starting -> MicState.Starting
    thinking -> MicState.Thinking
    speaking -> MicState.Speaking
    else -> MicState.Ready
}

/**
 * The round mic. Ready: still, the mic icon. Listening: a glow and a wave inside that follow the
 * real mic level ([level], 0 to 1), so a flat wave while talking means the mic isn't hearing.
 * Thinking: the wave stops flat and the whole button breathes slowly. Speaking: a speaker icon
 * and rings going steadily outward. [button] goes on the inner circle (taps, holds, semantics).
 */
@Composable
fun MicOrb(state: MicState, level: Float, size: Dp, button: Modifier, accent: Color = Valet.colors.accent) {
    val c = Valet.colors
    val loop = rememberInfiniteTransition(label = "mic")
    val heard by animateFloatAsState(if (state == MicState.Listening) level else 0f, tween(90), label = "level")
    val breath by loop.animateFloat(1f, 1.07f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    val ripple by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "ripple")
    val inner = size * 0.78f
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        when (state) {
            MicState.Listening -> Box(Modifier.size(inner).scale(1.08f + 0.2f * heard).clip(CircleShape).background(c.accentSoft))
            MicState.Thinking -> Box(Modifier.size(inner).scale(breath * 1.12f).clip(CircleShape).background(c.accentSoft))
            MicState.Speaking -> Canvas(Modifier.fillMaxSize()) {
                for (k in 0..1) {
                    val t = (ripple + k * 0.5f) % 1f
                    val r = this.size.minDimension / 2 * (0.78f + 0.22f * t)
                    drawCircle(accent.copy(alpha = 0.45f * (1 - t)), radius = r, style = Stroke(width = 3.dp.toPx()))
                }
            }
            else -> {}
        }
        Box(
            Modifier.size(inner).scale(if (state == MicState.Thinking) breath else 1f).clip(CircleShape).background(accent).then(button),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                MicState.Listening, MicState.Thinking -> Wave(if (state == MicState.Listening) heard else 0f, inner)
                MicState.Speaking -> Icon(painterResource(R.drawable.ic_volume), null, tint = c.onAccent, modifier = Modifier.size(inner * 0.4f))
                else -> Icon(painterResource(R.drawable.ic_mic), null, tint = c.onAccent, modifier = Modifier.size(inner * 0.4f))
            }
        }
    }
}

/** Five bars, tallest in the middle, as high as the voice is loud; flat dots when [level] is 0. */
@Composable
private fun Wave(level: Float, inner: Dp) {
    val shape = listOf(0.45f, 0.75f, 1f, 0.75f, 0.45f)
    val bar = inner * 0.07f
    Row(horizontalArrangement = Arrangement.spacedBy(bar * 0.8f), verticalAlignment = Alignment.CenterVertically) {
        shape.forEach { s ->
            val h = bar + (inner * 0.42f - bar) * (s * level)
            Box(Modifier.width(bar).height(h).clip(RoundedCornerShape(50)).background(Valet.colors.onAccent))
        }
    }
}
