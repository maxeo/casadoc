// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import kotlin.math.abs
import kotlin.math.sqrt

internal const val GAIN_BASE = 214           // il global_gain del passo 1
private const val MAX_QUANT = 8206           // 15 + 2^13 - 1: il valore più grande che i codici sanno scrivere
private const val ROUNDING = 0.4054          // arrotondamento della legge di potenza, 0,5 - 0,0946
private const val Q_MIN = GAIN_BASE - 255
private const val Q_TOP = Q_MIN + 255 + 116  // 116: l'amplificazione più grande che i fattori di scala danno a una banda
private const val FIT_MAX = 165505.87282897264 // il valore scalato più grande che resta entro MAX_QUANT
internal const val STEPS_PER_FOLD = 25       // passi di guadagno per e volte i bit, all'incirca

// Il quantizzatore veloce lavora in Float; QUANT_HI e il passo un filo largo segnalano le righe così vicine al confine da rifarle in Double.
private const val QUANT_HI = -0.094599985f
private const val QUANT_LO = -0.09460003f
private const val QUANT_TOP = MAX_QUANT + 0.25f
private const val QUANT_KEEP = 1 - 1f / (1 shl 19)
private const val ROUND_BASE = 8388608f      // 2^23: sommandolo restano gli interi
private const val MARGIN = 9.0 / (1 shl 24)

/** 2^(q/4). */
private val STEP = DoubleArray(Q_TOP - Q_MIN + 1) {
    val q = it + Q_MIN
    Math.scalb(doubleArrayOf(1.0, 1.189207115002721, 1.4142135623730951, 1.681792830507429)[q and 3], q shr 2)
}
private val AMP_STEP = FloatArray(117) { exp2(3 * it / 16.0).toFloat() }
private val STEP_HI = FloatArray(Q_TOP - Q_MIN + 1) { (exp2(3 * (it + Q_MIN) / 16.0) * (1 + MARGIN)).toFloat() }
private val STEP_LO = FloatArray(256) { (exp2(3 * (GAIN_BASE - it) / 16.0) * (1 - MARGIN)).toFloat() }

// Un minimo dei bit di una coppia, in ottavi di bit, che si calcola senza quantizzare: evita quasi tutte le prove di guadagno a vuoto.
private const val BOUND_UNIT = 8
private val BOUND_SMALL = intArrayOf(0, 24, 40, 56, 24, 32, 48, 56, 40, 48, 56, 64, 56, 56, 64, 64)
private val BOUND_EXTRA = intArrayOf(0, 0, 0, 0, 8, 8, 8, 12, 12, 16, 16, 16, 16, 16, 16, 16)
private val BOUND_LOW = intArrayOf(0, 16, 24, 24, 32, 32, 32, 32, 40, 40, 40, 40, 40, 40, 40, 40)
private val BOUND_HIGH = intArrayOf(0, 48, 64, 64, 64, 64, 64, 64, 80, 80, 80, 80, 80, 80, 80, 80)

private fun lineBound(m: Int): Int {
    if (m <= 30) return BOUND_EXTRA[minOf(m, 15)]
    val h = minOf((m - 15) shr 4, 255)
    return BOUND_EXTRA[15] + maxOf(BOUND_LOW[h and 15], BOUND_HIGH[h shr 4])
}

private fun magnitude(p: Float) = (p + QUANT_LO + ROUND_BASE).toRawBits() and 0x7fffff

private fun root(a: Float) = sqrt(a.toDouble()).toFloat()

/** Lo spettro di un granulo nella forma che serve alla ricerca del guadagno: la potenza 3/4 di ogni riga, già amplificata banda per banda. */
internal class LoopSpectrum {
    lateinit var layout: BandLayout
    val xr = DoubleArray(LINES)
    val top = FloatArray(40)              // la riga più grande di ogni banda
    val roots = FloatArray(40)            // la somma delle radici delle righe
    val maxExponent = IntArray(39)        // l'esponente più grande con cui la banda resta entro MAX_QUANT
    var minGain = 0
        private set
    val pairs = PairCounter()
    private val signed = FloatArray(LINES)
    private val x34 = FloatArray(LINES)
    private val y = FloatArray(LINES)
    private val top34 = FloatArray(40)
    private val topY = FloatArray(40)
    private val tops = IntArray(40)
    private val amp = IntArray(39)
    private val sums = FloatArray(8)
    private var hint = 0

    val silent get() = top.all { it == 0f }

    /** Da chiamare dopo aver riempito [xr]. */
    fun reset(layout: BandLayout) {
        this.layout = layout
        top.fill(0f)
        roots.fill(0f)
        amp.fill(0)
        minGain = 0
        var from = 0
        for (b in 0 until layout.bands) {
            load(b, from, layout.width[b])
            maxExponent[b] = maxExponent(top[b])
            minGain = maxOf(minGain, GAIN_BASE - maxExponent[b])
            from += layout.width[b]
        }
        minGain = minOf(minGain, 255)
        for (b in top.indices) top34[b] = root(top[b] * root(top[b]))
        System.arraycopy(x34, 0, y, 0, LINES)
        System.arraycopy(top34, 0, topY, 0, 40)
    }

    // Le radici si sommano in otto colonne e poi in quattro: l'ordine conta per avere gli stessi bit dell'originale.
    private fun load(band: Int, from: Int, width: Int) {
        val s = sums
        s.fill(0f)
        var m = 0f
        val eights = width and 7.inv()
        for (k in 0 until width) {
            if (k == eights) for (j in 0 until 4) s[j] += s[j + 4]
            val x = xr[from + k].toFloat()
            val a = abs(x)
            val r = root(a)
            signed[from + k] = x
            x34[from + k] = root(a * r)
            m = maxOf(m, a)
            s[if (k < eights) k and 7 else (k - eights) and 3] += r
        }
        if (eights == width) for (j in 0 until 4) s[j] += s[j + 4]
        top[band] = m
        roots[band] = (s[0] + s[2]) + (s[1] + s[3])
    }

    private fun maxExponent(m: Float): Int {
        val x = m.toDouble()
        if (x * STEP[Q_TOP - Q_MIN] <= FIT_MAX) return Q_TOP
        var q = minOf(4 * (17 - Math.getExponent(m)) + 1, Q_TOP)
        while (q >= Q_MIN && x * STEP[q - Q_MIN] > FIT_MAX) q--
        return maxOf(q, Q_MIN - 1)
    }

    /** Amplifica le bande come dicono i fattori di scala di [gc]. */
    fun amplify(gc: Coding) {
        var from = 0
        minGain = 0
        for (b in 0 until layout.bands) {
            val end = from + layout.width[b]
            val e = gc.amplification(b, layout)
            if (e != amp[b]) {
                for (i in from until end) y[i] = x34[i] * AMP_STEP[e]
                topY[b] = top34[b] * AMP_STEP[e]
                amp[b] = e
            }
            minGain = maxOf(minGain, GAIN_BASE + e - maxExponent[b])
            from = end
        }
        minGain = minOf(minGain, 255)
    }

    /** Quantizza tutte le righe al guadagno [gain]. */
    fun quantize(gain: Int, ix: IntArray) {
        val step = STEP_HI[GAIN_BASE - gain - Q_MIN]
        if (!fast(ix, y, signed, 0, LINES, step)) return
        var from = 0
        for (b in 0 until layout.bands) {
            val end = from + layout.width[b]
            if (fast(ix, y, signed, from, end, step)) exact(ix, from, end, STEP[GAIN_BASE - gain + amp[b] - Q_MIN])
            from = end
        }
    }

    /** Vero se qualche riga è troppo vicina al confine fra due interi per fidarsi dei Float. */
    private fun fast(to: IntArray, y: FloatArray, sign: FloatArray, from: Int, end: Int, step: Float): Boolean {
        var unsure = false
        for (i in from until end) {
            var s = y[i] * step + QUANT_HI
            if (s > QUANT_TOP) s = QUANT_TOP
            val t = s + ROUND_BASE
            if (s * QUANT_KEEP - (t - ROUND_BASE) < -0.5f) unsure = true
            val m = sign[i].toRawBits() shr 31
            to[i] = ((t.toRawBits() and 0x7fffff) xor m) - m
        }
        return unsure
    }

    private fun exact(ix: IntArray, from: Int, end: Int, step: Double) {
        for (i in from until end) {
            val t = abs(xr[i]) * step
            val v = sqrt(t * sqrt(t)) + ROUNDING
            val m = if (v <= MAX_QUANT) v.toInt() else MAX_QUANT
            ix[i] = if (xr[i] < 0) -m else m
        }
    }

    /** Le classi di grandezza delle bande per [pairs], quantizzando solo la riga più grande di ognuna. */
    fun classes(gain: Int, gc: Coding) {
        val n = (layout.bands + 1) and 1.inv()
        if (fast(tops, topY, top, 0, n, STEP_HI[GAIN_BASE - gain - Q_MIN])) return pairs.classes(gc.ix, gc.bigPairs, layout)
        var first = 0
        for (b in 0 until layout.bands) {
            val end = first + layout.width[b] / 2
            var m = tops[b]
            // la banda a cavallo fra coppie e quaterne può avere il suo 1 fra le quaterne
            if (end > gc.bigPairs && m == 1) m = if ((first until gc.bigPairs).any { pairs.pairs[it] != 0 }) 1 else 0
            pairs.classes[b] = sizeClass(m)
            first = end
        }
    }

    /** Il primo guadagno il cui minimo di bit sta in [budget]: sotto è inutile provare. */
    fun firstGain(budget: Int): Int {
        val limit = budget * BOUND_UNIT
        var lo = minGain
        var hi = 255
        var gain = hint
        var n = 0
        while (lo < hi) {
            gain = minOf(maxOf(gain, lo), hi - 1)
            val v = bound(STEP_LO[gain])
            if (v <= limit) {
                hi = gain
                gain -= (limit - v) * STEPS_PER_FOLD / (v + 1)
            } else {
                lo = gain + 1
                gain += 1 + (v - limit) * STEPS_PER_FOLD / (v + 1)
            }
            if (n++ >= 5) gain = (lo + hi) / 2
        }
        hint = lo
        return lo
    }

    private fun bound(step: Float): Int {
        var sum = 0
        for (p in 0 until LINES step 2) {
            val a = magnitude(y[p] * step)
            val b = magnitude(y[p + 1] * step)
            if (a or b != 0) sum += BOUND_SMALL[minOf(a, 3) shl 2 or minOf(b, 3)] + lineBound(a) + lineBound(b)
        }
        return sum
    }
}
