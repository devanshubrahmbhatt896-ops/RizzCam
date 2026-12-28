package com.twinframe.dualcam.modules.twinframe.media

import android.graphics.Matrix
import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import com.twinframe.dualcam.core.reframe.CropCenter
import com.twinframe.dualcam.core.reframe.CropSize
import com.twinframe.dualcam.core.reframe.FrameGeometry
import com.twinframe.dualcam.core.reframe.ReframePath
import kotlin.math.roundToInt

/** Cuts a crop of [size] out of every frame, moving it along [path]. Pixels are never rescaled. */
@OptIn(UnstableApi::class)
internal class ReframeEffect(
    private val size: CropSize,
    private val path: ReframePath,
) : MatrixTransformation {
    private var width = 1f
    private var height = 1f
    private var inputWidth = 1
    private var inputHeight = 1
    private val matrix = Matrix()

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val (outputWidth, outputHeight) = FrameGeometry.outputPixels(inputWidth, inputHeight, size)
        this.inputWidth = inputWidth
        this.inputHeight = inputHeight
        width = outputWidth.toFloat() / inputWidth
        height = outputHeight.toFloat() / inputHeight
        return Size(outputWidth, outputHeight)
    }

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        var center = FrameGeometry.clamp(path.centerAt(presentationTimeUs), CropSize(width, height))
        if (path.isStationary) {
            // Whole-pixel offsets keep a still crop perfectly sharp.
            center = CropCenter(snap(center.x, width, inputWidth), snap(center.y, height, inputHeight))
        }
        // Normalised device coordinates run from -1 to 1 with y pointing up.
        matrix.setTranslate(1f - 2f * center.x, 2f * center.y - 1f)
        matrix.postScale(1f / width, 1f / height)
        return matrix
    }

    private fun snap(center: Float, extent: Float, pixels: Int): Float =
        ((center - extent / 2f) * pixels).roundToInt().toFloat() / pixels + extent / 2f
}
