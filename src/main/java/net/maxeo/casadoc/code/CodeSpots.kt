package net.maxeo.casadoc.code

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Dove può esserci un codice: le zone fitte di bordi netti. ZXing cerca a partire da tutta l'immagine, e un codice che ne occupa un
 * angolo, o che è troppo grande, spesso non lo trova; ritagliato e portato alla sua misura sì.
 */
internal object CodeSpots {
    /** Un riquadro dell'immagine; [angle] è il verso in cui cambiano di più i grigi (in gradi): per le barre, di traverso a loro. */
    class Spot(val x: Int, val y: Int, val width: Int, val height: Int, val angle: Int, val weight: Double)

    // si cerca su un'immagine di circa questo lato, a quadratini
    private const val SIDE = 640
    private const val CELLS = 48

    /** Le zone, la più promettente per prima. Con [level] più alto restano solo quelle coi bordi più fitti. */
    fun find(image: Gray, level: Double, limit: Int): List<Spot> {
        val by = maxOf(1, maxOf(image.width, image.height) / SIDE)
        val small = if (by > 1) CodePrep.shrunk(image, by) else image
        val cell = maxOf(8, maxOf(small.width, small.height) / CELLS)
        val wide = small.width / cell
        val high = small.height / cell
        if (wide == 0 || high == 0) return emptyList()
        // per quadratino: le somme dei quadrati e del prodotto delle differenze, e quanti punti stanno su un bordo
        val xx = DoubleArray(wide * high)
        val yy = DoubleArray(wide * high)
        val xy = DoubleArray(wide * high)
        val edges = IntArray(wide * high)
        for (y in 0 until minOf(high * cell, small.height - 1)) for (x in 0 until minOf(wide * cell, small.width - 1)) {
            val here = small.at(x, y)
            val dx = small.at(x + 1, y) - here
            val dy = small.at(x, y + 1) - here
            val c = y / cell * wide + x / cell
            xx[c] += (dx * dx).toDouble()
            yy[c] += (dy * dy).toDouble()
            xy[c] += (dx * dy).toDouble()
            if (abs(dx) + abs(dy) > 20) edges[c]++
        }
        val energy = DoubleArray(wide * high) { (xx[it] + yy[it]) / (cell * cell) }
        val threshold = maxOf(60.0, energy.average() * level)
        val on = BooleanArray(wide * high) { energy[it] > threshold && edges[it] > cell * cell * .12 }
        val seen = BooleanArray(wide * high)
        val found = ArrayList<Spot>()
        val next = IntArray(wide * high)
        for (start in on.indices) {
            if (!on[start] || seen[start]) continue
            // i quadratini accesi che si toccano sono una zona
            var waiting = 0
            next[waiting++] = start
            seen[start] = true
            var left = wide
            var right = 0
            var top = high
            var bottom = 0
            var cells = 0
            var sx = 0.0
            var sy = 0.0
            var sxy = 0.0
            var total = 0.0
            while (waiting > 0) {
                val c = next[--waiting]
                val i = c % wide
                val j = c / wide
                left = minOf(left, i)
                right = maxOf(right, i)
                top = minOf(top, j)
                bottom = maxOf(bottom, j)
                cells++
                sx += xx[c]
                sy += yy[c]
                sxy += xy[c]
                total += energy[c]
                for (b in maxOf(0, j - 1)..minOf(high - 1, j + 1)) for (a in maxOf(0, i - 1)..minOf(wide - 1, i + 1)) {
                    val d = b * wide + a
                    if (on[d] && !seen[d]) {
                        seen[d] = true
                        next[waiting++] = d
                    }
                }
            }
            if (cells < 3) continue
            // un quadratino di margine, per il bordo bianco
            val x0 = maxOf(0, (left - 1) * cell) * by
            val y0 = maxOf(0, (top - 1) * cell) * by
            val x1 = minOf(image.width, minOf(small.width, (right + 2) * cell) * by)
            val y1 = minOf(image.height, minOf(small.height, (bottom + 2) * cell) * by)
            val angle = if (hypot(sx - sy, 2 * sxy) > 0) Math.toDegrees(.5 * atan2(2 * sxy, sx - sy)).roundToInt() else 0
            // pesa di più una zona grande, fitta e piena
            val weight = total * cells / ((right - left + 1) * (bottom - top + 1))
            found += Spot(x0, y0, x1 - x0, y1 - y0, angle, weight)
        }
        return found.sortedByDescending { it.weight }.take(limit)
    }
}
