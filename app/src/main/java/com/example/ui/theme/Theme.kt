package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

private val SkyShiftColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = DeepOrbit,
    primaryContainer = CyanDim,
    onPrimaryContainer = TextPrimary,
    secondary = SolarGold,
    onSecondary = DeepOrbit,
    secondaryContainer = PanelElevated,
    onSecondaryContainer = SolarGold,
    tertiary = PlasmaViolet,
    onTertiary = DeepOrbit,
    background = DeepOrbit,
    onBackground = TextPrimary,
    surface = TacticalNavy,
    onSurface = TextPrimary,
    surfaceVariant = PanelSurface,
    onSurfaceVariant = TextSecondary,
    outline = OutlineTactical,
    error = CrimsonBoss,
    onError = TextPrimary,
)

private val SkyShiftShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
)

@Composable
fun SkyShiftTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SkyShiftColorScheme,
        typography = SkyShiftTypography,
        shapes = SkyShiftShapes,
    ) {
        Surface(
            color = DeepOrbit,
            contentColor = TextPrimary,
        ) {
            CompositionLocalProvider(LocalContentColor provides TextPrimary) {
                content()
            }
        }
    }
}
