package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val OneUiOverlayColorScheme = darkColorScheme(
    primary = GalaxyAiBlue,
    onPrimary = PureWhite,
    secondary = GalaxyAiMint,
    onSecondary = PureWhite,
    tertiary = GalaxyAiCyan,
    background = SurfaceDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceContainerDark,
    onSurfaceVariant = SoftWhite,
    error = ErrorCoral,
    onError = SurfaceDark
)

@Composable
fun SketchToImageTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = OneUiOverlayColorScheme,
        typography = Typography,
        content = content
    )
}
