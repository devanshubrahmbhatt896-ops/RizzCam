package com.twinframe.dualcam.modules.twinframe

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.twinframe.dualcam.core.reframe.CropCenter
import com.twinframe.dualcam.core.reframe.CropSize
import com.twinframe.dualcam.core.reframe.FrameGeometry
import com.twinframe.dualcam.core.reframe.ReframePath
import com.twinframe.dualcam.core.reframe.WindowFollower
import com.twinframe.dualcam.core.track.TrackStatus
import com.twinframe.dualcam.core.track.TrackedSubject

/**
 * State of the glass window: where it is, what it follows, and the path it takes while recording.
 * Positions are fractions of the preview as displayed. Main thread only.
 */
@Stable
class ReframeController {
    var size by mutableStateOf(CropSize(1f, 1f))
        private set
    var center by mutableStateOf(CropCenter.Middle)
        private set
    var subject by mutableStateOf<TrackedSubject?>(null)
        private set
    var isDragging by mutableStateOf(false)
        private set

    private val follower = WindowFollower()
    private var recorder: ReframePath.Recorder? = null

    // Where the user likes the subject to sit, relative to the middle of the window.
    private var offsetX = 0f
    private var offsetY = 0f

    fun resize(newSize: CropSize) {
        size = newSize
        moveTo(center)
    }

    fun contains(x: Float, y: Float): Boolean =
        kotlin.math.abs(x - center.x) <= size.width / 2f + GRAB_MARGIN &&
            kotlin.math.abs(y - center.y) <= size.height / 2f + GRAB_MARGIN

    fun drag(dx: Float, dy: Float) {
        isDragging = true
        moveTo(CropCenter(center.x + dx, center.y + dy))
        subject?.let {
            // The subject must stay inside, otherwise following it would be pointless.
            val reachX = size.width * MAX_OFFSET
            val reachY = size.height * MAX_OFFSET
            offsetX = (center.x - it.x).coerceIn(-reachX, reachX)
            offsetY = (center.y - it.y).coerceIn(-reachY, reachY)
        }
    }

    fun endDrag() {
        isDragging = false
    }

    fun onSubject(update: TrackedSubject) {
        if (subject == null) {
            offsetX = 0f
            offsetY = 0f
        }
        subject = update
    }

    fun clearSubject() {
        subject = null
        follower.reset(center)
    }

    /** Advances the window by one display frame. */
    fun tick(dtSeconds: Float, clockNs: Long) {
        val followed = subject
        if (followed != null && !isDragging) {
            val target = followed.takeIf { it.status == TrackStatus.TRACKING }
                ?.let { CropCenter(it.x + offsetX, it.y + offsetY) }
            center = follower.step(target, size, dtSeconds)
        }
        recorder?.add(clockNs, center)
    }

    fun beginRecording(clockNs: Long) {
        recorder = ReframePath.Recorder().also { it.add(clockNs, center) }
    }

    fun onRecordingProgress(clockNs: Long, recordedNs: Long) {
        recorder?.onProgress(clockNs, recordedNs)
    }

    /** Ends the path. [mirrored] is true when the preview was flipped compared with the file. */
    fun finishRecording(clockNs: Long, mirrored: Boolean): ReframePath {
        val finished = recorder ?: return ReframePath.fixed(center)
        recorder = null
        finished.add(clockNs, center)
        return finished.build(mirrored)
    }

    private fun moveTo(target: CropCenter) {
        center = FrameGeometry.clamp(target, size)
        follower.reset(center)
    }

    private companion object {
        const val GRAB_MARGIN = 0.04f
        const val MAX_OFFSET = 0.35f
    }
}
