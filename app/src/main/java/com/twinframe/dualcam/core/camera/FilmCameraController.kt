package com.twinframe.dualcam.core.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.twinframe.dualcam.core.model.CameraAspectRatio
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.render.AnalogOverlayRenderer
import com.twinframe.dualcam.core.render.DateStampFormat
import com.twinframe.dualcam.core.render.FilmImageProcessor
import com.twinframe.dualcam.core.render.FilmShaderParams
import com.twinframe.dualcam.core.render.toShaderParams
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FlashModeOption(val label: String, val cameraXMode: Int) {
    OFF("Off", ImageCapture.FLASH_MODE_OFF),
    AUTO("Auto", ImageCapture.FLASH_MODE_AUTO),
    ON("On", ImageCapture.FLASH_MODE_ON),
}

enum class TimerOption(val label: String, val seconds: Int) {
    OFF("Off", 0),
    SEC_3("3s", 3),
    SEC_10("10s", 10),
}

/**
 * Shared CameraX controller for RizzCam film/CCD cameras rendered via `FilmGLSurfaceView`
 * and processed at full resolution via [FilmImageProcessor].
 */
class FilmCameraController(
    private val context: Context,
) {
    private val _lensFacing = MutableStateFlow(CameraSelector.LENS_FACING_BACK)
    val lensFacing: StateFlow<Int> = _lensFacing.asStateFlow()

    private val _zoomRatio = MutableStateFlow(1f)
    val zoomRatio: StateFlow<Float> = _zoomRatio.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _exposureRange = MutableStateFlow(0..0)
    val exposureRange: StateFlow<IntRange> = _exposureRange.asStateFlow()

    private val _exposureIndex = MutableStateFlow(0)
    val exposureIndex: StateFlow<Int> = _exposureIndex.asStateFlow()

    private val _exposureStep = MutableStateFlow(0f)
    val exposureStep: StateFlow<Float> = _exposureStep.asStateFlow()

    private val _isExposureSupported = MutableStateFlow(false)
    val isExposureSupported: StateFlow<Boolean> = _isExposureSupported.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private val _flashMode = MutableStateFlow(FlashModeOption.OFF)
    val flashMode: StateFlow<FlashModeOption> = _flashMode.asStateFlow()

    private val _doubleExposureGhost = MutableStateFlow<Bitmap?>(null)
    val doubleExposureGhost: StateFlow<Bitmap?> = _doubleExposureGhost.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0L)
    val recordingDurationSeconds: StateFlow<Long> = _recordingDurationSeconds.asStateFlow()

    private val _hasAudioEnabled = MutableStateFlow(true)
    val hasAudioEnabled: StateFlow<Boolean> = _hasAudioEnabled.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var timerJob: Job? = null
    private var videoModeEnabled: Boolean = false
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var doubleExposureFirstFile: File? = null

    fun bind(
        surfaceTexture: SurfaceTexture,
        lifecycleOwner: LifecycleOwner,
    ) {
        currentSurfaceTexture = surfaceTexture
        boundLifecycleOwner = lifecycleOwner

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.INITIALIZED)) {
                    return@addListener
                }
                val activeTexture = currentSurfaceTexture ?: return@addListener
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    bindUseCases(provider, activeTexture, lifecycleOwner)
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
        surfaceTexture: SurfaceTexture,
        lifecycleOwner: LifecycleOwner,
    ) {
        provider.unbindAll()

        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()

        val mainExecutor = ContextCompat.getMainExecutor(context)
        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .build()
            .apply {
                setSurfaceProvider(mainExecutor) { request ->
                    surfaceTexture.setDefaultBufferSize(
                        request.resolution.width,
                        request.resolution.height,
                    )
                    val surface = Surface(surfaceTexture)
                    request.provideSurface(surface, mainExecutor) {
                        surface.release()
                    }
                }
            }

        val imageResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(100)
            .setFlashMode(resolveHardwareFlashMode(_flashMode.value, _lensFacing.value))
            .setResolutionSelector(imageResolutionSelector)
            .build()

        val cameraSelector = CameraSelector.Builder()
            .requireLensFacing(_lensFacing.value)
            .build()

        try {
            val camera: Camera
            val lensName = if (_lensFacing.value == CameraSelector.LENS_FACING_FRONT) "FRONT" else "BACK"
            val previewRes: String
            if (videoModeEnabled) {
                val qualitySelector = QualitySelector.fromOrderedList(
                    listOf(Quality.QHD, Quality.FHD, Quality.HD),
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD),
                )
                val recorder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)
                    .setAspectRatio(AspectRatio.RATIO_4_3)
                    .setTargetVideoEncodingBitRate(24_000_000)
                    .build()
                val captureVideo = VideoCapture.withOutput(recorder)
                camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    preview,
                    captureVideo,
                )
                videoCapture = captureVideo
                imageCapture = null
                val videoRes = captureVideo.resolutionInfo?.resolution?.let { "${it.width}x${it.height}" } ?: "unknown"
                previewRes = preview.resolutionInfo?.resolution?.let { "${it.width}x${it.height}" } ?: "unknown"
                Log.i(TAG, "Bound $lensName RETRO VIDEO preview=$previewRes video=$videoRes")
            } else {
                camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    preview,
                    capture,
                )
                imageCapture = capture
                videoCapture = null
                val photoRes = capture.resolutionInfo?.resolution?.let { "${it.width}x${it.height}" } ?: "unknown"
                previewRes = preview.resolutionInfo?.resolution?.let { "${it.width}x${it.height}" } ?: "unknown"
                Log.i(TAG, "Bound $lensName GL film preview=$previewRes image=$photoRes")
            }
            activeCamera = camera
            _zoomRatio.value = camera.cameraInfo.zoomState.value?.zoomRatio ?: 1f

            val exp = camera.cameraInfo.exposureState
            val rawRange = exp.exposureCompensationRange
            val supported = exp.isExposureCompensationSupported && rawRange.lower < rawRange.upper
            _isExposureSupported.value = supported
            _exposureRange.value = if (supported) rawRange.lower..rawRange.upper else 0..0
            _exposureStep.value = exp.exposureCompensationStep.toFloat()
            _exposureIndex.value = 0

            _cameraError.value = null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bind GL film camera", e)
            activeCamera = null
            imageCapture = null
            videoCapture = null
            _cameraError.value = e.localizedMessage ?: "Unable to bind camera."
        }
    }

    fun toggleCamera() {
        if (_isCapturing.value || _isRecording.value) return
        val texture = currentSurfaceTexture ?: return
        val lifecycleOwner = boundLifecycleOwner ?: return
        _lensFacing.value = if (_lensFacing.value == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        _exposureIndex.value = 0
        bind(texture, lifecycleOwner)
    }

    fun setVideoModeEnabled(enabled: Boolean) {
        if (videoModeEnabled == enabled) return
        if (_isRecording.value) return
        videoModeEnabled = enabled
        val texture = currentSurfaceTexture ?: return
        val lifecycleOwner = boundLifecycleOwner ?: return
        bind(texture, lifecycleOwner)
    }

    fun setAudioEnabled(enabled: Boolean) {
        _hasAudioEnabled.value = enabled
    }

    @SuppressLint("MissingPermission")
    fun startRecording(onFinalized: (File?) -> Unit) {
        if (_isRecording.value) return
        val capture = videoCapture ?: run {
            onFinalized(null)
            return
        }
        val tempFile = File(context.cacheDir, "rizz_retro_master_${System.currentTimeMillis()}.mp4")
        val outputOptions = FileOutputOptions.Builder(tempFile).build()
        var pending = capture.output.prepareRecording(context, outputOptions)
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (_hasAudioEnabled.value && hasMicPerm) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    _isRecording.value = true
                    _recordingDurationSeconds.value = 0L
                    timerJob?.cancel()
                    timerJob = scope.launch {
                        while (true) {
                            delay(1_000L)
                            _recordingDurationSeconds.value += 1L
                        }
                    }
                }

                is VideoRecordEvent.Finalize -> {
                    timerJob?.cancel()
                    timerJob = null
                    _isRecording.value = false
                    activeRecording = null
                    if (!event.hasError()) {
                        onFinalized(tempFile)
                    } else {
                        Log.e(TAG, "Retro recording error: ${event.error} cause=${event.cause}")
                        if (tempFile.exists()) tempFile.delete()
                        _cameraError.value = "Video recording failed (${event.error})."
                        onFinalized(null)
                    }
                }
            }
        }
    }

    fun stopRecording() {
        activeRecording?.stop()
    }

    fun focusAtPoint(
        viewWidth: Float,
        viewHeight: Float,
        x: Float,
        y: Float,
    ) {
        val camera = activeCamera ?: return
        if (viewWidth <= 0f || viewHeight <= 0f) return
        val factory = SurfaceOrientedMeteringPointFactory(viewWidth, viewHeight)
        val point = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point)
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    fun setZoomRatio(targetRatio: Float) {
        val camera = activeCamera ?: return
        val zoomState = camera.cameraInfo.zoomState.value ?: return
        val clamped = targetRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        camera.cameraControl.setZoomRatio(clamped)
        _zoomRatio.value = clamped
    }

    fun setExposureIndex(index: Int) {
        val camera = activeCamera ?: return
        if (!_isExposureSupported.value) return
        val range = _exposureRange.value
        if (range.first >= range.last) return
        val clamped = index.coerceIn(range.first, range.last)
        camera.cameraControl.setExposureCompensationIndex(clamped)
        _exposureIndex.value = clamped
    }

    fun resetExposure() {
        setExposureIndex(0)
    }

    private fun resolveHardwareFlashMode(option: FlashModeOption, lensFacing: Int): Int {
        return if (lensFacing == CameraSelector.LENS_FACING_FRONT && option == FlashModeOption.ON) {
            ImageCapture.FLASH_MODE_OFF
        } else {
            option.cameraXMode
        }
    }

    fun setFlashMode(mode: FlashModeOption) {
        _flashMode.value = mode
        imageCapture?.flashMode = resolveHardwareFlashMode(mode, _lensFacing.value)
    }

    fun cancelDoubleExposure() {
        doubleExposureFirstFile?.let { file ->
            if (file.exists()) file.delete()
        }
        doubleExposureFirstFile = null
        val oldGhost = _doubleExposureGhost.value
        _doubleExposureGhost.value = null
        if (oldGhost != null && !oldGhost.isRecycled) {
            oldGhost.recycle()
        }
    }

    /**
     * Captures a full-resolution photo, crops to [profile]'s aspect ratio, processes via
     * [FilmImageProcessor] with [paramsOverride], optionally holds Shot 1 for Double Exposure
     * blending, applies analog overlays in order (light leak → date stamp → instant frame),
     * copies core EXIF metadata, and saves at 98% JPEG quality to `Pictures/RizzCam`.
     */
    fun capturePhoto(
        profile: CameraProfile,
        paramsOverride: FilmShaderParams = profile.toShaderParams(),
        doubleExposureEnabled: Boolean = false,
        dateStampEnabled: Boolean = profile.hasDateStamp,
        lightLeakEnabled: Boolean = false,
        saveOriginal: Boolean = false,
        dateStampFormat: DateStampFormat = DateStampFormat.YY_MM_DD,
        onSaved: (uri: Uri?, error: String?, isDoubleExpFirstShot: Boolean) -> Unit,
    ) {
        if (_isCapturing.value) return
        val capture = imageCapture
        if (capture == null) {
            onSaved(null, "Camera is not ready.", false)
            return
        }

        capture.flashMode = resolveHardwareFlashMode(_flashMode.value, _lensFacing.value)
        _isCapturing.value = true
        val timestamp = System.currentTimeMillis()
        val masterFile = File(context.cacheDir, "rizz_master_$timestamp.jpg")
        val mirrorFront = _lensFacing.value == CameraSelector.LENS_FACING_FRONT
        val outputOptions = ImageCapture.OutputFileOptions.Builder(masterFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            processAndSavePhoto(
                                masterFile = masterFile,
                                profile = profile,
                                paramsOverride = paramsOverride,
                                timestamp = timestamp,
                                mirrorFront = mirrorFront,
                                doubleExposureEnabled = doubleExposureEnabled,
                                dateStampEnabled = dateStampEnabled,
                                lightLeakEnabled = lightLeakEnabled,
                                saveOriginal = saveOriginal,
                                dateStampFormat = dateStampFormat,
                            )
                        }
                        _isCapturing.value = false
                        onSaved(result.first, result.second, result.third)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Film photo capture failed", exception)
                    if (masterFile.exists()) {
                        masterFile.delete()
                    }
                    _isCapturing.value = false
                    val msg = exception.localizedMessage ?: "Capture failed."
                    _cameraError.value = msg
                    onSaved(null, msg, false)
                }
            },
        )
    }

    private suspend fun processAndSavePhoto(
        masterFile: File,
        profile: CameraProfile,
        paramsOverride: FilmShaderParams,
        timestamp: Long,
        mirrorFront: Boolean,
        doubleExposureEnabled: Boolean,
        dateStampEnabled: Boolean,
        lightLeakEnabled: Boolean,
        saveOriginal: Boolean,
        dateStampFormat: DateStampFormat,
    ): Triple<Uri?, String?, Boolean> {
        val totalStartNs = System.nanoTime()
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        var cropped: Bitmap? = null
        var working: Bitmap? = null
        var firstShotBitmap: Bitmap? = null
        val tempOutFile = File(context.cacheDir, "rizz_out_$timestamp.jpg")
        val appliedOverlays = mutableListOf<String>()

        return try {
            val decodeOptions = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            decoded = BitmapFactory.decodeFile(masterFile.absolutePath, decodeOptions)
                ?: throw IOException("Failed to decode captured photo.")

            val sourceExif = ExifInterface(masterFile.absolutePath)
            val orientation = sourceExif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )

            upright = applyOrientationAndMirror(decoded, orientation, mirrorFront)
            if (upright !== decoded) {
                decoded.recycle()
                decoded = null
            }

            cropped = cropToProfileAspect(upright, profile.aspectRatio)
            if (cropped !== upright) {
                upright.recycle()
                upright = null
            }

            // Optional: save clean ungraded upright JPEG alongside graded capture
            if (saveOriginal && !(doubleExposureEnabled && doubleExposureFirstFile != null)) {
                val origFile = File(context.cacheDir, "rizz_orig_$timestamp.jpg")
                try {
                    origFile.outputStream().use { out ->
                        if (cropped.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                            copyCoreExif(sourceExif, origFile.absolutePath)
                            publishTempJpegToMediaStore(origFile, "RizzCam_orig_$timestamp.jpg")
                            appliedOverlays += "original_saved"
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to save original JPEG", e)
                } finally {
                    if (origFile.exists()) origFile.delete()
                }
            }

            val seed = (timestamp % 1000L).toFloat() * 0.17f
            // 1. Shader processing
            working = FilmImageProcessor.processBitmap(
                source = cropped,
                params = paramsOverride,
                seed = seed,
            )
            cropped.recycle()
            cropped = null

            // Double Exposure: Shot 1 saves temp file + ghost preview and waits for Shot 2
            val pendingFirst = doubleExposureFirstFile
            if (doubleExposureEnabled && pendingFirst == null) {
                val shot1File = File(context.cacheDir, "rizz_dexp_1_$timestamp.jpg")
                shot1File.outputStream().use { out ->
                    if (!working.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                        throw IOException("Failed to buffer double exposure shot 1.")
                    }
                }
                val ghostScale = 720f / maxOf(working.width, working.height).toFloat()
                val ghostW = (working.width * ghostScale).roundToInt().coerceAtLeast(1)
                val ghostH = (working.height * ghostScale).roundToInt().coerceAtLeast(1)
                val ghost = Bitmap.createScaledBitmap(working, ghostW, ghostH, true)
                doubleExposureFirstFile = shot1File
                _doubleExposureGhost.value = ghost
                working.recycle()
                working = null
                Log.i(TAG, "Double Exposure shot 1 buffered (${ghostW}x$ghostH ghost)")
                return Triple(null, null, true)
            }

            // Double Exposure: Shot 2 blends Shot 1 + Shot 2 via SCREEN
            if (doubleExposureEnabled && pendingFirst != null && pendingFirst.exists()) {
                firstShotBitmap = BitmapFactory.decodeFile(pendingFirst.absolutePath, decodeOptions)
                if (firstShotBitmap != null) {
                    val second = working
                    working = withContext(Dispatchers.Default) {
                        AnalogOverlayRenderer.blendDoubleExposure(firstShotBitmap, second)
                    }
                    firstShotBitmap = null
                    appliedOverlays += "double_exposure"
                }
                cancelDoubleExposure()
            }

            // 2. Light leak (if enabled)
            if (lightLeakEnabled) {
                working = withContext(Dispatchers.Default) {
                    AnalogOverlayRenderer.applyLightLeak(working, timestamp)
                }
                appliedOverlays += "light_leak"
            }

            // 3. Date stamp (if enabled)
            if (dateStampEnabled) {
                working = withContext(Dispatchers.Default) {
                    AnalogOverlayRenderer.applyDateStamp(working, dateStampFormat, timestamp)
                }
                appliedOverlays += "date_stamp"
            }

            // 4. Instant frame (if profile requests classic Polaroid paper border)
            if (profile.frameOverlayAsset == "pola_classic") {
                working = withContext(Dispatchers.Default) {
                    AnalogOverlayRenderer.applyInstantFrame(working)
                }
                appliedOverlays += "pola_classic"
            }

            val outW = working.width
            val outH = working.height

            tempOutFile.outputStream().use { out ->
                if (!working.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                    throw IOException("Failed to encode JPEG.")
                }
            }

            copyCoreExif(sourceExif, tempOutFile.absolutePath)

            val displayName = "RizzCam_${profile.id}_$timestamp.jpg"
            val savedUri = publishTempJpegToMediaStore(tempOutFile, displayName)

            val elapsedMs = (System.nanoTime() - totalStartNs) / 1_000_000.0
            Log.i(
                TAG,
                "Saved $displayName (${outW}x$outH) overlays=$appliedOverlays in ${"%.1f".format(elapsedMs)} ms",
            )
            Triple(savedUri, null, false)
        } catch (e: Exception) {
            Log.e(TAG, "Film photo processing failed", e)
            if (doubleExposureEnabled && doubleExposureFirstFile != null) {
                cancelDoubleExposure()
            }
            Triple(null, e.localizedMessage ?: "Failed to process photo.", false)
        } finally {
            firstShotBitmap?.recycle()
            working?.recycle()
            cropped?.recycle()
            upright?.recycle()
            decoded?.recycle()
            if (tempOutFile.exists()) tempOutFile.delete()
            if (masterFile.exists()) masterFile.delete()
        }
    }

    private fun applyOrientationAndMirror(
        bitmap: Bitmap,
        orientation: Int,
        mirrorHorizontal: Boolean,
    ): Bitmap {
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
        }
        if (mirrorHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        return if (matrix.isIdentity) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }
    }

    private fun cropToProfileAspect(source: Bitmap, aspect: CameraAspectRatio): Bitmap {
        val w = source.width
        val h = source.height
        val isPortrait = h >= w
        val targetRatio = when (aspect) {
            CameraAspectRatio.RATIO_4_3 -> if (isPortrait) 3f / 4f else 4f / 3f
            CameraAspectRatio.RATIO_3_2 -> if (isPortrait) 2f / 3f else 3f / 2f
            CameraAspectRatio.RATIO_1_1 -> 1f
            CameraAspectRatio.RATIO_16_9 -> if (isPortrait) 9f / 16f else 16f / 9f
        }
        val currentRatio = w.toFloat() / h.toFloat()
        if (kotlin.math.abs(currentRatio - targetRatio) < 0.01f) {
            return source
        }
        val cropW: Int
        val cropH: Int
        if (currentRatio > targetRatio) {
            cropH = h
            cropW = (h * targetRatio).roundToInt().coerceIn(1, w)
        } else {
            cropW = w
            cropH = (w / targetRatio).roundToInt().coerceIn(1, h)
        }
        val x = ((w - cropW) / 2).coerceAtLeast(0)
        val y = ((h - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, x, y, cropW, cropH)
    }

    private fun copyCoreExif(source: ExifInterface, destPath: String) {
        try {
            val dest = ExifInterface(destPath)
            EXIF_TAGS_TO_COPY.forEach { tag ->
                val value = source.getAttribute(tag)
                if (value != null) {
                    dest.setAttribute(tag, value)
                }
            }
            dest.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dest.saveAttributes()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to copy EXIF tags", e)
        }
    }

    private fun publishTempJpegToMediaStore(sourceFile: File, displayName: String): Uri {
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
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(itemUri, publish, null, null)
            }
            return itemUri
        } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
        }
    }

    fun release() {
        timerJob?.cancel()
        timerJob = null
        activeRecording?.stop()
        activeRecording = null
        cancelDoubleExposure()
        activeCamera = null
        imageCapture = null
        videoCapture = null
        currentSurfaceTexture = null
        boundLifecycleOwner = null
        cameraProvider?.unbindAll()
        cameraProvider = null
        scope.cancel()
    }

    companion object {
        private const val TAG = "FilmCameraController"
        private val EXIF_TAGS_TO_COPY = listOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_F_NUMBER,
            "PhotographicSensitivity",
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME,
        )
    }
}
