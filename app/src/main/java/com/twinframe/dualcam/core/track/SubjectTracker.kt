package com.twinframe.dualcam.core.track

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.twinframe.dualcam.core.render.GlassPreviewView
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** Tracked subject in preview fractions. [boxWidth] and [boxHeight] are square on screen. */
data class TrackedSubject(
    val status: TrackStatus,
    val x: Float,
    val y: Float,
    val boxWidth: Float,
    val boxHeight: Float,
)

/**
 * Runs [CorrelationTracker] on a background thread, one preview frame at a time. Frames that arrive
 * while it is busy are skipped, so slow devices lose tracking rate rather than preview smoothness.
 * Call from the main thread; results are delivered there too.
 */
class SubjectTracker(
    private val preview: GlassPreviewView,
    private val onUpdate: (TrackedSubject) -> Unit,
) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "SubjectTracker") }
    private val main = Handler(Looper.getMainLooper())

    // Raised by every pin/unpin so that results still in flight for an older subject are dropped.
    @Volatile
    private var session = 0

    // Keeps a finishing older session from replacing the frame request of a newer one.
    private val lock = Any()

    fun pin(x: Float, y: Float) = synchronized(lock) {
        val id = ++session
        val tracker = CorrelationTracker()
        var started = false
        fun next() {
            preview.requestFrame { frame ->
                try {
                    worker.execute {
                        if (id != session) return@execute
                        val result = try {
                            if (started) {
                                tracker.update(frame)
                            } else {
                                started = true
                                val box = minOf(frame.width, frame.height) * INITIAL_BOX
                                tracker.start(frame, x * frame.width, y * frame.height, box)
                            }
                        } catch (e: RuntimeException) {
                            Log.e(TAG, "Tracking failed", e)
                            return@execute
                        }
                        val subject = TrackedSubject(
                            result.status,
                            result.centerX / frame.width,
                            result.centerY / frame.height,
                            result.boxSize / frame.width,
                            result.boxSize / frame.height,
                        )
                        main.post { if (id == session) onUpdate(subject) }
                        synchronized(lock) { if (id == session) next() }
                    }
                } catch (_: RejectedExecutionException) {
                    // Released while a frame was being delivered.
                }
            }
        }
        next()
    }

    fun unpin() = synchronized(lock) {
        session++
        preview.cancelFrameRequest()
    }

    fun release() {
        unpin()
        worker.shutdownNow()
    }

    private companion object {
        const val TAG = "SubjectTracker"
        const val INITIAL_BOX = 0.2f
    }
}
