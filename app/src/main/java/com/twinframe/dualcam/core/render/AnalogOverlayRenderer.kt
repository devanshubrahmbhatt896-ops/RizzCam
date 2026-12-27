package com.twinframe.dualcam.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class DateStampFormat {
    YY_MM_DD,
    MM_DD_YY,
}

/**
 * Procedural post-shader overlay renderer for analog edge light leaks, 1990s amber LED
 * date stamps, and classic instant-film paper frames.
 * Always executes on CPU/Canvas after [FilmImageProcessor] and recycles replaced bitmaps.
 */
object AnalogOverlayRenderer {

    private val INSTANT_PAPER_COLOR = Color.parseColor("#F7F6F2")
    private val DATE_STAMP_AMBER = Color.parseColor("#FF7A2F")
    private val DATE_STAMP_GLOW = Color.parseColor("#CCFF4E00")

    /**
     * Blends one of 6 subtle procedural edge-burn light leaks onto [source] using SCREEN mode.
     * Recycles [source] if a new mutable bitmap is allocated.
     */
    fun applyLightLeak(source: Bitmap, seed: Long): Bitmap {
        val target = ensureMutableArgb(source)
        val w = target.width.toFloat()
        val h = target.height.toFloat()
        val variant = abs(seed % 6L).toInt()

        val canvas = Canvas(target)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            shader = createLightLeakShader(variant, w, h)
        }
        canvas.drawRect(0f, 0f, w, h, paint)
        return target
    }

    /**
     * Draws a classic 1990s amber quartz LED date stamp inside the bottom-right safe margin.
     * Recycles [source] if a new mutable bitmap is allocated.
     */
    fun applyDateStamp(
        source: Bitmap,
        dateFormat: DateStampFormat = DateStampFormat.YY_MM_DD,
        timestampMs: Long = System.currentTimeMillis(),
    ): Bitmap {
        val target = ensureMutableArgb(source)
        val w = target.width.toFloat()
        val h = target.height.toFloat()
        val minDim = min(w, h)

        val pattern = when (dateFormat) {
            DateStampFormat.YY_MM_DD -> "''yy MM dd"
            DateStampFormat.MM_DD_YY -> "MM dd ''yy"
        }
        val text = SimpleDateFormat(pattern, Locale.US).format(Date(timestampMs))

        val textSize = (minDim * 0.042f).coerceAtLeast(18f)
        val marginX = minDim * 0.055f
        val marginY = minDim * 0.048f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = DATE_STAMP_AMBER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            this.textSize = textSize
            letterSpacing = 0.08f
            textAlign = Paint.Align.RIGHT
            setShadowLayer(textSize * 0.35f, 0f, 0f, DATE_STAMP_GLOW)
        }

        val canvas = Canvas(target)
        val baseline = h - marginY
        val x = w - marginX
        canvas.drawText(text, x, baseline, paint)
        return target
    }

    /**
     * Mounts [source] onto a warm matte off-white instant-film paper border (`#F7F6F2`)
     * with ~6% top/side margins, ~24% bottom chin, and a subtle hairline inner recess border.
     * Always recycles [source] after drawing.
     */
    fun applyInstantFrame(source: Bitmap): Bitmap {
        val srcW = source.width
        val srcH = source.height
        val sideMargin = (srcW * 0.06f).roundToInt().coerceAtLeast(12)
        val bottomChin = (srcW * 0.24f).roundToInt().coerceAtLeast(48)

        val outW = srcW + sideMargin * 2
        val outH = srcH + sideMargin + bottomChin

        val framed = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(framed)
        canvas.drawColor(INSTANT_PAPER_COLOR)

        val left = sideMargin.toFloat()
        val top = sideMargin.toFloat()
        canvas.drawBitmap(source, left, top, Paint(Paint.FILTER_BITMAP_FLAG))

        // Subtle hairline inner border around photo recess (6% black)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(15, 0, 0, 0)
            strokeWidth = (srcW * 0.002f).coerceAtLeast(1.5f)
        }
        canvas.drawRect(
            left,
            top,
            left + srcW.toFloat(),
            top + srcH.toFloat(),
            borderPaint,
        )

        if (!source.isRecycled) {
            source.recycle()
        }
        return framed
    }

    /**
     * Blends two upright cropped `ARGB_8888` frames into a single double-exposure bitmap
     * using balanced `PorterDuff.Mode.SCREEN` opacity so highlights stay organic.
     * Recycles both source bitmaps before returning.
     */
    fun blendDoubleExposure(first: Bitmap, second: Bitmap): Bitmap {
        val w = second.width
        val h = second.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 210 // ~82% base so highlights have headroom
        }
        val dstRect = android.graphics.Rect(0, 0, w, h)
        canvas.drawBitmap(first, null, dstRect, basePaint)

        val screenPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            alpha = 200 // ~78% screen blend
        }
        canvas.drawBitmap(second, null, dstRect, screenPaint)

        if (!first.isRecycled) first.recycle()
        if (!second.isRecycled) second.recycle()
        return output
    }

    private fun ensureMutableArgb(source: Bitmap): Bitmap {
        if (source.isMutable && source.config == Bitmap.Config.ARGB_8888) {
            return source
        }
        val copy = source.copy(Bitmap.Config.ARGB_8888, true)
        if (!source.isRecycled) {
            source.recycle()
        }
        return copy
    }

    private fun createLightLeakShader(variant: Int, w: Float, h: Float): Shader = when (variant) {
        // 0: Warm amber left edge sweep (~28%)
        0 -> LinearGradient(
            0f, 0f, w * 0.42f, h * 0.25f,
            intArrayOf(
                Color.argb(72, 255, 138, 48),
                Color.argb(28, 255, 170, 92),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )

        // 1: Soft peach top-right corner bloom (~25%)
        1 -> RadialGradient(
            w * 0.96f, h * 0.08f, min(w, h) * 0.65f,
            intArrayOf(
                Color.argb(66, 255, 176, 128),
                Color.argb(24, 255, 128, 96),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP,
        )

        // 2: Muted crimson right edge burn (~24%)
        2 -> LinearGradient(
            w, h * 0.35f, w * 0.58f, h * 0.50f,
            intArrayOf(
                Color.argb(62, 214, 72, 58),
                Color.argb(20, 235, 118, 72),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )

        // 3: Dusty magenta bottom-left corner leak (~22%)
        3 -> RadialGradient(
            w * 0.04f, h * 0.92f, min(w, h) * 0.60f,
            intArrayOf(
                Color.argb(58, 206, 98, 142),
                Color.argb(22, 240, 140, 112),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )

        // 4: Golden bottom edge fade (~26%)
        4 -> LinearGradient(
            w * 0.20f, h, w * 0.45f, h * 0.66f,
            intArrayOf(
                Color.argb(68, 255, 186, 86),
                Color.argb(22, 255, 134, 62),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )

        // 5: Burnt rose top-left leak (~30%)
        else -> RadialGradient(
            w * 0.05f, h * 0.10f, min(w, h) * 0.72f,
            intArrayOf(
                Color.argb(76, 232, 102, 74),
                Color.argb(26, 255, 168, 114),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
