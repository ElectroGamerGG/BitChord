package com.bitchord.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val BitChordDarkColors = darkColorScheme(
    primary = BitChordRed,
    onPrimary = Color.White,
    primaryContainer = BitChordRed.copy(alpha = 0.2f),
    onPrimaryContainer = BitChordRedLight,
    secondary = BitChordRedLight,
    onSecondary = Color.White,
    background = DarkBackground,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkMuted,
    outline = DarkOutline,
    outlineVariant = Color(0x17FFFFFF),
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceVariant,
    surfaceContainerHigh = Color(0xFF232326),
)

private val BitChordLightColors = lightColorScheme(
    primary = BitChordRed,
    onPrimary = Color.White,
    primaryContainer = BitChordRed.copy(alpha = 0.12f),
    onPrimaryContainer = BitChordRed,
    secondary = BitChordAccentRed,
    onSecondary = Color.White,
    background = LightBackground,
    onBackground = LightInk,
    surface = LightSurface,
    onSurface = LightInk,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightInkMuted,
    outline = LightOutline,
    outlineVariant = Color(0x14000000),
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = Color(0xFFECECF1),
)

val BitChordShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun BitChordTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) BitChordDarkColors else BitChordLightColors,
        typography = BitChordTypography,
        shapes = BitChordShapes,
        content = content,
    )
}
