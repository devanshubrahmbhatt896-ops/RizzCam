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
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.twinframe.dualcam.core.reframe.CropCenter
import com.twinframe.dualcam.core.reframe.CropSize
import com.twinframe.dualcam.core.reframe.FrameFormat
import com.twinframe.dualcam.core.reframe.FrameGeometry
import com.twinframe.dualcam.core.reframe.ReframePath
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.pow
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

/** One video to cut out of the master: its shape, its size, and where the crop was over time. */
data class FrameExport(
    val format: FrameFormat,
    val size: CropSize,
    val path: ReframePath = ReframePath.fixed(CropCenter.Middle),
)

data class ExportRequest(val masterFile: File, val frames: List<FrameExport>)

data class ExportedVideo(val format: FrameFormat, val uri: Uri)

/**
 * Represents the lifecycle of the sequential export pipeline.
 */
sealed class ExportState {
    object Idle : ExportState()

    data class Exporting(
        val currentLabel: String,
        val progressPercent: Int,
        val stepIndex: Int,
        val totalSteps: Int,
    ) : ExportState()

    data class Success(val videos: List<ExportedVideo>) : ExportState()

    data class Error(
        val message: String,
        val request: ExportRequest,
    ) : ExportState()
}

/**
 * Cuts each requested frame out of a single master MP4 with hardware-accelerated AndroidX Media3
 * Transformer, one after the other, then saves them to MediaStore.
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
     * Exports every frame in [request] and saves them to `Movies/RizzCam`. Either all of them are
     * saved or, if one fails, none.
     */
    fun export(request: ExportRequest) {
        require(request.frames.isNotEmpty()) { "Nothing to export." }
        exportJob?.cancel()
        val masterFile = request.masterFile
        val timestamp = System.currentTimeMillis()
        val steps = request.frames.map { it to "RizzCam_${it.format.fileTag}_$timestamp.mp4" }

        fun report(step: Int, stepProgress: Int) {
            _exportState.value = ExportState.Exporting(
                currentLabel = "Exporting ${steps[step].first.format.title}...",
                progressPercent = ((step * 100 + stepProgress.coerceIn(0, 100)) / steps.size),
                stepIndex = step + 1,
                totalSteps = steps.size,
            )
        }
        report(0, 0)

        exportJob = scope.launch {
            val temporary = steps.map { (_, name) -> File(masterFile.parentFile, name) }
            var keepForRetry = false
            try {
                val master = withContext(Dispatchers.IO) {
                    if (!masterFile.exists() || masterFile.length() == 0L) {
                        throw IOException("Master video file is missing or empty.")
                    }
                    logVideoFileMetadata("Master", masterFile)
                    readMasterInfo(masterFile)
                }

                steps.forEachIndexed { index, (frame, _) ->
                    report(index, 0)
                    runSingleTransform(
                        label = frame.format.label,
                        masterFile = masterFile,
                        outputFile = temporary[index],
                        master = master,
                        frame = frame,
                        onProgress = { report(index, it) },
                    )
                    withContext(Dispatchers.IO) { logVideoFileMetadata("Exported ${frame.format.label}", temporary[index]) }
                }

                val videos = withContext(Dispatchers.IO) {
                    val saved = mutableListOf<ExportedVideo>()
                    try {
                        steps.forEachIndexed { index, (frame, name) ->
                            saved += ExportedVideo(frame.format, saveVideoToMediaStore(temporary[index], name))
                        }
                        saved
                    } catch (e: Exception) {
                        saved.forEach { context.contentResolver.delete(it.uri, null, null) }
                        throw e
                    }
                }
                Log.i(TAG, "Published ${videos.size} video(s) to Movies/RizzCam")
                _exportState.value = ExportState.Success(videos)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                keepForRetry = true
                _exportState.value = ExportState.Error(
                    message = e.localizedMessage ?: "Export failed.",
                    request = request,
                )
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    temporary.forEach(::deleteQuietly)
                    if (!keepForRetry) deleteQuietly(masterFile)
                }
            }
        }
    }

    /**
     * Resets the export state back to [ExportState.Idle].
     */
    fun resetToIdle() {
        (_exportState.value as? ExportState.Error)?.let { error ->
            scope.launch(Dispatchers.IO) { deleteQuietly(error.request.masterFile) }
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
        master: MasterInfo,
        frame: FrameExport,
        onProgress: (Int) -> Unit,
    ) {
        withContext(Dispatchers.IO) { deleteQuietly(outputFile) }

        val editedMediaItem = EditedMediaItem.Builder(
            MediaItem.fromUri(Uri.fromFile(masterFile)),
        )
            // Leave AAC untouched so Transformer can transmux the original samples and timestamps.
            .setEffects(Effects(emptyList(), listOf(ReframeEffect(frame.size, frame.path))))
            .build()

        val (outputWidth, outputHeight) = FrameGeometry.outputPixels(master.width, master.height, frame.size)
        val bitrateAt30 = when {
            maxOf(outputWidth, outputHeight) >= 3840 -> 70_000_000
            maxOf(outputWidth, outputHeight) >= 2160 -> 50_000_000
            maxOf(outputWidth, outputHeight) >= 1440 -> 30_000_000
            else -> 18_000_000
        }
        val targetBitrate = (bitrateAt30 * (master.frameRate / 30.0).coerceIn(1.0, 8.0).pow(0.6)).toInt()
        val preferredMime = withContext(Dispatchers.IO) {
            selectOutputMimeType(outputWidth, outputHeight)
        }
        Log.i(
            TAG,
            "Starting $label export: mime=$preferredMime, input=${master.width}x${master.height}@${master.frameRate}, " +
                "moving=${!frame.path.isStationary}, expectedOutput=${outputWidth}x$outputHeight, targetBitrate=$targetBitrate",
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

    /** Upright dimensions and average frame rate of the recorded master. */
    private class MasterInfo(val width: Int, val height: Int, val frameRate: Double)

    private fun readMasterInfo(file: File): MasterInfo {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            fun number(key: Int) = retriever.extractMetadata(key)?.toIntOrNull()
            val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?: throw IOException("Unable to read video width.")
            val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?: throw IOException("Unable to read video height.")
            val rotation = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0
            val durationMs = number(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: 0
            val frames = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) ?: 0
            } else {
                0
            }
            val frameRate = if (frames > 0 && durationMs > 0) frames * 1000.0 / durationMs else 30.0
            if (rotation == 90 || rotation == 270) {
                MasterInfo(height, width, frameRate)
            } else {
                MasterInfo(width, height, frameRate)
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
        private const val PROGRESS_POLL_INTERVAL_MS = 150L
    }
}
