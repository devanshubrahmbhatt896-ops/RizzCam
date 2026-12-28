package com.twinframe.dualcam.core.reframe

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReframeTest {
    private val masters = listOf(3f / 4f, 9f / 16f, 4f / 3f, 16f / 9f)

    @Test fun `crops always have the requested shape and fit the master`() {
        for (aspect in masters) for (format in FrameFormat.entries) for (scale in listOf(1f, 0.75f, 0.5f)) {
            val size = FrameGeometry.cropSize(aspect, format, scale)
            assertTrue(size.width <= 1f && size.height <= 1f)
            assertEquals(format.ratio, size.width * aspect / size.height, 1e-3f)
        }
    }

    @Test fun `clamping never throws and keeps the crop inside`() {
        for (aspect in masters) for (format in FrameFormat.entries) for (scale in listOf(1f, 0.5f)) {
            val size = FrameGeometry.cropSize(aspect, format, scale)
            for (v in listOf(-5f, 0f, 0.3f, 1f, 9f, Float.NaN)) {
                val c = FrameGeometry.clamp(CropCenter(v, v), size)
                assertTrue(c.x - size.width / 2 >= -1e-6f && c.x + size.width / 2 <= 1f + 1e-6f)
                assertTrue(c.y - size.height / 2 >= -1e-6f && c.y + size.height / 2 <= 1f + 1e-6f)
            }
        }
    }

    @Test fun `output sizes are exact and even`() {
        // Upright 2880x2160 master.
        assertEquals(1620 to 2880, FrameGeometry.outputPixels(2160, 2880, FrameGeometry.cropSize(0.75f, FrameFormat.PORTRAIT)))
        assertEquals(2160 to 1214, FrameGeometry.outputPixels(2160, 2880, FrameGeometry.cropSize(0.75f, FrameFormat.LANDSCAPE)))
        // Upright 3840x2160 master: portrait uses every pixel.
        assertEquals(2160 to 3840, FrameGeometry.outputPixels(2160, 3840, FrameGeometry.cropSize(9f / 16f, FrameFormat.PORTRAIT)))
    }

    @Test fun `follower settles on the subject without overshoot`() {
        val size = CropSize(0.4f, 0.4f)
        val follower = WindowFollower().apply { reset(CropCenter(0.3f, 0.5f)) }
        var previous = 0.3f
        var c = CropCenter.Middle
        repeat(180) {
            c = follower.step(CropCenter(0.7f, 0.5f), size, 1 / 60f)
            assertTrue("moved backwards", c.x >= previous - 1e-5f)
            assertTrue("overshot", c.x <= 0.7f + 1e-4f)
            previous = c.x
        }
        assertEquals(0.7f, c.x, 0.4f * 0.03f + 0.002f)
    }

    @Test fun `follower ignores jitter and stays still`() {
        val follower = WindowFollower().apply { reset(CropCenter.Middle) }
        repeat(200) {
            val c = follower.step(CropCenter(0.5f + if (it % 2 == 0) 0.008f else -0.008f, 0.5f), CropSize(0.4f, 0.4f), 1 / 60f)
            assertEquals(0.5f, c.x, 1e-6f)
        }
    }

    @Test fun `follower stays inside and stops when the subject is lost`() {
        val size = CropSize(0.75f, 1f)
        val follower = WindowFollower().apply { reset(CropCenter.Middle) }
        var c = CropCenter.Middle
        repeat(300) { c = follower.step(CropCenter(1f, 0f), size, 1 / 30f) }
        assertEquals(0.625f, c.x, 0.03f)
        assertEquals(0.5f, c.y, 0f)
        repeat(200) { follower.step(null, size, 1 / 60f) }
        val rest = follower.step(null, size, 1 / 60f)
        assertTrue(abs(rest.x - follower.step(null, size, 1 / 60f).x) < 1e-5f)
    }

    @Test fun `path lines up with the recording and holds its ends`() {
        val recorder = ReframePath.Recorder()
        val ms = 1_000_000L
        for (i in 0..100) recorder.add(1_000 * ms + i * 10 * ms, CropCenter(0.2f + i * 0.005f, 0.5f))
        // Recording really began at 1200 ms; status events arrive with 40, 90 and 60 ms of delay.
        recorder.onProgress(1_340 * ms, 100 * ms)
        recorder.onProgress(1_590 * ms, 300 * ms)
        recorder.onProgress(1_860 * ms, 600 * ms)
        val path = recorder.build(mirrored = false)
        assertFalse(path.isStationary)
        assertEquals(0.2f + 0.12f, path.centerAt(0).x, 1e-3f)
        assertEquals(0.2f, path.centerAt(-9_000_000).x, 0f)
        assertEquals(0.7f, path.centerAt(60_000_000).x, 1e-6f)
    }

    @Test fun `a pause is held rather than turned into a slow drift`() {
        val recorder = ReframePath.Recorder()
        for (i in 0..1000) recorder.add(i * 1_000_000L + 1, CropCenter(0.3f, 0.5f))
        recorder.add(1_010_000_001L, CropCenter(0.6f, 0.5f))
        val path = recorder.build(mirrored = false)
        assertEquals(0.3f, path.centerAt(990_000).x, 1e-6f)
        assertEquals(0.6f, path.centerAt(1_100_000).x, 1e-6f)
    }

    @Test fun `selfie preview positions are flipped for the file`() {
        val recorder = ReframePath.Recorder()
        recorder.add(1, CropCenter(0.2f, 0.4f))
        assertEquals(CropCenter(0.8f, 0.4f), recorder.build(mirrored = true).centerAt(0))
        assertEquals(CropCenter.Middle, ReframePath.Recorder().build(mirrored = true).centerAt(0))
    }

    @Test
    fun `path stays in sync when the encoder runs seconds behind`() {
        val recorder = ReframePath.Recorder()
        val start = 50_000_000_000L
        for (ms in 0..10_000L step 16) {
            val x = if (ms < 7_000) 0.3f else 0.7f
            recorder.add(start + ms * 1_000_000, CropCenter(x, 0.5f))
            // Only 60% of real time is encoded so far.
            if (ms % 500 == 0L && ms > 4_000) recorder.onProgress(start + ms * 1_000_000, (ms - 4_000) * 600_000)
        }
        recorder.onProgress(start + 10_000L * 1_000_000, 10_000L * 1_000_000)

        val path = recorder.build(mirrored = false)
        assertEquals(0.3f, path.centerAt(6_900_000).x, 1e-3f)
        assertEquals(0.7f, path.centerAt(7_100_000).x, 1e-3f)
    }
}
