package com.twinframe.dualcam.modules.twinframe

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinframe.dualcam.core.track.TrackStatus
import com.twinframe.dualcam.core.track.TrackedSubject
import com.twinframe.dualcam.ui.theme.RizzCamColors

/** Share of the largest possible crop used by the glass window. Smaller windows can travel further. */
enum class WindowScale(val label: String, val fraction: Float) {
    LARGE("100%", 1f),
    MEDIUM("80%", 0.8f),
    SMALL("60%", 0.6f),
    ;

    fun next(): WindowScale = entries[(ordinal + 1) % entries.size]
}

/** Row under the preview for the glass window: its size, the video size it gives, and tracking. */
@Composable
fun ReframeControls(
    scale: WindowScale,
    outputLabel: String,
    trackingEnabled: Boolean,
    subject: TrackedSubject?,
    trackingArmed: Boolean,
    canResize: Boolean,
    onScaleClick: () -> Unit,
    onTrackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReframeChip(
            icon = Icons.Rounded.PhotoSizeSelectLarge,
            text = if (outputLabel.isEmpty()) scale.label else "${scale.label} · $outputLabel",
            description = "Window size",
            highlighted = false,
            enabled = canResize,
            onClick = onScaleClick,
        )
        if (trackingEnabled) ReframeChip(
            icon = if (subject == null) Icons.Rounded.CenterFocusStrong else Icons.Rounded.Close,
            text = when {
                subject?.status == TrackStatus.TRACKING -> "Tracking"
                subject != null -> "Searching..."
                trackingArmed -> "Tap a subject"
                else -> "Track"
            },
            description = if (subject == null) "Track a subject" else "Stop tracking",
            highlighted = subject != null || trackingArmed,
            enabled = true,
            onClick = onTrackClick,
        )
    }
}

@Composable
private fun ReframeChip(
    icon: ImageVector,
    text: String,
    description: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val background by animateColorAsState(
        targetValue = if (highlighted) RizzCamColors.PrimaryText else RizzCamColors.SurfaceOverlay75,
        animationSpec = tween(160),
        label = "reframeChip",
    )
    val content = (if (highlighted) RizzCamColors.Background else RizzCamColors.PrimaryText)
        .copy(alpha = if (enabled) 1f else 0.4f)
    Surface(
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = background,
        border = BorderStroke(1.dp, RizzCamColors.HairlineBorder),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = description, tint = content, modifier = Modifier.size(16.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                color = content,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Corner brackets around the pinned subject, red while it is being searched for. */
@Composable
fun SubjectReticle(subject: TrackedSubject, modifier: Modifier = Modifier) {
    val color = if (subject.status == TrackStatus.TRACKING) Color.White else RizzCamColors.RecordingRed
    Canvas(modifier.fillMaxSize()) {
        val halfWidth = subject.boxWidth * size.width / 2f
        val halfHeight = subject.boxHeight * size.height / 2f
        val middle = Offset(subject.x * size.width, subject.y * size.height)
        val arm = minOf(halfWidth, halfHeight) * 0.45f
        val stroke = 2.dp.toPx()
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
            val corner = Offset(middle.x + sx * halfWidth, middle.y + sy * halfHeight)
            drawLine(color, corner, corner.copy(x = corner.x - sx * arm), stroke, StrokeCap.Round)
            drawLine(color, corner, corner.copy(y = corner.y - sy * arm), stroke, StrokeCap.Round)
        }
    }
}

/**
 * One finger drags when [canDrag] accepts where it landed; two fingers zoom. A gesture that has
 * zoomed never turns into a drag, so lifting one finger cannot make the window jump.
 */
suspend fun PointerInputScope.detectWindowGestures(
    canDrag: (Offset) -> Boolean,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onZoom: (Float) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val draggable = canDrag(down.position)
    var travelled = Offset.Zero
    var dragging = false
    var zoomed = false
    try {
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.none { it.pressed } || event.changes.any { it.isConsumed }) break
            if (event.changes.count { it.pressed } >= 2) {
                zoomed = true
                val zoom = event.calculateZoom()
                if (zoom != 1f) onZoom(zoom)
                event.changes.forEach { it.consume() }
            } else if (draggable && !zoomed) {
                val pan = event.calculatePan()
                if (!dragging) {
                    travelled += pan
                    dragging = travelled.getDistance() > viewConfiguration.touchSlop
                }
                if (dragging) {
                    onDrag(pan)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    } finally {
        if (dragging) onDragEnd()
    }
}
