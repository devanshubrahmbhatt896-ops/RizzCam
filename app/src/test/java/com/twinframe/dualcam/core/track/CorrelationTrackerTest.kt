package com.twinframe.dualcam.core.track

import java.util.Random
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrelationTrackerTest {
    private val width = 180
    private val height = 240

    /** Smooth colour noise, sampled continuously so subjects can move by fractions of a pixel. */
    private class Texture(seed: Long, private val cell: Float) {
        private val grid = Array(3) { FloatArray(64 * 64).also { g -> Random(seed + it * 977).let { r -> for (i in g.indices) g[i] = r.nextFloat() * 255f } } }
        fun at(x: Float, y: Float, c: Int): Float {
            val u = x / cell + 1000f
            val v = y / cell + 1000f
            val x0 = u.toInt(); val y0 = v.toInt()
            val fx = u - x0; val fy = v - y0
            fun g(i: Int, j: Int) = grid[c][(j and 63) * 64 + (i and 63)]
            return (g(x0, y0) * (1 - fx) + g(x0 + 1, y0) * fx) * (1 - fy) + (g(x0, y0 + 1) * (1 - fx) + g(x0 + 1, y0 + 1) * fx) * fy
        }
    }

    private val scenery = Texture(1, 14f)
    private val subject = Texture(2, 7f)
    private val cover = Texture(3, 11f)
    private val noise = Random(9)

    private fun render(
        x: Float, y: Float, size: Float = 36f, pan: Float = 0f, gain: Float = 1f,
        coverAt: Float? = null, visible: Boolean = true,
    ): RgbaFrame {
        val px = ByteArray(width * height * 4)
        for (j in 0 until height) for (i in 0 until width) {
            val u = (i - x) / size
            val v = (j - y) / size
            val covered = coverAt != null && kotlin.math.abs(i - coverAt) < 34
            for (c in 0 until 3) {
                val value = when {
                    covered -> cover.at(i.toFloat(), j.toFloat(), c)
                    visible && u * u + v * v < 0.25f -> subject.at(u * 36f + 200f, v * 36f + 200f, c)
                    else -> scenery.at(i + pan, j.toFloat(), c)
                }
                val noisy = value * gain + noise.nextGaussian().toFloat() * 5f
                px[(j * width + i) * 4 + c] = noisy.roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return RgbaFrame(width, height, px)
    }

    private fun assertOn(r: TrackResult, x: Float, y: Float, tolerance: Float, at: Int) {
        assertEquals("status at frame $at", TrackStatus.TRACKING, r.status)
        val error = hypot(r.centerX - x, r.centerY - y)
        assertTrue("frame $at is off by $error px", error < tolerance)
    }

    @Test fun `fft round trip restores the input`() {
        val fft = Fft2d(64)
        val random = Random(4)
        val input = FloatArray(4096) { random.nextFloat() }
        val re = input.copyOf()
        val im = FloatArray(4096)
        fft.forward(re, im)
        assertEquals(input.sum(), re[0], 0.5f)
        fft.inverse(re, im)
        for (i in input.indices) assertEquals(input[i], re[i], 1e-4f)
    }

    @Test fun `follows a moving subject over a panning background`() {
        val tracker = CorrelationTracker()
        fun x(t: Int) = 90f + 55f * sin(2 * PI * t / 90).toFloat()
        fun y(t: Int) = 120f + 60f * sin(2 * PI * t / 130).toFloat()
        tracker.start(render(x(0), y(0)), x(0), y(0), 36f)
        for (t in 1..240) assertOn(tracker.update(render(x(t), y(t), pan = t * 1.5f)), x(t), y(t), 5f, t)
    }

    @Test fun `survives exposure drift`() {
        val tracker = CorrelationTracker()
        tracker.start(render(60f, 100f), 60f, 100f, 36f)
        for (t in 1..100) assertOn(tracker.update(render(60f + t * 0.6f, 100f, gain = 1f - t * 0.006f)), 60f + t * 0.6f, 100f, 5f, t)
    }

    @Test fun `box grows as the subject approaches`() {
        val tracker = CorrelationTracker()
        tracker.start(render(90f, 120f), 90f, 120f, 36f)
        var last: TrackResult? = null
        for (t in 1..150) {
            last = tracker.update(render(90f, 120f, size = 36f * (1f + t * 0.005f)))
            assertOn(last, 90f, 120f, 6f, t)
        }
        assertTrue("box=${last!!.boxSize}", last.boxSize in 50f..76f)
    }

    @Test fun `reports loss behind an obstacle then finds the subject again`() {
        val tracker = CorrelationTracker()
        tracker.start(render(30f, 120f), 30f, 120f, 36f)
        var lost = false
        var recovered = -1
        for (t in 1..150) {
            val x = 30f + t * 0.8f
            val r = tracker.update(render(x, 120f, coverAt = 90f))
            if (r.status == TrackStatus.LOST) lost = true
            if (lost && r.status == TrackStatus.TRACKING && hypot(r.centerX - x, r.centerY - 120f) < 8f) recovered = t
        }
        assertTrue("occlusion was not reported", lost)
        assertTrue("last correct frame was $recovered", recovered >= 148)
    }

    @Test fun `does not invent a subject after it leaves`() {
        val tracker = CorrelationTracker()
        tracker.start(render(90f, 120f), 90f, 120f, 36f)
        for (t in 1..10) tracker.update(render(90f, 120f))
        var wrong = 0
        for (t in 1..120) {
            val r = tracker.update(render(0f, 0f, visible = false, pan = t * 1.0f))
            if (t > 10 && r.status == TrackStatus.TRACKING) wrong++
        }
        assertEquals("frames locked onto scenery", 0, wrong)
    }

    @Test fun `re-acquires far from where it vanished`() {
        val tracker = CorrelationTracker()
        tracker.start(render(40f, 50f), 40f, 50f, 36f)
        for (t in 1..10) tracker.update(render(40f, 50f))
        for (t in 1..20) tracker.update(render(0f, 0f, visible = false))
        var r: TrackResult? = null
        for (t in 1..15) r = tracker.update(render(140f, 190f))
        assertOn(r!!, 140f, 190f, 5f, 15)
    }

    @Test fun `pinning at the frame edge is safe`() {
        val tracker = CorrelationTracker()
        tracker.start(render(0f, 0f), -20f, 500f, 400f)
        repeat(10) { tracker.update(render(0f, 0f)) }
    }
}
