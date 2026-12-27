package net.maxeo.casadoc.export

import net.maxeo.casadoc.retouch.StripWriter
import kotlin.math.pow
import kotlin.math.roundToInt

/** Porta in sRGB i punti di un'immagine in Display P3: quello che ne esce lo leggono tutti uguale. */
class ToSrgb(private val next: StripWriter, private val width: Int) : StripWriter {
    private var held = IntArray(0)

    override fun rows(pixels: IntArray, count: Int) {
        val n = width * count
        if (held.size < n) held = IntArray(n)
        for (i in 0 until n) held[i] = convert(pixels[i])
        next.rows(held, count)
    }

    override fun finish() = next.finish()

    companion object {
        private val linear = FloatArray(256) { val v = it / 255.0; (if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)).toFloat() }
        private val back = ByteArray(4097) { val v = it / 4096.0; ((if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055) * 255).roundToInt().toByte() }

        private fun gamma(v: Float) = back[(v.coerceIn(0f, 1f) * 4096 + 0.5f).toInt()].toInt() and 255

        fun convert(p: Int): Int {
            val r = linear[p and 255]
            val g = linear[p shr 8 and 255]
            val b = linear[p shr 16 and 255]
            return gamma(1.2249402f * r - 0.2249402f * g) or (gamma(-0.0420570f * r + 1.0420570f * g) shl 8) or
                (gamma(-0.0196376f * r - 0.0786361f * g + 1.0982737f * b) shl 16) or (p and 0xff000000.toInt())
        }
    }
}
