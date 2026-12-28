package com.twinframe.dualcam.core.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twinframe.dualcam.core.camera.FilmCameraController
import com.twinframe.dualcam.core.camera.FlashModeOption
import com.twinframe.dualcam.core.camera.TimerOption
import com.twinframe.dualcam.core.media.FilmRollRepository
import com.twinframe.dualcam.core.media.RetroExportState
import com.twinframe.dualcam.core.media.RetroVideoExporter
import com.twinframe.dualcam.core.model.CameraAspectRatio
import com.twinframe.dualcam.core.model.CameraCategory
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.render.FilmGLSurfaceView
import com.twinframe.dualcam.core.render.toShaderParams
import com.twinframe.dualcam.ui.theme.RizzCamColors
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FrostedSurface = Color(0xFF1C1C1E).copy(alpha = 0.78f)
private val SubtleHairline = Color.White.copy(alpha = 0.10f)
private val FrontFlashWarmWhite = Color(0xFFFFF5E8)

/**
 * Minimalist dark viewfinder for RizzCam analog film/CCD/instant cameras backed by real-time
 * OpenGL ES 2.0 preview ([FilmGLSurfaceView]), offscreen JPEG processing, flash, self-timer,
 * double exposure, and [FilmToolsSheet].
 */
@Composable
fun FilmCameraScreen(
    activeProfile: CameraProfile,
    onOpenCameraSwitcher: () -> Unit,
    onOpenGallery: () -> Unit = {},
    onImportPhoto: (Uri) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onImportPhoto(uri)
        }
    }

    val controller = remember(context) { FilmCameraController(context) }
    val glView = remember(context) { FilmGLSurfaceView(context) }
    val retroExporter = remember(context) { RetroVideoExporter(context.applicationContext) }

    val isRetroVideo = activeProfile.category == CameraCategory.RETRO_VIDEO
    val isCapturing by controller.isCapturing.collectAsStateWithLifecycle()
    val isRecording by controller.isRecording.collectAsStateWithLifecycle()
    val recordingSeconds by controller.recordingDurationSeconds.collectAsStateWithLifecycle()
    val hasAudioEnabled by controller.hasAudioEnabled.collectAsStateWithLifecycle()
    val retroExportState by retroExporter.exportState.collectAsStateWithLifecycle()
    val lensFacing by controller.lensFacing.collectAsStateWithLifecycle()
    val flashMode by controller.flashMode.collectAsStateWithLifecycle()
    val doubleExposureGhost by controller.doubleExposureGhost.collectAsStateWithLifecycle()
    val zoomRatio by controller.zoomRatio.collectAsStateWithLifecycle()
    val currentZoomRatio by rememberUpdatedState(zoomRatio)
    val cameraError by controller.cameraError.collectAsStateWithLifecycle()

    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusVisible by remember { mutableStateOf(false) }
    var focusTapId by remember { mutableIntStateOf(0) }

    var zoomBadgeVisible by remember { mutableStateOf(false) }
    var zoomEventId by remember { mutableIntStateOf(0) }

    var flashVisible by remember { mutableStateOf(false) }
    var frontFlashOverlayVisible by remember { mutableStateOf(false) }
    var flashId by remember { mutableIntStateOf(0) }

    var confirmationText by remember { mutableStateOf<String?>(null) }
    var confirmationId by remember { mutableIntStateOf(0) }

    var toolsSheetVisible by remember { mutableStateOf(false) }
    var timerOption by remember { mutableStateOf(TimerOption.OFF) }
    var doubleExposureEnabled by remember { mutableStateOf(false) }
    var warmthOffset by remember { mutableFloatStateOf(0f) }
    var softGlowEnabled by remember { mutableStateOf(false) }
    var dateStampEnabled by remember { mutableStateOf(activeProfile.hasDateStamp) }
    var lightLeakEnabled by remember { mutableStateOf(false) }
    var saveOriginalEnabled by remember { mutableStateOf(false) }
    var latestThumbnail by remember { mutableStateOf<Bitmap?>(null) }

    var countdownValue by remember { mutableStateOf<Int?>(null) }
    var countdownJob by remember { mutableStateOf<Job?>(null) }

    val effectiveParams = remember(activeProfile, warmthOffset, softGlowEnabled) {
        val base = activeProfile.toShaderParams()
        base.copy(
            warmth = base.warmth + warmthOffset,
            halationStrength = base.halationStrength + if (softGlowEnabled) 0.12f else 0f,
        )
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        countdownValue = null
    }

    fun executeCaptureNow() {
        val useFrontScreenFlash = lensFacing == CameraSelector.LENS_FACING_FRONT &&
            flashMode == FlashModeOption.ON
        if (useFrontScreenFlash) {
            frontFlashOverlayVisible = true
        }
        flashId += 1
        controller.capturePhoto(
            profile = activeProfile,
            paramsOverride = effectiveParams,
            doubleExposureEnabled = doubleExposureEnabled,
            dateStampEnabled = dateStampEnabled,
            lightLeakEnabled = lightLeakEnabled,
            saveOriginal = saveOriginalEnabled,
        ) { _, error, isFirstShot ->
            frontFlashOverlayVisible = false
            if (isFirstShot) {
                confirmationText = null
            } else {
                confirmationText = error ?: "Saved to Pictures/RizzCam"
                confirmationId += 1
            }
        }
    }

    LaunchedEffect(activeProfile.id) {
        cancelCountdown()
        controller.cancelDoubleExposure()
        controller.setVideoModeEnabled(activeProfile.category == CameraCategory.RETRO_VIDEO)
        dateStampEnabled = activeProfile.hasDateStamp
    }

    LaunchedEffect(retroExportState) {
        when (val st = retroExportState) {
            is RetroExportState.Success -> {
                confirmationText = "Saved to Movies/RizzCam"
                confirmationId += 1
                retroExporter.resetToIdle()
            }
            is RetroExportState.Error -> {
                confirmationText = st.message
                confirmationId += 1
                retroExporter.resetToIdle()
            }
            else -> Unit
        }
    }

    LaunchedEffect(effectiveParams) {
        glView.setShaderParams(effectiveParams)
    }

    LaunchedEffect(focusTapId) {
        if (focusTapId > 0) {
            focusVisible = true
            delay(1_200L)
            focusVisible = false
        }
    }

    LaunchedEffect(zoomEventId) {
        if (zoomEventId > 0) {
            zoomBadgeVisible = true
            delay(1_500L)
            zoomBadgeVisible = false
        }
    }

    LaunchedEffect(flashId) {
        if (flashId > 0) {
            flashVisible = true
            delay(110L)
            flashVisible = false
        }
    }

    LaunchedEffect(confirmationId) {
        if (confirmationId > 0) {
            latestThumbnail = FilmRollRepository.loadLatestThumbnail(context)
            delay(2_200L)
            confirmationText = null
        }
    }

    LaunchedEffect(Unit) {
        latestThumbnail = FilmRollRepository.loadLatestThumbnail(context)
    }

    DisposableEffect(controller, glView, lifecycleOwner) {
        glView.onSurfaceTextureReady = { surfaceTexture ->
            controller.bind(surfaceTexture, lifecycleOwner)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    cancelCountdown()
                    glView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            cancelCountdown()
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onSurfaceTextureReady = null
            controller.release()
            retroExporter.cancel()
            glView.release()
        }
    }

    val aspectRatio = when (activeProfile.aspectRatio) {
        CameraAspectRatio.RATIO_3_2 -> 2f / 3f
        CameraAspectRatio.RATIO_4_3 -> 3f / 4f
        CameraAspectRatio.RATIO_1_1 -> 1f
        CameraAspectRatio.RATIO_16_9 -> 9f / 16f
    }

    val isRetroRendering = retroExportState is RetroExportState.Rendering
    val controlsBusy = isCapturing || isRecording || isRetroRendering || countdownValue != null

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RizzCamColors.Background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FilmTopBar(
                activeProfile = activeProfile,
                isRetroVideo = isRetroVideo,
                isRecording = isRecording,
                recordingSeconds = recordingSeconds,
                hasAudioEnabled = hasAudioEnabled,
                dateStampEnabled = dateStampEnabled,
                lightLeakEnabled = lightLeakEnabled,
                enabled = !controlsBusy,
                onOpenSwitcher = {
                    cancelCountdown()
                    onOpenCameraSwitcher()
                },
                onToggleAudio = { controller.setAudioEnabled(!hasAudioEnabled) },
                onToggleDateStamp = { dateStampEnabled = !dateStampEnabled },
                onToggleLightLeak = { lightLeakEnabled = !lightLeakEnabled },
                onOpenTools = { toolsSheetVisible = true },
            )

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val focusBoxSize = 56.dp
                val focusHalfPx = with(LocalDensity.current) { (focusBoxSize / 2).toPx() }
                val focusScale by animateFloatAsState(
                    targetValue = if (focusVisible) 1f else 1.16f,
                    animationSpec = tween(durationMillis = 160),
                    label = "filmFocusScale",
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, SubtleHairline, RoundedCornerShape(24.dp))
                        .onSizeChanged { viewfinderSize = it }
                        .pointerInput(controller) {
                            detectTapGestures { offset ->
                                controller.focusAtPoint(
                                    viewWidth = viewfinderSize.width.toFloat(),
                                    viewHeight = viewfinderSize.height.toFloat(),
                                    x = offset.x,
                                    y = offset.y,
                                )
                                focusPoint = offset
                                focusTapId += 1
                            }
                        }
                        .pointerInput(controller) {
                            detectTransformGestures { _, _, zoom, _ ->
                                if (zoom != 1f) {
                                    controller.setZoomRatio(currentZoomRatio * zoom)
                                    zoomEventId += 1
                                }
                            }
                        },
                ) {
                    AndroidView(
                        factory = { glView },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Double Exposure ~35% ghost overlay
                    val ghost = doubleExposureGhost
                    if (ghost != null && !ghost.isRecycled) {
                        Image(
                            bitmap = ghost.asImageBitmap(),
                            contentDescription = "Double exposure ghost frame",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(0.35f),
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = flashVisible,
                        enter = fadeIn(tween(40)),
                        exit = fadeOut(tween(140)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = 0.45f)),
                        )
                    }

                    // Self-timer large translucent numeral
                    val count = countdownValue
                    if (count != null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = count.toString(),
                                fontSize = 84.sp,
                                fontWeight = FontWeight.Light,
                                color = RizzCamColors.PrimaryText.copy(alpha = 0.82f),
                            )
                        }
                    }

                    // Double exposure 1 / 2 indicator with cancel button
                    if (doubleExposureGhost != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp),
                            shape = CircleShape,
                            color = FrostedSurface,
                            border = BorderStroke(1.dp, SubtleHairline),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "1 / 2 · Tap to blend",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                    color = RizzCamColors.PrimaryText,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .clickable { controller.cancelDoubleExposure() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Cancel double exposure",
                                        tint = RizzCamColors.PrimaryText,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }

                    val tapOffset = focusPoint
                    if (tapOffset != null) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = focusVisible,
                            enter = fadeIn(tween(120)),
                            exit = fadeOut(tween(240)),
                            modifier = Modifier.offset {
                                IntOffset(
                                    x = (tapOffset.x - focusHalfPx).roundToInt(),
                                    y = (tapOffset.y - focusHalfPx).roundToInt(),
                                )
                            },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(focusBoxSize)
                                    .graphicsLayer {
                                        scaleX = focusScale
                                        scaleY = focusScale
                                    }
                                    .border(
                                        width = 1.dp,
                                        color = RizzCamColors.PrimaryText.copy(alpha = 0.90f),
                                        shape = RoundedCornerShape(8.dp),
                                    ),
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = zoomBadgeVisible,
                        enter = fadeIn(tween(140)),
                        exit = fadeOut(tween(260)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = FrostedSurface,
                            border = BorderStroke(1.dp, SubtleHairline),
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1fx", zoomRatio),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = RizzCamColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }

                    val renderingState = retroExportState as? RetroExportState.Rendering
                    val pillMessage = when {
                        renderingState != null -> "${renderingState.label} ${renderingState.progressPercent}%"
                        confirmationText != null -> confirmationText
                        else -> cameraError
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = pillMessage != null,
                        enter = fadeIn(tween(160)),
                        exit = fadeOut(tween(260)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                bottom = if (zoomBadgeVisible) 52.dp else 14.dp,
                                start = 12.dp,
                                end = 12.dp,
                            ),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF1C1C1E).copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, SubtleHairline),
                        ) {
                            Text(
                                text = pillMessage.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = RizzCamColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            FilmBottomDock(
                isRetroVideo = isRetroVideo,
                isRecording = isRecording,
                isCapturing = isCapturing || isRetroRendering,
                isCountingDown = countdownValue != null,
                latestThumbnail = latestThumbnail,
                onOpenGallery = {
                    cancelCountdown()
                    onOpenGallery()
                },
                onOpenSwitcher = {
                    cancelCountdown()
                    onOpenCameraSwitcher()
                },
                onImportClick = {
                    cancelCountdown()
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onShutterClick = {
                    if (isRetroVideo) {
                        if (isRecording) {
                            controller.stopRecording()
                        } else if (!isRetroRendering) {
                            controller.startRecording { file ->
                                if (file != null) {
                                    retroExporter.export(
                                        masterFile = file,
                                        profile = activeProfile,
                                        params = effectiveParams,
                                    )
                                }
                            }
                        }
                        return@FilmBottomDock
                    }
                    if (countdownValue != null) {
                        cancelCountdown()
                        return@FilmBottomDock
                    }
                    if (!isCapturing) {
                        if (timerOption == TimerOption.OFF) {
                            executeCaptureNow()
                        } else {
                            countdownJob = coroutineScope.launch {
                                for (sec in timerOption.seconds downTo 1) {
                                    countdownValue = sec
                                    delay(1_000L)
                                }
                                countdownValue = null
                                countdownJob = null
                                executeCaptureNow()
                            }
                        }
                    }
                },
                onFlipCamera = {
                    if (!isCapturing && !isRecording) {
                        cancelCountdown()
                        controller.toggleCamera()
                    }
                },
            )
        }

        // Front-camera warm-white software screen flash overlay
        androidx.compose.animation.AnimatedVisibility(
            visible = frontFlashOverlayVisible,
            enter = fadeIn(tween(30)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(FrontFlashWarmWhite.copy(alpha = 0.92f)),
            )
        }
    }

    if (toolsSheetVisible) {
        FilmToolsSheet(
            flashMode = flashMode,
            timerOption = timerOption,
            doubleExposureEnabled = doubleExposureEnabled,
            warmthOffset = warmthOffset,
            softGlowEnabled = softGlowEnabled,
            dateStampEnabled = dateStampEnabled,
            lightLeakEnabled = lightLeakEnabled,
            saveOriginalEnabled = saveOriginalEnabled,
            onFlashModeChange = { controller.setFlashMode(it) },
            onTimerOptionChange = {
                cancelCountdown()
                timerOption = it
            },
            onDoubleExposureChange = { enabled ->
                doubleExposureEnabled = enabled
                if (!enabled) controller.cancelDoubleExposure()
            },
            onWarmthOffsetChange = { warmthOffset = it },
            onSoftGlowChange = { softGlowEnabled = it },
            onDateStampChange = { dateStampEnabled = it },
            onLightLeakChange = { lightLeakEnabled = it },
            onSaveOriginalChange = { saveOriginalEnabled = it },
            onDismiss = { toolsSheetVisible = false },
        )
    }
}

@Composable
private fun FilmTopBar(
    activeProfile: CameraProfile,
    isRetroVideo: Boolean,
    isRecording: Boolean,
    recordingSeconds: Long,
    hasAudioEnabled: Boolean,
    dateStampEnabled: Boolean,
    lightLeakEnabled: Boolean,
    enabled: Boolean,
    onOpenSwitcher: () -> Unit,
    onToggleAudio: () -> Unit,
    onToggleDateStamp: () -> Unit,
    onToggleLightLeak: () -> Unit,
    onOpenTools: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            modifier = Modifier
                .height(36.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onOpenSwitcher),
            shape = CircleShape,
            color = FrostedSurface,
            border = BorderStroke(1.dp, SubtleHairline),
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = activeProfile.shortLabel,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = RizzCamColors.PrimaryText.copy(alpha = if (enabled) 1f else 0.45f),
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Switch camera",
                    tint = RizzCamColors.SecondaryText,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (isRetroVideo && isRecording) {
            val mins = recordingSeconds / 60L
            val secs = recordingSeconds % 60L
            Surface(
                shape = CircleShape,
                color = FrostedSurface,
                border = BorderStroke(1.dp, SubtleHairline),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(RizzCamColors.RecordingRed),
                    )
                    Text(
                        text = String.format(Locale.US, "%02d:%02d", mins, secs),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = RizzCamColors.PrimaryText,
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isRetroVideo) {
                TopOverlayToggleButton(
                    icon = if (hasAudioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                    contentDescription = if (hasAudioEnabled) "Mute mic" else "Unmute mic",
                    selected = hasAudioEnabled,
                    enabled = !isRecording,
                    onClick = onToggleAudio,
                )
            } else {
                TopOverlayToggleButton(
                    icon = Icons.Rounded.Schedule,
                    contentDescription = if (dateStampEnabled) "Disable date stamp" else "Enable date stamp",
                    selected = dateStampEnabled,
                    enabled = enabled,
                    onClick = onToggleDateStamp,
                )
                TopOverlayToggleButton(
                    icon = Icons.Rounded.AutoAwesome,
                    contentDescription = if (lightLeakEnabled) "Disable light leak" else "Enable light leak",
                    selected = lightLeakEnabled,
                    enabled = enabled,
                    onClick = onToggleLightLeak,
                )
            }
            TopOverlayToggleButton(
                icon = Icons.Rounded.Tune,
                contentDescription = "Camera controls",
                selected = false,
                enabled = enabled,
                onClick = onOpenTools,
            )
        }
    }
}

@Composable
private fun TopOverlayToggleButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) RizzCamColors.PrimaryText else FrostedSurface,
        animationSpec = tween(durationMillis = 150),
        label = "topToggleBg",
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) RizzCamColors.Background else RizzCamColors.SecondaryText,
        animationSpec = tween(durationMillis = 150),
        label = "topToggleIcon",
    )
    Surface(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Switch, onClick = onClick),
        shape = CircleShape,
        color = bgColor,
        border = BorderStroke(1.dp, SubtleHairline),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = iconColor.copy(alpha = if (enabled) 1f else 0.45f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun FilmBottomDock(
    isRetroVideo: Boolean,
    isRecording: Boolean,
    isCapturing: Boolean,
    isCountingDown: Boolean,
    latestThumbnail: Bitmap?,
    onOpenGallery: () -> Unit,
    onOpenSwitcher: () -> Unit,
    onImportClick: () -> Unit,
    onShutterClick: () -> Unit,
    onFlipCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shutterInteraction = remember { MutableInteractionSource() }
    val shutterPressed by shutterInteraction.collectIsPressedAsState()
    val innerSize by animateDpAsState(
        targetValue = when {
            isRecording -> 28.dp
            isCapturing -> 46.dp
            shutterPressed -> 50.dp
            else -> 56.dp
        },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 450f),
        label = "filmShutterSize",
    )
    val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 8.dp else 28.dp,
        animationSpec = tween(durationMillis = 180),
        label = "filmShutterCorner",
    )

    val flipInteraction = remember { MutableInteractionSource() }
    val flipPressed by flipInteraction.collectIsPressedAsState()
    val flipScale by animateFloatAsState(
        targetValue = if (flipPressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "flipScale",
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = FrostedSurface,
        border = BorderStroke(1.dp, SubtleHairline),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !isCapturing, role = Role.Button, onClick = onOpenSwitcher),
                    shape = CircleShape,
                    color = Color.White.copy(alpha = if (!isCapturing) 0.08f else 0.04f),
                    border = BorderStroke(1.dp, SubtleHairline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.GridView,
                            contentDescription = "Cameras",
                            tint = RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 1f else 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isCapturing, role = Role.Button, onClick = onOpenGallery),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = if (!isCapturing) 0.08f else 0.04f),
                    border = BorderStroke(1.dp, SubtleHairline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (latestThumbnail != null && !latestThumbnail.isRecycled) {
                            Image(
                                bitmap = latestThumbnail.asImageBitmap(),
                                contentDescription = "Film Roll",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "Film Roll",
                                tint = RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 1f else 0.35f),
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .border(
                        width = 1.5.dp,
                        color = RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 0.85f else 0.35f),
                        shape = CircleShape,
                    )
                    .clickable(
                        interactionSource = shutterInteraction,
                        indication = null,
                        enabled = !isCapturing,
                        role = Role.Button,
                        onClick = onShutterClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(innerSize)
                        .clip(RoundedCornerShape(innerCorner))
                        .background(
                            if (isCountingDown || isRecording || isRetroVideo) {
                                RizzCamColors.RecordingRed
                            } else {
                                RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 1f else 0.45f)
                            },
                        ),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !isCapturing, role = Role.Button, onClick = onImportClick),
                    shape = CircleShape,
                    color = Color.White.copy(alpha = if (!isCapturing) 0.08f else 0.04f),
                    border = BorderStroke(1.dp, SubtleHairline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "Import photo",
                            tint = RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 1f else 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .graphicsLayer {
                            scaleX = flipScale
                            scaleY = flipScale
                        }
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = flipInteraction,
                            indication = null,
                            enabled = !isCapturing,
                            role = Role.Button,
                            onClick = onFlipCamera,
                        ),
                    shape = CircleShape,
                    color = Color.White.copy(alpha = if (!isCapturing) 0.08f else 0.04f),
                    border = BorderStroke(1.dp, SubtleHairline),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = "Flip Camera",
                            tint = RizzCamColors.PrimaryText.copy(alpha = if (!isCapturing) 1f else 0.35f),
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
    }
}
