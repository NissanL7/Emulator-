package com.nexus.gamehub.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object NexusColors {
    val Blue = Color(0xFF4D8DFF)
    val Violet = Color(0xFF9B5CFF)
    val Cyan = Color(0xFF38E1D4)
    val Green = Color(0xFF4ADE80)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFF87171)
    val Bg = Color(0xFF0A0A0F)
    val Surface = Color(0xFF14141D)
    val SurfaceHigh = Color(0xFF1E1E2A)
}

@Composable
fun NexusTheme(themeMode: Int, content: @Composable () -> Unit) {
    // Liquid-glass: screens render on a transparent window over the animated
    // GlassBackground, so every Scaffold/TopAppBar becomes glass automatically.
    val scheme = when (themeMode) {
        1 -> darkColorScheme(
            primary = NexusColors.Blue,
            onPrimary = Color.White,
            secondary = NexusColors.Violet,
            onSecondary = Color.White,
            tertiary = NexusColors.Cyan,
            background = Color.Transparent,
            onBackground = Color(0xFFE6E6EE),
            surface = Color(0xE6161620),
            onSurface = Color(0xFFE6E6EE),
            surfaceVariant = Color(0xFF15151C),
            onSurfaceVariant = Color(0xFFB0B0C0),
            primaryContainer = Color(0xFF0F2A55),
            onPrimaryContainer = Color(0xFFD6E4FF),
        )
        2 -> lightColorScheme(
            primary = Color(0xFF2B5FC7),
            onPrimary = Color.White,
            secondary = Color(0xFF7A3DF0),
            onSecondary = Color.White,
            tertiary = Color(0xFF0E9C90),
            background = Color.Transparent,
            onBackground = Color(0xFF15151C),
            surface = Color(0xF2FFFFFF),
            onSurface = Color(0xFF15151C),
            surfaceVariant = Color(0xFFE9E9F1),
            onSurfaceVariant = Color(0xFF4A4A5A),
        )
        else -> darkColorScheme(
            primary = NexusColors.Blue,
            onPrimary = Color.White,
            secondary = NexusColors.Violet,
            onSecondary = Color.White,
            tertiary = NexusColors.Cyan,
            background = Color.Transparent,
            onBackground = Color(0xFFE6E6EE),
            surface = Color(0xE6161620),
            onSurface = Color(0xFFE6E6EE),
            surfaceVariant = NexusColors.SurfaceHigh,
            onSurfaceVariant = Color(0xFFB0B0C0),
            primaryContainer = Color(0xFF0F2A55),
            onPrimaryContainer = Color(0xFFD6E4FF),
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
