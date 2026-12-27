package com.twinframe.dualcam.core.render

import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.model.CameraProfiles

/**
 * Analog film and CCD rendering parameters shared by the real-time GL preview
 * and the offscreen full-resolution JPEG processor.
 */
data class FilmShaderParams(
    val exposureOffset: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val shadowLift: Float = 0f,
    val highlightRolloff: Float = 0f,
    val grainStrength: Float = 0f,
    val halationStrength: Float = 0f,
    val vignetteStrength: Float = 0f,
    val chromaticAberration: Float = 0f,
)

/**
 * Maps a [CameraProfile] to its tuned analog shader parameters.
 */
fun CameraProfile.toShaderParams(): FilmShaderParams = when (id) {
    // Classic 35mm daily film: balanced, subtle warmth, soft highlights, fine grain
    CameraProfiles.RC_35.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.04f,
        saturation = 1.0f,
        warmth = 0.05f,
        tint = 0.0f,
        shadowLift = 0.03f,
        highlightRolloff = 0.18f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.13f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.10f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.22f,
        chromaticAberration = 0.0f,
    )

    // Y2K CCD digicam: punchy compact digital, slightly cool shadows, subtle CA
    CameraProfiles.CCD_02.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.12f,
        saturation = 1.06f,
        warmth = -0.06f,
        tint = -0.02f,
        shadowLift = 0.0f,
        highlightRolloff = 0.08f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.07f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.18f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.18f,
        chromaticAberration = 0.08f,
    )

    // Night high-ISO film: lifted faded blacks, organic grain, warm halation, deep vignette
    CameraProfiles.F_1600.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.02f,
        saturation = 0.88f,
        warmth = 0.03f,
        tint = 0.02f,
        shadowLift = 0.08f,
        highlightRolloff = 0.22f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.26f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.28f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.34f,
        chromaticAberration = 0.0f,
    )

    // Daylight / cafe film: crisp, slight cool-green shadows, soft highlights
    CameraProfiles.FXN_DAILY.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.06f,
        saturation = 0.96f,
        warmth = -0.02f,
        tint = -0.04f,
        shadowLift = 0.02f,
        highlightRolloff = 0.16f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.11f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.10f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.18f,
        chromaticAberration = 0.0f,
    )

    // Classic instant film: lifted warm blacks, softer contrast, gentle fade
    CameraProfiles.POLA_S.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 0.96f,
        saturation = 0.90f,
        warmth = 0.07f,
        tint = 0.0f,
        shadowLift = 0.09f,
        highlightRolloff = 0.18f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.16f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.15f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.30f,
        chromaticAberration = 0.0f,
    )

    // 8mm retro film: warm faded tones, lifted blacks, halation, vignette, subtle flicker
    CameraProfiles.FILM_8MM.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.02f,
        saturation = 0.88f,
        warmth = 0.08f,
        tint = 0.0f,
        shadowLift = 0.08f,
        highlightRolloff = 0.20f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.24f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.16f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.36f,
        chromaticAberration = 0.0f,
    )

    // VHS / DCR camcorder: crisp late-90s digital, cool tint, scanlines & RGB shift
    CameraProfiles.VHS_DCR.id -> FilmShaderParams(
        exposureOffset = 0.0f,
        contrast = 1.08f,
        saturation = 0.92f,
        warmth = -0.03f,
        tint = -0.02f,
        shadowLift = 0.02f,
        highlightRolloff = 0.12f,
        grainStrength = if (grainStrength > 0f) grainStrength else 0.18f,
        halationStrength = if (halationStrength > 0f) halationStrength else 0.08f,
        vignetteStrength = if (vignetteStrength > 0f) vignetteStrength else 0.22f,
        chromaticAberration = 0.12f,
    )

    else -> FilmShaderParams(
        grainStrength = grainStrength,
        halationStrength = halationStrength,
        vignetteStrength = vignetteStrength,
    )
}
