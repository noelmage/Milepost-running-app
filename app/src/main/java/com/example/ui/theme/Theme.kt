package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MilepostLightColorScheme = lightColorScheme(
    primary = BibTerracotta,
    onPrimary = ElevatedCream,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = OnTerracottaContainer,
    secondary = ParklandPine,
    onSecondary = ElevatedCream,
    secondaryContainer = PineContainer,
    onSecondaryContainer = OnPineContainer,
    tertiary = TimingOchre,
    onTertiary = ElevatedCream,
    tertiaryContainer = OchreContainer,
    onTertiaryContainer = OnOchreContainer,
    background = AlabasterParchment,
    onBackground = EspressoInk,
    surface = ElevatedCream,
    onSurface = EspressoInk,
    surfaceVariant = LinenSurfaceVariant,
    onSurfaceVariant = WarmSlateUmber,
    surfaceContainerLowest = ElevatedCream,
    surfaceContainerLow = AlabasterParchment,
    surfaceContainer = LinenSurfaceVariant,
    surfaceContainerHigh = WarmSandContainer,
    outline = MutedStone,
    outlineVariant = HairlineUmber,
    error = CrimsonAlert,
    onError = ElevatedCream,
    errorContainer = CrimsonContainer,
    onErrorContainer = OnCrimsonContainer
)

private val ColorDarkError = androidx.compose.ui.graphics.Color(0xFFF2B8B5)

private val MilepostDarkColorScheme = darkColorScheme(
    primary = DarkTerracotta,
    onPrimary = DarkOnTerracotta,
    primaryContainer = DarkTerracottaContainer,
    onPrimaryContainer = TerracottaContainer,
    secondary = DarkPine,
    onSecondary = DarkOnPine,
    secondaryContainer = DarkPineContainer,
    onSecondaryContainer = PineContainer,
    tertiary = DarkOchre,
    onTertiary = DarkOnOchre,
    tertiaryContainer = DarkOchreContainer,
    onTertiaryContainer = OchreContainer,
    background = DarkPaperBackground,
    onBackground = DarkPaperInk,
    surface = DarkSurfaceCard,
    onSurface = DarkPaperInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkWarmMuted,
    outline = DarkWarmMuted,
    outlineVariant = DarkOutline,
    error = ColorDarkError,
    onError = DarkOnTerracotta,
    errorContainer = CrimsonAlert,
    onErrorContainer = CrimsonContainer
)

private val MilepostShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MilepostTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) MilepostDarkColorScheme else MilepostLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = MilepostShapes,
        content = content
    )
}
