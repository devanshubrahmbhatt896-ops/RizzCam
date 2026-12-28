package com.twinframe.dualcam.core.camera

import android.Manifest
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.MirrorMode
import androidx.camera.camera2.interop.CameraCaptureSessionInterop
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ExifInterface
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.View
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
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
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.twinframe.dualcam.core.media.CaptureFiles
import com.twinframe.dualcam.core.reframe.FrameCrop
import com.twinframe.dualcam.core.reframe.FrameGeometry
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Resolution tiers, lowest first. The exact size comes from what the lens and encoder support. */
enum class VideoQuality(val label: String, val quality: Quality) {
    HD_720("720p", Quality.HD),
    FHD_1080("1080p", Quality.QHD),
    HIGH("High", Quality.QHD),
    UHD_4K("4K", Quality.UHD),
    MAX("Max", Quality.UHD),
    UHD_8K("8K", Quality.UHD),
    ;

    /** Bitrate at 30 fps. */
    val targetBitrate: Int
        get() = when (this) {
            HD_720 -> 18_000_000
            FHD_1080 -> 36_000_000
            HIGH -> 50_000_000
            UHD_4K -> 60_000_000
            MAX -> 90_000_000
            UHD_8K -> 120_000_000
        }

    /** Width preferred when a lens offers several sizes in the same tier. */
    val targetWidth: Int
        get() = when (this) {
            HD_720 -> 1280
            FHD_1080 -> 1920
            HIGH -> 2880
            UHD_4K -> 2880
            MAX, UHD_8K -> Int.MAX_VALUE / 2
        }

    companion object {
        fun forSize(size: Size): VideoQuality? = when {
            size.height >= 4320 -> UHD_8K
            size.height > 2176 -> MAX
            size.height >= 2160 -> UHD_4K
            size.width > 1920 -> HIGH
            size.height >= 1080 -> FHD_1080
            size.height >= 720 -> HD_720
            else -> null
        }
    }
}

enum class VideoFps(val label: String, val fps: Int) {
    FPS_24("24", 24),
    FPS_30("30", 30),
    FPS_60("60", 60),
    FPS_120("120", 120),
    FPS_240("240", 240),
}

/** A quality and frame rate combination the active lens can really record. */
data class VideoPreset(val quality: VideoQuality, val fps: VideoFps)

enum class CaptureMode(val label: String) {
    PHOTO("PHOTO"),
    VIDEO("VIDEO"),
}

data class QualityCapability(
    val quality: VideoQuality,
    val resolutionLabel: String,
    val supportedFps: List<VideoFps>,
) {
    /** 30 fps when available, since it is the most forgiving choice in low light. */
    val defaultFps: VideoFps get() = VideoFps.FPS_30.takeIf { it in supportedFps } ?: supportedFps.first()
}

/**
 * Manages CameraX lifecycle, master preview, per-lens quality/FPS capabilities, and recording.
 *
 * The master is 4:3 whenever the lens supports it, because that leaves the most room to move a crop
 * window. Combinations a lens only offers in 16:9, typically 4K 60 and the 120/240 fps high-speed
 * modes, use a 16:9 master instead.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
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
        emptyList<VideoQuality>(),
    )
    val supportedQualities: StateFlow<List<VideoQuality>> = _supportedQualities.asStateFlow()

    private val _supportedFpsForSelectedQuality = MutableStateFlow(listOf(VideoFps.FPS_30))
    val supportedFpsForSelectedQuality: StateFlow<List<VideoFps>> =
        _supportedFpsForSelectedQuality.asStateFlow()

    private val _activeResolutionLabel = MutableStateFlow("")
    val activeResolutionLabel: StateFlow<String> = _activeResolutionLabel.asStateFlow()

    private val _masterAspect = MutableStateFlow(ASPECT_4_3_UPRIGHT)

    /** Width / height of the upright preview and master. */
    val masterAspect: StateFlow<Float> = _masterAspect.asStateFlow()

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

    private var cameraProvider: ProcessCameraProvider? = null
    private val lensZoom = mutableMapOf<Int, Float>()
    private var activeCamera: Camera? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var imageCapture: ImageCapture? = null
    private var activeRecording: Recording? = null
    private var stopClockNs = 0L

    /**
     * Binds the master Preview and VideoCapture use cases to [lifecycleOwner].
     */
    fun bindCamera(
        surfaceProvider: Preview.SurfaceProvider,
        lifecycleOwner: LifecycleOwner,
    ) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                if (!scope.isActive || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.INITIALIZED)) {
                    return@addListener
                }
                try {
                    val provider = cameraProviderFuture.get()
                    cameraProvider = provider
                    bindJob?.cancel()
                    val facing = _lensFacing.value
                    val selector = CameraSelector.Builder().requireLensFacing(facing).build()
                    val info = provider.getCameraInfo(selector)
                    videoCapture = null
                    imageCapture = null
                    activeCamera = null
                    provider.unbindAll()
                    bindJob = scope.launch {
                        try {
                            val probe = cache[facing]?.takeUnless { refreshProbe } ?: withContext(Dispatchers.IO) {
                                captureDirectory = context.cacheDir
                                val chars = info.cameraCharacteristics
                                probeCameraCapabilities(info, chars)
                            }.also {
                                cache[facing] = it
                                refreshProbe = false
                            }
                            if (lifecycleOwner.lifecycle.currentState != Lifecycle.State.DESTROYED) {
                                bindUseCases(provider, surfaceProvider, lifecycleOwner, selector, probe)
                            }
                        } catch (e: Exception) {
                            if (!isActive) return@launch
                            Log.e(TAG, "Camera setup failed", e)
                            clearBoundState(e.message ?: "Camera unavailable")
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize camera provider", e)
                    _cameraError.value = e.localizedMessage ?: "Failed to initialize camera."
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private var refreshProbe = true
    private var bindJob: Job? = null
    private lateinit var captureDirectory: File
    private data class Preset(
        val quality: VideoQuality,
        val size: Size,
        val fps: VideoFps,
        val range: Range<Int>,
        val mime: String,
        val bitrate: Int,
        val combined: Boolean,
        val highSpeed: Boolean = false,
    ) {
        val isWide: Boolean get() = size.isWide()
    }

    private data class Probe(
        val chars: CameraCharacteristics,
        val diagnostics: String,
        val presets: MutableList<Preset>,
    )

    private val cache = mutableMapOf<Int, Probe>()

    private fun publish(probe: Probe?) {
        val options = probe?.presets.orEmpty().distinctBy { it.quality to it.fps }
        val capabilities = options.groupBy { it.quality }.map { (quality, group) ->
            val active = group.firstOrNull { it.fps == _selectedFps.value } ?: group.first()
            QualityCapability(quality, active.size.toString(), group.map { it.fps })
        }
        _lensCapabilities.value = capabilities
        _supportedQualities.value = capabilities.map { it.quality }
        // The lists run from the highest tier down, so an unavailable tier falls back to the nearest below.
        val selected = capabilities.find { it.quality <= _selectedQuality.value } ?: capabilities.lastOrNull()
        _supportedFpsForSelectedQuality.value = selected?.supportedFps.orEmpty()
        if (selected != null) {
            _selectedQuality.value = selected.quality
            if (_selectedFps.value !in selected.supportedFps) _selectedFps.value = selected.defaultFps
        }
    }

    private fun probeCameraCapabilities(cameraInfo: CameraInfo, cameraCharacteristics: CameraCharacteristics): Probe {
        val c = cameraCharacteristics
        val map = requireNotNull(c[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP])
        val streams = listOf(MediaRecorder::class.java, SurfaceTexture::class.java).associateWith { type ->
            map.getOutputSizes(type).orEmpty().filter { it.width * 3 == it.height * 4 || it.isWide() }.sortedByDescending { it.width }
        }
        val ae = c[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty()
        val mimes = listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        val videoEncoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { codec ->
            codec.isEncoder && mimes.any { it in codec.supportedTypes }
        }
        // Software encoding is slow, so it is only worth offering when the device has nothing else.
        val codecs = videoEncoders.filter {
            if (Build.VERSION.SDK_INT >= 29) it.isHardwareAccelerated
            else !it.name.startsWith("OMX.google.") && !it.name.startsWith("c2.android.")
        }.ifEmpty { videoEncoders }
        val encoders = mimes.associateWith { mime ->
            codecs.filter { mime in it.supportedTypes }.mapNotNull {
                runCatching { it.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
            }
        }
        val lens = if (c[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT) "FRONT" else "BACK"
        for (size in listOf(Size(2880, 2160), Size(2560, 1920))) {
            val checks = codecs.flatMap { codec ->
                encoders.keys.filter { it in codec.supportedTypes }.map { mime ->
                    val caps = runCatching { codec.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
                    "${codec.name}=$size:${caps?.isSizeSupported(size.width, size.height)} " +
                        "${size.height}x${size.width}:${caps?.isSizeSupported(size.height, size.width)}"
                }
            }
            Log.i(TAG, "HighRes lens=$lens size=$size recorder=${size in streams.getValue(MediaRecorder::class.java)} " +
                "texture=${size in streams.getValue(SurfaceTexture::class.java)} codecs=$checks")
        }
        val qualities = Recorder.getVideoCapabilities(cameraInfo, Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES)
            .getSupportedQualities(DynamicRange.SDR)
        val supported = mutableListOf<String>()
        val presets = mutableListOf<Preset>()
        for (size in streams.values.flatten().distinct().sortedByDescending { it.width }) {
            val quality = VideoQuality.forSize(size)
            for ((mime, caps) in encoders) {
                val rates = caps.mapNotNull {
                    runCatching {
                        if (it.isSizeSupported(size.width, size.height))
                            it.getSupportedFrameRatesFor(size.width, size.height) else null
                    }.getOrNull()
                }
                if (rates.isEmpty()) continue
                supported += "$size/$mime"
                if (quality == null || (quality.quality !in qualities &&
                        !(quality == VideoQuality.FHD_1080 && Quality.FHD in qualities) &&
                        !(quality == VideoQuality.HIGH && Quality.UHD in qualities))) continue
                val duration = streams.filterValues { size in it }.keys.maxOf { map.getOutputMinFrameDuration(it, size) }
                val wide = size.isWide()
                val bitrate = targetBitrate(quality, 30, caps)
                val session = SessionConfig(listOf(buildPreview(wide), buildVideoCapture(size, mime, bitrate)))
                val ranges = runCatching { cameraInfo.getSupportedFrameRateRanges(session) }
                    .onFailure { Log.w(TAG, "Unsupported session $size $mime: ${it.message}") }.getOrNull() ?: continue
                for (fps in VideoFps.entries) {
                    if (duration * fps.fps > 1_010_000_000L || rates.none { it.contains(fps.fps.toDouble()) }) continue
                    val range = ae.filter { it.upper == fps.fps && it in ranges }.maxByOrNull { it.lower } ?: continue
                    val combined = SessionConfig.Builder(listOf(buildPreview(wide), buildVideoCapture(size, mime, bitrate), buildImageCapture()))
                        .setFrameRateRange(range).build()
                    val supportsCombined = runCatching { cameraInfo.isSessionConfigSupported(combined) }.getOrDefault(false)
                    presets += Preset(quality, size, fps, range, mime, targetBitrate(quality, fps.fps, caps), supportsCombined)
                }
            }
        }
        presets += probeHighSpeed(cameraInfo, map, encoders)
        // The first match for a quality and frame rate wins; the others are fallbacks if binding fails.
        presets.sortWith(compareByDescending<Preset> { it.quality.ordinal }.thenBy { it.fps.ordinal }
            .thenBy { it.isWide }.thenBy { kotlin.math.abs(it.size.width - it.quality.targetWidth) })
        val best = presets.maxByOrNull { it.size.width * it.size.height }
        Log.i(TAG, "HighRes lens=$lens largest=${best?.size} fastest=${presets.maxByOrNull { it.fps }}")
        val diagnostics = "sensor=${c[CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE]} " +
            "level=${c[CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL]} raw=$streams AE=${ae.toList()} " +
            "CameraX=$qualities encoder=$supported"
        return Probe(c, diagnostics, presets)
    }

    /** 120 and 240 fps need a constrained high-speed session with its own, shorter list of sizes. */
    private fun probeHighSpeed(
        cameraInfo: CameraInfo,
        map: StreamConfigurationMap,
        encoders: Map<String, List<MediaCodecInfo.VideoCapabilities>>,
    ): List<Preset> = runCatching {
        val found = mutableListOf<Preset>()
        for (size in map.highSpeedVideoSizes.orEmpty().filter { it.isWide() || it.width * 3 == it.height * 4 }) {
            val quality = VideoQuality.forSize(size) ?: continue
            val ranges = map.getHighSpeedVideoFpsRangesFor(size).orEmpty()
            for (fps in VideoFps.entries.filter { it.fps > 60 }) {
                val range = ranges.find { it.lower == fps.fps && it.upper == fps.fps } ?: continue
                for ((mime, caps) in encoders) {
                    val able = caps.filter {
                        runCatching { it.areSizeAndRateSupported(size.width, size.height, fps.fps.toDouble()) }.getOrDefault(false)
                    }
                    if (able.isEmpty()) continue
                    val bitrate = targetBitrate(quality, fps.fps, able)
                    val session = highSpeedSession(buildPreview(size.isWide()), buildVideoCapture(size, mime, bitrate, highSpeed = true), range)
                    val supported = runCatching { cameraInfo.isSessionConfigSupported(session) }
                        .onFailure { Log.w(TAG, "Unsupported high-speed session $size@${fps.fps}: ${it.message}") }.getOrDefault(false)
                    if (supported) found += Preset(quality, size, fps, range, mime, bitrate, combined = false, highSpeed = true)
                }
            }
        }
        found
    }.onFailure { Log.w(TAG, "High-speed probe failed", it) }.getOrDefault(emptyList())

    private fun highSpeedSession(preview: Preview, video: VideoCapture<Recorder>, range: Range<Int>): SessionConfig =
        HighSpeedVideoSessionConfig.Builder(video).setPreview(preview).setFrameRateRange(range).build()

    /** Higher frame rates need more data, but not proportionally: neighbouring frames are more alike. */
    private fun targetBitrate(quality: VideoQuality, fps: Int, encoders: List<MediaCodecInfo.VideoCapabilities>): Int {
        val wanted = quality.targetBitrate * (fps / 30.0).coerceAtLeast(1.0).pow(0.6)
        val limit = encoders.maxOfOrNull { it.bitrateRange.upper } ?: Int.MAX_VALUE
        return wanted.toInt().coerceAtMost(limit)
    }

    private fun bindUseCases(
        provider: ProcessCameraProvider,
        surfaceProvider: Preview.SurfaceProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        probe: Probe,
    ) {
        val photo = _captureMode.value == CaptureMode.PHOTO
        while (true) {
            publish(probe)
            val preset = probe.presets.find { it.quality == _selectedQuality.value && it.fps == _selectedFps.value }
            if (preset == null && !photo) {
                Log.e(TAG, "lens=${_lensFacing.value} ${probe.diagnostics} exposed=[]")
                clearBoundState("This lens has no compatible recording mode. Photo mode is available.")
                return
            }
            val wide = !photo && preset?.isWide == true
            _masterAspect.value = if (wide) ASPECT_16_9_UPRIGHT else ASPECT_4_3_UPRIGHT
            val preview = buildPreview(wide).also { it.surfaceProvider = surfaceProvider }
            val video = preset?.takeUnless { photo }?.let { buildVideoCapture(it.size, it.mime, it.bitrate, it.highSpeed) }
            val image = buildImageCapture()
            // Video FPS constraints can silently cap JPEG resolution. Give stills a dedicated session.
            val attempts = if (!photo && preset?.combined == true) listOf(true, false) else listOf(false)
            for (combined in attempts) {
                val v = video.takeIf { combined || !photo }
                val i = image.takeIf { combined || photo }
                try {
                    val session = if (v != null && preset?.highSpeed == true) {
                        highSpeedSession(preview, v, preset.range)
                    } else SessionConfig.Builder(listOfNotNull(preview, v, i)).apply {
                        // CameraX 1.7 applies request options to both Preview and VideoCapture
                        // through the shared session. Leave SCALER_CROP_REGION to CameraX zoom.
                        camera2Interop {
                            tune(this, probe.chars, photo)
                            if (v != null && !v.isVideoStabilizationEnabled) {
                                setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                                setRepeatingCaptureCallback(ContextCompat.getMainExecutor(context),
                                    fovCallback(preview, v, requireNotNull(preset), probe.chars))
                            }
                        }
                        if (v != null) setFrameRateRange(requireNotNull(preset).range)
                    }.build()
                    val camera = provider.bindToLifecycle(owner, selector, session)
                    check(v == null || v.resolutionInfo?.resolution == preset?.size)
                    updateBoundCapture(camera, v, i)
                    val lens = if (_lensFacing.value == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK"
                    val exposed = probe.presets.distinctBy { it.quality to it.fps }.map { "(${it.size},${it.fps.fps},${it.mime})" }
                    Log.i(TAG, "lens=$lens ${probe.diagnostics} exposed=$exposed mode=${_captureMode.value} " +
                        "video=${v?.resolutionInfo?.resolution} image=${i?.resolutionInfo?.resolution} " +
                        "fps=${preset?.range.takeIf { v != null }} bitrate=${v?.output?.targetVideoEncodingBitRate} " +
                        "stabilization=${v?.isVideoStabilizationEnabled}")
                    return
                } catch (e: Exception) {
                    provider.unbindAll()
                    Log.w(TAG, "combined=$combined rejected $preset: ${e.message?.take(120)}")
                    if (!combined) {
                        if (photo || preset == null) throw e
                        probe.presets.remove(preset)
                    }
                }
            }
        }
    }

    private data class Framing(
        val zoom: Float?,
        val appliedZoom: Float?,
        val eis: Int?,
        val distortion: Int?,
        val crop: android.graphics.Rect?,
        val focalLength: Float?,
        val previewSize: Size?,
        val previewCrop: android.graphics.Rect?,
        val videoSize: Size?,
        val videoCrop: android.graphics.Rect?,
    )

    private val lastFraming = mutableMapOf<Pair<Int, Size>, Pair<VideoFps, Framing>>()

    private fun fovCallback(
        preview: Preview,
        video: VideoCapture<Recorder>,
        preset: Preset,
        chars: CameraCharacteristics,
    ) = object : CameraCaptureSession.CaptureCallback() {
        private var frames = 0
        private var loggedRecording: Boolean? = null

        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (videoCapture !== video) return
            val recording = _isRecording.value
            if (loggedRecording == recording || ++frames < 15) return
            frames = 0
            loggedRecording = recording
            val facing = _lensFacing.value
            val lens = if (facing == CameraSelector.LENS_FACING_BACK) "BACK" else "FRONT"
            val actual = Framing(
                activeCamera?.cameraInfo?.zoomState?.value?.zoomRatio,
                if (Build.VERSION.SDK_INT >= 30) result[CaptureResult.CONTROL_ZOOM_RATIO] else null,
                result[CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE],
                if (Build.VERSION.SDK_INT >= 28) result[CaptureResult.DISTORTION_CORRECTION_MODE] else null,
                result[CaptureResult.SCALER_CROP_REGION],
                result[CaptureResult.LENS_FOCAL_LENGTH],
                preview.resolutionInfo?.resolution, preview.resolutionInfo?.cropRect,
                video.resolutionInfo?.resolution, video.resolutionInfo?.cropRect,
            )
            Log.i(TAG, "FOV lens=$lens fps=${preset.fps.fps} recording=$recording " +
                "activeArray=${chars[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]} " +
                "requestEIS=${request[CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE]} " +
                "requestCrop=${request[CaptureRequest.SCALER_CROP_REGION]} " +
                "ae=${result[CaptureResult.CONTROL_AE_TARGET_FPS_RANGE]} frameNs=${result[CaptureResult.SENSOR_FRAME_DURATION]} $actual")
            val previous = lastFraming.put(facing to preset.size, preset.fps to actual) ?: return
            if (previous.first == preset.fps) return
            val diagnosis = when {
                previous.second.zoom != actual.zoom -> "CameraX zoom changed"
                previous.second != actual -> "Capture metadata or stream geometry changed; compare FOV entries"
                actual.eis != 0 || actual.crop == null -> "Insufficient metadata for attribution"
                else -> "Same app framing and EIS off. Any remaining visible jump is consistent with HAL/sensor readout crop, not proven by metadata."
            }
            Log.i(TAG, "FOV lens=$lens ${previous.first.fps}->${preset.fps.fps} $diagnosis")
        }
    }

    private fun tune(ext: CameraCaptureSessionInterop, c: CameraCharacteristics, photo: Boolean) {
        fun apply(key: CaptureRequest.Key<Int>, modes: CameraCharacteristics.Key<IntArray>, value: Int) {
            if (c[modes]?.contains(value) == true) ext.setCaptureRequestOption(key, value)
        }
        apply(CaptureRequest.EDGE_MODE, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
        apply(CaptureRequest.NOISE_REDUCTION_MODE, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
            CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        apply(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
        apply(CaptureRequest.CONTROL_MODE, CameraCharacteristics.CONTROL_AVAILABLE_MODES, CaptureRequest.CONTROL_MODE_AUTO)
        apply(CaptureRequest.CONTROL_AF_MODE, CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES,
            if (photo) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
    }

    private fun buildVideoCapture(
        targetSize: Size, mime: String, bitrate: Int, highSpeed: Boolean = false,
    ): VideoCapture<Recorder> {
        val wide = targetSize.isWide()
        val recorder = Recorder.Builder()
            .setVideoCapabilitiesSource(Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES)
            .setVideoMimeType(mime)
            .setAudioMimeType(MediaFormat.MIMETYPE_AUDIO_AAC)
            .setTargetAudioEncodingBitRate(192_000)
            .setAudioProcessors(listOf(CaptureResampler()))
            .setAspectRatio(if (wide) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3)
            .setTargetVideoEncodingBitRate(bitrate)
            .build()

        val videoResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy(wide))
            .setResolutionStrategy(
                ResolutionStrategy(
                    targetSize,
                    ResolutionStrategy.FALLBACK_RULE_NONE,
                ),
            )
            .setResolutionFilter { sizes, _ -> sizes.filter { it == targetSize } }
            .build()

        return VideoCapture.Builder(recorder)
            .setMirrorMode(MirrorMode.MIRROR_MODE_OFF)
            .setResolutionSelector(videoResolutionSelector)
            .apply {
                if (!highSpeed) {
                    setHighResolutionDisabled(false)
                    setVideoStabilizationEnabled(false)
                }
            }
            .build()
    }

    private fun buildPreview(wide: Boolean) = Preview.Builder()
        .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(aspectStrategy(wide)).build())
        .build()

    private fun aspectStrategy(wide: Boolean) = if (wide) {
        AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
    } else {
        AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
    }

    private fun buildImageCapture(): ImageCapture {
        val imageResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        return ImageCapture.Builder()
            .setJpegQuality(100)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(imageResolutionSelector)
            .build()
    }

    private fun updateBoundCapture(
        camera: Camera,
        capture: VideoCapture<Recorder>?,
        photoCapture: ImageCapture?,
    ) {
        activeCamera = camera
        videoCapture = capture
        imageCapture = photoCapture
        val desiredZoom = lensZoom[_lensFacing.value] ?: 1f
        setZoomRatio(desiredZoom)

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
     * Triggers tap-to-focus and metering at ([x], [y]), in pixels of the upright [preview].
     */
    fun focusAtPoint(
        preview: View,
        x: Float,
        y: Float,
    ) {
        val camera = activeCamera ?: return
        val display = preview.display ?: return
        if (preview.width == 0 || preview.height == 0) return
        val point = DisplayOrientedMeteringPointFactory(
            display,
            camera.cameraInfo,
            preview.width.toFloat(),
            preview.height.toFloat(),
        ).createPoint(x, y)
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
        lensZoom[_lensFacing.value] = clamped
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
        surfaceProvider: Preview.SurfaceProvider,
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
                _selectedFps.value = cap.defaultFps
            }
        }
        bindCamera(surfaceProvider, lifecycleOwner)
    }

    /**
     * Selects a supported [VideoFps] for the active quality and rebinds CameraX.
     */
    fun setFps(
        fps: VideoFps,
        surfaceProvider: Preview.SurfaceProvider,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value || _selectedFps.value == fps) {
            return
        }
        if (fps !in _supportedFpsForSelectedQuality.value) {
            return
        }
        _selectedFps.value = fps
        bindCamera(surfaceProvider, lifecycleOwner)
    }

    /** Selects quality and frame rate together, rebinding once. */
    fun setPreset(
        preset: VideoPreset,
        surfaceProvider: Preview.SurfaceProvider,
        lifecycleOwner: LifecycleOwner,
    ) {
        val capability = _lensCapabilities.value.firstOrNull { it.quality == preset.quality } ?: return
        if (_isRecording.value || preset.fps !in capability.supportedFps) return
        if (_selectedQuality.value == preset.quality && _selectedFps.value == preset.fps) return
        _selectedQuality.value = preset.quality
        _supportedFpsForSelectedQuality.value = capability.supportedFps
        _selectedFps.value = preset.fps
        bindCamera(surfaceProvider, lifecycleOwner)
    }

    /**
     * Switches between [CaptureMode.VIDEO] and [CaptureMode.PHOTO] when not recording.
     */
    fun setCaptureMode(
        mode: CaptureMode,
        surfaceProvider: Preview.SurfaceProvider,
        lifecycleOwner: LifecycleOwner,
    ) {
        if (_isRecording.value || _captureMode.value == mode) {
            return
        }
        _captureMode.value = mode
        bindCamera(surfaceProvider, lifecycleOwner)
    }

    /**
     * Captures a 4:3 master JPEG, rotates it upright via EXIF, cuts out [crops] at 98% quality, and
     * saves them to `Pictures/RizzCam`. Crop positions refer to the unmirrored photo.
     */
    fun capturePhoto(
        crops: List<FrameCrop>,
        onSaved: (error: String?) -> Unit,
    ) {
        if (_isRecording.value) {
            onSaved("Cannot take photo while recording.")
            return
        }
        val capture = imageCapture
        if (capture == null) {
            onSaved("Camera is not ready for photo capture.")
            return
        }

        val timestamp = System.currentTimeMillis()
        val masterFile = File(captureDirectory, "master_4x3_$timestamp.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(masterFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (!scope.isActive) return discard(masterFile)
                    scope.launch {
                        onSaved(withContext(Dispatchers.IO) { processAndSavePhotos(masterFile, timestamp, crops) })
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed", exception)
                    discard(masterFile)
                    val message = exception.localizedMessage ?: "Photo capture failed."
                    _cameraError.value = message
                    onSaved(message)
                }
            },
        )
    }

    /** Returns an error message, or null once every crop is saved. */
    private fun processAndSavePhotos(
        masterFile: File,
        timestamp: Long,
        crops: List<FrameCrop>,
    ): String? {
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        val saved = mutableListOf<Uri>()
        return try {
            decoded = BitmapFactory.decodeFile(masterFile.absolutePath, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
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

            for (frame in crops) {
                // Sized for the photo itself, so a sensor that is not exactly 4:3 cannot skew the shape.
                val scale = maxOf(frame.size.width, frame.size.height)
                val size = FrameGeometry.cropSize(w.toFloat() / h, frame.format, scale)
                val (width, height) = FrameGeometry.outputPixels(w, h, size)
                val center = FrameGeometry.clamp(frame.center, size)
                val left = (center.x * w - width / 2f).roundToInt().coerceIn(0, w - width)
                val top = (center.y * h - height / 2f).roundToInt().coerceIn(0, h - height)
                val crop = Bitmap.createBitmap(upright, left, top, width, height)
                try {
                    saved += saveJpegToMediaStore(crop, "RizzCam_${frame.format.fileTag}_$timestamp.jpg", exif)
                    Log.i(TAG, "Saved photo master=${w}x$h crop=${frame.format.label} at $left,$top size=${width}x$height quality=98")
                } finally {
                    if (crop !== upright) crop.recycle()
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to crop/save photos", e)
            saved.forEach { context.contentResolver.delete(it, null, null) }
            e.localizedMessage ?: "Failed to save photos."
        } finally {
            upright?.recycle()
            if (decoded !== upright) decoded?.recycle()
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

    private fun saveJpegToMediaStore(bitmap: Bitmap, displayName: String, source: ExifInterface): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RizzCam")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore entry for $displayName.")

        try {
            val outStream = resolver.openOutputStream(itemUri)
                ?: throw IOException("Failed to open output stream for $displayName.")
            outStream.use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 98, output)) {
                    throw IOException("JPEG compression failed for $displayName.")
                }
            }
            val descriptor = resolver.openFileDescriptor(itemUri, "rw") ?: throw IOException("Cannot write EXIF")
            descriptor.use {
                val output = ExifInterface(it.fileDescriptor)
                for (tag in listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_FOCAL_LENGTH,
                    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_EXPOSURE_TIME)) {
                    source.getAttribute(tag)?.let { value -> output.setAttribute(tag, value) }
                }
                output.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                output.saveAttributes()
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
     * Starts recording the master MP4 into [CaptureFiles]. [onProgress] receives the device clock
     * ([SystemClock.elapsedRealtimeNanos]) with the duration written so far. Returns whether it started.
     */
    fun startRecording(
        onProgress: (clockNs: Long, recordedNs: Long) -> Unit = { _, _ -> },
        onFinalized: (File?) -> Unit,
    ): Boolean {
        if (_isRecording.value || activeRecording != null) {
            return false
        }
        val capture = videoCapture
        if (capture == null) {
            _cameraError.value = "Camera is not ready for recording."
            return false
        }

        val tempFile = File(
            CaptureFiles.directory(context),
            "master_${System.currentTimeMillis()}.mp4",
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

        _isRecording.value = true
        stopClockNs = 0L
        activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    _cameraError.value = null
                    _isRecording.value = true
                    _recordingDurationSeconds.value = 0L
                }

                is VideoRecordEvent.Status -> {
                    val recordedNs = event.recordingStats.recordedDurationNanos
                    onProgress(SystemClock.elapsedRealtimeNanos(), recordedNs)
                    _recordingDurationSeconds.value = recordedNs / 1_000_000_000L
                }

                is VideoRecordEvent.Finalize -> {
                    _recordingDurationSeconds.value = 0L
                    _isRecording.value = false
                    activeRecording = null
                    // Encoders can run seconds behind, but nothing filmed after the stop is in the file, so
                    // this pairs the clock with the duration more precisely than any status update.
                    if (stopClockNs != 0L) onProgress(stopClockNs, event.recordingStats.recordedDurationNanos)

                    if (!scope.isActive) {
                        discard(tempFile)
                    } else if (!event.hasError() || (event.error in PLAYABLE_ERRORS && tempFile.length() > 0L)) {
                        // Leaving the app or filling the storage ends the recording but the file is intact.
                        onFinalized(tempFile)
                    } else {
                        Log.e(
                            TAG,
                            "Video capture failed with error=${event.error}",
                            event.cause,
                        )
                        discard(tempFile)
                        _cameraError.value = event.cause?.localizedMessage
                            ?: "Recording failed (error ${event.error})."
                        onFinalized(null)
                    }
                }
            }
        }
        return true
    }

    /**
     * Stops the active recording if one is in progress.
     */
    fun stopRecording() {
        val recording = activeRecording ?: return
        if (stopClockNs == 0L) stopClockNs = SystemClock.elapsedRealtimeNanos()
        recording.stop()
    }

    /**
     * Toggles between back and front lenses when not recording.
     */
    fun toggleCamera(
        surfaceProvider: Preview.SurfaceProvider,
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
        _activeResolutionLabel.value = ""
        publish(cache[_lensFacing.value])
        refreshProbe = true
        _exposureIndex.value = 0
        bindCamera(surfaceProvider, lifecycleOwner)
    }

    /**
     * Stops any active recording, cancels timers, and unbinds CameraX use cases.
     */
    fun release() {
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

    private fun discard(file: File) {
        Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { file.delete() }
    }

    companion object {
        private const val TAG = "CameraManager"
        private const val ASPECT_4_3_UPRIGHT = 3f / 4f
        private const val ASPECT_16_9_UPRIGHT = 9f / 16f
        private val PLAYABLE_ERRORS = setOf(
            VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
            VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE,
            VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
        )

        private fun Size.isWide() = width * 9 == height * 16
    }
}
