package net.maxeo.casadoc.video.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Filtro del secondo ordine (formule di Robert Bristow-Johnson), con uno stato per canale. */
internal class Biquad private constructor(
    private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double, channels: Int,
) {
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)

    fun process(x: Float, channel: Int): Float {
        val y = b0 * x + z1[channel]
        z1[channel] = b1 * x - a1 * y + z2[channel]
        z2[channel] = b2 * x - a2 * y
        return y.toFloat()
    }

    fun reset() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    companion object {
        private fun omega(sampleRate: Int, frequency: Double) = 2 * PI * frequency.coerceAtMost(.45 * sampleRate) / sampleRate

        private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double, channels: Int) =
            Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0, channels)

        fun highPass(sampleRate: Int, channels: Int, frequency: Double, q: Double = .7071): Biquad {
            val w = omega(sampleRate, frequency)
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha, channels)
        }

        fun lowPass(sampleRate: Int, channels: Int, frequency: Double, q: Double = .7071): Biquad {
            val w = omega(sampleRate, frequency)
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            return make((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha, channels)
        }

        /** Alza o abbassa di [db] tutto quello che sta sotto [frequency]. */
        fun lowShelf(sampleRate: Int, channels: Int, frequency: Double, db: Double): Biquad {
            val w = omega(sampleRate, frequency)
            val a = 10.0.pow(db / 40)
            val c = cos(w)
            val s = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
            return make(a * (a + 1 - (a - 1) * c + s), 2 * a * (a - 1 - (a + 1) * c), a * (a + 1 - (a - 1) * c - s), a + 1 + (a - 1) * c + s, -2 * (a - 1 + (a + 1) * c), a + 1 + (a - 1) * c - s, channels)
        }

        /** Lo stesso con quello che sta sopra. */
        fun highShelf(sampleRate: Int, channels: Int, frequency: Double, db: Double): Biquad {
            val w = omega(sampleRate, frequency)
            val a = 10.0.pow(db / 40)
            val c = cos(w)
            val s = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
            return make(a * (a + 1 + (a - 1) * c + s), -2 * a * (a - 1 + (a + 1) * c), a * (a + 1 + (a - 1) * c - s), a + 1 - (a - 1) * c + s, 2 * (a - 1 - (a + 1) * c), a + 1 - (a - 1) * c - s, channels)
        }

        fun peak(sampleRate: Int, channels: Int, frequency: Double, q: Double, db: Double): Biquad {
            val w = omega(sampleRate, frequency)
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a = 10.0.pow(db / 40)
            return make(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a, channels)
        }
    }
}
