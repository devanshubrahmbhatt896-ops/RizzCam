package com.twinframe.dualcam.core.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.twinframe.dualcam.core.model.CameraProfile
import com.twinframe.dualcam.core.render.FilmShaderParams
import com.twinframe.dualcam.core.render.RetroVideoGlEffect
import com.twinframe.dualcam.core.render.toShaderParams
import java.io.File
import java.io.IOException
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class RetroExportState {
    data object Idle : RetroExportState()
    data class Rendering(val label: String, val progressPercent: Int) : RetroExportState()
    data class Success(val uri: Uri, val displayName: String) : RetroExportState()
    data class Error(val message: String) : RetroExportState()
}

/**
 * Exports a recorded 4:3 master MP4 through [RetroVideoGlEffect] using Media3 Transformer
 * with hardware HEVC (`video/hevc`) when supported, falling back cleanly to H.264 (`video/avc`).
 */
@OptIn(UnstableApi::class)
class RetroVideoExporter(
    private val context: Context,
) {
    private val _exportState = MutableStateFlow<RetroExportState>(RetroExportState.Idle)
    val exportState: StateFlow<RetroExportState> = _exportState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeTransformer: Transformer? = null
    private var activeJob: Job? = null

    fun export(
        masterFile: File,
        profile: CameraProfile,
        params: FilmShaderParams = profile.toShaderParams(),
    ) {
        if (activeJob?.isActive == true) {
            Log.w(TAG, "Export already in progress; ignoring duplicate request")
            return
        }

        val timestamp = System.currentTimeMillis()
        val displayName = "RizzCam_${profile.id}_$timestamp.mp4"
        val tempOutputFile = File(context.cacheDir, "rizz_retro_$timestamp.mp4")
        val label = "Rendering ${profile.shortLabel}..."

        _exportState.value = RetroExportState.Rendering(label = label, progressPercent = 0)

        activeJob = scope.launch {
            try {
                val dims = withContext(Dispatchers.IO) { readVideoDimensions(masterFile) }
                val width = dims.first
                val height = dims.second
                val maxDim = maxOf(width, height)
                val targetBitrate = when {
                    maxDim >= 2160 -> 45_000_000
                    maxDim >= 1440 -> 24_000_000
                    else -> 16_000_000
                }
                val chosenMime = if (supportsHardwareEncoder(MimeTypes.VIDEO_H265, width, height)) {
                    MimeTypes.VIDEO_H265
                } else {
                    MimeTypes.VIDEO_H264
                }

                Log.i(
                    TAG,
                    "Starting export $displayName input=${width}x$height mime=$chosenMime bitrate=$targetBitrate",
                )

                val runResult = runTransformer(
                    masterFile = masterFile,
                    outputFile = tempOutputFile,
                    profile = profile,
                    params = params,
                    videoMimeType = chosenMime,
                    targetBitrate = targetBitrate,
                    label = label,
                )

                if (!runResult && chosenMime == MimeTypes.VIDEO_H265) {
                    Log.w(TAG, "HEVC export failed; retrying with H.264 fallback")
                    if (tempOutputFile.exists()) tempOutputFile.delete()
                    val fallbackOk = runTransformer(
                        masterFile = masterFile,
                        outputFile = tempOutputFile,
                        profile = profile,
                        params = params,
                        videoMimeType = MimeTypes.VIDEO_H264,
                        targetBitrate = targetBitrate,
                        label = label,
                    )
                    if (!fallbackOk) {
                        throw IOException("Retro video export failed on both HEVC and H.264.")
                    }
                } else if (!runResult) {
                    throw IOException("Retro video export failed.")
                }

                val savedUri = withContext(Dispatchers.IO) {
                    logOutputSpecs(tempOutputFile, chosenMime)
                    publishVideoToMediaStore(tempOutputFile, displayName)
                }

                _exportState.value = RetroExportState.Success(uri = savedUri, displayName = displayName)
            } catch (e: Exception) {
                Log.e(TAG, "Retro video export error", e)
                _exportState.value = RetroExportState.Error(
                    e.localizedMessage ?: "Failed to render retro video.",
                )
            } finally {
                activeTransformer = null
                if (tempOutputFile.exists()) tempOutputFile.delete()
                if (masterFile.exists()) masterFile.delete()
            }
        }
    }

    private suspend fun runTransformer(
        masterFile: File,
        outputFile: File,
        profile: CameraProfile,
        params: FilmShaderParams,
        videoMimeType: String,
        targetBitrate: Int,
        label: String,
    ): Boolean {
        val effect = RetroVideoGlEffect.forProfileId(profile.id, params)
        val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(masterFile)))
            .setEffects(Effects(emptyList(), listOf(effect)))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(targetBitrate)
                    .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    .build(),
            )
            .build()

        return try {
            suspendCancellableCoroutine { continuation ->
                var progressJob: Job? = null
                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        progressJob?.cancel()
                        _exportState.value = RetroExportState.Rendering(label = label, progressPercent = 100)
                        if (continuation.isActive) {
                            continuation.resume(true)
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        progressJob?.cancel()
                        Log.e(TAG, "Transformer error ($videoMimeType): ${exportException.message}", exportException)
                        if (continuation.isActive) {
                            continuation.resumeWithException(exportException)
                        }
                    }
                }

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(videoMimeType)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .addListener(listener)
                    .build()

                activeTransformer = transformer
                transformer.start(editedMediaItem, outputFile.absolutePath)

                val holder = ProgressHolder()
                progressJob = scope.launch {
                    while (true) {
                        val state = transformer.getProgress(holder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            val pct = holder.progress.coerceIn(0, 99)
                            _exportState.value = RetroExportState.Rendering(label = label, progressPercent = pct)
                        }
                        delay(150L)
                    }
                }

                continuation.invokeOnCancellation {
                    progressJob.cancel()
                    transformer.cancel()
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun readVideoDimensions(file: File): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1440
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) h to w else w to h
        } finally {
            retriever.release()
        }
    }

    private fun supportsHardwareEncoder(mimeType: String, width: Int, height: Int): Boolean {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !info.isHardwareAccelerated) continue
            if (info.supportedTypes.none { it.equals(mimeType, ignoreCase = true) }) continue
            val caps = runCatching { info.getCapabilitiesForType(mimeType).videoCapabilities }.getOrNull() ?: continue
            if (caps.isSizeSupported(width, height) || caps.isSizeSupported(height, width)) {
                return true
            }
        }
        return false
    }

    private fun logOutputSpecs(file: File, mimeType: String) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            Log.i(
                TAG,
                "Output specs: mime=$mimeType res=${w}x$h durationMs=$durMs bitrate=$bitrate sizeBytes=${file.length()}",
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect output specs", e)
        } finally {
            retriever.release()
        }
    }

    private fun publishVideoToMediaStore(sourceFile: File, displayName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RizzCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore entry for $displayName.")

        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IOException("Failed to open output stream for $displayName.")
            out.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publish, null, null)
            }
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun resetToIdle() {
        _exportState.value = RetroExportState.Idle
    }

    fun cancel() {
        activeTransformer?.cancel()
        activeTransformer = null
        activeJob?.cancel()
        activeJob = null
        _exportState.value = RetroExportState.Idle
        scope.cancel()
    }

    companion object {
        private const val TAG = "RetroVideoExporter"
    }
}
