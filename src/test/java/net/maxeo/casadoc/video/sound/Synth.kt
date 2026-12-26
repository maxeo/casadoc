package net.maxeo.casadoc.video.sound

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Segnali di prova costruiti al momento: un parlato finto a tratti e del rumore. */
object Synth {
    /** Tratti di parlato, in secondi: dal primo al secondo numero. */
    val talks = listOf(1.0 to 2.6, 3.4 to 5.2, 6.1 to 7.3, 8.2 to 9.8)
    const val SECONDS = 11.0

    private val vowels = listOf(
        doubleArrayOf(730.0, 1090.0, 2440.0), doubleArrayOf(270.0, 2290.0, 3010.0), doubleArrayOf(570.0, 840.0, 2410.0),
        doubleArrayOf(530.0, 1840.0, 2480.0), doubleArrayOf(300.0, 870.0, 2240.0),
    )

    fun talking(rate: Int, t: Double) = talks.any { t >= it.first && t < it.second }

    /** Voce finta: armoniche di 120–170 Hz modellate da tre formanti, a sillabe di ~200 ms, nei tratti di [talks]; picco ~0,3. */
    fun speech(rate: Int, seconds: Double = SECONDS): FloatArray {
        val n = (rate * seconds).toInt()
        val out = FloatArray(n)
        val phases = DoubleArray(40)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val talk = talks.firstOrNull { t >= it.first && t < it.second } ?: continue
            val local = t - talk.first
            val syllable = (local / .2).toInt()
            val inSyllable = local / .2 - syllable
            // sillabe con attacco e coda morbidi, e bordi del tratto sfumati
            val envelope = sin(PI * inSyllable).let { it * it } * minOf(1.0, local / .03, (talk.second - t) / .03) * (.6 + .4 * sin(1.7 * syllable))
            val f0 = 145 + 25 * sin(2 * PI * .7 * t) + 8 * sin(2 * PI * 5.5 * t)
            val formants = vowels[(syllable + talk.first.toInt()) % vowels.size]
            var x = 0.0
            for (h in 1..phases.size) {
                val f = f0 * h
                if (f > rate * .45) break
                phases[h - 1] += 2 * PI * f / rate
                var amp = 0.0
                for ((j, fc) in formants.withIndex()) {
                    val bw = 80.0 + 40 * j
                    amp += exp(-(f - fc) * (f - fc) / (2 * bw * bw)) / (1 + j)
                }
                amp += .15 / h
                x += amp * sin(phases[h - 1])
            }
            out[i] = (x * envelope * .12).toFloat()
        }
        return out
    }

    /** Rumore bianco gaussiano con deviazione [level]. */
    fun white(n: Int, level: Double, seed: Long = 7): FloatArray {
        val r = Random(seed)
        return FloatArray(n) { (r.nextGaussian() * level).toFloat() }
    }

    /** Rumore rosa (Paul Kellet), circa con deviazione [level]. */
    fun pink(n: Int, level: Double, seed: Long = 11): FloatArray {
        val r = Random(seed)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
        val out = FloatArray(n) {
            val w = r.nextGaussian()
            b0 = .99886 * b0 + w * .0555179; b1 = .99332 * b1 + w * .0750759; b2 = .96900 * b2 + w * .1538520
            b3 = .86650 * b3 + w * .3104856; b4 = .55000 * b4 - w * .5329522; b5 = -.7616 * b5 - w * .0168980
            val y = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * .5362
            b6 = w * .115926
            y.toFloat()
        }
        val scale = level / rms(out, 0, n)
        for (i in out.indices) out[i] = (out[i] * scale).toFloat()
        return out
    }

    fun plus(a: FloatArray, b: FloatArray) = FloatArray(a.size) { a[it] + b[it] }

    fun rms(x: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return sqrt(s / (to - from))
    }

    fun db(x: Double) = 20 * log10(x)

    fun sine(rate: Int, seconds: Double, frequency: Double, amplitude: Double) =
        FloatArray((rate * seconds).toInt()) { (amplitude * sin(2 * PI * frequency * it / rate)).toFloat() }
}
