package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = SignalTealDark,
    onPrimary = OnSignalTealDark,
    primaryContainer = SignalTealContainerDark,
    onPrimaryContainer = SignalTealDark,
    secondary = TelemetryAmber,
    onSecondary = SlateVoid,
    secondaryContainer = TelemetryAmberContainerDark,
    onSecondaryContainer = TelemetryAmber,
    tertiary = RouteBlue,
    onTertiary = TextPrimaryDark,
    tertiaryContainer = RouteBlueContainerDark,
    onTertiaryContainer = RouteBlue,
    error = AlertCoral,
    onError = TextPrimaryDark,
    errorContainer = AlertCoralContainerDark,
    onErrorContainer = AlertCoral,
    background = SlateVoid,
    onBackground = TextPrimaryDark,
    surface = SlateSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = SlateVoid,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceVariant,
    surfaceContainerHigh = SlateSurfaceHigh,
    surfaceContainerHighest = SlateOutline,
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle
)

private val LightColorScheme = lightColorScheme(
    primary = SignalTealLight,
    onPrimary = OnSignalTealLight,
    primaryContainer = SignalTealContainerLight,
    onPrimaryContainer = SignalTealLight,
    secondary = TelemetryAmber,
    onSecondary = IceSurface,
    secondaryContainer = TelemetryAmberContainerLight,
    onSecondaryContainer = TextPrimaryLight,
    tertiary = RouteBlue,
    onTertiary = IceSurface,
    tertiaryContainer = RouteBlueContainerLight,
    onTertiaryContainer = RouteBlue,
    error = AlertCoral,
    onError = IceSurface,
    errorContainer = AlertCoralContainerLight,
    onErrorContainer = AlertCoral,
    background = IceCanvas,
    onBackground = TextPrimaryLight,
    surface = IceSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = IceSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = IceSurface,
    surfaceContainerLow = IceCanvas,
    surfaceContainer = IceSurfaceVariant,
    surfaceContainerHigh = IceSurfaceHigh,
    surfaceContainerHighest = IceOutline,
    outline = IceOutline,
    outlineVariant = IceOutlineSubtle
)

val FleetShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

enum class ThemeMode {
    SYSTEM, DARK, LIGHT
}

@Composable
fun FleetPulseTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    MaterialTheme(
        colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
        typography = FleetTypography,
        shapes = FleetShapes,
        content = content
    )
}
