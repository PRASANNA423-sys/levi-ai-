package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LeviDarkColorScheme = darkColorScheme(
    primary = TitaniumWhite,
    onPrimary = ObsidianBlack,
    primaryContainer = GraphiteHighest,
    onPrimaryContainer = PlatinumText,
    secondary = Color(0xFFD4D4D8),
    onSecondary = ObsidianBlack,
    secondaryContainer = GraphiteSurface,
    onSecondaryContainer = PlatinumText,
    tertiary = SilverText,
    onTertiary = ObsidianBlack,
    tertiaryContainer = GraphiteElevated,
    onTertiaryContainer = PlatinumText,
    background = ObsidianBlack,
    onBackground = PlatinumText,
    surface = GraphiteBase,
    onSurface = PlatinumText,
    surfaceVariant = GraphiteSurface,
    onSurfaceVariant = SilverText,
    surfaceContainerLow = GraphiteElevated,
    surfaceContainer = GraphiteSurface,
    surfaceContainerHigh = GraphiteHighest,
    outline = HairlineOutline,
    outlineVariant = Color(0xFF1F1F25),
    error = MonochromeError,
    onError = TitaniumWhite,
    errorContainer = MonochromeErrorContainer,
    onErrorContainer = MonochromeErrorText
)

private val LeviLightColorScheme = lightColorScheme(
    primary = LightMonoPrimary,
    onPrimary = TitaniumWhite,
    primaryContainer = LightMonoSurfaceVariant,
    onPrimaryContainer = LightMonoPrimary,
    secondary = LightMonoSecondary,
    onSecondary = TitaniumWhite,
    secondaryContainer = LightMonoSurfaceVariant,
    onSecondaryContainer = LightMonoPrimary,
    tertiary = SlateMuted,
    onTertiary = TitaniumWhite,
    background = LightMonoBg,
    onBackground = LightMonoPrimary,
    surface = LightMonoSurface,
    onSurface = LightMonoPrimary,
    surfaceVariant = LightMonoSurfaceVariant,
    onSurfaceVariant = SlateMuted,
    outline = LightMonoOutline
)

private val LeviShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LeviAiTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) LeviDarkColorScheme else LeviLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = LeviTypography,
        shapes = LeviShapes,
        content = content
    )
}
