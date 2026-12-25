package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val SubGlassDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianCanvas,
    primaryContainer = ElectricCyanDark,
    onPrimaryContainer = ElectricCyanSoft,
    secondary = CinemaAmber,
    onSecondary = ObsidianCanvas,
    secondaryContainer = CinemaAmberDark,
    onSecondaryContainer = CinemaAmberSoft,
    tertiary = LiveEmerald,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = LiveEmeraldDark,
    onTertiaryContainer = LiveEmerald,
    background = ObsidianCanvas,
    onBackground = InkPrimary,
    surface = CarbonSurface,
    onSurface = InkPrimary,
    surfaceVariant = CarbonSurfaceElevated,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = CarbonSurface,
    surfaceContainer = CarbonSurfaceElevated,
    surfaceContainerHigh = CarbonSurfaceHighest,
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF2B344A),
    outline = GlassStroke,
    outlineVariant = GlassStrokeSubtle,
    error = SoftCoral,
    onError = ObsidianCanvas,
    errorContainer = SoftCoralDark,
    onErrorContainer = SoftCoral,
)

val SubGlassShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SubGlassTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SubGlassDarkColorScheme,
        typography = SubGlassTypography,
        shapes = SubGlassShapes,
        content = content,
    )
}
