package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val VehiclueDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = CarbonBlack,
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = OnCyanContainerDark,
    secondary = SilverGreyText,
    onSecondary = CarbonBlack,
    secondaryContainer = GraphiteElevated,
    onSecondaryContainer = PureWhite,
    tertiary = DeepCyan,
    onTertiary = PureWhite,
    background = CarbonBlack,
    onBackground = PureWhite,
    surface = ObsidianSurface,
    onSurface = PureWhite,
    surfaceVariant = GraphiteCard,
    onSurfaceVariant = SilverGreyText,
    surfaceContainerLowest = CarbonBlack,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = GraphiteCard,
    surfaceContainerHigh = GraphiteElevated,
    surfaceContainerHighest = DarkSlateGrey,
    outline = DarkOutlineGrey,
    outlineVariant = DarkSlateGrey,
    error = ErrorRedDark,
    errorContainer = ErrorContainerDark
)

private val VehiclueLightColorScheme = lightColorScheme(
    primary = DeepCyan,
    onPrimary = PureWhite,
    primaryContainer = CyanContainerLight,
    onPrimaryContainer = OnCyanContainerLight,
    secondary = DarkSlateGrey,
    onSecondary = PureWhite,
    secondaryContainer = LightSurfaceGrey,
    onSecondaryContainer = CarbonBlack,
    tertiary = ElectricCyan,
    onTertiary = CarbonBlack,
    background = SoftIceWhite,
    onBackground = CarbonBlack,
    surface = PureWhite,
    onSurface = CarbonBlack,
    surfaceVariant = LightSurfaceGrey,
    onSurfaceVariant = MutedSlateGrey,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = SoftIceWhite,
    surfaceContainer = LightSurfaceGrey,
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFCBD5E1),
    outline = LightOutlineGrey,
    outlineVariant = Color(0xFFE2E8F0),
    error = ErrorRedLight,
    errorContainer = ErrorContainerLight
)

private val VehiclueShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VehiclueTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) VehiclueDarkColorScheme else VehiclueLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = VehiclueTypography,
        shapes = VehiclueShapes,
        content = content
    )
}
