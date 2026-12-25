// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val HISTORY = 481 // campioni che il banco di filtri legge prima del granulo

/**
 * La finestra di analisi (ISO/IEC 11172-3, tabella C.1) in unità di 2^-21: i suoi 512 valori sono questi, arrotondati a nove decimali, e la
 * seconda metà è lo specchio della prima.
 */
private const val WINDOW = "0 -1 -1 -1 -1 -1 -1 -2 -2 -2 -2 -3 -3 -4 -4 -5 -5 -6 -7 -7 -8 -9 -10 -11 -13 -14 -16 -17 -19 -21 -24 -26 -29 -31 -35 -38 " +
    "-41 -45 -49 -53 -58 -63 -68 -73 -79 -85 -91 -97 -104 -111 -117 -125 -132 -139 -147 -154 -161 -169 -176 -183 -190 -196 -202 -208 213 218 222 " +
    "225 227 228 228 227 224 221 215 208 200 189 177 163 146 127 106 83 57 29 -2 -36 -72 -111 -153 -197 -244 -294 -347 -401 -459 -519 -581 -645 " +
    "-711 -779 -848 -919 -991 -1064 -1137 -1210 -1283 -1356 -1428 -1498 -1567 -1634 -1698 -1759 -1817 -1870 -1919 -1962 -2001 -2032 -2057 -2075 " +
    "-2085 -2087 -2080 -2063 2037 2000 1952 1893 1822 1739 1644 1535 1414 1280 1131 970 794 605 402 185 -45 -288 -545 -814 -1095 -1388 -1692 " +
    "-2006 -2330 -2663 -3004 -3351 -3705 -4063 -4425 -4788 -5153 -5517 -5879 -6237 -6589 -6935 -7271 -7597 -7910 -8209 -8491 -8755 -8998 -9219 " +
    "-9416 -9585 -9727 -9838 -9916 -9959 -9966 -9935 -9863 -9750 -9592 -9389 -9139 -8840 -8492 -8092 -7640 -7134 6574 5959 5288 4561 3776 2935 " +
    "2037 1082 70 -998 -2122 -3300 -4533 -5818 -7154 -8540 -9975 -11455 -12980 -14548 -16155 -17799 -19478 -21189 -22929 -24694 -26482 -28289 " +
    "-30112 -31947 -33791 -35640 -37489 -39336 -41176 -43006 -44821 -46617 -48390 -50137 -51853 -53534 -55178 -56778 -58333 -59838 -61289 -62684 " +
    "-64019 -65290 -66494 -67629 -68692 -69679 -70590 -71420 -72169 -72835 -73415 -73908 -74313 -74630 -74856 -74992 75038"

private val windowTable: DoubleArray = run {
    val half = WINDOW.split(' ').map { Math.round(abs(it.toInt()) / 2097152.0 * 1e9) / 1e9 * if (it[0] == '-') -1 else 1 }
    DoubleArray(512) { if (it <= 256) half[it] else if (it % 64 == 0) half[512 - it] else -half[512 - it] }
}

/** Trasformate del coseno veloci e ricorsive, sul posto in [x]; `free` è l'inizio dello spazio di lavoro libero. */
private class Cosine {
    val x = FloatArray(128)

    fun dct2(o: Int, n: Int, free: Int) {
        if (n == 1) return
        if (n == 3) {
            val s = x[o] + x[o + 2]
            val d = x[o] - x[o + 2]
            val m = x[o + 1]
            x[o] = s + m
            x[o + 1] = d * C30
            x[o + 2] = s * 0.5f - m
            return
        }
        if (n == 9) return nine(o)
        val h = n / 2
        for (i in 0 until h) {
            x[free + i] = x[o + i] + x[o + n - 1 - i]
            x[free + h + i] = x[o + i] - x[o + n - 1 - i]
        }
        dct2(free, h, free + n)
        dct4(free + h, h, free + n)
        for (i in 0 until h) {
            x[o + 2 * i] = x[free + i]
            x[o + 2 * i + 1] = x[free + h + i]
        }
    }

    fun dct4(o: Int, n: Int, free: Int) {
        if (n == 1) {
            x[o] *= C45
            return
        }
        val c = SCALES[n]!!
        for (i in 0 until n) x[o + i] *= c[i]
        dct2(o, n, free)
        x[o] *= 0.5f
        for (i in 1 until n) x[o + i] -= x[o + i - 1]
    }

    fun dct3(o: Int, n: Int, free: Int) {
        if (n == 1) return
        val h = n / 2
        for (i in 0 until h) {
            x[free + i] = x[o + 2 * i]
            x[free + h + i] = x[o + 2 * i + 1]
        }
        dct3(free, h, free + n)
        dct4(free + h, h, free + n)
        for (i in 0 until h) {
            x[o + i] = x[free + i] + x[free + h + i]
            x[o + n - 1 - i] = x[free + i] - x[free + h + i]
        }
    }

    /** DCT-II di 9 punti con 10 moltiplicazioni. */
    private fun nine(o: Int) {
        val mid = x[o + 4]
        val s0 = x[o] + x[o + 8]; val d0 = x[o] - x[o + 8]
        val s1 = x[o + 1] + x[o + 7]; val d1 = x[o + 1] - x[o + 7]
        val s2 = x[o + 2] + x[o + 6]; val d2 = x[o + 2] - x[o + 6]
        val s3 = x[o + 3] + x[o + 5]; val d3 = x[o + 3] - x[o + 5]
        val e = s0 + s2 + s3
        val f = s1 + mid
        x[o] = e + f
        x[o + 6] = e * 0.5f - f
        val h = s1 * 0.5f - mid
        val q = s0 - s2
        val x2 = (s0 - s3) * C40 + q * C80
        val x4 = q * C40 - (s2 - s3) * C80
        x[o + 2] = x2 + h
        x[o + 4] = x4 - h
        x[o + 8] = x2 - x4 - h
        val g = d1 * C30
        val w = d0 + d3
        val x1 = (d0 + d2) * C50 + w * C70
        val x5 = w * C50 - (d2 - d3) * C70
        x[o + 1] = x1 + g
        x[o + 5] = x5 - g
        x[o + 7] = x1 - x5 - g
        x[o + 3] = (d0 - d2 - d3) * C30
    }

    private companion object {
        fun degrees(d: Int) = cos(d * PI / 180).toFloat()
        val C30 = degrees(30); val C40 = degrees(40); val C45 = degrees(45); val C50 = degrees(50); val C70 = degrees(70); val C80 = degrees(80)
        val SCALES = Array(19) { n ->
            if (n in intArrayOf(2, 3, 4, 6, 8, 9, 16, 18)) FloatArray(n) { (2 * cos((2 * it + 1) * PI / (4 * n))).toFloat() } else null
        }
    }
}

/** Dal tempo alle 576 righe di un granulo: banco di 32 filtri, MDCT con la finestra del blocco, riduzione dell'aliasing (allegato C.1). */
internal class Analysis {
    private val cosine = Cosine()
    private val lines = FloatArray(LINES)

    /** Il banco di filtri su un granulo: i 576 campioni che in [pcm] vengono dopo i [HISTORY] che partono da [from]. */
    fun subbands(pcm: FloatArray, from: Int, out: FloatArray) {
        val x = cosine.x
        for (t in 0 until 18) {
            val at = from + 32 * t
            for (i in 0 until 32) {
                var a = 0f
                var b = 0f
                for (r in 0 until 8) {
                    a += pcm[at + 48 + 64 * r - i] * DOWN[47 + 64 * r - i]
                    b += pcm[at + 64 * r + (48 + i) % 64] * UP[32 * r + i]
                }
                x[i] = a + b
            }
            cosine.dct3(0, 32, 32)
            System.arraycopy(x, 0, out, 32 * t, 32)
        }
    }

    /** Le righe [out] del granulo [cur], che segue [prev]; quelle dei blocchi corti escono già nell'ordine di scrittura. */
    fun lines(prev: FloatArray, cur: FloatArray, blockType: Int, layout: BandLayout, out: DoubleArray) {
        for (b in 0 until 32) {
            val window = WINDOWS[blockType][b and 1]
            if (blockType == SHORT) for (w in 0 until 3) mdct(prev, cur, b, window, 6, 6 + 6 * w, 12 * w, 18 * b + 6 * w)
            else mdct(prev, cur, b, window, 18, 0, 0, 18 * b)
        }
        if (blockType == SHORT) return reorder(layout, out)
        for (b in 0 until 31) for (i in 0 until 8) {
            val up = 18 * b + 18 + i
            val down = 18 * b + 17 - i
            val u = lines[up]
            val d = lines[down]
            lines[up] = u * CS[i] - d * CA[i]
            lines[down] = u * CA[i] + d * CS[i]
        }
        for (i in out.indices) out[i] = lines[i].toDouble()
    }

    private fun mdct(prev: FloatArray, cur: FloatArray, band: Int, window: FloatArray, m: Int, first: Int, win: Int, to: Int) {
        val x = cosine.x
        val h = m / 2
        for (n in 0 until m) {
            val i = if (n < h) 3 * h - 1 - n else n - h
            val j = if (n < h) 3 * h + n else 3 * h - 1 - n
            val u = sample(prev, cur, first + i, band) * window[win + i]
            val v = sample(prev, cur, first + j, band) * window[win + j]
            x[n] = if (n < h) u + v else u - v
        }
        cosine.dct4(0, m, m)
        System.arraycopy(x, 0, lines, to, m)
    }

    private fun sample(prev: FloatArray, cur: FloatArray, row: Int, band: Int) = if (row < 18) prev[32 * row + band] else cur[32 * (row - 18) + band]

    private fun reorder(layout: BandLayout, out: DoubleArray) {
        var from = 0
        for (w in layout.base) {
            for (win in 0 until 3) for (i in 0 until w) {
                val f = from + i
                out[3 * from + win * w + i] = lines[f / 6 * 18 + win * 6 + f % 6].toDouble()
            }
            from += w
        }
    }

    private companion object {
        const val PCM_SCALE = 0.5 // analisi più sintesi raddoppiano: così il guadagno è 1

        // Le due metà della finestra come le legge il ripiegamento della matrice di 64 coseni in una DCT-III di 32 punti.
        val DOWN = FloatArray(512) { (windowTable[511 - it] * PCM_SCALE).toFloat() }
        val UP = FloatArray(256) {
            val k = it % 32
            val p = (48 + k) % 64 + 64 * (it / 32)
            if (k == 0 || p == 0) 0f else (windowTable[512 - p] * if (k > 16) -PCM_SCALE else PCM_SCALE).toFloat()
        }
        private val ALIAS = doubleArrayOf(-0.6, -0.535, -0.33, -0.185, -0.095, -0.041, -0.0142, -0.0037)
        val CS = FloatArray(8) { (1 / sqrt(1 + ALIAS[it] * ALIAS[it])).toFloat() }
        val CA = FloatArray(8) { (ALIAS[it] / sqrt(1 + ALIAS[it] * ALIAS[it])).toFloat() }

        /** Per tipo di blocco e parità della sottobanda: dentro ci sono già la scala, il segno del ripiegamento e l'inversione delle bande dispari. */
        val WINDOWS = Array(4) { type ->
            Array(2) { odd ->
                FloatArray(36) {
                    val n = if (type == SHORT) it % 12 else it
                    val half = if (type == SHORT) 6 else 18
                    val v = shape(type, n) * if (type == SHORT) 1.0 / 3 else 1.0 / 9
                    (if ((n >= half) != (odd == 1 && n % 2 == 1)) -v else v).toFloat()
                }
            }
        }

        fun shape(type: Int, n: Int): Double = when {
            type == SHORT -> sin(PI / 12 * (n + 0.5))
            type == STOP -> shape(START, 35 - n)
            type == LONG || n < 18 -> sin(PI / 36 * (n + 0.5))
            n < 24 -> 1.0
            n < 30 -> sin(PI / 12 * (n - 18 + 0.5))
            else -> 0.0
        }
    }
}

/** cos(2 pi k / 1024), esatto dove deve valere zero. */
internal fun cosTurn(k: Int): Double {
    val m = (k and 1023).let { if (it > 512) 1024 - it else it }
    return if (m == 256) 0.0 else if (m > 256) -cos(2 * PI * (512 - m) / 1024) else cos(2 * PI * m / 1024)
}

/** Trasformata di Fourier di [n] campioni reali (1024 o 256) a passi di 8. */
internal class RealFft(private val n: Int) {
    private val tw = FloatArray(2 * n) { cosTurn(it / 2 * (1024 / n) + if (it % 2 == 1) 256 else 0).toFloat() }
    private val x = FloatArray(16)
    private var z = FloatArray(n)
    private var spare = FloatArray(n)

    /** In [out] le n/2+1 parti reali e, da [im] in poi, le immaginarie. */
    fun forward(src: FloatArray, from: Int, window: FloatArray, out: FloatArray, im: Int) {
        val c = n / 2
        for (i in 0 until n) z[i] = src[from + i] * window[i]
        var s = 1
        while (8 * s <= c) {
            pass(s)
            z = spare.also { spare = z }
            s *= 8
        }
        if (s < c) { // con n = 256 avanza un fattore 2
            for (i in 0 until c) {
                spare[i] = z[i] + z[c + i]
                spare[c + i] = z[i] - z[c + i]
            }
            z = spare.also { spare = z }
        }
        val z = z
        out[0] = z[0] + z[1]; out[im] = 0f
        out[c] = z[0] - z[1]; out[im + c] = 0f
        out[c / 2] = z[c]; out[im + c / 2] = -z[c + 1]
        for (k in 1 until c / 2) {
            val ar = z[2 * k]; val ai = z[2 * k + 1]; val br = z[2 * (c - k)]; val bi = z[2 * (c - k) + 1]
            val er = ar + br; val ei = ai - bi; val or = ai + bi; val oi = br - ar
            val wr = tw[2 * k]; val wi = tw[2 * k + 1]
            val tr = or * wr - oi * wi
            val ti = or * wi + oi * wr
            out[k] = (er + tr) * 0.5f; out[im + k] = (ei + ti) * 0.5f
            out[c - k] = (er - tr) * 0.5f; out[im + c - k] = (ti - ei) * 0.5f
        }
    }

    private fun pass(s: Int) {
        val l = n / (16 * s)
        for (i in 0 until l) for (k in 0 until s) {
            for (j in 0 until 8) {
                val at = 2 * (k + s * (i + l * j))
                x[2 * j] = z[at]
                x[2 * j + 1] = z[at + 1]
            }
            eight()
            var at = 2 * (k + 8 * s * i)
            spare[at] = x[0]
            spare[at + 1] = x[1]
            for (q in 1 until 8) {
                at += 2 * s
                val xr = x[2 * q]
                val xi = x[2 * q + 1]
                if (l == 1) { // l'ultimo passo non moltiplica
                    spare[at] = xr
                    spare[at + 1] = xi
                    continue
                }
                val turn = 4 * s * i * q
                val wr = tw[turn]
                val wi = tw[turn + 1]
                spare[at] = xr * wr - xi * wi
                spare[at + 1] = xr * wi + xi * wr
            }
        }
    }

    /** DFT di 8 punti complessi in [x]: due da 4 (pari e dispari) e le farfalle che le uniscono. */
    private fun eight() {
        val x = x
        four(0)
        four(2)
        // four lascia le uscite 0..3 dei pari in 0,4,8,12 e dei dispari in 2,6,10,14
        val e0r = x[0]; val e0i = x[1]; val e1r = x[4]; val e1i = x[5]; val e2r = x[8]; val e2i = x[9]; val e3r = x[12]; val e3i = x[13]
        val o0r = x[2]; val o0i = x[3]; val o1r = x[6]; val o1i = x[7]; val o2r = x[10]; val o2i = x[11]; val o3r = x[14]; val o3i = x[15]
        val pr = (o1r + o1i) * H; val pi = (o1i - o1r) * H
        val rr = (o3i - o3r) * H; val ri = (o3r + o3i) * H
        x[0] = e0r + o0r; x[1] = e0i + o0i; x[8] = e0r - o0r; x[9] = e0i - o0i
        x[2] = e1r + pr; x[3] = e1i + pi; x[10] = e1r - pr; x[11] = e1i - pi
        x[4] = e2r + o2i; x[5] = e2i - o2r; x[12] = e2r - o2i; x[13] = e2i + o2r
        x[6] = e3r + rr; x[7] = e3i - ri; x[14] = e3r - rr; x[15] = e3i + ri
    }

    private fun four(o: Int) {
        val ar = x[o] + x[o + 8]; val ai = x[o + 1] + x[o + 9]; val br = x[o] - x[o + 8]; val bi = x[o + 1] - x[o + 9]
        val cr = x[o + 4] + x[o + 12]; val ci = x[o + 5] + x[o + 13]; val dr = x[o + 4] - x[o + 12]; val di = x[o + 5] - x[o + 13]
        x[o] = ar + cr; x[o + 1] = ai + ci
        x[o + 4] = br + di; x[o + 5] = bi - dr
        x[o + 8] = ar - cr; x[o + 9] = ai - ci
        x[o + 12] = br - di; x[o + 13] = bi + dr
    }

    private companion object { const val H = 0.70710678f }
}
