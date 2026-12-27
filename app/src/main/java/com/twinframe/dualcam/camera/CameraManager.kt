package com.twinframe.dualcam.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as AndroidCamera2Manager
import android.media.ExifInterface
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MimeTypes
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VideoQuality(val label: String, val quality: Quality) {
    HD_720("720p", Quality.HD),
    FHD_1080("1080p", Quality.QHD),
    UHD_4K("4K", Quality.UHD),
    ;

    val targetBitrate: Int
        get() = when (this) {
            HD_720 -> 18_000_000
            FHD_1080 -> 36_000_000
            UHD_4K -> 60_000_000
        }

    val target4x3Size: Size
        get() = when (this) {
            HD_720 -> Size(1280, 960)
            FHD_1080 -> Size(1920, 1440)
            UHD_4K -> Size(3264, 2448)
        }
}

enum class VideoFps(val label: String, val fps: Int) {
    FPS_30("30", 30),
    FPS_60("60", 60),
}

enum class CaptureMode(val label: String) {
    PHOTO("PHOTO"),
    VIDEO("VIDEO"),
}

data class QualityCapability(
    val quality: VideoQuality,
    val resolutionLabel: String,
    val supportedFps: List<VideoFps>,
)

/**
 * Manages CameraX lifecycle, 4:3 master preview, per-lens quality/FPS capabilities,
 * and 4:3 video recording.
 */
class CameraManager(
    private val context: Context,
) {
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0L)
    val recordingDurationSeconds: StateFlow<Long> = _recordingDurationSeconds.asStateFlow()

    private val _lensFacing = MutableStateFlow(CameraSelector.LENS_FACING_BACK)
    val lensFacing: StateFlow<Int> = _lensFacing.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private val _hasAudioEnabled = MutableStateFlow(true)
    val hasAudioEnabled: StateFlow<Boolean> = _hasAudioEnabled.asStateFlow()

    private val _selectedQuality = MutableStateFlow(VideoQuality.FHD_1080)
    val selectedQuality: StateFlow<VideoQuality> = _selectedQuality.asStateFlow()

    private val _selectedFps = MutableStateFlow(VideoFps.FPS_30)
    val selectedFps: StateFlow<VideoFps> = _selectedFps.asStateFlow()

    private val _lensCapabilities = MutableStateFlow<List<QualityCapability>>(emptyList())
    val lensCapabilities: StateFlow<List<QualityCapability>> = _lensCapabilities.asStateFlow()

    private val _supportedQualities = MutableStateFlow(
        listOf(VideoQuality.FHD_1080, VideoQuality.HD_720),
    )
    val supportedQualities: StateFlow<List<VideoQuality>> = _supportedQualities.asStateFlow()

    private val _supportedFpsForSelectedQuality = MutableStateFlow(listOf(VideoFps.FPS_30))
    val supportedFpsForSelectedQuality: StateFlow<List<VideoFps>> =
        _supportedFpsForSelectedQuality.asStateFlow()

    private val _activeResolutionLabel = MutableStateFlow("")
    val activeResolutionLabel: StateFlow<String> = _activeResolutionLabel.asStateFlow()

    private val _zoomRatio = MutableStateFlow(1f)
    val zoomRatio: StateFlow<Float> = _zoomRatio.asStateFlow()

    private val _exposureRange = MutableStateFlow(0..0)
    val exposureRange: StateFlow<IntRange> = _exposureRange.asStateFlow()

    private val _exposureIndex = MutableStateFlow(0)
    val exposureIndex: StateFlow<Int> = _exposureIndex.asStateFlow()

    private val _exposureStep = MutableStateFlow(0f)
    val exposureStep: StateFlow<Float> = _exposureStep.asStateFlow()

    private val _isExposureSupported = MutableStateFlow(false)
    val isExposureSupported: StateFlow<Boolean> = _isExposureSupported.asStateFlow()

    private val _captureMode = MutableStateFlow(CaptureMode.VIDEO)
    val captureMode: StateFlow<CaptureMode> = _captureMode.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timerJob: Job? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var imageCapture: ImageCapture? = null
    private var activeRecording: Recording? = null

    /**
     * Binds the 4:3 master Preview and VideoCapture use cases to [lifecycleOwner].
     */
    fun bindCamera(
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        previewView.implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.INITIALIZED)) {
                    return@addListener
                }
                try {
                    val provider = cameraProviderFuture.get()
                    cameraProvider = provider
                    bindUseCases(provider, previewView, lifecycleOwner)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize camera provider", e)
                    _cameraError.value = e.localizedMessage ?: "Failed to initialize camera."
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun bindUseCases(
        provider: ProcessCameraProvider,
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        provider.unbindAll()

        val cameraSelector = CameraSelector.Builder()
            .requireLensFacing(_lensFacing.value)
            .build()

        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }

        try {
            val cameraInfo = provider.getCameraInfo(cameraSelector)
            val capabilities = queryLensCapabilities(cameraInfo, preview, _lensFacing.value)
            _lensCapabilities.value = capabilities

            val availableQualities = capabilities.map { it.quality }
            if (availableQualities.isNotEmpty()) {
                _supportedQualities.value = availableQualities
            }

            // Keep selected quality if supported on this lens; otherwise pick highest supported
            val effectiveCapability = capabilities.firstOrNull { it.quality == _selectedQuality.value }
                ?: capabilities.firstOrNull()
            val effectiveQuality = effectiveCapability?.quality ?: _selectedQuality.value
            _selectedQuality.value = effectiveQuality

            val allowedFps = effectiveCapability?.supportedFps ?: listOf(VideoFps.FPS_30)
            _supportedFpsForSelectedQuality.value = allowedFps

            val effectiveFps = if (_selectedFps.value in allowedFps) {
                _selectedFps.value
            } else {
                if (VideoFps.FPS_30 in allowedFps) VideoFps.FPS_30 else allowedFps.first()
            }
            _selectedFps.value = effectiveFps

            val capture = buildVideoCapture(effectiveQuality)
            val photoCapture = buildImageCapture()
            val fpsRange = Range(effectiveFps.fps, effectiveFps.fps)

            val (camera, boundVideo, boundImage) = try {
                val combinedConfig = SessionConfig.Builder(listOf(preview, capture, photoCapture))
                    .setFrameRateRange(fpsRange)
                    .build()
                val cam = provider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    combinedConfig,
                )
                Triple(cam, capture, photoCapture)
            } catch (combinedEx: IllegalArgumentException) {
                Log.w(
                    TAG,
                    "Combined Preview+Video+Photo binding rejected; binding active mode=${_captureMode.value}",
                    combinedEx,
                )
                provider.unbindAll()
                if (_captureMode.value == CaptureMode.PHOTO) {
                    val photoOnlyConfig = SessionConfig.Builder(listOf(preview, photoCapture)).build()
                    val cam = provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        photoOnlyConfig,
                    )
                    Triple(cam, null, photoCapture)
                } else {
                    val videoOnlyConfig = SessionConfig.Builder(listOf(preview, capture))
                        .setFrameRateRange(fpsRange)
                        .build()
                    val cam = provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        videoOnlyConfig,
                    )
                    Triple(cam, capture, null)
                }
            }

            updateBoundCapture(camera, boundVideo, boundImage, effectiveQuality, effectiveFps)
        } catch (e: IllegalArgumentException) {
            if (_selectedFps.value != VideoFps.FPS_30) {
                Log.w(TAG, "Requested ${_selectedFps.value.fps}fps rejected; falling back to 30fps", e)
                _selectedFps.value = VideoFps.FPS_30
                bindUseCases(provider, previewView, lifecycleOwner)
            } else {
                Log.e(TAG, "Failed to bind 4:3 camera use cases", e)
                clearBoundState(e.localizedMessage ?: "Unable to bind camera.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bind 4:3 camera use cases", e)
            clearBoundState(e.localizedMessage ?: "Unable to bind camera.")
        }
    }

    private val hevcEncoderInfo: Pair<String, MediaCodecInfo.VideoCapabilities>? by lazy {
        findHardwareEncoderCapabilities(MimeTypes.VIDEO_H265)?.also { (name, caps) ->
            val supports4k4x3 = caps.isSizeSupported(3264, 2448)
            Log.i(
                TAG,
                "HEVC encoder=$name, widths=${caps.supportedWidths}, heights=${caps.supportedHeights}, supports3264x2448=$supports4k4x3",
            )
        } ?: run {
            Log.i(TAG, "HEVC encoder=none (falling back to AVC)")
            null
        }
    }

    private val avcEncoderInfo: Pair<String, MediaCodecInfo.VideoCapabilities>? by lazy {
        findHardwareEncoderCapabilities(MimeTypes.VIDEO_H264)?.also { (name, caps) ->
            Log.i(
                TAG,
                "AVC encoder=$name, widths=${caps.supportedWidths}, heights=${caps.supportedHeights}",
            )
        }
    }

    private val activeVideoMimeType: String
        get() = if (hevcEncoderInfo != null) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264

    private fun findHardwareEncoderCapabilities(
        mimeType: String,
    ): Pair<String, MediaCodecInfo.VideoCapabilities>? {
        return try {
            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            val hardwareEncoder = codecInfos.firstOrNull { info ->
                info.isEncoder &&
                    info.isHardwareAccelerated &&
                    mimeType in info.supportedTypes
            } ?: codecInfos.firstOrNull { info ->
                info.isEncoder && mimeType in info.supportedTypes
            }
            val caps = hardwareEncoder
                ?.getCapabilitiesForType(mimeType)
                ?.videoCapabilities
            if (hardwareEncoder != null && caps != null) {
                hardwareEncoder.name to caps
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query $mimeType encoder capabilities", e)
            null
        }
    }

    private fun isEncoderSizeSupported(width: Int, height: Int): Boolean {
        val hevcCaps = hevcEncoderInfo?.second
        if (hevcCaps != null) {
            return hevcCaps.isSizeSupported(width, height)
        }
        val avcCaps = avcEncoderInfo?.second ?: return true
        return avcCaps.isSizeSupported(width, height)
    }

    private fun query4x3StreamSizes(lensFacing: Int): List<Size> {
        val targetFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return try {
            val cam2Manager = context.getSystemService(Context.CAMERA_SERVICE) as? AndroidCamera2Manager
                ?: return emptyList()
            for (cameraId in cam2Manager.cameraIdList) {
                val chars = cam2Manager.getCameraCharacteristics(cameraId)
                if (chars.get(CameraCharacteristics.LENS_FACING) != targetFacing) continue
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
                return map.getOutputSizes(MediaRecorder::class.java)
                    ?.filter { size ->
                        size.width * 3 == size.height * 4 &&
                            isEncoderSizeSupported(size.width, size.height)
                    }
                    ?.sortedByDescending { it.width * it.height }
                    ?: emptyList()
            }
            emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query 4:3 stream sizes", e)
            emptyList()
        }
    }

    private fun queryLensCapabilities(
        cameraInfo: CameraInfo,
        preview: Preview,
        lensFacing: Int,
    ): List<QualityCapability> {
        val videoCapabilities = Recorder.getVideoCapabilities(
            cameraInfo,
            Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES,
        )
        val rawQualities = videoCapabilities.getSupportedQualities(DynamicRange.SDR)
        val encoder4x3Sizes = query4x3StreamSizes(lensFacing)

        val result = QUALITY_ORDER_HIGH_TO_LOW.mapNotNull { videoQuality ->
            val matched4x3Size = when (videoQuality) {
                VideoQuality.UHD_4K -> encoder4x3Sizes.firstOrNull { it.height >= 2160 }
                VideoQuality.FHD_1080 -> encoder4x3Sizes.firstOrNull { it.height in 1080..2159 }
                VideoQuality.HD_720 -> encoder4x3Sizes.firstOrNull { it.height in 720..1079 }
            }

            val fallbackQuality = if (encoder4x3Sizes.isEmpty()) {
                resolveCameraXQuality(videoQuality, rawQualities)
            } else {
                null
            }
            if (matched4x3Size == null && fallbackQuality == null) {
                return@mapNotNull null
            }

            val probeResolution = matched4x3Size ?: fallbackQuality?.let {
                videoCapabilities.getResolution(it, DynamicRange.SDR)
            }
            val probeCapture = buildVideoCapture(videoQuality)
            val probeSessionConfig = SessionConfig(listOf(preview, probeCapture))
            val supportedRanges = cameraInfo.getSupportedFrameRateRanges(probeSessionConfig)

            val supportedFps = resolveSupportedFps(
                supportedRanges = supportedRanges,
                profileResolution = probeResolution,
                lensFacing = lensFacing,
            )
            val resLabel = probeResolution?.let { "${it.width}x${it.height}" }.orEmpty()

            QualityCapability(
                quality = videoQuality,
                resolutionLabel = resLabel,
                supportedFps = supportedFps,
            )
        }

        val lensName = if (lensFacing == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK"
        Log.i(
            TAG,
            "Lens=$lensName encoder4x3=${encoder4x3Sizes.map { "${it.width}x${it.height}" }}, " +
                "capabilities=${result.joinToString { "${it.quality.label}(${it.resolutionLabel}):${it.supportedFps.map { f -> f.fps }}" }}",
        )
        return result
    }

    private fun resolveCameraXQuality(
        videoQuality: VideoQuality,
        rawQualities: List<Quality>,
    ): Quality? = when (videoQuality) {
        VideoQuality.UHD_4K -> Quality.UHD.takeIf { it in rawQualities }
        VideoQuality.FHD_1080 -> when {
            Quality.QHD in rawQualities -> Quality.QHD
            Quality.FHD in rawQualities -> Quality.FHD
            else -> null
        }
        VideoQuality.HD_720 -> Quality.HD.takeIf { it in rawQualities }
    }

    private fun resolveSupportedFps(
        supportedRanges: Set<Range<Int>>,
        profileResolution: android.util.Size?,
        lensFacing: Int,
    ): List<VideoFps> {
        if (supportedRanges.isNotEmpty()) {
            val fpsList = buildList {
                if (Range(30, 30) in supportedRanges || supportedRanges.any { it.upper == 30 && it.lower <= 30 }) {
                    add(VideoFps.FPS_30)
                }
                if (Range(60, 60) in supportedRanges) {
                    add(VideoFps.FPS_60)
                }
            }
            if (fpsList.isNotEmpty()) {
                return fpsList
            }
        }

        // Fallback via Camera2 StreamConfigurationMap output min frame duration
        val supports60ViaStreamMap = profileResolution?.let { size ->
            querySupports60FpsFromStreamMap(lensFacing, size)
        } ?: false

        return if (supports60ViaStreamMap) {
            listOf(VideoFps.FPS_30, VideoFps.FPS_60)
        } else {
            listOf(VideoFps.FPS_30)
        }
    }

    private fun querySupports60FpsFromStreamMap(
        lensFacing: Int,
        size: android.util.Size,
    ): Boolean {
        val targetFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return try {
            val cam2Manager = context.getSystemService(Context.CAMERA_SERVICE) as? AndroidCamera2Manager
                ?: return false
            for (cameraId in cam2Manager.cameraIdList) {
                val chars = cam2Manager.getCameraCharacteristics(cameraId)
                if (chars.get(CameraCharacteristics.LENS_FACING) != targetFacing) continue
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
                val minDurationNs = map.getOutputMinFrameDuration(MediaRecorder::class.java, size)
                if (minDurationNs > 0L) {
                    val maxFps = 1_000_000_000.0 / minDurationNs.toDouble()
                    return maxFps >= 59.0
                }
            }
            false
        } catch (e: Exception) {
            Log.w(TAG, "StreamConfigurationMap FPS fallback failed", e)
            false
        }
    }

    private fun buildVideoCapture(
        quality: VideoQuality,
    ): VideoCapture<Recorder> {
        val recorder = Recorder.Builder()
            .setVideoCapabilitiesSource(Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES)
            .setVideoMimeType(activeVideoMimeType)
            .setAspectRatio(AspectRatio.RATIO_4_3)
            .setTargetVideoEncodingBitRate(quality.targetBitrate)
            .build()

        val targetSize = quality.target4x3Size
        val videoResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    targetSize,
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                ),
            )
            .setResolutionFilter { supportedSizes, _ ->
                val encoderSupported = supportedSizes.filter { size ->
                    isEncoderSizeSupported(size.width, size.height)
                }
                val candidates = encoderSupported.ifEmpty { supportedSizes }
                val fourByThree = candidates.filter { it.width * 3 == it.height * 4 }
                fourByThree.ifEmpty { candidates }
            }
            .build()

        return VideoCapture.Builder(recorder)
            .setResolutionSelector(videoResolutionSelector)
            .setHighResolutionDisabled(false)
            .setVideoStabilizationEnabled(false)
            .build()
    }

    private fun buildImageCapture(): ImageCapture {
        val imageResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        return ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(imageResolutionSelector)
            .build()
    }

    private fun updateBoundCapture(
        camera: Camera,
        capture: VideoCapture<Recorder>?,
        photoCapture: ImageCapture?,
        quality: VideoQuality,
        fps: VideoFps,
    ) {
        activeCamera = camera
        videoCapture = capture
        imageCapture = photoCapture
        _zoomRatio.value = camera.cameraInfo.zoomState.value?.zoomRatio ?: 1f

        val exposureState = camera.cameraInfo.exposureState
        val expSupported = exposureState.isExposureCompensationSupported
        val rawRange = exposureState.exposureCompensationRange
        val intRange = if (expSupported && rawRange.lower < rawRange.upper) {
            rawRange.lower..rawRange.upper
        } else {
            0..0
        }
        _isExposureSupported.value = expSupported && intRange.first < intRange.last
        _exposureRange.value = intRange
        _exposureStep.value = exposureState.exposureCompensationStep.toFloat()
        if (_isExposureSupported.value) {
            val clampedExp = _exposureIndex.value.coerceIn(intRange.first, intRange.last)
            _exposureIndex.value = clampedExp
            if (clampedExp != exposureState.exposureCompensationIndex) {
                camera.cameraControl.setExposureCompensationIndex(clampedExp)
            }
        } else {
            _exposureIndex.value = 0
        }

        val size = capture?.resolutionInfo?.resolution
            ?: photoCapture?.resolutionInfo?.resolution
        val resolvedLabel = if (size != null) "${size.width}x${size.height}" else ""
        _activeResolutionLabel.value = resolvedLabel

        if (resolvedLabel.isNotEmpty() && capture != null) {
            _lensCapabilities.value = _lensCapabilities.value.map { cap ->
                if (cap.quality == quality) cap.copy(resolutionLabel = resolvedLabel) else cap
            }
        }

        val lensName = if (_lensFacing.value == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK"
        val codecCapabilities = Recorder.getVideoCapabilities(
            camera.cameraInfo,
            Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES,
        )
        val rawSupported = codecCapabilities.getSupportedQualities(DynamicRange.SDR)
        val effectiveCameraXQuality = resolveCameraXQuality(quality, rawSupported) ?: quality.quality
        val defaultProfileRes = codecCapabilities
            .getResolution(effectiveCameraXQuality, DynamicRange.SDR)
            ?.let { "${it.width}x${it.height}" }
            ?: "none"
        val photoRes = photoCapture?.resolutionInfo?.resolution?.let { "${it.width}x${it.height}" } ?: "unbound"
        Log.i(
            TAG,
            "Bound $lensName: mode=${_captureMode.value}, mime=$activeVideoMimeType, " +
                "quality=${quality.label}, fps=${fps.fps}, " +
                "actual4x3Resolution=$resolvedLabel, photo4x3Resolution=$photoRes, " +
                "defaultProfileResolution=$defaultProfileRes, " +
                "targetBitrate=${capture?.output?.targetVideoEncodingBitRate ?: 0}, " +
                "videoStabilization=${capture?.isVideoStabilizationEnabled ?: false}, " +
                "rotation=${capture?.targetRotation ?: 0}, mirrorMode=${capture?.mirrorMode ?: 0}",
        )
        _cameraError.value = null
    }

    private fun clearBoundState(errorMessage: String) {
        activeCamera = null
        videoCapture = null
        imageCapture = null
        _zoomRatio.value = 1f
        _exposureRange.value = 0..0
        _exposureIndex.value = 0
        _exposureStep.value = 0f
        _isExposureSupported.value = false
        _activeResolutionLabel.value = ""
        _cameraError.value = errorMessage
    }

    /**
     * Triggers tap-to-focus and metering at ([x], [y]) in [previewView] coordinates.
     */
    fun focusAtPoint(
        previewView: PreviewView,
        x: Float,
        y: Float,
    ) {
        val camera = activeCamera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point)
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    /**
     * Clamps [targetRatio] to the active lens zoom range and updates the camera zoom.
     */
    fun setZoomRatio(targetRatio: Float) {
        val camera = activeCamera ?: return
        val zoomState = camera.cameraInfo.zoomState.value ?: return
        val clamped = targetRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        camera.cameraControl.setZoomRatio(clamped)
        _zoomRatio.value = clamped
    }

    /**
     * Clamps [index] inside [exposureRange] and updates camera exposure compensation.
     */
    fun setExposureIndex(index: Int) {
        val camera = activeCamera ?: return
        if (!_isExposureSupported.value) return
        val range = _exposureRange.value
        if (range.first >= range.last) return
        val clamped = index.coerceIn(range.first, range.last)
        camera.cameraControl.setExposureCompensationIndex(clamped)
        _exposureIndex.value = clamped
    }

    /**
     * Resets exposure compensation back to auto (0 EV).
     */
    fun resetExposure() {
        setExposureIndex(0)
    }

    /**
     * Selects a supported [VideoQuality], clamps FPS if needed, and rebinds CameraX.
     */
    fun setQuality(
        quality: VideoQuality,
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value || _selectedQuality.value == quality) {
            return
        }
        val cap = _lensCapabilities.value.firstOrNull { it.quality == quality }
        if (_lensCapabilities.value.isNotEmpty() && cap == null) {
            return
        }

        _selectedQuality.value = quality
        if (cap != null) {
            _supportedFpsForSelectedQuality.value = cap.supportedFps
            if (_selectedFps.value !in cap.supportedFps) {
                _selectedFps.value = if (VideoFps.FPS_30 in cap.supportedFps) {
                    VideoFps.FPS_30
                } else {
                    cap.supportedFps.firstOrNull() ?: VideoFps.FPS_30
                }
            }
        }
        bindCamera(previewView, lifecycleOwner)
    }

    /**
     * Selects a supported [VideoFps] for the active quality and rebinds CameraX.
     */
    fun setFps(
        fps: VideoFps,
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value || _selectedFps.value == fps) {
            return
        }
        if (fps !in _supportedFpsForSelectedQuality.value) {
            return
        }
        _selectedFps.value = fps
        bindCamera(previewView, lifecycleOwner)
    }

    /**
     * Switches between [CaptureMode.VIDEO] and [CaptureMode.PHOTO] when not recording.
     */
    fun setCaptureMode(
        mode: CaptureMode,
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value || _captureMode.value == mode) {
            return
        }
        _captureMode.value = mode
        val needsRebind = (mode == CaptureMode.PHOTO && imageCapture == null) ||
            (mode == CaptureMode.VIDEO && videoCapture == null)
        if (needsRebind) {
            bindCamera(previewView, lifecycleOwner)
        }
    }

    /**
     * Captures a 4:3 master JPEG, rotates upright via EXIF, crops centered 16:9 and 9:16 JPEGs
     * at 95% quality, and saves both to `Pictures/TwinFrame`.
     */
    fun capturePhoto(
        onSaved: (landscapeUri: Uri?, portraitUri: Uri?, error: String?) -> Unit,
    ) {
        if (_isRecording.value) {
            onSaved(null, null, "Cannot take photo while recording.")
            return
        }
        val capture = imageCapture
        if (capture == null) {
            onSaved(null, null, "Camera is not ready for photo capture.")
            return
        }

        val timestamp = System.currentTimeMillis()
        val masterFile = File(context.cacheDir, "master_4x3_$timestamp.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(masterFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            processAndSaveDualPhotos(masterFile, timestamp)
                        }
                        onSaved(result.first, result.second, result.third)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed", exception)
                    if (masterFile.exists()) {
                        masterFile.delete()
                    }
                    val message = exception.localizedMessage ?: "Photo capture failed."
                    _cameraError.value = message
                    onSaved(null, null, message)
                }
            },
        )
    }

    private fun processAndSaveDualPhotos(
        masterFile: File,
        timestamp: Long,
    ): Triple<Uri?, Uri?, String?> {
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        var landscape: Bitmap? = null
        var portrait: Bitmap? = null
        return try {
            decoded = BitmapFactory.decodeFile(masterFile.absolutePath)
                ?: throw IOException("Failed to decode captured photo.")

            val exif = ExifInterface(masterFile.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            upright = applyExifOrientation(decoded, orientation)
            if (upright !== decoded) {
                decoded.recycle()
                decoded = null
            }

            val w = upright.width
            val h = upright.height

            landscape = cropCenteredAspect(upright, 16f / 9f)
            portrait = cropCenteredAspect(upright, 9f / 16f)

            val landscapeUri = saveJpegToMediaStore(landscape, "TwinFrame_16x9_$timestamp.jpg")
            val portraitUri = saveJpegToMediaStore(portrait, "TwinFrame_9x16_$timestamp.jpg")

            Log.i(
                TAG,
                "Saved dual photos from ${w}x${h}: 16:9=${landscape.width}x${landscape.height}, " +
                    "9:16=${portrait.width}x${portrait.height}",
            )
            Triple(landscapeUri, portraitUri, null)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to crop/save dual photos", e)
            Triple(null, null, e.localizedMessage ?: "Failed to save photos.")
        } finally {
            landscape?.recycle()
            portrait?.recycle()
            upright?.recycle()
            decoded?.recycle()
            if (masterFile.exists()) {
                masterFile.delete()
            }
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun cropCenteredAspect(source: Bitmap, targetRatio: Float): Bitmap {
        val w = source.width
        val h = source.height
        val inputRatio = w.toFloat() / h.toFloat()
        val cropW: Int
        val cropH: Int
        if (inputRatio < targetRatio) {
            cropW = w
            cropH = (w / targetRatio).roundToInt().coerceIn(1, h)
        } else {
            cropH = h
            cropW = (h * targetRatio).roundToInt().coerceIn(1, w)
        }
        val x = ((w - cropW) / 2).coerceAtLeast(0)
        val y = ((h - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, x, y, cropW, cropH)
    }

    private fun saveJpegToMediaStore(bitmap: Bitmap, displayName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/TwinFrame")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore entry for $displayName.")

        try {
            val outStream = resolver.openOutputStream(itemUri)
                ?: throw IOException("Failed to open output stream for $displayName.")
            outStream.use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                    throw IOException("JPEG compression failed for $displayName.")
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publishValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(itemUri, publishValues, null, null)
            }
            return itemUri
        } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
        }
    }

    /**
     * Enables or disables audio capture for subsequent recordings.
     */
    fun setAudioEnabled(enabled: Boolean) {
        if (_isRecording.value) {
            return
        }
        _hasAudioEnabled.value = enabled
    }

    /**
     * Starts recording the 4:3 master MP4 into `context.cacheDir`.
     */
    fun startRecording(onFinalized: (File?) -> Unit) {
        if (_isRecording.value || activeRecording != null) {
            return
        }
        val capture = videoCapture
        if (capture == null) {
            _cameraError.value = "Camera is not ready for recording."
            onFinalized(null)
            return
        }

        val tempFile = File(
            context.cacheDir,
            "master_4x3_${System.currentTimeMillis()}.mp4",
        )
        val outputOptions = FileOutputOptions.Builder(tempFile).build()

        val pendingRecording = capture.output.prepareRecording(context, outputOptions).apply {
            val audioGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (audioGranted && _hasAudioEnabled.value) {
                withAudioEnabled()
            } else if (!audioGranted) {
                _hasAudioEnabled.value = false
            }
        }

        activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    _cameraError.value = null
                    _isRecording.value = true
                    startDurationTimer()
                }

                is VideoRecordEvent.Finalize -> {
                    stopDurationTimer()
                    _isRecording.value = false
                    activeRecording = null

                    if (!event.hasError()) {
                        onFinalized(tempFile)
                    } else {
                        Log.e(
                            TAG,
                            "Video capture failed with error=${event.error}",
                            event.cause,
                        )
                        if (tempFile.exists()) {
                            tempFile.delete()
                        }
                        _cameraError.value = event.cause?.localizedMessage
                            ?: "Recording failed (error ${event.error})."
                        onFinalized(null)
                    }
                }
            }
        }
    }

    /**
     * Stops the active recording if one is in progress.
     */
    fun stopRecording() {
        activeRecording?.stop()
    }

    /**
     * Toggles between back and front lenses when not recording.
     */
    fun toggleCamera(
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value) {
            return
        }
        _lensFacing.value = if (_lensFacing.value == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        _exposureIndex.value = 0
        bindCamera(previewView, lifecycleOwner)
    }

    /**
     * Stops any active recording, cancels timers, and unbinds CameraX use cases.
     */
    fun release() {
        stopDurationTimer()
        activeRecording?.stop()
        activeRecording = null
        _isRecording.value = false
        activeCamera = null
        videoCapture = null
        imageCapture = null
        _zoomRatio.value = 1f
        _exposureRange.value = 0..0
        _exposureIndex.value = 0
        _exposureStep.value = 0f
        _isExposureSupported.value = false
        _activeResolutionLabel.value = ""
        cameraProvider?.unbindAll()
        cameraProvider = null
        scope.cancel()
    }

    private fun startDurationTimer() {
        timerJob?.cancel()
        _recordingDurationSeconds.value = 0L
        timerJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                _recordingDurationSeconds.value += 1L
            }
        }
    }

    private fun stopDurationTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    companion object {
        private const val TAG = "CameraManager"
        private val QUALITY_ORDER_HIGH_TO_LOW = listOf(
            VideoQuality.UHD_4K,
            VideoQuality.FHD_1080,
            VideoQuality.HD_720,
        )
    }
}
