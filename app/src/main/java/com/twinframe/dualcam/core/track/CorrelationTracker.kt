package com.twinframe.dualcam.core.track

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Upright RGBA frame, top row first. */
class RgbaFrame(val width: Int, val height: Int, val pixels: ByteArray) {
    init {
        require(pixels.size >= width * height * 4) { "Frame buffer is too small." }
    }
}

enum class TrackStatus { TRACKING, LOST }

/** Subject centre and box size in frame pixels. */
data class TrackResult(
    val status: TrackStatus,
    val centerX: Float,
    val centerY: Float,
    val boxSize: Float,
    val confidence: Float,
)

/**
 * Follows any tapped subject with an adaptive multi-channel correlation filter (luma, gradients and
 * chroma), solved in the frequency domain. Runs on-device without a model or extra dependency.
 *
 * Two filters are kept: one adapts to the subject's changing appearance, and a slow "anchor"
 * remembers what was pinned. The anchor is what re-acquires a subject after it was hidden, so the
 * tracker does not drift onto whatever covered it. Not thread safe.
 */
class CorrelationTracker {
    private class Filter {
        val numRe = Array(CHANNELS) { FloatArray(AREA) }
        val numIm = Array(CHANNELS) { FloatArray(AREA) }
        val den = FloatArray(AREA)
    }

    private class Match(val dx: Float, val dy: Float, val peak: Float, val psr: Float)

    private val fft = Fft2d(N)
    private val window = FloatArray(AREA)
    private val labelRe = FloatArray(AREA)
    private val labelIm = FloatArray(AREA)
    private val featRe = Array(CHANNELS) { FloatArray(AREA) }
    private val featIm = Array(CHANNELS) { FloatArray(AREA) }
    private val respRe = FloatArray(AREA)
    private val respIm = FloatArray(AREA)

    private var adaptive = Filter()
    private var anchor = Filter()
    private var centerX = 0f
    private var centerY = 0f
    private var box = 0f
    private var initialBox = 0f
    private var weakFrames = 0
    private var usualPeak = 1f
    private val inside = BooleanArray(AREA)

    // What the subject looked like when it was pinned and lately, to double-check a re-acquisition.
    private val patch = FloatArray(AREA * CHANNELS)
    private var pinnedLook = FloatArray(0)
    private var recentLook = FloatArray(0)

    private var bestSimilarity = 0f
    private var bestX = 0f
    private var bestY = 0f
    private var bestFilter: Filter? = null
    private var searchIndex = 0
    private var status = TrackStatus.LOST
    private var started = false

    init {
        for (y in 0 until N) for (x in 0 until N) {
            val hx = 0.5 - 0.5 * cos(2.0 * PI * (x + 0.5) / N)
            val hy = 0.5 - 0.5 * cos(2.0 * PI * (y + 0.5) / N)
            // Sharper than a plain Hann window, so the background around the subject counts for less.
            window[y * N + x] = (hx * hy).pow(1.5).toFloat()
            val dx = if (x > N / 2) x - N else x
            val dy = if (y > N / 2) y - N else y
            labelRe[y * N + x] = exp(-(dx * dx + dy * dy) / (2f * LABEL_SIGMA * LABEL_SIGMA))
        }
        fft.forward(labelRe, labelIm)
    }

    /** Pins the subject centred at ([x], [y]) with an approximate side length of [boxSize] pixels. */
    fun start(frame: RgbaFrame, x: Float, y: Float, boxSize: Float): TrackResult {
        centerX = x.coerceIn(0f, frame.width - 1f)
        centerY = y.coerceIn(0f, frame.height - 1f)
        box = boxSize.coerceIn(MIN_BOX, min(frame.width, frame.height).toFloat())
        initialBox = box
        weakFrames = 0
        usualPeak = 1f
        searchIndex = 0
        extract(frame, centerX, centerY, box)
        adaptive = Filter()
        anchor = Filter()
        learn(adaptive, 1f)
        learn(anchor, 1f)
        pinnedLook = patch.copyOf()
        recentLook = patch.copyOf()
        started = true
        status = TrackStatus.TRACKING
        return result(1f)
    }

    fun update(frame: RgbaFrame): TrackResult {
        check(started) { "start() must be called first." }
        return if (status == TrackStatus.TRACKING) follow(frame) else search(frame)
    }

    private fun follow(frame: RgbaFrame): TrackResult {
        extract(frame, centerX, centerY, box)
        val match = respond(adaptive)
        // A hidden subject shows up as a sudden fall in peak height; the background alone still
        // produces a small peak, so compare against what this subject usually scores.
        if (match.psr < WEAK_PSR || match.peak < max(WEAK_PEAK, usualPeak * WEAK_RATIO)) {
            // A jerk of the camera can carry the subject past the patch, so look around it first.
            if (searchNearby(frame)) return result(bestSimilarity)
            if (++weakFrames >= WEAK_FRAMES_BEFORE_LOST) {
                status = TrackStatus.LOST
                searchIndex = 0
            }
            return result(confidence(match))
        }
        weakFrames = 0
        // Close to the edge the filter would learn the border of the picture and later match it anywhere.
        val isWellInside = isInside(frame, centerX, centerY, LEARN_MARGIN)
        if (isWellInside) usualPeak += (match.peak - usualPeak) * USUAL_PEAK_RATE
        centerX += match.dx * cell()
        centerY += match.dy * cell()
        if (centerX < 0f || centerY < 0f || centerX >= frame.width || centerY >= frame.height) {
            centerX = centerX.coerceIn(0f, frame.width - 1f)
            centerY = centerY.coerceIn(0f, frame.height - 1f)
            status = TrackStatus.LOST
            searchIndex = 0
            return result(0f)
        }

        if (match.peak > max(LEARN_PEAK, usualPeak * LEARN_RATIO) && isWellInside) {
            updateScale(frame)
            extract(frame, centerX, centerY, box)
            learn(adaptive, ADAPTIVE_RATE)
            for (k in patch.indices) recentLook[k] += (patch[k] - recentLook[k]) * ADAPTIVE_RATE
            learn(anchor, ANCHOR_RATE)
        }
        return result(confidence(match))
    }

    private fun updateScale(frame: RgbaFrame) {
        extract(frame, centerX, centerY, box)
        var strongest = respond(adaptive).peak
        var bestScale = 1f
        for (scale in SCALES) {
            extract(frame, centerX, centerY, box * scale)
            val peak = respond(adaptive).peak * SCALE_PENALTY
            if (peak > strongest) {
                strongest = peak
                bestScale = scale
            }
        }
        val target = box * (1f + (bestScale - 1f) * SCALE_DAMPING)
        val largest = min(min(frame.width, frame.height).toFloat(), initialBox * MAX_SCALE_CHANGE)
        box = target.coerceIn(min(max(MIN_BOX, initialBox / MAX_SCALE_CHANGE), largest), largest)
    }

    /** Checks the last known position plus a few grid cells per frame until a filter matches. */
    private fun search(frame: RgbaFrame): TrackResult {
        val stride = box * PADDING * SEARCH_STRIDE
        val columns = max(1, ceil(frame.width / stride).toInt())
        val rows = max(1, ceil(frame.height / stride).toInt())
        val cells = columns * rows
        beginSearch()
        consider(frame, centerX, centerY)
        repeat(min(SEARCH_CELLS_PER_FRAME, cells)) {
            val index = searchIndex++ % cells
            consider(frame, (index % columns + 0.5f) * frame.width / columns, (index / columns + 0.5f) * frame.height / rows)
        }
        return result(if (acceptBest()) bestSimilarity else 0f)
    }

    private fun searchNearby(frame: RgbaFrame): Boolean {
        beginSearch()
        for (dy in -1..1) for (dx in -1..1) {
            val x = centerX + dx * box * NEARBY_STEP
            val y = centerY + dy * box * NEARBY_STEP
            if (x < 0f || y < 0f || x >= frame.width || y >= frame.height) continue
            consider(frame, x, y)
        }
        return acceptBest()
    }

    /** Whether the point is at least [margin] box lengths away from every edge of the picture. */
    private fun isInside(frame: RgbaFrame, x: Float, y: Float, margin: Float): Boolean {
        val reach = box * margin
        return x >= reach && y >= reach && x <= frame.width - reach && y <= frame.height - reach
    }

    private fun beginSearch() {
        bestSimilarity = REACQUIRE_SIMILARITY
        bestFilter = null
    }

    /** Remembers the best match seen since [beginSearch], since similar objects can also pass. */
    private fun consider(frame: RgbaFrame, x: Float, y: Float) {
        for (filter in arrayOf(anchor, adaptive)) {
            extract(frame, x, y, box)
            val coarse = respond(filter)
            if (coarse.peak < REACQUIRE_COARSE_PEAK) continue
            val nextX = x + coarse.dx * cell()
            val nextY = y + coarse.dy * cell()
            // Too little picture is left at the very edge to tell a subject from its surroundings.
            if (!isInside(frame, nextX, nextY, REACQUIRE_MARGIN)) continue
            // Re-check centred on the candidate, where a true match scores much higher.
            extract(frame, nextX, nextY, box)
            val confirmed = respond(filter)
            if (confirmed.peak < REACQUIRE_PEAK || confirmed.psr < REACQUIRE_PSR) continue
            // A strong edge can excite the filter without resembling the subject, so compare looks too.
            val similarity = max(similarity(pinnedLook), similarity(recentLook))
            if (similarity < bestSimilarity) continue
            bestSimilarity = similarity
            bestFilter = filter
            bestX = (nextX + confirmed.dx * cell()).coerceIn(0f, frame.width - 1f)
            bestY = (nextY + confirmed.dy * cell()).coerceIn(0f, frame.height - 1f)
        }
    }

    /** Cosine similarity between the last extracted patch and [look]; 1 means identical. */
    private fun similarity(look: FloatArray): Float {
        var dot = 0f
        var a = 0f
        var b = 0f
        for (k in patch.indices) {
            dot += patch[k] * look[k]
            a += patch[k] * patch[k]
            b += look[k] * look[k]
        }
        return dot / sqrt(a * b + 1e-6f)
    }

    private fun acceptBest(): Boolean {
        val filter = bestFilter ?: return false
        if (filter === anchor) {
            for (c in 0 until CHANNELS) {
                anchor.numRe[c].copyInto(adaptive.numRe[c])
                anchor.numIm[c].copyInto(adaptive.numIm[c])
            }
            anchor.den.copyInto(adaptive.den)
        }
        centerX = bestX
        centerY = bestY
        weakFrames = 0
        status = TrackStatus.TRACKING
        return true
    }

    private fun result(confidence: Float) = TrackResult(status, centerX, centerY, box, confidence)

    private fun confidence(match: Match) = match.peak.coerceIn(0f, 1f)

    private fun cell() = box * PADDING / N

    /** Samples a padded patch around the subject and leaves its windowed spectrum in [featRe]/[featIm]. */
    private fun extract(frame: RgbaFrame, cx: Float, cy: Float, boxSize: Float) {
        val step = boxSize * PADDING / N
        val luma = featRe[0]
        val chromaR = featRe[3]
        val chromaB = featRe[4]
        val px = frame.pixels
        val maxX = frame.width - 1
        val maxY = frame.height - 1
        for (j in 0 until N) {
            val rawY = cy + (j - HALF) * step
            val sy = rawY.coerceIn(0f, maxY.toFloat())
            val y0 = floor(sy).toInt()
            val y1 = min(y0 + 1, maxY)
            val fy = sy - y0
            for (i in 0 until N) {
                val rawX = cx + (i - HALF) * step
                val sx = rawX.coerceIn(0f, maxX.toFloat())
                val x0 = floor(sx).toInt()
                val x1 = min(x0 + 1, maxX)
                val fx = sx - x0
                val p00 = (y0 * frame.width + x0) * 4
                val p01 = (y0 * frame.width + x1) * 4
                val p10 = (y1 * frame.width + x0) * 4
                val p11 = (y1 * frame.width + x1) * 4
                val w00 = (1 - fx) * (1 - fy)
                val w01 = fx * (1 - fy)
                val w10 = (1 - fx) * fy
                val w11 = fx * fy
                fun sample(o: Int) = (px[p00 + o].toInt() and 255) * w00 + (px[p01 + o].toInt() and 255) * w01 +
                    (px[p10 + o].toInt() and 255) * w10 + (px[p11 + o].toInt() and 255) * w11
                val r = sample(0)
                val g = sample(1)
                val b = sample(2)
                val y = 0.299f * r + 0.587f * g + 0.114f * b
                val k = j * N + i
                inside[k] = rawX > -1f && rawY > -1f && rawX < maxX + 1f && rawY < maxY + 1f
                luma[k] = y
                chromaR[k] = r - y
                chromaB[k] = b - y
            }
        }
        // Normalising makes the filter insensitive to exposure and white balance changes.
        normalize(luma, 6f)
        normalize(chromaR, 10f)
        normalize(chromaB, 10f)

        val gradX = featRe[1]
        val gradY = featRe[2]
        for (j in 0 until N) for (i in 0 until N) {
            val k = j * N + i
            gradX[k] = luma[j * N + min(i + 1, N - 1)] - luma[j * N + max(i - 1, 0)]
            gradY[k] = luma[min(j + 1, N - 1) * N + i] - luma[max(j - 1, 0) * N + i]
        }
        for (c in 0 until CHANNELS) {
            val re = featRe[c]
            // Nothing is known beyond the edge of the picture, so it must not look like a match.
            for (k in 0 until AREA) re[k] = if (inside[k]) re[k] * window[k] else 0f
            re.copyInto(patch, c * AREA)
            featIm[c].fill(0f)
            fft.forward(re, featIm[c])
        }
    }

    private fun normalize(plane: FloatArray, floor: Float) {
        var sum = 0f
        var count = 0
        for (k in plane.indices) if (inside[k]) {
            sum += plane[k]
            count++
        }
        val mean = sum / max(count, 1)
        var variance = 0f
        for (k in plane.indices) if (inside[k]) variance += (plane[k] - mean) * (plane[k] - mean)
        val scale = 1f / (sqrt(variance / max(count, 1)) + floor)
        for (k in plane.indices) plane[k] = (plane[k] - mean) * scale
    }

    private fun learn(filter: Filter, rate: Float) {
        val keep = 1f - rate
        for (k in 0 until AREA) filter.den[k] *= keep
        for (c in 0 until CHANNELS) {
            val fr = featRe[c]
            val fi = featIm[c]
            val nr = filter.numRe[c]
            val ni = filter.numIm[c]
            for (k in 0 until AREA) {
                // conj(label) * feature
                nr[k] = keep * nr[k] + rate * (labelRe[k] * fr[k] + labelIm[k] * fi[k])
                ni[k] = keep * ni[k] + rate * (labelRe[k] * fi[k] - labelIm[k] * fr[k])
                filter.den[k] += rate * (fr[k] * fr[k] + fi[k] * fi[k])
            }
        }
    }

    private fun respond(filter: Filter): Match {
        var energy = 0f
        for (v in filter.den) energy += v
        val lambda = REGULARIZATION * energy / AREA + 1e-6f
        respRe.fill(0f)
        respIm.fill(0f)
        for (c in 0 until CHANNELS) {
            val fr = featRe[c]
            val fi = featIm[c]
            val nr = filter.numRe[c]
            val ni = filter.numIm[c]
            for (k in 0 until AREA) {
                // conj(numerator) * feature
                respRe[k] += nr[k] * fr[k] + ni[k] * fi[k]
                respIm[k] += nr[k] * fi[k] - ni[k] * fr[k]
            }
        }
        for (k in 0 until AREA) {
            val scale = 1f / (filter.den[k] + lambda)
            respRe[k] *= scale
            respIm[k] *= scale
        }
        fft.inverse(respRe, respIm)

        var peakIndex = 0
        for (k in 1 until AREA) if (respRe[k] > respRe[peakIndex]) peakIndex = k
        val peak = respRe[peakIndex]
        val px = peakIndex % N
        val py = peakIndex / N

        var sum = 0f
        var squares = 0f
        var count = 0
        for (y in 0 until N) for (x in 0 until N) {
            if (wrapDistance(x, px) <= PEAK_RADIUS && wrapDistance(y, py) <= PEAK_RADIUS) continue
            val v = respRe[y * N + x]
            sum += v
            squares += v * v
            count++
        }
        val mean = sum / count
        val deviation = sqrt(max(squares / count - mean * mean, 1e-10f))

        val dx = (if (px > N / 2) px - N else px) + refine(at(px - 1, py), peak, at(px + 1, py))
        val dy = (if (py > N / 2) py - N else py) + refine(at(px, py - 1), peak, at(px, py + 1))
        return Match(dx, dy, peak, (peak - mean) / deviation)
    }

    private fun at(x: Int, y: Int) = respRe[(y and (N - 1)) * N + (x and (N - 1))]

    private fun wrapDistance(a: Int, b: Int): Int = abs(a - b).let { min(it, N - it) }

    private fun refine(before: Float, peak: Float, after: Float): Float {
        val curvature = before - 2f * peak + after
        return if (abs(curvature) < 1e-9f) 0f else (0.5f * (before - after) / curvature).coerceIn(-0.5f, 0.5f)
    }

    private companion object {
        const val N = 64
        const val AREA = N * N
        const val HALF = (N - 1) / 2f
        const val CHANNELS = 5
        const val PADDING = 2.5f
        const val LABEL_SIGMA = 2.2f
        const val REGULARIZATION = 0.02f
        const val PEAK_RADIUS = 6
        const val MIN_BOX = 12f

        const val ADAPTIVE_RATE = 0.03f
        const val ANCHOR_RATE = 0.002f
        const val WEAK_PSR = 5.5f
        const val WEAK_PEAK = 0.25f
        const val WEAK_RATIO = 0.5f
        const val NEARBY_STEP = 0.8f
        const val REACQUIRE_MARGIN = 0.35f
        const val LEARN_MARGIN = 0.8f
        const val USUAL_PEAK_RATE = 0.05f
        const val LEARN_PEAK = 0.35f
        const val LEARN_RATIO = 0.7f
        const val WEAK_FRAMES_BEFORE_LOST = 4

        val SCALES = floatArrayOf(1f / 1.05f, 1.05f)
        const val SCALE_PENALTY = 0.985f
        const val SCALE_DAMPING = 0.5f
        const val MAX_SCALE_CHANGE = 3f

        const val SEARCH_STRIDE = 0.35f
        const val SEARCH_CELLS_PER_FRAME = 6
        const val REACQUIRE_COARSE_PEAK = 0.12f
        const val REACQUIRE_PEAK = 0.38f
        const val REACQUIRE_SIMILARITY = 0.45f
        const val REACQUIRE_PSR = 8f
    }
}
