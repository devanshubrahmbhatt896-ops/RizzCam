package com.twinframe.dualcam.modules.twinframe.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Represents the lifecycle of the sequential 16:9 and 9:16 dual-export pipeline.
 */
sealed class ExportState {
    object Idle : ExportState()

    data class Exporting(
        val currentLabel: String,
        val progressPercent: Int,
        val stepIndex: Int,
        val totalSteps: Int = 2,
    ) : ExportState()

    data class Success(
        val landscapeUri: Uri,
        val portraitUri: Uri,
    ) : ExportState()

    data class Error(
        val message: String,
        val masterFile: File,
    ) : ExportState()
}

/**
 * Crops a single 4:3 master MP4 sequentially into 16:9 landscape and 9:16 portrait MP4s
 * using hardware-accelerated AndroidX Media3 Transformer, then saves both to MediaStore.
 */
@OptIn(UnstableApi::class)
class DualVideoExporter(
    private val context: Context,
) {
    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var exportJob: Job? = null

    /**
     * Sequentially exports [masterFile] to 16:9 landscape and 9:16 portrait MP4s and saves them
     * to `Movies/RizzCam`.
     */
    fun exportBoth(masterFile: File) {
        exportJob?.cancel()
        val timestamp = System.currentTimeMillis()
        val landscapeName = "RizzCam_16x9_$timestamp.mp4"
        val portraitName = "RizzCam_9x16_$timestamp.mp4"
        _exportState.value = ExportState.Exporting(LABEL_LANDSCAPE, 0, 1)

        exportJob = scope.launch {
            val tempLandscape = File(masterFile.parentFile, landscapeName)
            val tempPortrait = File(masterFile.parentFile, portraitName)
            var keepForRetry = false
            try {
                val (displayWidth, displayHeight) = withContext(Dispatchers.IO) {
                    if (!masterFile.exists() || masterFile.length() == 0L) {
                        throw IOException("Master video file is missing or empty.")
                    }
                    logVideoFileMetadata("Master 4:3", masterFile)
                    readOrientedDimensions(masterFile)
                }

                val landscapePlan = computeCropPlan(
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                    targetRatio = RATIO_16_9,
                )
                val portraitPlan = computeCropPlan(
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                    targetRatio = RATIO_9_16,
                )

                // Step 1: 16:9 Landscape (0..50%)
                _exportState.value = ExportState.Exporting(
                    currentLabel = LABEL_LANDSCAPE,
                    progressPercent = 0,
                    stepIndex = 1,
                )
                runSingleTransform(
                    label = "16:9",
                    masterFile = masterFile,
                    outputFile = tempLandscape,
                    cropPlan = landscapePlan,
                    onProgress = { stepProgress ->
                        val mapped = (stepProgress * 0.5f).toInt().coerceIn(0, 50)
                        _exportState.value = ExportState.Exporting(
                            currentLabel = LABEL_LANDSCAPE,
                            progressPercent = mapped,
                            stepIndex = 1,
                        )
                    },
                )

                // Step 2: 9:16 Portrait (50..100%)
                _exportState.value = ExportState.Exporting(
                    currentLabel = LABEL_PORTRAIT,
                    progressPercent = 50,
                    stepIndex = 2,
                )
                runSingleTransform(
                    label = "9:16",
                    masterFile = masterFile,
                    outputFile = tempPortrait,
                    cropPlan = portraitPlan,
                    onProgress = { stepProgress ->
                        val mapped = (50 + stepProgress * 0.5f).toInt().coerceIn(50, 100)
                        _exportState.value = ExportState.Exporting(
                            currentLabel = LABEL_PORTRAIT,
                            progressPercent = mapped,
                            stepIndex = 2,
                        )
                    },
                )

                withContext(Dispatchers.IO) {
                    logVideoFileMetadata("Exported 16:9", tempLandscape)
                    logVideoFileMetadata("Exported 9:16", tempPortrait)
                }

                // Save both outputs to MediaStore
                val (landscapeUri, portraitUri) = withContext(Dispatchers.IO) {
                    val uri16x9 = saveVideoToMediaStore(tempLandscape, landscapeName)
                    try {
                        uri16x9 to saveVideoToMediaStore(tempPortrait, portraitName)
                    } catch (e: Exception) {
                        context.contentResolver.delete(uri16x9, null, null)
                        throw e
                    }
                }
                Log.i(TAG, "Published both outputs to Movies/RizzCam")
                _exportState.value = ExportState.Success(
                    landscapeUri = landscapeUri,
                    portraitUri = portraitUri,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                keepForRetry = true
                _exportState.value = ExportState.Error(
                    message = e.localizedMessage ?: "Export failed.",
                    masterFile = masterFile,
                )
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    deleteQuietly(tempLandscape)
                    deleteQuietly(tempPortrait)
                    if (!keepForRetry) deleteQuietly(masterFile)
                }
            }
        }
    }

    /**
     * Retries exporting the preserved [masterFile].
     */
    fun retryExport(masterFile: File) {
        exportBoth(masterFile)
    }

    /**
     * Resets the export state back to [ExportState.Idle].
     */
    fun resetToIdle() {
        (_exportState.value as? ExportState.Error)?.let { error ->
            scope.launch(Dispatchers.IO) { deleteQuietly(error.masterFile) }
        }
        _exportState.value = ExportState.Idle
    }

    /**
     * Cancels any active Media3 Transformer job, stops polling, and cleans up temp export files.
     */
    fun cancel() {
        exportJob?.cancel()
        exportJob = null
        resetToIdle()
    }

    private fun selectOutputMimeType(outputWidth: Int, outputHeight: Int): String {
        return try {
            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            val supported = codecInfos.any { info ->
                info.isEncoder && (if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                    else !info.name.startsWith("OMX.google.")) &&
                    MimeTypes.VIDEO_H265 in info.supportedTypes &&
                    info.getCapabilitiesForType(MimeTypes.VIDEO_H265).videoCapabilities
                        ?.isSizeSupported(outputWidth, outputHeight) == true
            }
            if (supported) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
        } catch (e: Exception) {
            Log.w(TAG, "HEVC capability probe failed; defaulting to H.264", e)
            MimeTypes.VIDEO_H264
        }
    }

    private suspend fun runSingleTransform(
        label: String,
        masterFile: File,
        outputFile: File,
        cropPlan: CropPlan,
        onProgress: (Int) -> Unit,
    ) {
        withContext(Dispatchers.IO) { deleteQuietly(outputFile) }

        val editedMediaItem = EditedMediaItem.Builder(
            MediaItem.fromUri(Uri.fromFile(masterFile)),
        )
            // Leave AAC untouched so Transformer can transmux the original samples and timestamps.
            .setEffects(Effects(emptyList(), listOf(cropPlan.cropEffect)))
            .build()

        val targetBitrate = when {
            maxOf(cropPlan.outputWidth, cropPlan.outputHeight) >= 2160 -> 50_000_000
            maxOf(cropPlan.outputWidth, cropPlan.outputHeight) >= 1440 -> 30_000_000
            else -> 18_000_000
        }
        val preferredMime = withContext(Dispatchers.IO) {
            selectOutputMimeType(cropPlan.outputWidth, cropPlan.outputHeight)
        }
        Log.i(
            TAG,
            "Starting $label export: mime=$preferredMime, input=${cropPlan.inputWidth}x${cropPlan.inputHeight}, " +
                "crop=[L=${cropPlan.left}, R=${cropPlan.right}, B=${cropPlan.bottom}, T=${cropPlan.top}], " +
                "expectedOutput=${cropPlan.outputWidth}x${cropPlan.outputHeight}, targetBitrate=$targetBitrate",
        )

        val mimeAttempts = if (preferredMime == MimeTypes.VIDEO_H265) {
            listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_H264)
        } else {
            listOf(MimeTypes.VIDEO_H264)
        }

        var lastError: ExportException? = null
        for (mime in mimeAttempts) {
            try {
                executeTransformerPass(
                    label = label,
                    editedMediaItem = editedMediaItem,
                    outputFile = outputFile,
                    videoMimeType = mime,
                    targetBitrate = targetBitrate,
                    bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
                    onProgress = onProgress,
                )
                return
            } catch (e: ExportException) {
                Log.w(TAG, "$label $mime CBR export failed (${e.errorCodeName}); retrying with VBR", e)
                withContext(Dispatchers.IO) { deleteQuietly(outputFile) }
                try {
                    executeTransformerPass(
                        label = label,
                        editedMediaItem = editedMediaItem,
                        outputFile = outputFile,
                        videoMimeType = mime,
                        targetBitrate = targetBitrate,
                        bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
                        onProgress = onProgress,
                    )
                    return
                } catch (vbrError: ExportException) {
                    lastError = vbrError
                    Log.w(TAG, "$label $mime VBR export failed (${vbrError.errorCodeName})", vbrError)
                    withContext(Dispatchers.IO) { deleteQuietly(outputFile) }
                }
            }
        }
        throw lastError ?: IOException("Export failed for $label.")
    }

    private suspend fun executeTransformerPass(
        label: String,
        editedMediaItem: EditedMediaItem,
        outputFile: File,
        videoMimeType: String,
        targetBitrate: Int,
        bitrateMode: Int,
        onProgress: (Int) -> Unit,
    ): Unit = coroutineScope {
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(targetBitrate)
                    .setBitrateMode(bitrateMode)
                    .build(),
            )
            .build()

        var transformerRef: Transformer? = null
        val pollJob = launch(Dispatchers.Main.immediate) {
            val progressHolder = ProgressHolder()
            while (isActive) {
                val t = transformerRef
                if (t != null && t.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progressHolder.progress.coerceIn(0, 100))
                }
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }

        try {
            suspendCancellableCoroutine { continuation ->
                val transformer = Transformer.Builder(context)
                    .setLooper(Looper.getMainLooper())
                    .setVideoMimeType(videoMimeType)
                    .setEncoderFactory(encoderFactory)
                    .addListener(
                        object : Transformer.Listener {
                            override fun onCompleted(
                                composition: Composition,
                                exportResult: ExportResult,
                            ) {
                                Log.i(
                                    TAG,
                                    "Completed $label export: actualOutput=${exportResult.width}x${exportResult.height}, " +
                                        "avgBitrate=${exportResult.averageVideoBitrate}, " +
                                        "encoder=${exportResult.videoEncoderName}, mime=${exportResult.videoMimeType}",
                                )
                                if (continuation.isActive) {
                                    continuation.resume(Unit)
                                }
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException,
                            ) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(exportException)
                                }
                            }
                        },
                    )
                    .build()

                transformerRef = transformer

                continuation.invokeOnCancellation {
                    transformer.cancel()
                }

                transformer.start(editedMediaItem, outputFile.absolutePath)
            }
        } finally {
            pollJob.cancel()
        }
    }

    private data class CropPlan(
        val inputWidth: Int,
        val inputHeight: Int,
        val left: Float,
        val right: Float,
        val bottom: Float,
        val top: Float,
        val cropEffect: Crop,
        val outputWidth: Int,
        val outputHeight: Int,
    )

    private fun computeCropPlan(
        displayWidth: Int,
        displayHeight: Int,
        targetRatio: Float,
    ): CropPlan {
        val inputRatio = displayWidth.toFloat() / displayHeight.toFloat()
        return if (inputRatio < targetRatio) {
            val outW = roundDownEven(displayWidth)
            val outH = roundDownEven((displayWidth / targetRatio).toInt())
            val scaleX = (outW.toFloat() / displayWidth.toFloat()).coerceIn(0.01f, 1f)
            val scaleY = (outH.toFloat() / displayHeight.toFloat()).coerceIn(0.01f, 1f)
            CropPlan(
                inputWidth = displayWidth,
                inputHeight = displayHeight,
                left = -scaleX,
                right = scaleX,
                bottom = -scaleY,
                top = scaleY,
                cropEffect = Crop(-scaleX, scaleX, -scaleY, scaleY),
                outputWidth = outW,
                outputHeight = outH,
            )
        } else {
            val outW = roundDownEven((displayHeight * targetRatio).toInt())
            val outH = roundDownEven(displayHeight)
            val scaleX = (outW.toFloat() / displayWidth.toFloat()).coerceIn(0.01f, 1f)
            val scaleY = (outH.toFloat() / displayHeight.toFloat()).coerceIn(0.01f, 1f)
            CropPlan(
                inputWidth = displayWidth,
                inputHeight = displayHeight,
                left = -scaleX,
                right = scaleX,
                bottom = -scaleY,
                top = scaleY,
                cropEffect = Crop(-scaleX, scaleX, -scaleY, scaleY),
                outputWidth = outW,
                outputHeight = outH,
            )
        }
    }

    private fun roundDownEven(value: Int): Int = (value and 1.inv()).coerceAtLeast(2)

    private fun readOrientedDimensions(file: File): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?: throw IOException("Unable to read video width.")
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?: throw IOException("Unable to read video height.")
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull()
                ?: 0

            if (rotation == 90 || rotation == 270) {
                height to width
            } else {
                width to height
            }
        } finally {
            retriever.release()
        }
    }

    private fun logVideoFileMetadata(label: String, file: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                for (index in 0 until extractor.trackCount) {
                    val track = extractor.getTrackFormat(index)
                    Log.i(TAG, "$label track=${track.getString("mime")} sampleRate=${if (track.containsKey("sample-rate")) track.getInteger("sample-rate") else 0} " +
                        "bitrate=${if (track.containsKey("bitrate")) track.getInteger("bitrate") else 0} durationUs=${if (track.containsKey("durationUs")) track.getLong("durationUs") else 0}")
                }
            } finally {
                extractor.release()
            }
            val mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            Log.i(
                TAG,
                "$label metadata: durationMs=$duration mimeType=$mimeType, resolution=${width}x${height}, rotation=$rotation, " +
                    "bitrate=${bitrate}bps, sizeBytes=${file.length()}",
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read metadata for $label", e)
        } finally {
            retriever.release()
        }
    }

    private fun saveVideoToMediaStore(
        sourceFile: File,
        displayName: String,
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RizzCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val itemUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore entry for $displayName.")

        try {
            val outStream = resolver.openOutputStream(itemUri)
                ?: throw IOException("Failed to open MediaStore output stream for $displayName.")

            outStream.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publishValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(itemUri, publishValues, null, null)
            }
            return itemUri
        } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
        }
    }

    private fun deleteQuietly(file: File) {
        if (file.exists()) {
            file.delete()
        }
    }

    companion object {
        private const val TAG = "DualVideoExporter"
        private const val RATIO_16_9 = 16f / 9f
        private const val RATIO_9_16 = 9f / 16f
        private const val PROGRESS_POLL_INTERVAL_MS = 150L
        private const val LABEL_LANDSCAPE = "Exporting 16:9 Landscape..."
        private const val LABEL_PORTRAIT = "Exporting 9:16 Portrait..."
    }
}
