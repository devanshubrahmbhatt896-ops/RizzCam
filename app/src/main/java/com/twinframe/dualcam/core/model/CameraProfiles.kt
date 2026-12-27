package com.twinframe.dualcam.core.model

/**
 * Initial registry of RizzCam camera bodies and modules.
 */
object CameraProfiles {
    val RC_35 = CameraProfile(
        id = "rc_35",
        name = "RizzCam 35",
        shortLabel = "RC 35",
        category = CameraCategory.FILM_35MM,
        mediaSupport = MediaSupport.PHOTO,
        aspectRatio = CameraAspectRatio.RATIO_3_2,
    )

    val FXN_DAILY = CameraProfile(
        id = "fxn_daily",
        name = "FXN Daily",
        shortLabel = "FXN Daily",
        category = CameraCategory.FILM_35MM,
        mediaSupport = MediaSupport.PHOTO,
        aspectRatio = CameraAspectRatio.RATIO_3_2,
        hasDateStamp = true,
        hasLightLeaks = true,
    )

    val CCD_02 = CameraProfile(
        id = "ccd_02",
        name = "CCD 02",
        shortLabel = "CCD 02",
        category = CameraCategory.CCD_DIGITAL,
        mediaSupport = MediaSupport.BOTH,
        aspectRatio = CameraAspectRatio.RATIO_4_3,
    )

    val F_1600 = CameraProfile(
        id = "f_1600",
        name = "F-1600",
        shortLabel = "F-1600",
        category = CameraCategory.FILM_35MM,
        mediaSupport = MediaSupport.PHOTO,
        aspectRatio = CameraAspectRatio.RATIO_4_3,
    )

    val POLA_S = CameraProfile(
        id = "pola_s",
        name = "Pola-S",
        shortLabel = "Pola-S",
        category = CameraCategory.INSTANT,
        mediaSupport = MediaSupport.PHOTO,
        aspectRatio = CameraAspectRatio.RATIO_1_1,
        hasDateStamp = false,
        hasLightLeaks = true,
        frameOverlayAsset = "pola_classic",
    )

    val FILM_8MM = CameraProfile(
        id = "film_8mm",
        name = "8mm Film",
        shortLabel = "8mm",
        category = CameraCategory.RETRO_VIDEO,
        mediaSupport = MediaSupport.VIDEO,
        aspectRatio = CameraAspectRatio.RATIO_4_3,
        hasDateStamp = false,
        hasLightLeaks = true,
    )

    val VHS_DCR = CameraProfile(
        id = "vhs_dcr",
        name = "VHS / DCR",
        shortLabel = "VHS",
        category = CameraCategory.RETRO_VIDEO,
        mediaSupport = MediaSupport.VIDEO,
        aspectRatio = CameraAspectRatio.RATIO_4_3,
        hasDateStamp = true,
        hasLightLeaks = false,
    )

    val TWINFRAME_DUAL = CameraProfile(
        id = "twinframe_dual",
        name = "TwinFrame Dual",
        shortLabel = "TwinFrame",
        category = CameraCategory.UTILITY,
        mediaSupport = MediaSupport.BOTH,
        aspectRatio = CameraAspectRatio.RATIO_4_3,
        isModule = true,
    )

    val all: List<CameraProfile> = listOf(
        RC_35,
        FXN_DAILY,
        CCD_02,
        F_1600,
        POLA_S,
        FILM_8MM,
        VHS_DCR,
        TWINFRAME_DUAL,
    )

    fun findById(id: String): CameraProfile? = all.firstOrNull { it.id == id }
}
