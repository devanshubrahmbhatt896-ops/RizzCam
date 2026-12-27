package com.twinframe.dualcam.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TwinFrameColorScheme = darkColorScheme(
    primary = TwinFrameColors.PrimaryText,
    onPrimary = TwinFrameColors.Background,
    secondary = TwinFrameColors.SecondaryText,
    onSecondary = TwinFrameColors.PrimaryText,
    background = TwinFrameColors.Background,
    onBackground = TwinFrameColors.PrimaryText,
    surface = TwinFrameColors.SurfaceBase,
    onSurface = TwinFrameColors.PrimaryText,
    surfaceVariant = TwinFrameColors.SurfaceOverlay85,
    onSurfaceVariant = TwinFrameColors.SecondaryText,
    outline = TwinFrameColors.HairlineBorder,
    error = TwinFrameColors.RecordingRed,
    onError = TwinFrameColors.PrimaryText,
)

@Composable
fun TwinFrameTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = TwinFrameColorScheme,
        typography = TwinFrameTypography,
        content = content,
    )
}
