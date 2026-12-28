package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val GenieDarkColorScheme = darkColorScheme(
    primary = ElectricIndigo,
    onPrimary = CrispWhite,
    primaryContainer = DeepIndigoSurface,
    onPrimaryContainer = IndigoHover,
    secondary = LuminousCyan,
    onSecondary = ObsidianBackground,
    secondaryContainer = ElevatedSlate,
    onSecondaryContainer = CrispWhite,
    tertiary = SoftViolet,
    onTertiary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = CrispWhite,
    surface = SlateSurface,
    onSurface = CrispWhite,
    surfaceVariant = ElevatedSlate,
    onSurfaceVariant = CoolSlate,
    outline = SubtleBorder,
    error = CoralError,
    onError = ObsidianBackground,
    errorContainer = ErrorContainerDark,
    onErrorContainer = CrispWhite
)

private val GenieShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun GenieTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GenieDarkColorScheme,
        typography = Typography,
        shapes = GenieShapes,
        content = content
    )
}
