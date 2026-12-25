// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

private const val PARTS = 64                 // posti per le partizioni: al massimo 62 nei blocchi lunghi
private const val BINS = 513
private const val SHORT_BINS = 129
private const val SCALE = 35184372088832.0   // 2^45: tiene i quadrati piccoli fuori dai Float denormalizzati, lentissimi
private const val TINY = 7.888609e-31f       // 2^-100
private const val KNOWN = 3.7778932e22f      // 2^75

/** Soglia sotto il rumore, 5,5 dB; per i toni la lettera della norma toglie fino ad altri 10 dB. */
private val NOISE_RATIO = exp2(-5.5 * 0.3321928094887362)

private val LONG_WINDOW = FloatArray(1024) { (0.5 * 1.632993161855452 * SCALE * (1 - cosTurn(it))).toFloat() }
private val SHORT_WINDOW = FloatArray(256) { LONG_WINDOW[4 * it] }

/** 10^0,299 x^(0,43 ln 10 - 1) sull'intervallo che serve: la tonalità e la soglia della norma in una sola potenza. */
private val TONAL = floatArrayOf(2.0819187f, -0.95950425f, 9.036481f, -59.354416f, 254.04486f, -694.81525f, 1168.0415f, -1097.6096f, 440.8285f)
private val LOG2F = FloatArray(LOG2.size) { LOG2[it].toFloat() }
private val LEAST_CHAOS = exp(-1.299 / 0.43).toFloat()
private val MOST_CHAOS = exp(-0.299 / 0.43).toFloat()

private fun horner(x: Float, c: FloatArray): Float {
    var v = c.last()
    for (i in c.size - 2 downTo 0) v = x * v + c[i]
    return v
}

/** Le partizioni del modello: tratti di spettro larghi al massimo un terzo di Bark, con soglia in quiete e diffusione del mascheramento. */
private class Partitions(rate: Int, short: Boolean) {
    val first: IntArray                      // la prima riga di Fourier di ogni partizione, e in fondo il totale
    val count: Int
    private val spread: Array<FloatArray>    // [da][a]
    private val weight: FloatArray
    private val quiet: FloatArray
    private val lines: FloatArray
    private val bandParts: Array<IntArray>   // le partizioni che toccano ogni banda…
    private val bandShares: Array<DoubleArray> // …e quanta parte della loro energia ci cade
    private val sums = Array(4) { FloatArray(PARTS) }

    init {
        val size = if (short) 256 else 1024
        val bins = size / 2 + 1
        val hz = DoubleArray(bins) { (if (it == 0) 0.5 else it.toDouble()) * RATES[rate] / size }
        val partOf = IntArray(bins)
        val starts = mutableListOf(0)
        for (i in 1 until bins) {
            if (bark(hz[i]) - bark(hz[starts.last()]) > 1.0 / 3) starts += i
            partOf[i] = starts.size - 1
        }
        count = starts.size
        first = IntArray(count + 1) { if (it < count) starts[it] else bins }
        lines = FloatArray(count) { (first[it + 1] - first[it]).toFloat() }
        val center = DoubleArray(count) { (bark(hz[first[it]]) + bark(hz[first[it + 1] - 1])) / 2 }
        val share = Array(count) { from -> DoubleArray(count) { to -> spreading(center[to] - center[from]) } }
        spread = Array(count) { from -> FloatArray(count) { share[from][it].toFloat() } }
        weight = FloatArray(count) { to -> (1 / (0 until count).sumOf { share[it][to] } * NOISE_RATIO).toFloat() }
        // un seno a piena scala vale 96 dB; la somma della finestra di Hann a energia 1 è size/2 * sqrt(8/3)
        val full = (sqrt(8.0 / 3) * size / 4).pow(2)
        quiet = FloatArray(count) { b -> ((first[b] until first[b + 1]).sumOf { full * 10.0.pow((quietDb(hz[it]) - 96) / 10) } * SCALE * SCALE).toFloat() }

        val layout = BandLayout.of(if (short) SHORT else LONG, rate)
        val n = layout.base.sum()
        val ofLine = IntArray(n) { partOf[minOf(((it + 0.5) * size / (2 * n) + 0.5).toInt(), bins - 1)] }
        val total = IntArray(count).also { t -> ofLine.forEach { t[it]++ } }
        var from = 0
        val inBand = layout.base.map { w -> ofLine.slice(from until from + w).groupingBy { it }.eachCount().toSortedMap().also { from += w } }
        bandParts = Array(inBand.size) { inBand[it].keys.toIntArray() }
        bandShares = Array(inBand.size) { b -> inBand[b].map { (p, c) -> c.toDouble() / total[p] / (SCALE * SCALE) }.toDoubleArray() }
    }

    fun sum(x: FloatArray, from: Int, out: FloatArray, to: Int) {
        for (b in 0 until count) {
            var i = from + first[b]
            val end = from + first[b + 1]
            var s0 = 0f; var s1 = 0f; var s2 = 0f; var s3 = 0f
            while (i + 4 <= end) {
                s0 += x[i]; s1 += x[i + 1]; s2 += x[i + 2]; s3 += x[i + 3]
                i += 4
            }
            var s = (s0 + s1) + (s2 + s3)
            while (i < end) s += x[i++]
            out[to + b] = s
        }
    }

    /** L'energia [e], da [at] in poi, diffusa sulle partizioni vicine. */
    private fun spread(e: FloatArray, at: Int, out: FloatArray) {
        for (s in sums) s.fill(0f)
        for (from in 0 until count) {
            val s = sums[from and 3]
            val row = spread[from]
            val v = e[at + from]
            for (b in 0 until count) s[b] += row[b] * v
        }
        for (b in 0 until count) out[b] = (sums[0][b] + sums[1][b]) + (sums[2][b] + sums[3][b])
    }

    private val energy = FloatArray(PARTS)
    private val chaos = FloatArray(PARTS)

    /** Soglia di mascheramento con la tonalità e il limite contro il pre-eco rispetto alla soglia di prima [prev]. */
    fun threshold(e: FloatArray, prev: FloatArray, out: FloatArray) {
        spread(e, 0, energy)
        spread(e, PARTS, chaos)
        for (b in 0 until count) {
            val c = minOf(maxOf(chaos[b] / maxOf(energy[b], TINY), LEAST_CHAOS), MOST_CHAOS)
            val raw = energy[b] * weight[b] * (horner(c, TONAL) * c)
            out[b] = maxOf(minOf(raw, prev[b] + prev[b]), quiet[b])
        }
    }

    /** Soglia di una finestra corta: senza storia non c'è né tonalità né limite. */
    fun threshold(e: FloatArray, out: FloatArray) {
        spread(e, 0, energy)
        for (b in 0 until count) out[b] = maxOf(energy[b] * weight[b], quiet[b])
    }

    /** Energia e soglia dalle partizioni alle bande. */
    fun toBands(e: FloatArray, threshold: FloatArray, energy: DoubleArray, allowed: DoubleArray, at: Int, stride: Int) {
        for (s in bandParts.indices) {
            var x = 0.0
            var y = 0.0
            for (i in bandParts[s].indices) {
                x += e[bandParts[s][i]].toDouble() * bandShares[s][i]
                y += threshold[bandParts[s][i]].toDouble() * bandShares[s][i]
            }
            energy[at + s * stride] = x
            allowed[at + s * stride] = y
        }
    }

    /** Entropia percettiva in bit (J. D. Johnston, 1988). */
    fun entropy(e: FloatArray, threshold: FloatArray): Double {
        var sum = 0.0
        for (b in 0 until count) {
            val q = maxOf(e[b] / threshold[b], 1f).toRawBits()
            val y = (q and 0x7fffff).toFloat() / 8388608f
            sum += (lines[b] * ((q ushr 23).toFloat() - 127f + horner(y, LOG2F) * y)).toDouble()
        }
        return sum
    }

    private companion object {
        /** Soglia in quiete di Terhardt, limitata a 70 dB. */
        fun quietDb(hz: Double): Double {
            val k = hz / 1000
            return minOf(3.64 * k.pow(-0.8) - 6.5 * exp(-0.6 * (k - 3.3) * (k - 3.3)) + 1e-3 * k * k * k * k, 70.0)
        }

        /** Diffusione di Schroeder con la correzione del modello 2, a distanza [dz] in Bark. */
        fun spreading(dz: Double): Double {
            val t = dz - 0.5
            val dip = if (dz in 0.5..2.5) 8 * minOf(t * t - 2 * t, 0.0) else 0.0
            val db = dip + 15.811389 + 7.5 * (dz + 0.474) - 17.5 * sqrt(1 + (dz + 0.474) * (dz + 0.474))
            return if (db > -100) 10.0.pow(db / 10) else 0.0
        }
    }
}

/** Quello che il modello dice di un granulo: per banda l'energia e il rumore che la maschera, e l'entropia. */
internal class PsyResult {
    val energy = DoubleArray(22)
    val allowed = DoubleArray(22)
    var entropy = 0.0
    val shortEnergy = DoubleArray(39)
    val shortAllowed = DoubleArray(39)
    var shortEntropy = 0.0
}

/** Il modello psicoacustico 2 della norma (allegato D.2.4), sui segnali sinistro, destro, somma e differenza (0, 1, 2, 3). */
internal class PsyModel(rate: Int) {
    private class History {
        /** Ultimi tre spettri: versore reale, versore immaginario e modulo di ogni riga. */
        val spectra = Array(3) { FloatArray(3 * BINS) }
        var newest = 0
        val thresholds = Array(2) { FloatArray(PARTS).also { t -> if (it == 0) t.fill(1.329228e36f) } } // 2^120: all'inizio non limita
        var last = 0
    }

    private val long = Partitions(rate, false)
    private val short = Partitions(rate, true)
    private val fft = RealFft(1024)
    private val shortFft = RealFft(256)
    private val history = Array(4) { History() }
    private val spectra = Array(4) { FloatArray(2 * BINS) }
    private val shortSpectra = Array(3) { Array(4) { FloatArray(2 * SHORT_BINS) } } // [finestra][segnale]
    private val energy = FloatArray(2 * BINS)
    private val parts = FloatArray(2 * PARTS)
    private val shortThreshold = FloatArray(PARTS)

    /** Analizza la finestra di 1024 campioni che parte da [from]; [isShort] dice quali segnali vogliono anche i blocchi corti. */
    fun analyze(pcm: Array<FloatArray>, from: Int, isShort: BooleanArray, out: Array<PsyResult>) {
        val stereo = pcm.size == 2
        val mixed = stereo && (isShort[2] || isShort[3])
        for (ch in pcm.indices) {
            fft.forward(pcm[ch], from, LONG_WINDOW, spectra[ch], BINS)
            if (isShort[ch] || mixed) for (w in 0 until 3) shortFft.forward(pcm[ch], from + 192 + 192 * w, SHORT_WINDOW, shortSpectra[w][ch], SHORT_BINS)
        }
        if (stereo) midSide(spectra)
        if (mixed) for (s in shortSpectra) midSide(s)
        for (i in 0 until if (stereo) 4 else 1) {
            analyzeLong(i, stereo, out[i])
            if (isShort[i]) analyzeShort(i, stereo, out[i])
        }
    }

    private fun midSide(s: Array<FloatArray>) {
        for (i in s[0].indices) {
            s[2][i] = (s[0][i] + s[1][i]) * 0.70710678f
            s[3][i] = (s[0][i] - s[1][i]) * 0.70710678f
        }
    }

    /** L'entropia serve solo a scegliere fra stereo separato e somma/differenza. */
    private fun analyzeLong(signal: Int, entropy: Boolean, out: PsyResult) {
        val h = history[signal]
        val next = (h.newest + 1) % 3
        unpredictability(spectra[signal], h.spectra[h.newest], h.spectra[(h.newest + 2) % 3], h.spectra[next])
        h.newest = next
        long.sum(energy, 0, parts, 0)
        long.sum(energy, BINS, parts, PARTS)
        val threshold = h.thresholds[1 - h.last]
        long.threshold(parts, h.thresholds[h.last], threshold)
        h.last = 1 - h.last
        long.toBands(parts, threshold, out.energy, out.allowed, 0, 1)
        out.entropy = if (entropy) long.entropy(parts, threshold) else 0.0
    }

    private fun analyzeShort(signal: Int, entropy: Boolean, out: PsyResult) {
        out.shortEntropy = 0.0
        for (w in 0 until 3) {
            val s = shortSpectra[w][signal]
            for (i in 0 until SHORT_BINS) energy[i] = s[i] * s[i] + s[SHORT_BINS + i] * s[SHORT_BINS + i]
            short.sum(energy, 0, parts, 0)
            short.threshold(parts, shortThreshold)
            short.toBands(parts, shortThreshold, out.shortEnergy, out.shortAllowed, w, 3)
            if (entropy) out.shortEntropy += short.entropy(parts, shortThreshold)
        }
    }

    /**
     * L'energia di ogni riga e, dopo [BINS] posti, la stessa pesata per quanto la riga si scosta da quella prevista dai due spettri prima, [h1] e
     * [h2]: vicino a zero per un tono, a uno per il rumore. In [h0] va lo spettro di adesso.
     */
    private fun unpredictability(spectrum: FloatArray, h1: FloatArray, h2: FloatArray, h0: FloatArray) {
        for (i in 0 until BINS) {
            val re = spectrum[i]
            val im = spectrum[BINS + i]
            val re1 = h1[i]; val im1 = h1[BINS + i]; val r1 = h1[2 * BINS + i]
            val re2 = h2[i]; val im2 = h2[BINS + i]; val r2 = h2[2 * BINS + i]
            val e = re * re + im * im
            val r = sqrt(e)
            val known = minOf(minOf(r1, r2) * KNOWN, 1f) // 0 finché manca la storia
            val rp = (r1 + r1 - r2) * known
            val cos2 = re1 * re1 - im1 * im1
            val sin2 = (re1 + re1) * im1
            val dRe = re - rp * (cos2 * re2 + sin2 * im2)
            val dIm = im - rp * (sin2 * re2 - cos2 * im2)
            val distance = sqrt(dRe * dRe + dIm * dIm)
            val c = minOf(distance / maxOf(r + Math.abs(rp), TINY), 1f)
            energy[i] = e
            energy[BINS + i] = c * e
            val inverse = 1f / maxOf(r, TINY)
            h0[i] = re * inverse
            h0[BINS + i] = im * inverse
            h0[2 * BINS + i] = r
        }
    }
}
