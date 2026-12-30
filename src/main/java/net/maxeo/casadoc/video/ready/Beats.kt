package net.maxeo.casadoc.video.ready

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Quanto è forte un audio, un valore (da 0 a 1) ogni [HOP] microsecondi: si aggiungono i campioni man mano che arrivano dal file. */
class Loudness(private val rate: Int, private val channels: Int) {
    private var levels = FloatArray(1024)
    private var count = 0
    private var frame = 0L
    private var sum = 0.0
    private var inside = 0

    /** [samples] da -1 a 1, coi canali alternati; se ne usano i primi [size]. */
    fun add(samples: FloatArray, size: Int = samples.size) {
        var i = 0
        while (i + channels <= size) {
            var mono = 0f
            for (c in 0 until channels) mono += samples[i + c]
            mono /= channels
            val bar = (frame * PER_SECOND / rate).toInt()
            while (count < bar) close()
            sum += mono * mono
            inside++
            frame++
            i += channels
        }
    }

    private fun close() {
        if (count == levels.size) levels = levels.copyOf(count * 2)
        levels[count++] = if (inside == 0) 0f else sqrt(sum / inside).toFloat()
        sum = 0.0
        inside = 0
    }

    fun finish(): FloatArray {
        if (inside > 0) close()
        return levels.copyOf(count)
    }

    companion object {
        const val PER_SECOND = 100L
        const val HOP = 1_000_000L / PER_SECOND
    }
}

/** La griglia dei colpi di una musica: il primo a [phase] e poi uno ogni [period], in microsecondi. */
data class Beats(val period: Double, val phase: Double) {
    /** Il colpo numero [k], anche dopo la fine della musica ripetuta. */
    fun at(k: Long): Long = Math.round(phase + k * period)

    /** Il colpo più vicino a [time] fra [lo] e [hi]; null se in quel tratto non ce n'è. */
    fun near(time: Long, lo: Long, hi: Long): Long? {
        val first = ceil((lo - phase) / period).toLong()
        val last = Math.floor((hi - phase) / period).toLong()
        if (first > last) return null
        return at(Math.round((time - phase) / period).coerceIn(first, last))
    }

    companion object {
        private const val SHORTEST = 400
        /** Il battito si cerca fra 200 e 60 al minuto, in passi di 10 ms. */
        private const val FAST = 30
        private const val SLOW = 100
        private const val PREFERRED = 110.0

        /** I colpi di [levels] (vedi [Loudness]); null se la musica non ha un ritmo chiaro. */
        fun find(levels: FloatArray): Beats? {
            val n = levels.size
            if (n < SHORTEST) return null
            val onset = onsets(levels)
            // senza attacchi veri, come un tono fermo o il silenzio, non c'è niente da seguire
            val top = onset.sortedArray()[n - 1 - n / 100]
            if (top < 0.1f) return null
            val smooth = FloatArray(n) { i -> (onset[i] + 0.5f * (onset.getOrElse(i - 1) { 0f } + onset.getOrElse(i + 1) { 0f })) / 2 }
            val strength = DoubleArray(SLOW + 1)
            for (lag in FAST..SLOW) {
                var s = 0.0
                for (i in 0 until n - lag) s += smooth[i] * smooth[i + lag]
                strength[lag] = s / (n - lag)
            }
            var best = 0
            var score = 0.0
            for (lag in FAST..SLOW) {
                val octaves = log2(6000.0 / lag / PREFERRED)
                val weighted = strength[lag] * exp(-0.5 * octaves * octaves)
                if (weighted > score) {
                    score = weighted
                    best = lag
                }
            }
            if (best == 0) return null
            // se anche a metà distanza i colpi tornano, il battito è quello più svelto
            val half = (best / 2 - 2..best / 2 + 2).filter { it >= FAST }.maxByOrNull { strength[it] }
            if (half != null && strength[half] >= 0.6 * strength[best]) best = half
            return grid(smooth, best)
        }

        /** Periodo e fase precisi intorno a [lag], e se la griglia cade davvero sugli attacchi. */
        private fun grid(s: FloatArray, lag: Int): Beats? {
            val n = s.size
            fun value(at: Double): Double {
                val i = at.toInt()
                if (i >= n - 1) return s[n - 1].toDouble()
                val part = at - i
                return s[i] * (1 - part) + s[i + 1] * part
            }
            var bestPeriod = lag.toDouble()
            var bestPhase = 0.0
            var bestMean = -1.0
            var p = lag - 2.0
            while (p <= lag + 2.0) {
                var phase = 0.0
                while (phase < p) {
                    var sum = 0.0
                    var count = 0
                    var t = phase
                    while (t < n) {
                        sum += value(t)
                        count++
                        t += p
                    }
                    if (sum / count > bestMean) {
                        bestMean = sum / count
                        bestPeriod = p
                        bestPhase = phase
                    }
                    phase += 0.5
                }
                p += 0.02
            }
            val overall = s.sum().toDouble() / n
            if (overall <= 0 || bestMean < 2.5 * overall) return null
            // e la maggior parte dei colpi ci deve essere, non pochi fortissimi
            var hit = 0
            var all = 0
            var t = bestPhase
            while (t < n) {
                val at = t.roundToInt()
                var peak = 0f
                for (i in at - 3..at + 3) if (i in 0 until n) peak = maxOf(peak, s[i])
                if (peak >= 0.25 * bestMean) hit++
                all++
                t += bestPeriod
            }
            if (hit < all * 0.55) return null
            return Beats(bestPeriod * Loudness.HOP, bestPhase * Loudness.HOP)
        }

        /** Di quanto sale il volume da un passo all'altro, tolta la media intorno. */
        private fun onsets(levels: FloatArray): FloatArray {
            val n = levels.size
            val soft = FloatArray(n) { ln(1f + 100f * levels[it]) }
            val rise = FloatArray(n) { maxOf(0f, soft[it] - if (it == 0) 0f else soft[it - 1]) }
            val sums = DoubleArray(n + 1)
            for (i in 0 until n) sums[i + 1] = sums[i] + rise[i]
            return FloatArray(n) { i ->
                val from = maxOf(0, i - 50)
                val to = minOf(n, i + 51)
                maxOf(0f, rise[i] - ((sums[to] - sums[from]) / (to - from)).toFloat())
            }
        }
    }
}
