package com.nexus.gamehub.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.ui.theme.NexusColors
import kotlin.math.roundToInt

/**
 * Nexus "liquid glass" design system.
 *
 * GlassBackground — three slowly drifting radial light blobs behind the whole app.
 * Radial gradients are inherently soft, so no expensive blur pass is needed; the
 * translucent glass panes in the foreground pick the drifting light up and the UI
 * literally glows and moves. Glass panes = white at low alpha + a liquid gradient
 * stroke + a specular top highlight (see CardSurface / GameCard).
 */
object GlassStyle {
    /** The glass pane fill: ~8% white — content shows through, light blobs shine under it. */
    val Fill = Color(0x14FFFFFF)

    /** Stronger pane for emphasis surfaces. */
    val FillStrong = Color(0x24FFFFFF)
}

@Composable
fun GlassBackground(dark: Boolean, modifier: Modifier = Modifier) {
    val trans = rememberInfiniteTransition(label = "nexus-glass")
    val p1 by trans.animateFloat(0f, 1f, infiniteRepeatable(tween(13000, easing = LinearEasing), RepeatMode.Reverse), label = "p1")
    val p2 by trans.animateFloat(0f, 1f, infiniteRepeatable(tween(17500, easing = LinearEasing), RepeatMode.Reverse), label = "p2")
    val p3 by trans.animateFloat(0f, 1f, infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Reverse), label = "p3")
    val base = if (dark) NexusColors.Bg else Color(0xFFF6F6FA)
    val dim = if (dark) 1f else 0.55f
    Box(modifier.fillMaxSize().clipToBounds().background(base)) {
        GlassBlob(
            Modifier.align(Alignment.TopStart).offset(x = (-120).dp, y = (-80).dp),
            NexusColors.Blue.copy(alpha = 0.34f * dim), 300.dp, 90.dp, 60.dp, p1,
        )
        GlassBlob(
            Modifier.align(Alignment.BottomEnd).offset(x = 110.dp, y = 90.dp),
            NexusColors.Violet.copy(alpha = 0.30f * dim), 340.dp, 100.dp, 70.dp, p2,
        )
        GlassBlob(
            Modifier.align(Alignment.Center).offset(x = 40.dp, y = 150.dp),
            NexusColors.Cyan.copy(alpha = 0.20f * dim), 260.dp, 70.dp, 85.dp, p3,
        )
        // Vignette keeps screen edges dark so text contrast stays high.
        Spacer(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = if (dark) 0.32f else 0.05f)),
            ),
        )
    }
}

@Composable
private fun GlassBlob(m: Modifier, color: Color, radius: Dp, travelX: Dp, travelY: Dp, phase: Float) {
    Spacer(
        m
            .size(radius * 2)
            .offset {
                IntOffset(
                    (travelX * (phase * 2f - 1f)).roundToPx(),
                    (travelY * (phase * 2f - 1f)).roundToPx(),
                )
            }
            .drawBehind {
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = size.minDimension / 2f
                drawCircle(
                    brush = Brush.radialGradient(listOf(color, Color.Transparent), center = c, radius = r),
                    radius = r,
                    center = c,
                )
            },
    )
}

/** Springy press-down scale for glass elements — pair with a clickable's interactionSource. */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.96f): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 900f),
        label = "nexus-press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin.Center
    }
}

/** Liquid gradient stroke for glass panes (electric blue -> violet -> cyan). */
@Composable
fun Modifier.glassBorder(shape: Shape): Modifier {
    val brush = Brush.linearGradient(
        listOf(
            NexusColors.Blue.copy(alpha = 0.45f),
            NexusColors.Violet.copy(alpha = 0.45f),
            NexusColors.Cyan.copy(alpha = 0.28f),
            NexusColors.Blue.copy(alpha = 0.45f),
        ),
    )
    return border(1.dp, brush, shape)
}
