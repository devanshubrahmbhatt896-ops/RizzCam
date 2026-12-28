package com.twinframe.dualcam.core.reframe

/** Where the crop window sat at each moment of a recording. */
class ReframePath private constructor(
    private val timesUs: LongArray,
    private val xs: FloatArray,
    private val ys: FloatArray,
) {
    val isStationary: Boolean = xs.all { it == xs[0] } && ys.all { it == ys[0] }

    fun centerAt(timeUs: Long): CropCenter {
        val found = timesUs.binarySearch(timeUs)
        if (found >= 0) return CropCenter(xs[found], ys[found])
        val next = -found - 1
        if (next == 0) return CropCenter(xs[0], ys[0])
        if (next == timesUs.size) return CropCenter(xs[next - 1], ys[next - 1])
        val before = next - 1
        val t = ((timeUs - timesUs[before]).toDouble() / (timesUs[next] - timesUs[before])).toFloat()
        return CropCenter(xs[before] + (xs[next] - xs[before]) * t, ys[before] + (ys[next] - ys[before]) * t)
    }

    /**
     * Collects window positions against the device clock while recording. The recorder never says
     * when its first frame was taken, so it is derived from "clock now minus duration written".
     * Encoder and dispatch delays only make that estimate late, so the earliest one is the best.
     */
    class Recorder {
        private var times = LongArray(256)
        private var xs = FloatArray(256)
        private var ys = FloatArray(256)
        private var count = 0
        private var startNs = Long.MAX_VALUE

        fun add(clockNs: Long, center: CropCenter) {
            if (count > 0 && clockNs <= times[count - 1]) return
            val unchanged = count >= 2 && (1..2).all { xs[count - it] == center.x && ys[count - it] == center.y }
            if (unchanged) {
                times[count - 1] = clockNs
                return
            }
            if (count == times.size) {
                times = times.copyOf(count * 2)
                xs = xs.copyOf(count * 2)
                ys = ys.copyOf(count * 2)
            }
            times[count] = clockNs
            xs[count] = center.x
            ys[count] = center.y
            count++
        }

        fun onProgress(clockNs: Long, recordedNs: Long) {
            if (recordedNs > 0L) startNs = minOf(startNs, clockNs - recordedNs)
        }

        /** [mirrored] converts positions seen in a mirrored selfie preview to the unmirrored file. */
        fun build(mirrored: Boolean): ReframePath {
            if (count == 0) return fixed(CropCenter.Middle)
            val origin = if (startNs == Long.MAX_VALUE) times[0] else startNs
            return ReframePath(
                LongArray(count) { (times[it] - origin) / 1_000L },
                FloatArray(count) { if (mirrored) 1f - xs[it] else xs[it] },
                ys.copyOf(count),
            )
        }
    }

    companion object {
        fun fixed(center: CropCenter) =
            ReframePath(longArrayOf(0L), floatArrayOf(center.x), floatArrayOf(center.y))
    }
}
