package net.maxeo.casadoc.video.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** FFT complessa radix-2, sul posto; [size] è una potenza di due. */
internal class Fft(private val size: Int) {
    private val levels = Integer.numberOfTrailingZeros(size)
    private val cos = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sin = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
    private val reversed = IntArray(size) { Integer.reverse(it) ushr (32 - levels) }

    init {
        require(size >= 2 && size and (size - 1) == 0)
    }

    fun forward(re: FloatArray, im: FloatArray) = run(re, im, -1f)

    /** Con la divisione per [size]. */
    fun inverse(re: FloatArray, im: FloatArray) {
        run(re, im, 1f)
        val scale = 1f / size
        for (i in 0 until size) {
            re[i] *= scale
            im[i] *= scale
        }
    }

    private fun run(re: FloatArray, im: FloatArray, sign: Float) {
        for (i in 0 until size) {
            val j = reversed[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var half = 1
        while (half < size) {
            val stride = size / (half * 2)
            var start = 0
            while (start < size) {
                for (k in 0 until half) {
                    val wr = cos[k * stride]
                    val wi = sign * sin[k * stride]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                start += half * 2
            }
            half *= 2
        }
    }
}
