package com.twinframe.dualcam.ui.theme

import androidx.compose.ui.graphics.Color

object TwinFrameColors {
    val Background = Color(0xFF121212)
    val SurfaceBase = Color(0xFF1E1E1E)
    val SurfaceOverlay75 = SurfaceBase.copy(alpha = 0.75f)
    val SurfaceOverlay85 = SurfaceBase.copy(alpha = 0.85f)
    val PrimaryText = Color(0xFFF5F5F7)
    val SecondaryText = Color(0xFF8E8E93)
    val HairlineBorder = Color(0xFF8E8E93).copy(alpha = 0.30f)
    val RecordingRed = Color(0xFFE5484D)
}
