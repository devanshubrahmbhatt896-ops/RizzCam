package com.twinframe.dualcam.modules.twinframe

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinframe.dualcam.core.reframe.FrameFormat
import com.twinframe.dualcam.core.reframe.FrameGeometry
import com.twinframe.dualcam.ui.theme.RizzCamColors

/** What gets recorded: both formats from the centre, or one format from the movable glass window. */
enum class OverlayMode(val label: String, val format: FrameFormat?) {
    BOTH("Both", null),
    LANDSCAPE_16_9("16:9", FrameFormat.LANDSCAPE),
    PORTRAIT_9_16("9:16", FrameFormat.PORTRAIT),
}

/**
 * Draws the centred 16:9 and 9:16 crop guides directly over the preview, whatever its shape.
 */
@Composable
fun DualCropOverlay(
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val borderColor = RizzCamColors.PrimaryText.copy(alpha = 0.80f)
    val tickColor = RizzCamColors.PrimaryText.copy(alpha = 0.90f)
    val scrimColor = Color.Black.copy(alpha = 0.28f)
    val labelStyle = TextStyle(
        color = RizzCamColors.PrimaryText.copy(alpha = 0.85f),
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        letterSpacing = 0.4.sp,
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val landscapeRect = centredCrop(FrameFormat.LANDSCAPE)
        val portraitRect = centredCrop(FrameFormat.PORTRAIT)

        // Safe zone: intersection of both frames
        val safeZoneRect = Rect(
            left = portraitRect.left,
            top = landscapeRect.top,
            right = portraitRect.right,
            bottom = landscapeRect.bottom,
        )

        val fullPath = Path().apply {
            addRect(Rect(0f, 0f, w, h))
        }
        val activePath = Path.combine(
            PathOperation.Union,
            Path().apply { addRect(landscapeRect) },
            Path().apply { addRect(portraitRect) },
        )
        val scrimPath = Path.combine(PathOperation.Difference, fullPath, activePath)
        drawPath(path = scrimPath, color = scrimColor)

        val strokeWidth = 0.55.dp.toPx()
        drawCropFrame(landscapeRect, borderColor, strokeWidth)
        drawCropFrame(portraitRect, borderColor, strokeWidth)

        val tickLength = 10.dp.toPx()
        val tickStroke = 1.dp.toPx()
        drawCornerTicks(landscapeRect, tickLength, tickColor, tickStroke)
        drawCornerTicks(portraitRect, tickLength, tickColor, tickStroke)
        drawCornerTicks(safeZoneRect, tickLength * 0.7f, tickColor.copy(alpha = 0.65f), strokeWidth)

        drawEdgeLabel(
            textMeasurer = textMeasurer,
            text = "16:9",
            style = labelStyle,
            topLeft = Offset(8.dp.toPx(), landscapeRect.top + 6.dp.toPx()),
        )
        drawEdgeLabel(
            textMeasurer = textMeasurer,
            text = "9:16",
            style = labelStyle,
            topLeft = Offset(portraitRect.left + 8.dp.toPx(), 8.dp.toPx()),
        )
    }
}

private fun DrawScope.centredCrop(format: FrameFormat): Rect {
    val crop = FrameGeometry.cropSize(size.width / size.height, format)
    val cropSize = Size(size.width * crop.width, size.height * crop.height)
    return Rect(Offset(center.x - cropSize.width / 2f, center.y - cropSize.height / 2f), cropSize)
}

private fun DrawScope.drawCropFrame(
    rect: Rect,
    color: Color,
    strokeWidth: Float,
) {
    drawRect(
        color = color,
        topLeft = rect.topLeft,
        size = Size(rect.width, rect.height),
        style = Stroke(width = strokeWidth),
    )
}

private fun DrawScope.drawCornerTicks(
    rect: Rect,
    tickLength: Float,
    color: Color,
    strokeWidth: Float,
) {
    // Top-left
    drawLine(color, rect.topLeft, Offset(rect.left + tickLength, rect.top), strokeWidth)
    drawLine(color, rect.topLeft, Offset(rect.left, rect.top + tickLength), strokeWidth)
    // Top-right
    drawLine(color, rect.topRight, Offset(rect.right - tickLength, rect.top), strokeWidth)
    drawLine(color, rect.topRight, Offset(rect.right, rect.top + tickLength), strokeWidth)
    // Bottom-left
    drawLine(color, rect.bottomLeft, Offset(rect.left + tickLength, rect.bottom), strokeWidth)
    drawLine(color, rect.bottomLeft, Offset(rect.left, rect.bottom - tickLength), strokeWidth)
    // Bottom-right
    drawLine(color, rect.bottomRight, Offset(rect.right - tickLength, rect.bottom), strokeWidth)
    drawLine(color, rect.bottomRight, Offset(rect.right, rect.bottom - tickLength), strokeWidth)
}

private fun DrawScope.drawEdgeLabel(
    textMeasurer: TextMeasurer,
    text: String,
    style: TextStyle,
    topLeft: Offset,
) {
    val result = textMeasurer.measure(text = text, style = style)
    drawText(
        textLayoutResult = result,
        topLeft = topLeft,
    )
}
