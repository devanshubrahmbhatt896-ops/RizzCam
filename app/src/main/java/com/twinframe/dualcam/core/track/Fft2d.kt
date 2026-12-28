package com.twinframe.dualcam.core.track

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place radix-2 2D FFT for square [size]×[size] planes, where [size] is a power of two. */
internal class Fft2d(val size: Int) {
    private val cosTable = FloatArray(size / 2) { cos(2.0 * PI * it / size).toFloat() }
    private val sinTable = FloatArray(size / 2) { sin(2.0 * PI * it / size).toFloat() }
    private val reversed = IntArray(size)

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two." }
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) reversed[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun forward(re: FloatArray, im: FloatArray) = transform(re, im, inverse = false)

    fun inverse(re: FloatArray, im: FloatArray) {
        transform(re, im, inverse = true)
        val scale = 1f / (size * size)
        for (i in re.indices) {
            re[i] *= scale
            im[i] *= scale
        }
    }

    private fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (row in 0 until size) line(re, im, row * size, 1, inverse)
        for (col in 0 until size) line(re, im, col, size, inverse)
    }

    private fun line(re: FloatArray, im: FloatArray, start: Int, stride: Int, inverse: Boolean) {
        for (i in 0 until size) {
            val j = reversed[i]
            if (j > i) {
                val a = start + i * stride
                val b = start + j * stride
                val r = re[a]; re[a] = re[b]; re[b] = r
                val m = im[a]; im[a] = im[b]; im[b] = m
            }
        }
        var span = 2
        while (span <= size) {
            val half = span / 2
            val tableStep = size / span
            var block = 0
            while (block < size) {
                for (k in 0 until half) {
                    val wr = cosTable[k * tableStep]
                    val wi = if (inverse) sinTable[k * tableStep] else -sinTable[k * tableStep]
                    val a = start + (block + k) * stride
                    val b = a + half * stride
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                block += span
            }
            span *= 2
        }
    }
}
