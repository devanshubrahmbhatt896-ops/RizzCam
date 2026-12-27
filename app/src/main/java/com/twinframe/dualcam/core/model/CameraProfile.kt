package com.twinframe.dualcam.core.model

enum class CameraCategory {
    FILM_35MM,
    CCD_DIGITAL,
    INSTANT,
    RETRO_VIDEO,
    UTILITY,
}

enum class MediaSupport {
    PHOTO,
    VIDEO,
    BOTH,
}

enum class CameraAspectRatio {
    RATIO_4_3,
    RATIO_3_2,
    RATIO_1_1,
    RATIO_16_9,
}

/**
 * Defines a RizzCam camera body or standalone capture module.
 */
data class CameraProfile(
    val id: String,
    val name: String,
    val shortLabel: String,
    val category: CameraCategory,
    val mediaSupport: MediaSupport,
    val aspectRatio: CameraAspectRatio,
    val lutAssetPath: String? = null,
    val grainStrength: Float = 0f,
    val halationStrength: Float = 0f,
    val vignetteStrength: Float = 0f,
    val hasDateStamp: Boolean = false,
    val hasLightLeaks: Boolean = false,
    val frameOverlayAsset: String? = null,
    val isModule: Boolean = false,
)
