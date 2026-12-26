package net.maxeo.casadoc.pages

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Cerca il foglio in una foto: la zona chiara e poco colorata più grande, che abbia la forma di un quadrilatero e un bordo netto. Serve per le
 * foto di un foglio sul tavolo e per le schermate con le bande scure. Lavora su una copia di circa [SIDE] punti; se non è sicuro non dà niente.
 */
object SheetFinder {
    /** Il lato lungo della copia su cui cercare. */
    const val SIDE = 400

    fun find(photo: Pixels): Corners? {
        val w = photo.width
        val h = photo.height
        if (w < 16 || h < 16) return null
        val score = blurred(paperness(photo), w, h)
        val sorted = score.copyOf().also { it.sort() }
        val levels = (listOf(0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.88).map { sorted[((sorted.size - 1) * it).toInt()] } + otsu(score)).distinct()
        var best: Candidate? = null
        for (t in levels) {
            val c = candidate(score, w, h, t) ?: continue
            if (best == null || c.area > best.area) best = c
        }
        return best?.let { c -> Corners(c.points.map { Spot((it.x / w).coerceIn(0.0, 1.0), (it.y / h).coerceIn(0.0, 1.0)) }) }
    }

    private class Candidate(val points: List<Spot>, val area: Double)

    /** Chiaro e poco colorato: la carta. */
    private fun paperness(p: Pixels): IntArray = IntArray(p.width * p.height) { i ->
        val v = p.argb[i]
        val r = v shr 16 and 255
        val g = v shr 8 and 255
        val b = v and 255
        val luma = (r * 77 + g * 150 + b * 29) shr 8
        (luma - (max(r, max(g, b)) - min(r, min(g, b)))).coerceIn(0, 255)
    }

    private fun blurred(s: IntArray, w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        var sum = 0
        var n = 0
        for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) { sum += s[yy * w + xx]; n++ }
        sum / n
    }

    private fun otsu(s: IntArray): Int {
        val hist = IntArray(256).also { h -> s.forEach { h[it]++ } }
        val total = s.size.toDouble()
        val sumAll = (0..255).sumOf { it.toDouble() * hist[it] }
        var sumB = 0.0
        var wB = 0.0
        var best = 0.0
        var level = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t.toDouble() * hist[t]
            val between = wB * wF * (sumB / wB - (sumAll - sumB) / wF).let { it * it }
            if (between > best) { best = between; level = t + 1 }
        }
        return level
    }

    /** La zona sopra la soglia [t], se è un foglio credibile. */
    private fun candidate(s: IntArray, w: Int, h: Int, t: Int): Candidate? {
        val label = IntArray(w * h)
        val queue = IntArray(w * h)
        var biggest = 0
        var biggestSize = 0
        var next = 1
        for (start in 0 until w * h) {
            if (s[start] < t || label[start] != 0) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = next
            while (head < tail) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                if (x > 0 && s[i - 1] >= t && label[i - 1] == 0) { label[i - 1] = next; queue[tail++] = i - 1 }
                if (x < w - 1 && s[i + 1] >= t && label[i + 1] == 0) { label[i + 1] = next; queue[tail++] = i + 1 }
                if (y > 0 && s[i - w] >= t && label[i - w] == 0) { label[i - w] = next; queue[tail++] = i - w }
                if (y < h - 1 && s[i + w] >= t && label[i + w] == 0) { label[i + w] = next; queue[tail++] = i + w }
            }
            if (tail > biggestSize) { biggestSize = tail; biggest = next }
            next++
        }
        val all = w.toDouble() * h
        if (biggestSize < all * 0.1) return null
        // carta: chiara e poco colorata, non un cielo o un muro colorato
        var sum = 0L
        for (i in 0 until w * h) if (label[i] == biggest) sum += s[i]
        if (sum / biggestSize < 140) return null
        // i buchi (le righe di testo) contano come foglio: è foglio quel che dal bordo non si raggiunge senza attraversarlo
        val outside = BooleanArray(w * h)
        var tail = 0
        fun seed(i: Int) { if (label[i] != biggest && !outside[i]) { outside[i] = true; queue[tail++] = i } }
        for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
        for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x > 0) seed(i - 1)
            if (x < w - 1) seed(i + 1)
            if (y > 0) seed(i - w)
            if (y < h - 1) seed(i + w)
        }
        val filled = w * h - tail
        // il contorno: per ogni riga il primo e l'ultimo punto, presi sui loro spigoli
        val edge = ArrayList<Spot>()
        for (y in 0 until h) {
            var first = -1
            var last = -1
            for (x in 0 until w) if (label[y * w + x] == biggest) { if (first < 0) first = x; last = x }
            if (first < 0) continue
            edge += Spot(first.toDouble(), y.toDouble()); edge += Spot(first.toDouble(), y + 1.0)
            edge += Spot(last + 1.0, y.toDouble()); edge += Spot(last + 1.0, y + 1.0)
        }
        val hull = hull(edge)
        if (hull.size < 4) return null
        val quad = quad(hull)
        val quadArea = Corners.area(quad)
        if (quadArea < all * 0.12 || quadArea > all * 0.97) return null
        // pieno come un quadrilatero, e il contorno non sporge
        if (filled / quadArea < 0.9 || Corners.area(hull) / quadArea > 1.06) return null
        if (!Corners(quad.map { Spot(it.x / w, it.y / h) }).usable(w, h)) return null
        if (!sharp(s, w, h, quad)) return null
        return Candidate(quad, quadArea)
    }

    /** Il bordo del foglio si vede: lungo ognuno dei lati che non stanno sul bordo della foto, dentro è chiaro e fuori no. */
    private fun sharp(s: IntArray, w: Int, h: Int, quad: List<Spot>): Boolean {
        val center = Spot(quad.sumOf { it.x } / 4, quad.sumOf { it.y } / 4)
        var sides = 0
        for (k in 0 until 4) {
            var total = 0.0
            var count = 0
            val a = quad[k]
            val b = quad[(k + 1) % 4]
            val onBorder = (abs(a.x) < 2 && abs(b.x) < 2) || (abs(a.x - w) < 2 && abs(b.x - w) < 2) || (abs(a.y) < 2 && abs(b.y) < 2) || (abs(a.y - h) < 2 && abs(b.y - h) < 2)
            if (onBorder) continue
            val len = hypot(b.x - a.x, b.y - a.y)
            var nx = -(b.y - a.y) / len
            var ny = (b.x - a.x) / len
            // la normale verso fuori
            val mx = (a.x + b.x) / 2
            val my = (a.y + b.y) / 2
            if ((center.x - mx) * nx + (center.y - my) * ny > 0) { nx = -nx; ny = -ny }
            for (step in 1..19) {
                val f = step / 20.0
                val x = a.x + (b.x - a.x) * f
                val y = a.y + (b.y - a.y) * f
                val inside = sample(s, w, h, x - nx * 4, y - ny * 4) ?: continue
                val out = sample(s, w, h, x + nx * 4, y + ny * 4) ?: continue
                total += inside - out
                count++
            }
            // un lato solo sfumato, come il cielo verso l'orizzonte, non è un foglio
            if (count == 0 || total / count < 22) return false
            sides++
        }
        return sides > 0
    }

    private fun sample(s: IntArray, w: Int, h: Int, x: Double, y: Double): Int? {
        val xi = x.roundToInt()
        val yi = y.roundToInt()
        return if (xi in 0 until w && yi in 0 until h) s[yi * w + xi] else null
    }

    /** L'involucro convesso, in senso orario sullo schermo (y verso il basso). */
    private fun hull(points: List<Spot>): List<Spot> {
        val p = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (p.size < 3) return p
        fun cross(o: Spot, a: Spot, b: Spot) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val lower = ArrayList<Spot>()
        for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
        val upper = ArrayList<Spot>()
        for (q in p.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
        return (lower.dropLast(1) + upper.dropLast(1)).asReversed()
    }

    /** Il quadrilatero più grande con gli angoli sull'involucro, in ordine: in alto a sinistra e poi in senso orario. */
    private fun quad(hull: List<Spot>): List<Spot> {
        val n = hull.size
        val idx = intArrayOf(
            hull.indices.minBy { hull[it].x + hull[it].y }, hull.indices.maxBy { hull[it].x - hull[it].y },
            hull.indices.maxBy { hull[it].x + hull[it].y }, hull.indices.minBy { hull[it].x - hull[it].y },
        )
        fun area() = Corners.area(idx.map { hull[it] })
        repeat(4) {
            for (k in 0 until 4) {
                var bestArea = area()
                var bestIdx = idx[k]
                for (j in 0 until n) {
                    idx[k] = j
                    val a = area()
                    if (a > bestArea + 1e-9) { bestArea = a; bestIdx = j }
                }
                idx[k] = bestIdx
            }
        }
        val q = idx.map { hull[it] }
        // in ordine intorno al centro, a partire dall'angolo più vicino all'alto a sinistra
        val cx = q.sumOf { it.x } / 4
        val cy = q.sumOf { it.y } / 4
        val around = q.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        val start = around.indices.minBy { around[it].x + around[it].y }
        return List(4) { around[(start + it) % 4] }
    }
}
