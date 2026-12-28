package com.twinframe.dualcam.modules.twinframe

import android.content.Context
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twinframe.dualcam.core.camera.CameraManager
import com.twinframe.dualcam.core.camera.CaptureMode
import com.twinframe.dualcam.core.camera.QualityCapability
import com.twinframe.dualcam.core.camera.VideoFps
import com.twinframe.dualcam.core.camera.VideoPreset
import com.twinframe.dualcam.core.camera.VideoQuality
import com.twinframe.dualcam.core.reframe.FrameCrop
import com.twinframe.dualcam.core.reframe.FrameFormat
import com.twinframe.dualcam.core.reframe.FrameGeometry
import com.twinframe.dualcam.core.render.GlassPreviewView
import com.twinframe.dualcam.core.render.GlassWindow
import com.twinframe.dualcam.core.track.SubjectTracker
import com.twinframe.dualcam.modules.twinframe.media.ExportRequest
import com.twinframe.dualcam.modules.twinframe.media.FrameExport
import com.twinframe.dualcam.ui.theme.RizzCamColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val PopoverSurfaceColor = Color(0xFF1C1C1E).copy(alpha = 0.92f)
private val PopoverBorderColor = RizzCamColors.HairlineBorder

/**
 * Main camera screen hosting the master preview, dual-crop overlay or movable glass window with
 * subject tracking, quality/FPS controls, and capture bar.
 */
@Composable
fun TwinFrameCameraScreen(
    modifier: Modifier = Modifier,
    isExporting: Boolean = false,
    onVideoFinalized: (ExportRequest) -> Unit = {},
    onOpenCameraSwitcher: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cameraManager = remember(context, lifecycleOwner) { CameraManager(context) }
    val isRecording by cameraManager.isRecording.collectAsStateWithLifecycle()
    val cameraError by cameraManager.cameraError.collectAsStateWithLifecycle()
    val selectedQuality by cameraManager.selectedQuality.collectAsStateWithLifecycle()
    val selectedFps by cameraManager.selectedFps.collectAsStateWithLifecycle()
    val lensCapabilities by cameraManager.lensCapabilities.collectAsStateWithLifecycle()
    val supportedQualities by cameraManager.supportedQualities.collectAsStateWithLifecycle()
    val supportedFpsForSelectedQuality by cameraManager.supportedFpsForSelectedQuality.collectAsStateWithLifecycle()
    val activeResolutionLabel by cameraManager.activeResolutionLabel.collectAsStateWithLifecycle()
    val hasAudioEnabled by cameraManager.hasAudioEnabled.collectAsStateWithLifecycle()
    val zoomRatio = cameraManager.zoomRatio.collectAsStateWithLifecycle()
    val zoomLabel by remember(zoomRatio) { derivedStateOf { String.format(Locale.US, "%.1fx", zoomRatio.value) } }

    val isExposureSupported by cameraManager.isExposureSupported.collectAsStateWithLifecycle()
    val exposureRange by cameraManager.exposureRange.collectAsStateWithLifecycle()
    val exposureIndex by cameraManager.exposureIndex.collectAsStateWithLifecycle()
    val exposureStep by cameraManager.exposureStep.collectAsStateWithLifecycle()
    val captureMode by cameraManager.captureMode.collectAsStateWithLifecycle()

    var overlayMode by remember { mutableStateOf(OverlayMode.BOTH) }
    var settingsExpanded by remember { mutableStateOf(false) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusVisible by remember { mutableStateOf(false) }
    var focusTapId by remember { mutableIntStateOf(0) }

    var zoomBadgeVisible by remember { mutableStateOf(false) }
    var zoomEventId by remember { mutableIntStateOf(0) }

    var isAdjustingEv by remember { mutableStateOf(false) }
    var evReadoutVisible by remember { mutableStateOf(false) }
    var evEventId by remember { mutableIntStateOf(0) }

    var isCapturingPhoto by remember { mutableStateOf(false) }
    var photoFlashVisible by remember { mutableStateOf(false) }
    var photoFlashId by remember { mutableIntStateOf(0) }
    var photoConfirmationText by remember { mutableStateOf<String?>(null) }
    var photoConfirmationId by remember { mutableIntStateOf(0) }

    val previewView = remember(context) { GlassPreviewView(context) }
    val lensFacing by cameraManager.lensFacing.collectAsStateWithLifecycle()
    val masterAspect by cameraManager.masterAspect.collectAsStateWithLifecycle()

    val reframe = remember { ReframeController() }
    var windowScale by remember { mutableStateOf(WindowScale.MEDIUM) }
    var trackingArmed by remember { mutableStateOf(false) }
    val tracker = remember(previewView) { SubjectTracker(previewView, reframe::onSubject) }
    val windowFormat = overlayMode.format
    val currentWindowFormat by rememberUpdatedState(windowFormat)
    val currentTrackingArmed by rememberUpdatedState(trackingArmed)
    val preferences = remember(context) { context.getSharedPreferences("twinframe", Context.MODE_PRIVATE) }
    var trackingEnabled by remember { mutableStateOf(preferences.getBoolean(PREF_TRACKING, true)) }
    val currentTrackingEnabled by rememberUpdatedState(trackingEnabled)

    fun stopTracking() {
        trackingArmed = false
        tracker.unpin()
        reframe.clearSubject()
    }

    fun pinSubject(x: Float, y: Float) {
        stopTracking()
        tracker.pin(x, y)
    }

    // When the frame now on screen was filmed, which is what a window position belongs to.
    fun filmedNow() = SystemClock.elapsedRealtimeNanos() - previewView.frameLatencyNs

    LaunchedEffect(windowFormat, windowScale, masterAspect) {
        if (windowFormat != null) {
            reframe.resize(FrameGeometry.cropSize(masterAspect, windowFormat, windowScale.fraction))
        }
    }

    // The picture the subject was pinned in is gone once any of these change.
    LaunchedEffect(windowFormat, lensFacing, captureMode, selectedQuality, selectedFps) { stopTracking() }

    // Fades in and out, and grows or shrinks between sizes, without recomposing the screen.
    val glassOpacity = animateFloatAsState(if (windowFormat != null) 1f else 0f, tween(260), label = "glassOpacity")
    val glassPress = animateFloatAsState(if (reframe.isDragging) 1f else 0f, spring(stiffness = 500f), label = "glassPress")
    val glassWidth = animateFloatAsState(reframe.size.width, spring(dampingRatio = 0.85f, stiffness = 420f), label = "glassWidth")
    val glassHeight = animateFloatAsState(reframe.size.height, spring(dampingRatio = 0.85f, stiffness = 420f), label = "glassHeight")
    LaunchedEffect(previewView) {
        snapshotFlow {
            if (glassOpacity.value <= 0f) {
                null
            } else {
                GlassWindow(
                    left = reframe.center.x - glassWidth.value / 2f,
                    top = reframe.center.y - glassHeight.value / 2f,
                    width = glassWidth.value,
                    height = glassHeight.value,
                    opacity = glassOpacity.value,
                    press = glassPress.value,
                )
            }
        }.collect { previewView.glass = it }
    }

    val windowIsLive = windowFormat != null && (isRecording || reframe.subject != null)
    LaunchedEffect(windowIsLive) {
        if (!windowIsLive) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                reframe.tick((now - previous) / 1e9f, filmedNow())
                previous = now
            }
        }
    }

    LaunchedEffect(isRecording) { previewView.keepScreenOn = isRecording }

    LaunchedEffect(isRecording, isExporting, captureMode) {
        if (isRecording || isExporting || captureMode == CaptureMode.PHOTO) {
            settingsExpanded = false
        }
    }

    LaunchedEffect(photoFlashId) {
        if (photoFlashId > 0) {
            photoFlashVisible = true
            delay(110L)
            photoFlashVisible = false
        }
    }

    LaunchedEffect(photoConfirmationId) {
        if (photoConfirmationId > 0) {
            delay(2_200L)
            photoConfirmationText = null
        }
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

    LaunchedEffect(evEventId, isAdjustingEv) {
        if (isAdjustingEv) {
            evReadoutVisible = true
        } else if (evEventId > 0) {
            evReadoutVisible = true
            delay(1_400L)
            evReadoutVisible = false
        }
    }

    DisposableEffect(cameraManager, lifecycleOwner, previewView) {
        cameraManager.bindCamera(previewView, lifecycleOwner)
        onDispose {
            tracker.release()
            cameraManager.release()
        }
    }

    val controlsEnabled = !isRecording && !isExporting && !isCapturingPhoto

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RizzCamColors.Background)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopCameraBar(
                captureMode = captureMode,
                selectedQuality = selectedQuality,
                selectedFps = selectedFps,
                settingsExpanded = settingsExpanded,
                overlayMode = overlayMode,
                hasAudioEnabled = hasAudioEnabled,
                controlsEnabled = controlsEnabled,
                onToggleSettings = {
                    if (controlsEnabled && captureMode == CaptureMode.VIDEO) {
                        settingsExpanded = !settingsExpanded
                    }
                },
                onOverlayModeSelected = { overlayMode = it },
                onToggleAudio = {
                    if (controlsEnabled && captureMode == CaptureMode.VIDEO) {
                        cameraManager.setAudioEnabled(!hasAudioEnabled)
                    }
                },
            )

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val focusBoxSize = 56.dp
                val focusHalfPx = with(LocalDensity.current) { (focusBoxSize / 2).toPx() }
                val focusScale by animateFloatAsState(
                    targetValue = if (focusVisible) 1f else 1.18f,
                    animationSpec = tween(durationMillis = 180),
                    label = "focusBoxScale",
                )

                Box(
                    modifier = Modifier
                        .aspectRatio(masterAspect)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, RizzCamColors.HairlineBorder, RoundedCornerShape(24.dp))
                        .pointerInput(previewView) {
                            detectTapGestures(
                                onLongPress = { offset ->
                                    if (currentWindowFormat != null && currentTrackingEnabled) {
                                        pinSubject(offset.x / size.width, offset.y / size.height)
                                    }
                                },
                                onTap = { offset ->
                                    if (currentTrackingArmed) {
                                        pinSubject(offset.x / size.width, offset.y / size.height)
                                    }
                                    cameraManager.focusAtPoint(previewView, offset.x, offset.y)
                                    focusPoint = offset
                                    focusTapId += 1
                                },
                            )
                        }
                        .pointerInput(previewView) {
                            detectWindowGestures(
                                canDrag = {
                                    currentWindowFormat != null && reframe.contains(it.x / size.width, it.y / size.height)
                                },
                                onDrag = { reframe.drag(it.x / size.width, it.y / size.height) },
                                onDragEnd = reframe::endDrag,
                                onZoom = { zoom ->
                                    cameraManager.setZoomRatio(cameraManager.zoomRatio.value * zoom)
                                    zoomEventId += 1
                                },
                            )
                        },
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (windowFormat == null) DualCropOverlay()
                    reframe.subject?.let { SubjectReticle(it) }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = photoFlashVisible,
                        enter = fadeIn(tween(40)),
                        exit = fadeOut(tween(140)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = 0.45f)),
                        )
                    }

                    val tapOffset = focusPoint
                    if (tapOffset != null) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = focusVisible,
                            enter = fadeIn(tween(120)),
                            exit = fadeOut(tween(260)),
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
                        exit = fadeOut(tween(280)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = RizzCamColors.SurfaceOverlay85,
                            border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
                        ) {
                            Text(
                                text = zoomLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = RizzCamColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }

                    if (isExposureSupported) {
                        ExposureControlRail(
                            exposureRange = exposureRange,
                            exposureIndex = exposureIndex,
                            exposureStep = exposureStep,
                            isHighlighted = isAdjustingEv || focusVisible || exposureIndex != 0,
                            showReadout = evReadoutVisible,
                            onIndexChange = { nextIndex ->
                                cameraManager.setExposureIndex(nextIndex)
                                evEventId += 1
                            },
                            onAdjustingChange = { adjusting ->
                                isAdjustingEv = adjusting
                                if (!adjusting) {
                                    evEventId += 1
                                }
                            },
                            onDoubleTapReset = {
                                cameraManager.resetExposure()
                                evEventId += 1
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 10.dp),
                        )
                    }

                    if (cameraError != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = if (zoomBadgeVisible) 52.dp else 14.dp, start = 12.dp, end = 12.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = RizzCamColors.SurfaceOverlay85,
                            border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
                        ) {
                            Text(
                                text = cameraError.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = RizzCamColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = photoConfirmationText != null,
                        enter = fadeIn(tween(160)),
                        exit = fadeOut(tween(260)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = if (zoomBadgeVisible) 52.dp else 14.dp, start = 12.dp, end = 12.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF1C1C1E).copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
                        ) {
                            Text(
                                text = photoConfirmationText.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = RizzCamColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Always takes up space, so the preview does not jump when the window appears.
            Box(modifier = Modifier.height(34.dp)) {
                if (windowFormat != null) {
                    ReframeControls(
                        scale = windowScale,
                        outputLabel = remember(activeResolutionLabel, windowFormat, windowScale) {
                            outputLabel(activeResolutionLabel, windowFormat, windowScale)
                        },
                        trackingEnabled = trackingEnabled,
                        subject = reframe.subject,
                        trackingArmed = trackingArmed,
                        canResize = controlsEnabled,
                        onScaleClick = { windowScale = windowScale.next() },
                        onTrackClick = {
                            if (reframe.subject != null || trackingArmed) stopTracking() else trackingArmed = true
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            CaptureModeSwitcher(
                captureMode = captureMode,
                enabled = controlsEnabled,
                onModeSelected = { mode ->
                    cameraManager.setCaptureMode(mode, previewView, lifecycleOwner)
                },
            )

            Spacer(modifier = Modifier.height(10.dp))

            BottomControlBar(
                captureMode = captureMode,
                isRecording = isRecording,
                isExporting = isExporting,
                isCapturingPhoto = isCapturingPhoto,
                duration = cameraManager.recordingDurationSeconds,
                onShutterClick = {
                    settingsExpanded = false
                    if (captureMode == CaptureMode.PHOTO) {
                        if (!isCapturingPhoto && !isExporting) {
                            isCapturingPhoto = true
                            photoFlashId += 1
                            val crops = if (windowFormat != null) {
                                val seen = reframe.center
                                val center = if (lensFacing == CameraSelector.LENS_FACING_FRONT) seen.copy(x = 1f - seen.x) else seen
                                listOf(FrameCrop(windowFormat, reframe.size, center))
                            } else {
                                FrameFormat.entries.map { FrameCrop(it, FrameGeometry.cropSize(masterAspect, it)) }
                            }
                            cameraManager.capturePhoto(crops) { error ->
                                isCapturingPhoto = false
                                photoConfirmationText = error
                                    ?: if (crops.size > 1) "Saved both photos to Pictures/RizzCam" else "Saved to Pictures/RizzCam"
                                photoConfirmationId += 1
                            }
                        }
                    } else {
                        if (isRecording) {
                            cameraManager.stopRecording()
                        } else if (!isExporting) {
                            // Fixed for the whole recording: the controls that change them are locked.
                            val format = windowFormat
                            val size = reframe.size
                            val aspect = masterAspect
                            val mirrored = lensFacing == CameraSelector.LENS_FACING_FRONT
                            val started = cameraManager.startRecording(reframe::onRecordingProgress) { file ->
                                val path = reframe.finishRecording(filmedNow(), mirrored)
                                if (file != null) {
                                    val frames = if (format != null) {
                                        listOf(FrameExport(format, size, path))
                                    } else {
                                        FrameFormat.entries.map { FrameExport(it, FrameGeometry.cropSize(aspect, it)) }
                                    }
                                    onVideoFinalized(ExportRequest(file, frames))
                                }
                            }
                            if (started) reframe.beginRecording(filmedNow())
                        }
                    }
                },
                onFlipCamera = {
                    settingsExpanded = false
                    if (controlsEnabled) {
                        cameraManager.toggleCamera(previewView, lifecycleOwner)
                    }
                },
            )
        }

        if (settingsExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        settingsExpanded = false
                    },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 48.dp),
        ) {
            AnimatedVisibility(
                visible = settingsExpanded,
                enter = fadeIn(tween(180)) + expandVertically(
                    animationSpec = tween(200),
                    expandFrom = Alignment.Top,
                ),
                exit = fadeOut(tween(150)) + shrinkVertically(
                    animationSpec = tween(180),
                    shrinkTowards = Alignment.Top,
                ),
            ) {
                QualityFpsPopoverCard(
                    selectedQuality = selectedQuality,
                    lensCapabilities = lensCapabilities,
                    supportedQualities = supportedQualities,
                    supportedFpsForSelectedQuality = supportedFpsForSelectedQuality,
                    activeResolutionLabel = activeResolutionLabel,
                    selectedFps = selectedFps,
                    onQualitySelected = { quality ->
                        cameraManager.setQuality(quality, previewView, lifecycleOwner)
                    },
                    onFpsSelected = { fps ->
                        cameraManager.setFps(fps, previewView, lifecycleOwner)
                    },
                    trackingEnabled = trackingEnabled,
                    onTrackingEnabledChange = { enabled ->
                        trackingEnabled = enabled
                        preferences.edit { putBoolean(PREF_TRACKING, enabled) }
                        if (!enabled) stopTracking()
                    },
                    onPresetSelected = { preset ->
                        cameraManager.setPreset(preset, previewView, lifecycleOwner)
                    },
                )
            }
        }
    }
}

@Composable
private fun TopCameraBar(
    captureMode: CaptureMode,
    selectedQuality: VideoQuality,
    selectedFps: VideoFps,
    settingsExpanded: Boolean,
    overlayMode: OverlayMode,
    hasAudioEnabled: Boolean,
    controlsEnabled: Boolean,
    onToggleSettings: () -> Unit,
    onOverlayModeSelected: (OverlayMode) -> Unit,
    onToggleAudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (captureMode == CaptureMode.VIDEO) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = controlsEnabled, role = Role.Button) { onToggleSettings() },
                shape = CircleShape,
                color = if (settingsExpanded) {
                    Color.White.copy(alpha = 0.22f)
                } else {
                    RizzCamColors.SurfaceOverlay75
                },
                border = BorderStroke(
                    1.dp,
                    RizzCamColors.HairlineBorder,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${selectedQuality.label} · ${selectedFps.label}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = RizzCamColors.PrimaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Capture settings",
                        tint = RizzCamColors.PrimaryText.copy(alpha = if (controlsEnabled) 0.75f else 0.30f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        OverlayModePillSelector(
            selectedMode = overlayMode,
            enabled = controlsEnabled,
            onModeSelected = onOverlayModeSelected,
        )

        if (captureMode == CaptureMode.VIDEO) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = controlsEnabled, role = Role.Switch) { onToggleAudio() },
                shape = CircleShape,
                color = RizzCamColors.SurfaceOverlay75,
                border = BorderStroke(
                    1.dp,
                    RizzCamColors.HairlineBorder,
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (hasAudioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = if (hasAudioEnabled) "Mute microphone" else "Unmute microphone",
                        tint = if (hasAudioEnabled) {
                            RizzCamColors.PrimaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f)
                        } else {
                            RizzCamColors.SecondaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f)
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityFpsPopoverCard(
    selectedQuality: VideoQuality,
    lensCapabilities: List<QualityCapability>,
    supportedQualities: List<VideoQuality>,
    supportedFpsForSelectedQuality: List<VideoFps>,
    activeResolutionLabel: String,
    selectedFps: VideoFps,
    onQualitySelected: (VideoQuality) -> Unit,
    onFpsSelected: (VideoFps) -> Unit,
    onPresetSelected: (VideoPreset) -> Unit,
    trackingEnabled: Boolean,
    onTrackingEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeQualities = if (lensCapabilities.isNotEmpty()) {
        lensCapabilities.map { it.quality }
    } else {
        supportedQualities
    }
    val activeCapability = lensCapabilities.firstOrNull { it.quality == selectedQuality }
    val resolvedFpsOptions = activeCapability?.supportedFps ?: supportedFpsForSelectedQuality
    val resolvedResLabel = activeResolutionLabel.ifEmpty {
        activeCapability?.resolutionLabel.orEmpty()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
        shape = RoundedCornerShape(20.dp),
        color = PopoverSurfaceColor,
        border = BorderStroke(1.dp, PopoverBorderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Resolution",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        color = RizzCamColors.PrimaryText,
                    )
                    if (resolvedResLabel.isNotEmpty()) {
                        Text(
                            text = resolvedResLabel.replace("x", "×"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = RizzCamColors.SecondaryText,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    activeQualities.forEach { quality ->
                        PopoverChip(
                            label = quality.label,
                            selected = quality == selectedQuality,
                            onClick = { onQualitySelected(quality) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Frame Rate",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                    color = RizzCamColors.PrimaryText,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    resolvedFpsOptions.forEach { fps ->
                        PopoverChip(
                            label = if (resolvedFpsOptions.size > 3) fps.label else "${fps.label} fps",
                            selected = fps == selectedFps,
                            onClick = { onFpsSelected(fps) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            val limits = remember(lensCapabilities) { deviceLimits(lensCapabilities) }
            if (limits.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Device Limit",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        color = RizzCamColors.PrimaryText,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        limits.forEach { (name, preset) ->
                            PopoverChip(
                                label = "$name · ${preset.quality.label} ${preset.fps.label}",
                                selected = preset.quality == selectedQuality && preset.fps == selectedFps,
                                onClick = { onPresetSelected(preset) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = trackingEnabled, role = Role.Switch, onValueChange = onTrackingEnabledChange),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Subject Tracking",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        color = RizzCamColors.PrimaryText,
                    )
                    Text(
                        text = if (trackingEnabled) "The window can follow a pinned subject" else "Off: the window only moves when you slide it",
                        style = MaterialTheme.typography.labelSmall,
                        color = RizzCamColors.SecondaryText,
                    )
                }
                Switch(
                    checked = trackingEnabled,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = RizzCamColors.Background,
                        checkedTrackColor = RizzCamColors.PrimaryText,
                        uncheckedThumbColor = RizzCamColors.SecondaryText,
                        uncheckedTrackColor = Color.Transparent,
                        uncheckedBorderColor = RizzCamColors.SecondaryText,
                    ),
                )
            }
        }
    }
}

private const val PREF_TRACKING = "subject_tracking"

/** One-tap shortcuts to the sharpest and the fastest video this lens can record. */
private fun deviceLimits(capabilities: List<QualityCapability>): List<Pair<String, VideoPreset>> {
    val presets = capabilities.flatMap { capability -> capability.supportedFps.map { VideoPreset(capability.quality, it) } }
    val sharpest = presets.maxWithOrNull(compareBy({ it.quality }, { it.fps })) ?: return emptyList()
    val fastest = presets.maxWith(compareBy({ it.fps }, { it.quality }))
    return if (sharpest == fastest) listOf("Best" to sharpest) else listOf("Sharpest" to sharpest, "Fastest" to fastest)
}

/** Size of the video or photo the window produces; [masterLabel] is the landscape sensor size. */
private fun outputLabel(masterLabel: String, format: FrameFormat, scale: WindowScale): String {
    val master = runCatching { Size.parseSize(masterLabel) }.getOrNull() ?: return ""
    val width = minOf(master.width, master.height)
    val height = maxOf(master.width, master.height)
    val crop = FrameGeometry.cropSize(width.toFloat() / height, format, scale.fraction)
    val (outputWidth, outputHeight) = FrameGeometry.outputPixels(width, height, crop)
    return "$outputWidth×$outputHeight"
}

@Composable
private fun PopoverChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) RizzCamColors.PrimaryText else Color.White.copy(alpha = 0.10f),
        animationSpec = tween(durationMillis = 160),
        label = "chipBg",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) RizzCamColors.Background else RizzCamColors.PrimaryText,
        animationSpec = tween(durationMillis = 160),
        label = "chipText",
    )

    Box(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(bgColor)
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                fontFeatureSettings = "tnum",
            ),
            color = textColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun OverlayModePillSelector(
    selectedMode: OverlayMode,
    enabled: Boolean,
    onModeSelected: (OverlayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(36.dp),
        shape = CircleShape,
        color = RizzCamColors.SurfaceOverlay75,
        border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OverlayMode.entries.forEach { mode ->
                val selected = mode == selectedMode
                val bgColor by animateColorAsState(
                    targetValue = if (selected) RizzCamColors.PrimaryText else Color.Transparent,
                    animationSpec = tween(durationMillis = 180),
                    label = "pillBg",
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) RizzCamColors.Background else RizzCamColors.PrimaryText.copy(alpha = 0.85f),
                    animationSpec = tween(durationMillis = 180),
                    label = "pillText",
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bgColor)
                        .clickable(enabled = enabled, role = Role.Tab) { onModeSelected(mode) }
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                        color = textColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureModeSwitcher(
    captureMode: CaptureMode,
    enabled: Boolean,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptureMode.entries.forEach { mode ->
            val selected = mode == captureMode
            val textColor by animateColorAsState(
                targetValue = if (selected) RizzCamColors.PrimaryText else RizzCamColors.SecondaryText,
                animationSpec = tween(durationMillis = 160),
                label = "captureModeText",
            )
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled, role = Role.Tab) { onModeSelected(mode) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        letterSpacing = 0.8.sp,
                    ),
                    color = textColor.copy(alpha = if (enabled) 1f else 0.45f),
                )
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) RizzCamColors.PrimaryText else Color.Transparent,
                        ),
                )
            }
        }
    }
}

@Composable
private fun BottomControlBar(
    captureMode: CaptureMode,
    isRecording: Boolean,
    isExporting: Boolean,
    isCapturingPhoto: Boolean,
    duration: StateFlow<Long>,
    onShutterClick: () -> Unit,
    onFlipCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = RizzCamColors.SurfaceOverlay75,
        border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (captureMode == CaptureMode.VIDEO) {
                RecordingTimer(
                    isRecording = isRecording,
                    duration = duration,
                    modifier = Modifier.width(76.dp),
                )
            } else {
                Spacer(modifier = Modifier.width(76.dp))
            }

            ShutterButton(
                captureMode = captureMode,
                isRecording = isRecording,
                isCapturingPhoto = isCapturingPhoto,
                enabled = !isExporting && !isCapturingPhoto,
                onClick = onShutterClick,
            )

            Box(
                modifier = Modifier.width(76.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                var turns by remember { mutableIntStateOf(0) }
                val flipAngle by animateFloatAsState(turns * 180f, tween(320), label = "flip")
                val flipEnabled = !isRecording && !isExporting && !isCapturingPhoto
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = flipEnabled, role = Role.Button) { turns++; onFlipCamera() },
                    shape = CircleShape,
                    color = RizzCamColors.SurfaceOverlay75,
                    border = BorderStroke(
                        1.dp,
                        RizzCamColors.HairlineBorder,
                    ),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = "Flip Camera",
                            tint = RizzCamColors.PrimaryText.copy(alpha = if (flipEnabled) 1f else 0.35f),
                            modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = flipAngle },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordingTimer(
    isRecording: Boolean,
    duration: StateFlow<Long>,
    modifier: Modifier = Modifier,
) {
    val durationSeconds by duration.collectAsStateWithLifecycle()
    val minutes = durationSeconds / 60L
    val seconds = durationSeconds % 60L
    val formatted = String.format(Locale.US, "%02d:%02d", minutes, seconds)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isRecording) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(RizzCamColors.RecordingRed),
            )
        }
        Text(
            text = formatted,
            color = if (isRecording) RizzCamColors.PrimaryText else RizzCamColors.SecondaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
private fun ShutterButton(
    captureMode: CaptureMode,
    isRecording: Boolean,
    isCapturingPhoto: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showRecordingSquare = captureMode == CaptureMode.VIDEO && isRecording
    val innerSize by animateDpAsState(
        targetValue = when {
            showRecordingSquare -> 28.dp
            captureMode == CaptureMode.PHOTO && isCapturingPhoto -> 48.dp
            else -> 56.dp
        },
        animationSpec = spring(),
        label = "shutterInnerSize",
    )
    val innerCorner by animateDpAsState(
        targetValue = if (showRecordingSquare) 8.dp else 28.dp,
        animationSpec = tween(durationMillis = 200),
        label = "shutterInnerCorner",
    )
    val innerColor by animateColorAsState(
        targetValue = if (showRecordingSquare) RizzCamColors.RecordingRed else RizzCamColors.PrimaryText,
        animationSpec = tween(durationMillis = 200),
        label = "shutterInnerColor",
    )

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed || isCapturingPhoto) 0.91f else 1f,
        spring(dampingRatio = 0.65f, stiffness = 480f),
        label = "shutterPress",
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(72.dp)
            .clip(CircleShape)
            .border(
                width = 1.5.dp,
                color = RizzCamColors.PrimaryText.copy(alpha = if (enabled) 0.85f else 0.30f),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(innerColor.copy(alpha = if (enabled) 1f else 0.35f)),
        )
    }
}

@Composable
private fun ExposureControlRail(
    exposureRange: IntRange,
    exposureIndex: Int,
    exposureStep: Float,
    isHighlighted: Boolean,
    showReadout: Boolean,
    onIndexChange: (Int) -> Unit,
    onAdjustingChange: (Boolean) -> Unit,
    onDoubleTapReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackHeight = 140.dp
    val thumbSize = 24.dp
    val density = LocalDensity.current
    val trackHeightPx = with(density) { trackHeight.toPx() }
    val thumbSizePx = with(density) { thumbSize.toPx() }
    val travelPx = (trackHeightPx - thumbSizePx).coerceAtLeast(1f)

    val span = (exposureRange.last - exposureRange.first).coerceAtLeast(1)
    val fraction = ((exposureIndex - exposureRange.first).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val thumbTopPx = ((1f - fraction) * travelPx).roundToInt()

    val railAlpha by animateFloatAsState(
        targetValue = if (isHighlighted) 1f else 0.55f,
        animationSpec = tween(durationMillis = 200),
        label = "evRailAlpha",
    )

    val currentRange by rememberUpdatedState(exposureRange)
    val currentOnIndexChange by rememberUpdatedState(onIndexChange)
    val currentOnAdjustingChange by rememberUpdatedState(onAdjustingChange)
    val currentOnDoubleTapReset by rememberUpdatedState(onDoubleTapReset)

    fun updateFromPointerY(y: Float) {
        val clampedY = (y - thumbSizePx / 2f).coerceIn(0f, travelPx)
        val norm = 1f - (clampedY / travelPx)
        val mappedIndex = (currentRange.first + norm * (currentRange.last - currentRange.first)).roundToInt()
        currentOnIndexChange(mappedIndex)
    }

    Row(
        modifier = modifier.graphicsLayer { alpha = railAlpha },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(
            visible = showReadout,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240)),
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0xFF1C1C1E).copy(alpha = 0.85f),
                border = BorderStroke(1.dp, RizzCamColors.SecondaryText.copy(alpha = 0.45f)),
                modifier = Modifier.pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { currentOnDoubleTapReset() })
                },
            ) {
                Text(
                    text = remember(exposureIndex, exposureStep) { formatEvReadout(exposureIndex, exposureStep) },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = RizzCamColors.PrimaryText,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .width(34.dp)
                .height(trackHeight)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { currentOnDoubleTapReset() })
                }
                .pointerInput(exposureRange) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            currentOnAdjustingChange(true)
                            updateFromPointerY(offset.y)
                        },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            updateFromPointerY(change.position.y)
                        },
                        onDragEnd = { currentOnAdjustingChange(false) },
                        onDragCancel = { currentOnAdjustingChange(false) },
                    )
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            // Vertical hairline track
            Box(
                modifier = Modifier
                    .padding(vertical = thumbSize / 2)
                    .width(1.dp)
                    .fillMaxSize()
                    .background(RizzCamColors.SecondaryText.copy(alpha = 0.55f)),
            )

            // Center 0 EV tick
            if (exposureRange.first < 0 && exposureRange.last > 0) {
                val zeroFraction = (0 - exposureRange.first).toFloat() / span.toFloat()
                val zeroY = ((1f - zeroFraction) * travelPx + thumbSizePx / 2f).roundToInt()
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, zeroY) }
                        .width(6.dp)
                        .height(1.dp)
                        .background(RizzCamColors.SecondaryText.copy(alpha = 0.70f)),
                )
            }

            // Sun icon thumb
            Surface(
                modifier = Modifier
                    .offset { IntOffset(0, thumbTopPx) }
                    .size(thumbSize),
                shape = CircleShape,
                color = Color(0xFF1C1C1E).copy(alpha = 0.80f),
                border = BorderStroke(1.dp, RizzCamColors.SecondaryText.copy(alpha = 0.45f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.WbSunny,
                        contentDescription = "Exposure compensation",
                        tint = RizzCamColors.PrimaryText,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

private fun formatEvReadout(index: Int, step: Float): String {
    val ev = index * step
    return if (abs(ev) < 0.05f) {
        "0.0 EV"
    } else if (ev > 0f) {
        String.format(Locale.US, "+%.1f EV", ev)
    } else {
        String.format(Locale.US, "%.1f EV", ev)
    }
}
