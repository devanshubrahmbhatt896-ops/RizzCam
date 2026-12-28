package com.twinframe.dualcam.core.reframe

/** Delivery formats that can be cut out of the recorded master. */
enum class FrameFormat(val label: String, val title: String, val fileTag: String, val ratio: Float) {
    LANDSCAPE("16:9", "16:9 Landscape", "16x9", 16f / 9f),
    PORTRAIT("9:16", "9:16 Portrait", "9x16", 9f / 16f),
}

/** Fraction of the master's width and height covered by a crop. */
data class CropSize(val width: Float, val height: Float)

/** Point in the master, from the top-left (0, 0) to the bottom-right (1, 1). */
data class CropCenter(val x: Float, val y: Float) {
    companion object {
        val Middle = CropCenter(0.5f, 0.5f)
    }
}

/** A stationary crop, used for photos. */
data class FrameCrop(val format: FrameFormat, val size: CropSize, val center: CropCenter = CropCenter.Middle)

object FrameGeometry {
    /** Largest [format] crop inside a master of [masterAspect] (width / height), shrunk by [scale]. */
    fun cropSize(masterAspect: Float, format: FrameFormat, scale: Float = 1f): CropSize {
        val relative = format.ratio / masterAspect
        val width = if (relative >= 1f) 1f else relative
        val height = if (relative >= 1f) 1f / relative else 1f
        val s = scale.coerceIn(0.1f, 1f)
        return CropSize((width * s).coerceAtMost(1f), (height * s).coerceAtMost(1f))
    }

    /** Moves [center] just enough that a crop of [size] stays inside the master. */
    fun clamp(center: CropCenter, size: CropSize) =
        CropCenter(clampAxis(center.x, size.width), clampAxis(center.y, size.height))

    private fun clampAxis(value: Float, extent: Float): Float {
        val margin = (extent / 2f).coerceAtMost(0.5f)
        return if (value.isNaN()) 0.5f else value.coerceIn(margin, 1f - margin)
    }

    /** Even pixel dimensions, as required by video encoders. */
    fun outputPixels(masterWidth: Int, masterHeight: Int, size: CropSize): Pair<Int, Int> =
        roundDownEven(masterWidth * size.width) to roundDownEven(masterHeight * size.height)

    // The epsilon keeps values such as 1919.9999 from losing two pixels.
    private fun roundDownEven(value: Float): Int = ((value + 0.01f).toInt() and 1.inv()).coerceAtLeast(2)
}
