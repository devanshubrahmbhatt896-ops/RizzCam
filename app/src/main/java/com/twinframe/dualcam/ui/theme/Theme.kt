package com.twinframe.dualcam.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val RizzCamColorScheme = darkColorScheme(
    primary = RizzCamColors.PrimaryText,
    onPrimary = RizzCamColors.Background,
    secondary = RizzCamColors.SecondaryText,
    onSecondary = RizzCamColors.PrimaryText,
    background = RizzCamColors.Background,
    onBackground = RizzCamColors.PrimaryText,
    surface = RizzCamColors.SurfaceBase,
    onSurface = RizzCamColors.PrimaryText,
    surfaceVariant = RizzCamColors.SurfaceOverlay85,
    onSurfaceVariant = RizzCamColors.SecondaryText,
    outline = RizzCamColors.HairlineBorder,
    error = RizzCamColors.RecordingRed,
    onError = RizzCamColors.PrimaryText,
)

@Composable
fun RizzCamTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = RizzCamColorScheme,
        typography = RizzCamTypography,
        content = content,
    )
}
