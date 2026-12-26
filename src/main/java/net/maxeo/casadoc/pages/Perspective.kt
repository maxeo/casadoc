package net.maxeo.casadoc.pages

import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * La prospettiva che porta il quadrato unitario sul quadrilatero [p] (in punti): (u, v) = (0, 0) va sul primo angolo, (1, 0) sul secondo,
 * (1, 1) sul terzo, (0, 1) sul quarto. È l'omografia di Heckbert, risolta in forma chiusa.
 */
class Perspective(p: List<Spot>) {
    private val a: Double
    private val b: Double
    private val c: Double
    private val d: Double
    private val e: Double
    private val f: Double
    private val g: Double
    private val h: Double

    init {
        val (p0, p1, p2, p3) = p
        val sx = p0.x - p1.x + p2.x - p3.x
        val sy = p0.y - p1.y + p2.y - p3.y
        if (kotlin.math.abs(sx) < 1e-12 && kotlin.math.abs(sy) < 1e-12) {
            // un parallelogramma: basta un movimento lineare
            a = p1.x - p0.x; b = p3.x - p0.x; c = p0.x
            d = p1.y - p0.y; e = p3.y - p0.y; f = p0.y
            g = 0.0; h = 0.0
        } else {
            val dx1 = p1.x - p2.x
            val dx2 = p3.x - p2.x
            val dy1 = p1.y - p2.y
            val dy2 = p3.y - p2.y
            val det = dx1 * dy2 - dx2 * dy1
            g = (sx * dy2 - dx2 * sy) / det
            h = (dx1 * sy - sx * dy1) / det
            a = p1.x - p0.x + g * p1.x; b = p3.x - p0.x + h * p3.x; c = p0.x
            d = p1.y - p0.y + g * p1.y; e = p3.y - p0.y + h * p3.y; f = p0.y
        }
    }

    /** Il punto della foto che corrisponde a (u, v); lo scrive in [out], che è [x, y]. */
    fun map(u: Double, v: Double, out: DoubleArray) {
        val w = g * u + h * v + 1
        out[0] = (a * u + b * v + c) / w
        out[1] = (d * u + e * v + f) / w
    }

    companion object {
        /**
         * Le misure del foglio raddrizzato, in punti della foto: i lati opposti fanno una media, così le proporzioni vengono dai lati
         * e non dalla foto. [p] in punti.
         */
        fun size(p: List<Spot>): Pair<Int, Int> {
            fun len(i: Int, j: Int) = hypot(p[i].x - p[j].x, p[i].y - p[j].y)
            val w = (len(0, 1) + len(3, 2)) / 2
            val h = (len(0, 3) + len(1, 2)) / 2
            return w.roundToInt().coerceAtLeast(1) to h.roundToInt().coerceAtLeast(1)
        }
    }
}
