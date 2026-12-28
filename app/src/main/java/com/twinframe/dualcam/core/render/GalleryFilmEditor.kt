package com.twinframe.dualcam.core.render

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.twinframe.dualcam.core.model.CameraAspectRatio
import com.twinframe.dualcam.core.model.CameraProfile
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Non-destructive Gallery Import editor reusing [FilmImageProcessor] and [AnalogOverlayRenderer].
 */
object GalleryFilmEditor {
    private const val TAG = "GalleryFilmEditor"
    private const val PREVIEW_MAX_EDGE = 1080
    private const val EXPORT_MAX_EDGE = 4096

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

    /**
     * Renders a fast preview bitmap capped around [PREVIEW_MAX_EDGE] px on the long edge.
     * Pass the same [timestampMs] to [exportToMediaStore] so the saved copy matches the preview.
     */
    suspend fun renderPreview(
        context: Context,
        uri: Uri,
        profile: CameraProfile,
        params: FilmShaderParams,
        cropToProfile: Boolean,
        dateStampEnabled: Boolean,
        lightLeakEnabled: Boolean,
        timestampMs: Long,
        dateStampFormat: DateStampFormat = DateStampFormat.YY_MM_DD,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        var cropped: Bitmap? = null
        var working: Bitmap? = null

        try {
            val orientation = readExifOrientation(context, uri)
            decoded = decodeSampledBitmap(context, uri, PREVIEW_MAX_EDGE)
                ?: return@withContext null

            upright = applyExifOrientation(decoded, orientation)
            if (upright !== decoded) {
                decoded.recycle()
                decoded = null
            }

            val scaled = scaleDownIfNeeded(upright, PREVIEW_MAX_EDGE)
            if (scaled !== upright) {
                upright.recycle()
                upright = scaled
            }

            cropped = if (cropToProfile) {
                cropToProfileAspect(upright, profile.aspectRatio)
            } else {
                upright
            }
            if (cropped !== upright) {
                upright.recycle()
                upright = null
            }

            working = applyFilmPipeline(
                source = cropped,
                profile = profile,
                params = params,
                dateStampEnabled = dateStampEnabled,
                lightLeakEnabled = lightLeakEnabled,
                dateStampFormat = dateStampFormat,
                timestampMs = timestampMs,
            )
            cropped = null

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            Log.i(
                TAG,
                "Preview ${profile.id} (${working.width}x${working.height}) in ${"%.1f".format(elapsedMs)} ms",
            )
            val result = working
            working = null
            result
        } catch (e: Exception) {
            Log.e(TAG, "Failed to render import preview", e)
            null
        } finally {
            working?.recycle()
            cropped?.recycle()
            upright?.recycle()
            decoded?.recycle()
        }
    }

    /**
     * Exports a non-destructive full-resolution JPEG copy to `Pictures/RizzCam` at 98% quality.
     * [timestampMs] is drawn as the date stamp and seeds the light leak and grain.
     */
    suspend fun exportToMediaStore(
        context: Context,
        uri: Uri,
        profile: CameraProfile,
        params: FilmShaderParams,
        cropToProfile: Boolean,
        dateStampEnabled: Boolean,
        lightLeakEnabled: Boolean,
        timestampMs: Long,
        dateStampFormat: DateStampFormat = DateStampFormat.YY_MM_DD,
    ): Pair<Uri?, String?> = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val timestamp = System.currentTimeMillis()
        val tempOutFile = File(context.cacheDir, "rizz_import_$timestamp.jpg")
        var decoded: Bitmap? = null
        var upright: Bitmap? = null
        var cropped: Bitmap? = null
        var working: Bitmap? = null

        try {
            val sourceExifMap = readExifTags(context, uri)
            val orientation = sourceExifMap[ExifInterface.TAG_ORIENTATION]?.toIntOrNull()
                ?: ExifInterface.ORIENTATION_NORMAL

            decoded = decodeSampledBitmap(context, uri, EXPORT_MAX_EDGE)
                ?: throw IOException("Unable to decode selected image.")

            upright = applyExifOrientation(decoded, orientation)
            if (upright !== decoded) {
                decoded.recycle()
                decoded = null
            }

            val bounded = scaleDownIfNeeded(upright, EXPORT_MAX_EDGE)
            if (bounded !== upright) {
                upright.recycle()
                upright = bounded
            }

            cropped = if (cropToProfile) {
                cropToProfileAspect(upright, profile.aspectRatio)
            } else {
                upright
            }
            if (cropped !== upright) {
                upright.recycle()
                upright = null
            }

            working = applyFilmPipeline(
                source = cropped,
                profile = profile,
                params = params,
                dateStampEnabled = dateStampEnabled,
                lightLeakEnabled = lightLeakEnabled,
                dateStampFormat = dateStampFormat,
                timestampMs = timestampMs,
            )
            cropped = null

            val outW = working.width
            val outH = working.height
            tempOutFile.outputStream().use { out ->
                if (!working.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                    throw IOException("JPEG compression failed.")
                }
            }

            writeExifTags(tempOutFile.absolutePath, sourceExifMap)

            val displayName = "RizzCam_import_${profile.id}_$timestamp.jpg"
            val savedUri = publishToMediaStore(context, tempOutFile, displayName)

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            Log.i(
                TAG,
                "Exported $displayName (${outW}x$outH) in ${"%.1f".format(elapsedMs)} ms",
            )
            savedUri to null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export imported photo", e)
            null to (e.localizedMessage ?: "Failed to save edited photo.")
        } finally {
            working?.recycle()
            cropped?.recycle()
            upright?.recycle()
            decoded?.recycle()
            if (tempOutFile.exists()) {
                tempOutFile.delete()
            }
        }
    }

    private suspend fun applyFilmPipeline(
        source: Bitmap,
        profile: CameraProfile,
        params: FilmShaderParams,
        dateStampEnabled: Boolean,
        lightLeakEnabled: Boolean,
        dateStampFormat: DateStampFormat,
        timestampMs: Long,
    ): Bitmap {
        var working = FilmImageProcessor.processBitmap(
            source = source,
            params = params,
            seed = (timestampMs % 1000L).toFloat() * 0.17f,
        )
        if (!source.isRecycled && source !== working) {
            source.recycle()
        }

        if (lightLeakEnabled) {
            working = withContext(Dispatchers.Default) {
                AnalogOverlayRenderer.applyLightLeak(working, timestampMs)
            }
        }
        if (dateStampEnabled) {
            working = withContext(Dispatchers.Default) {
                AnalogOverlayRenderer.applyDateStamp(working, dateStampFormat, timestampMs)
            }
        }
        if (profile.frameOverlayAsset == "pola_classic") {
            working = withContext(Dispatchers.Default) {
                AnalogOverlayRenderer.applyInstantFrame(working)
            }
        }
        return working
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun readExifTags(context: Context, uri: Uri): Map<String, String> {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                buildMap {
                    val orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)
                    if (orientation != null) put(ExifInterface.TAG_ORIENTATION, orientation)
                    EXIF_TAGS_TO_COPY.forEach { tag ->
                        val v = exif.getAttribute(tag)
                        if (v != null) put(tag, v)
                    }
                }
            } ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun writeExifTags(destPath: String, tags: Map<String, String>) {
        try {
            val dest = ExifInterface(destPath)
            EXIF_TAGS_TO_COPY.forEach { tag ->
                tags[tag]?.let { dest.setAttribute(tag, it) }
            }
            dest.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dest.saveAttributes()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write EXIF metadata", e)
        }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > maxEdge * 2) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val maxDim = max(bitmap.width, bitmap.height)
        if (maxDim <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / maxDim.toFloat()
        val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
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
        if (abs(currentRatio - targetRatio) < 0.01f) {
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

    private fun publishToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): Uri {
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
            val out = resolver.openOutputStream(itemUri)
                ?: throw IOException("Failed to open output stream for $displayName.")
            out.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(
                    itemUri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
            }
            return itemUri
        } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
        }
    }
}
