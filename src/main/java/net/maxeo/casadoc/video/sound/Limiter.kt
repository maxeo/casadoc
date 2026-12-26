package net.maxeo.casadoc.video.sound

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Un guadagno in dB (da -20 a +12) e poi un limitatore di picco che non fa mai superare [ceiling]. Senza latenza: quando un picco
 * sfonderebbe il tetto il guadagno scende subito, resta giù un attimo e risale piano (circa 100 ms).
 */
class Limiter(val sampleRate: Int, val channels: Int, gainDb: Float = 0f, private val ceiling: Float = CEILING) {
    private val gain = 10f.pow(gainDb.coerceIn(-20f, 12f) / 20)
    private val release = exp(-1.0 / (.1 * sampleRate)).toFloat()
    private val hold = (sampleRate * .01).toInt()
    private var envelope = 1f
    private var held = 0

    /** Sul posto: [frames] fotogrammi interleaved da [offset]. */
    fun process(samples: FloatArray, offset: Int, frames: Int) {
        var i = offset
        repeat(frames) {
            var peak = 0f
            for (c in 0 until channels) peak = maxOf(peak, abs(samples[i + c]))
            peak *= gain
            val need = if (peak > ceiling) ceiling / peak else 1f
            if (need <= envelope) {
                envelope = need
                held = hold
            } else if (held > 0) held--
            else envelope = need - (need - envelope) * release
            val g = gain * envelope
            for (c in 0 until channels) {
                samples[i] = (samples[i] * g).coerceIn(-ceiling, ceiling)
                i++
            }
        }
    }

    fun reset() {
        envelope = 1f
        held = 0
    }

    companion object {
        /** -1 dBFS. */
        const val CEILING = .8913f
    }
}
