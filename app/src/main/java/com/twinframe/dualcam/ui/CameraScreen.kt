package com.twinframe.dualcam.ui

import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twinframe.dualcam.camera.CameraManager
import com.twinframe.dualcam.camera.CaptureMode
import com.twinframe.dualcam.camera.QualityCapability
import com.twinframe.dualcam.camera.VideoFps
import com.twinframe.dualcam.camera.VideoQuality
import com.twinframe.dualcam.ui.theme.TwinFrameColors
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val PopoverSurfaceColor = Color(0xFF1C1C1E).copy(alpha = 0.92f)
private val PopoverBorderColor = TwinFrameColors.HairlineBorder

/**
 * Main camera screen hosting the 4:3 master preview, dual-crop overlay, quality/FPS controls,
 * and capture bar.
 */
@Composable
fun CameraScreen(
    modifier: Modifier = Modifier,
    isExporting: Boolean = false,
    onVideoFinalized: (File) -> Unit = {},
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

    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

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
            cameraManager.release()
        }
    }

    val controlsEnabled = !isRecording && !isExporting && !isCapturingPhoto

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(TwinFrameColors.Background)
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
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, TwinFrameColors.HairlineBorder, RoundedCornerShape(24.dp))
                        .pointerInput(previewView) {
                            detectTapGestures { offset ->
                                cameraManager.focusAtPoint(previewView, offset.x, offset.y)
                                focusPoint = offset
                                focusTapId += 1
                            }
                        }
                        .pointerInput(previewView) {
                            detectTransformGestures { _, _, zoom, _ ->
                                if (zoom != 1f) {
                                    cameraManager.setZoomRatio(cameraManager.zoomRatio.value * zoom)
                                    zoomEventId += 1
                                }
                            }
                        },
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    DualCropOverlay(mode = overlayMode)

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
                                        color = TwinFrameColors.PrimaryText.copy(alpha = 0.90f),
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
                            color = TwinFrameColors.SurfaceOverlay85,
                            border = BorderStroke(1.dp, TwinFrameColors.HairlineBorder),
                        ) {
                            Text(
                                text = zoomLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 12.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = TwinFrameColors.PrimaryText,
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
                            color = TwinFrameColors.SurfaceOverlay85,
                            border = BorderStroke(1.dp, TwinFrameColors.HairlineBorder),
                        ) {
                            Text(
                                text = cameraError.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = TwinFrameColors.PrimaryText,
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
                            border = BorderStroke(1.dp, TwinFrameColors.HairlineBorder),
                        ) {
                            Text(
                                text = photoConfirmationText.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = TwinFrameColors.PrimaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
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
                            cameraManager.capturePhoto { _, _, error ->
                                isCapturingPhoto = false
                                photoConfirmationText = error ?: "Saved both photos to Pictures/TwinFrame"
                                photoConfirmationId += 1
                            }
                        }
                    } else {
                        if (isRecording) {
                            cameraManager.stopRecording()
                        } else if (!isExporting) {
                            cameraManager.startRecording { file ->
                                if (file != null) {
                                    onVideoFinalized(file)
                                }
                            }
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
                val canMatch by cameraManager.canMatchFraming.collectAsStateWithLifecycle()
                val matched by cameraManager.matchFraming.collectAsStateWithLifecycle()
                QualityFpsPopoverCard(
                    showFraming = canMatch,
                    matched = matched,
                    onMatchChanged = cameraManager::setMatchFraming,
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
                    TwinFrameColors.SurfaceOverlay75
                },
                border = BorderStroke(
                    1.dp,
                    TwinFrameColors.HairlineBorder,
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
                        color = TwinFrameColors.PrimaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Capture settings",
                        tint = TwinFrameColors.PrimaryText.copy(alpha = if (controlsEnabled) 0.75f else 0.30f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        OverlayModePillSelector(
            selectedMode = overlayMode,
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
                color = TwinFrameColors.SurfaceOverlay75,
                border = BorderStroke(
                    1.dp,
                    TwinFrameColors.HairlineBorder,
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (hasAudioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = if (hasAudioEnabled) "Mute microphone" else "Unmute microphone",
                        tint = if (hasAudioEnabled) {
                            TwinFrameColors.PrimaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f)
                        } else {
                            TwinFrameColors.SecondaryText.copy(alpha = if (controlsEnabled) 1f else 0.40f)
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
    showFraming: Boolean,
    matched: Boolean,
    onMatchChanged: (Boolean) -> Unit,
    selectedQuality: VideoQuality,
    lensCapabilities: List<QualityCapability>,
    supportedQualities: List<VideoQuality>,
    supportedFpsForSelectedQuality: List<VideoFps>,
    activeResolutionLabel: String,
    selectedFps: VideoFps,
    onQualitySelected: (VideoQuality) -> Unit,
    onFpsSelected: (VideoFps) -> Unit,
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
                        color = TwinFrameColors.PrimaryText,
                    )
                    if (resolvedResLabel.isNotEmpty()) {
                        Text(
                            text = resolvedResLabel.replace("x", "×"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = TwinFrameColors.SecondaryText,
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
                    color = TwinFrameColors.PrimaryText,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    resolvedFpsOptions.forEach { fps ->
                        PopoverChip(
                            label = "${fps.label} fps",
                            selected = fps == selectedFps,
                            onClick = { onFpsSelected(fps) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (showFraming) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("30 fps framing", style = MaterialTheme.typography.labelLarge,
                        color = TwinFrameColors.PrimaryText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PopoverChip("Match 60 fps", matched, { onMatchChanged(true) }, Modifier.weight(1f))
                        PopoverChip("Full width", !matched, { onMatchChanged(false) }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PopoverChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) TwinFrameColors.PrimaryText else Color.White.copy(alpha = 0.10f),
        animationSpec = tween(durationMillis = 160),
        label = "chipBg",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) TwinFrameColors.Background else TwinFrameColors.PrimaryText,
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
    onModeSelected: (OverlayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(36.dp),
        shape = CircleShape,
        color = TwinFrameColors.SurfaceOverlay75,
        border = BorderStroke(1.dp, TwinFrameColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OverlayMode.entries.forEach { mode ->
                val selected = mode == selectedMode
                val bgColor by animateColorAsState(
                    targetValue = if (selected) TwinFrameColors.PrimaryText else Color.Transparent,
                    animationSpec = tween(durationMillis = 180),
                    label = "pillBg",
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) TwinFrameColors.Background else TwinFrameColors.PrimaryText.copy(alpha = 0.85f),
                    animationSpec = tween(durationMillis = 180),
                    label = "pillText",
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bgColor)
                        .clickable(role = Role.Tab) { onModeSelected(mode) }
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
                targetValue = if (selected) TwinFrameColors.PrimaryText else TwinFrameColors.SecondaryText,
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
                            if (selected) TwinFrameColors.PrimaryText else Color.Transparent,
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
        color = TwinFrameColors.SurfaceOverlay75,
        border = BorderStroke(1.dp, TwinFrameColors.HairlineBorder),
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
                    color = TwinFrameColors.SurfaceOverlay75,
                    border = BorderStroke(
                        1.dp,
                        TwinFrameColors.HairlineBorder,
                    ),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Cameraswitch,
                            contentDescription = "Flip Camera",
                            tint = TwinFrameColors.PrimaryText.copy(alpha = if (flipEnabled) 1f else 0.35f),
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
                    .background(TwinFrameColors.RecordingRed),
            )
        }
        Text(
            text = formatted,
            color = if (isRecording) TwinFrameColors.PrimaryText else TwinFrameColors.SecondaryText,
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
        targetValue = if (showRecordingSquare) TwinFrameColors.RecordingRed else TwinFrameColors.PrimaryText,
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
                color = TwinFrameColors.PrimaryText.copy(alpha = if (enabled) 0.85f else 0.30f),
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
                border = BorderStroke(1.dp, TwinFrameColors.SecondaryText.copy(alpha = 0.45f)),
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
                    color = TwinFrameColors.PrimaryText,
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
                    .background(TwinFrameColors.SecondaryText.copy(alpha = 0.55f)),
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
                        .background(TwinFrameColors.SecondaryText.copy(alpha = 0.70f)),
                )
            }

            // Sun icon thumb
            Surface(
                modifier = Modifier
                    .offset { IntOffset(0, thumbTopPx) }
                    .size(thumbSize),
                shape = CircleShape,
                color = Color(0xFF1C1C1E).copy(alpha = 0.80f),
                border = BorderStroke(1.dp, TwinFrameColors.SecondaryText.copy(alpha = 0.45f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.WbSunny,
                        contentDescription = "Exposure compensation",
                        tint = TwinFrameColors.PrimaryText,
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
