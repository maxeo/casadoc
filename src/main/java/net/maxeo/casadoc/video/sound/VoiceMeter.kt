package net.maxeo.casadoc.video.sound

import kotlin.math.log10

/**
 * Misura l'energia nella banda della voce (300–3400 Hz) di un audio mono, a finestre di [STEP] µs: un livello in dB per finestra.
 * Si dà a pezzi con [add]; tiene solo i livelli (50 al secondo).
 */
class VoiceMeter(val sampleRate: Int) {
    private val filters = listOf(
        Biquad.highPass(sampleRate, 1, 300.0), Biquad.highPass(sampleRate, 1, 300.0),
        Biquad.lowPass(sampleRate, 1, 3400.0), Biquad.lowPass(sampleRate, 1, 3400.0),
    )
    private var levels = FloatArray(256)
    private var count = 0
    private var sum = 0.0
    private var inWindow = 0
    private var seen = 0L
    private var end = boundary(1)

    /** Quante finestre complete ci sono. */
    val size get() = count

    private fun boundary(window: Int) = window * sampleRate.toLong() * STEP / 1_000_000

    fun add(samples: FloatArray, offset: Int, frames: Int) {
        for (i in offset until offset + frames) {
            var y = samples[i]
            for (f in filters) y = f.process(y, 0)
            sum += y * y
            inWindow++
            if (++seen == end) {
                push(if (sum <= 0) SILENCE else (10 * log10(sum / inWindow)).toFloat().coerceAtLeast(SILENCE))
                sum = 0.0
                inWindow = 0
                end = boundary(count + 1)
            }
        }
    }

    private fun push(level: Float) {
        if (count == levels.size) levels = levels.copyOf(count * 2)
        levels[count++] = level
    }

    fun levels(): FloatArray = levels.copyOf(count)

    companion object {
        /** 20 ms. */
        const val STEP = 20_000L

        /** Il livello del silenzio digitale. */
        const val SILENCE = -120f
    }
}
