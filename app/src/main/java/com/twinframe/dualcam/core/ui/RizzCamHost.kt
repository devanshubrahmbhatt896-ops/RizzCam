package com.twinframe.dualcam.core.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.model.CameraProfiles
import com.twinframe.dualcam.modules.twinframe.ExportSheet
import com.twinframe.dualcam.modules.twinframe.TwinFrameCameraScreen
import com.twinframe.dualcam.modules.twinframe.media.DualVideoExporter
import com.twinframe.dualcam.modules.twinframe.media.ExportState

/**
 * Top-level host router switching between RizzCam film/CCD/instant cameras, gallery import,
 * and TwinFrame Dual, presenting [CameraSwitcherSheet] on demand.
 */
@Composable
fun RizzCamHost(
    modifier: Modifier = Modifier,
    initialProfile: CameraProfile = CameraProfiles.RC_35,
) {
    var activeProfile by remember { mutableStateOf(initialProfile) }
    var switcherVisible by remember { mutableStateOf(false) }
    var galleryVisible by remember { mutableStateOf(false) }
    var importedPhotoUri by remember { mutableStateOf<Uri?>(null) }

    if (galleryVisible) {
        FilmRollGalleryScreen(
            onClose = { galleryVisible = false },
            modifier = modifier,
        )
        return
    }

    val currentImportUri = importedPhotoUri
    if (currentImportUri != null) {
        GalleryImportScreen(
            uri = currentImportUri,
            initialProfile = activeProfile,
            onClose = { importedPhotoUri = null },
            modifier = modifier,
        )
        return
    }

    when (activeProfile.id) {
        CameraProfiles.TWINFRAME_DUAL.id -> TwinFrameModuleHost(
            modifier = modifier,
            onOpenCameraSwitcher = { switcherVisible = true },
        )

        else -> FilmCameraScreen(
            activeProfile = activeProfile,
            onOpenCameraSwitcher = { switcherVisible = true },
            onOpenGallery = { galleryVisible = true },
            onImportPhoto = { uri -> importedPhotoUri = uri },
            modifier = modifier,
        )
    }

    if (switcherVisible) {
        CameraSwitcherSheet(
            activeProfile = activeProfile,
            onSelectProfile = { activeProfile = it },
            onDismiss = { switcherVisible = false },
        )
    }
}

@Composable
private fun TwinFrameModuleHost(
    onOpenCameraSwitcher: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val exporter = remember(context) {
        DualVideoExporter(context.applicationContext)
    }

    DisposableEffect(exporter) {
        onDispose {
            exporter.cancel()
        }
    }

    val exportState by exporter.exportState.collectAsStateWithLifecycle()

    TwinFrameCameraScreen(
        modifier = modifier,
        isExporting = exportState is ExportState.Exporting,
        onVideoFinalized = { masterFile ->
            exporter.exportBoth(masterFile)
        },
        onOpenCameraSwitcher = onOpenCameraSwitcher,
    )

    if (exportState !is ExportState.Idle) {
        ExportSheet(
            state = exportState,
            onCancel = { exporter.cancel() },
            onRetry = { masterFile -> exporter.retryExport(masterFile) },
            onDismiss = { exporter.resetToIdle() },
        )
    }
}
