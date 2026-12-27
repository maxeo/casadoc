package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import java.util.BitSet
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Un punto dell'immagine. */
data class Spot(val x: Double, val y: Double)

/** Come una selezione nuova si mette con quella che c'è. */
enum class Joining {
    NEW, ADD, SUBTRACT, INTERSECT;

    /** [old] e [new] da 0 a 255. */
    fun of(old: Int, new: Int) = when (this) {
        NEW -> new
        ADD -> max(old, new)
        SUBTRACT -> min(old, 255 - new)
        INTERSECT -> min(old, new)
    }
}

/**
 * Le selezioni: maschere grandi come l'immagine, bianche dove si è scelto. Tutto a grandezza piena e a strisce, senza tenere in memoria più di
 * qualche riga (e, per la bacchetta, un bit per punto). Una selezione vuota è null.
 */
class Selections(private val store: PixelStore) {
    private fun rows(m: Mask?, p: PhotoProject, top: Int, n: Int, into: IntArray): IntArray = if (m == null) into.also { it.fill(0, 0, p.width * n) } else store.maskRows(m, 0, top, p.width, n, into)

    /** Una maschera di [p] riga per riga: [fill] riceve la prima riga, quante sono e dove scriverle. */
    private fun made(p: PhotoProject, fill: (Int, Int, IntArray) -> Unit): Mask? {
        val line = IntArray(p.width * HIGH)
        var any = false
        val ref = store.create(p.width, p.height, 1).use { w ->
            for (top in 0 until p.height step HIGH) {
                val n = min(HIGH, p.height - top)
                fill(top, n, line)
                if (!any) any = (0 until p.width * n).any { line[it] != 0 }
                w.rows(line, n)
            }
            w.finish()
        }
        return if (any) Mask(ref) else null
    }

    private fun joined(p: PhotoProject, joining: Joining, fresh: (Int, Int, IntArray) -> Unit): Mask? {
        val old = p.selection.takeIf { joining != Joining.NEW }
        val before = IntArray(p.width * HIGH)
        return made(p) { top, n, out ->
            fresh(top, n, out)
            if (joining != Joining.NEW) {
                rows(old, p, top, n, before)
                for (i in 0 until p.width * n) out[i] = joining.of(before[i], out[i])
            }
        }
    }

    // ---------------------------------------------------------------- le forme

    fun rectangle(p: PhotoProject, b: Box, joining: Joining) = shape(p, b.corners().map { (x, y) -> Spot(x, y) }, joining)

    fun ellipse(p: PhotoProject, b: Box, joining: Joining): Mask? {
        val n = (sqrt(max(b.width, b.height)) * 6).toInt().coerceIn(24, 720)
        return shape(p, List(n) { i -> (i * 2 * Math.PI / n).let { a -> Spot((b.left + b.right) / 2 + cos(a) * b.width / 2, (b.top + b.bottom) / 2 + sin(a) * b.height / 2) } }, joining)
    }

    /** Quello che sta dentro la linea chiusa [line]. */
    fun shape(p: PhotoProject, line: List<Spot>, joining: Joining): Mask? = joined(p, joining) { top, n, out ->
        IntStream.range(0, n).parallel().forEach { r -> inside(line, 0, top + r, p.width, out, r * p.width) }
    }

    /** Dove è passato il pennello. */
    fun brush(p: PhotoProject, s: Stroke, joining: Joining): Mask? = joined(p, if (joining == Joining.NEW) Joining.ADD else joining) { top, n, out -> s.cover(out, 0, top, p.width, n) }

    // ---------------------------------------------------------------- per colore

    /**
     * I punti di colore simile a quello di [seeds], fino a [tolerance] (da 0 a 1): solo quelli attaccati, o ([everywhere]) dovunque siano. Il colore si
     * guarda in [look], che di solito è l'immagine come si vede.
     */
    fun wand(p: PhotoProject, look: PhotoProject, drawing: Drawing, seeds: List<Spot>, tolerance: Float, everywhere: Boolean, joining: Joining): Mask? {
        val (w, h) = p.width to p.height
        val points = seeds.map { floor(it.x).toInt() to floor(it.y).toInt() }.filter { (x, y) -> x in 0 until w && y in 0 until h }.distinct()
        if (points.isEmpty()) return p.selection
        val colors = colors(look, drawing, points)
        // la radice fa sì che i primi scatti del cursore siano fini
        val far = (tolerance * tolerance * 441).let { it * it + 12 }
        val alike = BitSet(w * h)
        drawing.strips(look) { pixels, n, top ->
            val hits = LongArray((w * n + 63) / 64)
            IntStream.range(0, hits.size).parallel().forEach { i ->
                var bits = 0L
                for (k in 0 until min(64, w * n - i * 64)) if (colors.any { near(pixels[i * 64 + k], it) <= far }) bits = bits or (1L shl k)
                hits[i] = bits
            }
            val part = BitSet.valueOf(hits)
            var i = part.nextSetBit(0)
            while (i >= 0) {
                val end = part.nextClearBit(i)
                alike.set(top * w + i, top * w + end)
                i = part.nextSetBit(end)
            }
        }
        val chosen = if (everywhere) alike else flooded(alike, points, w, h)
        return joined(p, joining) { top, n, out ->
            // il bordo si ammorbidisce di un punto: quanti dei nove intorno ci sono, prima per colonne e poi per righe
            IntStream.range(0, n).parallel().forEach { r ->
                val y = top + r
                val down = IntArray(w)
                gather(chosen, max(0, y - 1) * w, w, 1, down)
                gather(chosen, y * w, w, 2, down)
                gather(chosen, min(h - 1, y + 1) * w, w, 1, down)
                var before = down[0]
                var here = down[0]
                for (x in 0 until w) {
                    val next = down[min(w - 1, x + 1)]
                    out[r * w + x] = (before + 2 * here + next) * 255 / 16
                    before = here
                    here = next
                }
            }
        }
    }

    /** Aggiunge [much] a [into] dove [bits] ha un punto nella riga che comincia a [from]. */
    private fun gather(bits: BitSet, from: Int, w: Int, much: Int, into: IntArray) {
        var i = bits.nextSetBit(from)
        while (i in from until from + w) {
            val end = min(bits.nextClearBit(i), from + w)
            for (x in i - from until end - from) into[x] += much
            i = bits.nextSetBit(end)
        }
    }

    private fun colors(look: PhotoProject, drawing: Drawing, points: List<Pair<Int, Int>>): IntArray {
        val found = IntArray(points.size)
        drawing.strips(look, only = points.minOf { it.second }..points.maxOf { it.second }) { pixels, n, top -> for ((i, q) in points.withIndex()) if (q.second in top until top + n) found[i] = pixels[(q.second - top) * look.width + q.first] }
        return found
    }

    /** Il quadrato della distanza fra due colori; dove non si vede niente conta solo la trasparenza. */
    private fun near(a: Int, b: Int): Float {
        val x = (a ushr 24)
        val y = (b ushr 24)
        fun part(s: Int) = ((a ushr s and 255) * x - (b ushr s and 255) * y) / 255f
        val d = (x - y).toFloat()
        return part(0).let { it * it } + part(8).let { it * it } + part(16).let { it * it } + d * d
    }

    /** I punti di [alike] che si raggiungono da [from] senza uscirne, a righe intere. */
    private fun flooded(alike: BitSet, from: List<Pair<Int, Int>>, w: Int, h: Int): BitSet {
        val out = BitSet(w * h)
        var stack = IntArray(1024)
        var size = 0
        fun push(i: Int) {
            if (size == stack.size) stack = stack.copyOf(size * 2)
            stack[size++] = i
        }
        for ((x, y) in from) push(y * w + x)
        while (size > 0) {
            val i = stack[--size]
            if (!alike.get(i) || out.get(i)) continue
            val y = i / w
            val first = max(alike.previousClearBit(i) + 1, y * w)
            val last = min(alike.nextClearBit(i), (y + 1) * w)
            out.set(first, last)
            for (d in intArrayOf(-w, w)) {
                if (y * w + d < 0 || y * w + d >= w * h) continue
                // in ogni tratto della riga accanto basta un punto
                var x = alike.nextSetBit(first + d)
                while (x in 0 until last + d) {
                    if (!out.get(x)) push(x)
                    x = alike.nextClearBit(x).let { alike.nextSetBit(it) }
                }
            }
        }
        return out
    }

    // ---------------------------------------------------------------- cambiare quella che c'è

    fun all(p: PhotoProject): Mask? = made(p) { _, n, out -> out.fill(255, 0, p.width * n) }

    /** La maschera [m] di un livello, come selezione. */
    fun from(p: PhotoProject, m: Mask): Mask? = made(p) { top, n, out -> rows(m, p, top, n, out) }

    fun inverted(p: PhotoProject): Mask? = made(p) { top, n, out ->
        rows(p.selection, p, top, n, out)
        for (i in 0 until p.width * n) out[i] = 255 - out[i]
    }

    /** Allargata di [by] punti da ogni parte, o stretta se è negativo. */
    fun grown(p: PhotoProject, by: Int): Mask? {
        if (by == 0 || p.selection == null) return p.selection
        val (r, out) = abs(by) to (by < 0)
        return through(p, r + 2) { a, w, h ->
            // la distanza dal punto scelto più vicino, con due passate; per stringere si allarga quello che non è scelto
            val d = IntArray(w * h) { i -> val v = if (out) 255 - a[i] else a[i]; if (v >= 128) 0 else FAR }
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                var m = d[i]
                if (x > 0) m = min(m, d[i - 1] + 5)
                if (y > 0) {
                    m = min(m, d[i - w] + 5)
                    if (x > 0) m = min(m, d[i - w - 1] + 7)
                    if (x < w - 1) m = min(m, d[i - w + 1] + 7)
                }
                d[i] = m
            }
            for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
                val i = y * w + x
                var m = d[i]
                if (x < w - 1) m = min(m, d[i + 1] + 5)
                if (y < h - 1) {
                    m = min(m, d[i + w] + 5)
                    if (x < w - 1) m = min(m, d[i + w + 1] + 7)
                    if (x > 0) m = min(m, d[i + w - 1] + 7)
                }
                d[i] = m
            }
            for (i in a.indices) ((r + 0.5f - d[i] / 5f).coerceIn(0f, 1f) * 255).roundToInt().let { a[i] = if (out) 255 - it else it }
        }
    }

    /** Coi bordi sfumati su [by] punti. */
    fun feathered(p: PhotoProject, by: Int): Mask? {
        if (by <= 0 || p.selection == null) return p.selection
        val sigma = by / 2.0
        // tre medie di fila valgono quasi come una sfocatura vera
        val r = (sqrt(4 * sigma * sigma + 1) / 2 - 0.5).roundToInt().coerceAtLeast(1)
        return through(p, r * 3 + 1) { a, w, h -> repeat(3) { blur(a, w, h, r) } }
    }

    /**
     * La selezione passata per [work], che vede anche i [margin] punti intorno. Fuori dall'immagine i valori sono quelli del bordo: allargare o sfumare
     * non deve mangiare quello che tocca il margine.
     */
    private fun through(p: PhotoProject, margin: Int, work: (IntArray, Int, Int) -> Unit): Mask? {
        val w = p.width + 2 * margin
        val high = max(HIGH * 4, margin * 2)
        var from = 0
        var strip = IntArray(0)
        return made(p) { top, n, out ->
            // i pezzi da scrivere sono piccoli, quelli su cui si lavora grandi: il margine si paga meno volte
            if (strip.isEmpty() || top + n > from + high) {
                from = top
                val rows = min(high, p.height - from)
                val all = rows + 2 * margin
                strip = IntArray(w * all)
                val (first, last) = max(0, from - margin) to min(p.height, from + rows + margin)
                val read = IntArray(p.width * HIGH)
                for (y in first until last step HIGH) {
                    val n = min(HIGH, last - y)
                    rows(p.selection, p, y, n, read)
                    for (i in 0 until n) {
                        val to = (y + i - from + margin) * w
                        strip.fill(read[i * p.width], to, to + margin)
                        System.arraycopy(read, i * p.width, strip, to + margin, p.width)
                        strip.fill(read[(i + 1) * p.width - 1], to + margin + p.width, to + w)
                    }
                }
                for (y in 0 until all) (from - margin + y).coerceIn(first, last - 1).let { if (it != from - margin + y) System.arraycopy(strip, (it - from + margin) * w, strip, y * w, w) }
                work(strip, w, all)
            }
            for (y in 0 until n) System.arraycopy(strip, (top - from + margin + y) * w + margin, out, y * p.width, p.width)
        }
    }

    // ---------------------------------------------------------------- usarla

    /** [m] solo dove c'è ([keep]) o non c'è la selezione di [p]. Un livello senza maschera vale come tutto bianco. */
    fun masked(p: PhotoProject, m: Mask?, keep: Boolean): Mask {
        val s = p.selection ?: return m ?: Mask(store.create(1, 1, intArrayOf(255), 1), STILL, 255)
        val other = IntArray(p.width * HIGH)
        val ref = store.create(p.width, p.height, 1).use { w ->
            val line = IntArray(p.width * HIGH)
            for (top in 0 until p.height step HIGH) {
                val n = min(HIGH, p.height - top)
                store.maskRows(s, 0, top, p.width, n, line)
                if (!keep) for (i in 0 until p.width * n) line[i] = 255 - line[i]
                if (m != null) {
                    store.maskRows(m, 0, top, p.width, n, other)
                    for (i in 0 until p.width * n) line[i] = (line[i] * other[i] + 127) / 255
                }
                w.rows(line, n)
            }
            w.finish()
        }
        // fuori dall'immagine la selezione non dice niente: lì vale quello che c'era
        return Mask(ref, STILL, if (keep) 0 else m?.outside ?: 255)
    }

    /** La selezione in piccolo, per disegnarla sopra l'immagine: un valore per ognuno dei [w] × [h] punti che si vedono da [way] (dall'immagine allo schermo). */
    fun shown(p: PhotoProject, way: Affine, w: Int, h: Int): IntArray = p.selection?.let { s -> store.maskRows(s.copy(place = s.place.then(way)), 0, 0, w, h) } ?: IntArray(w * h)

    companion object {
        private const val HIGH = 64
        private const val FINE = 16
        private const val FAR = 1_000_000

        /** Quanto i [width] punti della riga [y], da [left], stanno dentro [line], da 0 a 255: sedici righe sottili per punto, e in orizzontale la parte esatta. */
        internal fun inside(line: List<Spot>, left: Int, y: Int, width: Int, out: IntArray, at: Int) {
            // i lati che passano di qui, e in [sum] quanto cambia da un punto al successivo
            val sides = line.indices.filter { i -> line[i].y.let { a -> line[(i + 1) % line.size].y.let { b -> min(a, b) <= y + 1 && max(a, b) >= y } } }
            if (sides.isEmpty()) return out.fill(0, at, at + width)
            val sum = FloatArray(width + 2)
            fun add(x: Int, much: Float) {
                sum[x] += much
                sum[x + 1] -= much
            }
            for (s in 0 until FINE) {
                val cy = y + (s + 0.5) / FINE
                val cuts = ArrayList<Pair<Double, Int>>()
                for (i in sides) {
                    val (a, b) = line[i] to line[(i + 1) % line.size]
                    if ((a.y <= cy) != (b.y <= cy)) cuts += a.x - left + (cy - a.y) / (b.y - a.y) * (b.x - a.x) to if (b.y > a.y) 1 else -1
                }
                cuts.sortBy { it.first }
                var turns = 0
                for (i in 0 until cuts.size - 1) {
                    turns += cuts[i].second
                    if (turns == 0) continue
                    val (from, to) = cuts[i].first.coerceIn(0.0, width.toDouble()) to cuts[i + 1].first.coerceIn(0.0, width.toDouble())
                    if (to <= from) continue
                    val (x0, x1) = from.toInt() to min(to.toInt(), width - 1)
                    if (x0 >= width) continue
                    if (x0 == x1) add(x0, (to - from).toFloat()) else {
                        add(x0, (x0 + 1 - from).toFloat())
                        sum[x0 + 1] += 1f
                        sum[x1] -= 1f
                        add(x1, (to - x1).toFloat())
                    }
                }
            }
            var now = 0f
            for (x in 0 until width) {
                now += sum[x]
                out[at + x] = (now * 255 / FINE).roundToInt().coerceIn(0, 255)
            }
        }

        /** Una media su 2r+1 punti, in orizzontale e in verticale. */
        internal fun blur(a: IntArray, w: Int, h: Int, r: Int) {
            val n = 2 * r + 1
            IntStream.range(0, h).parallel().forEach { y ->
                val line = a.copyOfRange(y * w, (y + 1) * w)
                var sum = 0
                for (x in -r..r) sum += line[x.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    a[y * w + x] = (sum + r) / n
                    sum += line[min(w - 1, x + r + 1)] - line[max(0, x - r)]
                }
            }
            IntStream.range(0, w).parallel().forEach { x ->
                val line = IntArray(h) { a[it * w + x] }
                var sum = 0
                for (y in -r..r) sum += line[y.coerceIn(0, h - 1)]
                for (y in 0 until h) {
                    a[y * w + x] = (sum + r) / n
                    sum += line[min(h - 1, y + r + 1)] - line[max(0, y - r)]
                }
            }
        }
    }
}

/** Una zona su cui lavorare, più o meno coperta. */
sealed interface Cover {
    /** Il rettangolo che tocca. */
    val box: Box

    /** Quanto è larga la sua parte sottile: da questa dipende quanto guardare intorno. */
    val radius: Double

    /** La stessa nei punti dove la porta [way]. */
    fun moved(way: Affine): Cover

    /** Scrive in [out] quanto sono coperti, da 0 a 255, i punti da ([left], [top]) per [w] × [h]. */
    fun cover(out: IntArray, left: Int, top: Int, w: Int, h: Int)
}

/** Quello che sta dentro la linea chiusa [line]. */
data class Region(val line: List<Spot>) : Cover {
    override val box by lazy { Box(line.minOf { it.x } - 1, line.minOf { it.y } - 1, line.maxOf { it.x } + 1, line.maxOf { it.y } + 1) }
    override val radius get() = min(box.width, box.height) / 2
    override fun moved(way: Affine) = Region(line.map { Spot(way.x(it.x, it.y), way.y(it.x, it.y)) })

    override fun cover(out: IntArray, left: Int, top: Int, w: Int, h: Int) {
        IntStream.range(0, h).parallel().forEach { r -> Selections.inside(line, left, top + r, w, out, r * w) }
    }

    fun holds(p: Spot) = IntArray(1).also { cover(it, floor(p.x).toInt(), floor(p.y).toInt(), 1, 1) }[0] > 100
}

/**
 * Una pennellata: la linea [points] percorsa da un pennello di raggio [radius], pieno fino a [hardness] del raggio e poi sempre più leggero. Quanto un
 * punto è coperto dipende solo da quanto è lontano dalla linea: in piccolo sullo schermo e in grande nel file viene uguale.
 */
data class Stroke(val points: List<Spot>, override val radius: Double, val hardness: Double) : Cover {
    override fun moved(way: Affine) = Stroke(points.map { Spot(way.x(it.x, it.y), way.y(it.x, it.y)) }, radius * way.zoom, hardness)

    override val box by lazy { Box(points.minOf { it.x } - radius - 1, points.minOf { it.y } - radius - 1, points.maxOf { it.x } + radius + 1, points.maxOf { it.y } + radius + 1) }

    override fun cover(out: IntArray, left: Int, top: Int, w: Int, h: Int) {
        out.fill(0, 0, w * h)
        add(out, left, top, w, h, 0)
    }

    /** Aggiunge a [out] i tratti dal punto [from] in poi: tenendo il più coperto, una pennellata cresce senza rifarla. */
    fun add(out: IntArray, left: Int, top: Int, w: Int, h: Int, from: Int) {
        // un punto più piccolo di un punto non deve sparire
        val r = max(radius, 0.5)
        val soft = max(r * (1 - hardness), 1.0)
        val full = max(0.0, r - soft)
        for (i in from.coerceAtLeast(0) until max(1, points.size - 1)) {
            val a = points[i]
            val b = points[min(i + 1, points.lastIndex)]
            val (vx, vy) = b.x - a.x to b.y - a.y
            val long = vx * vx + vy * vy
            val y0 = max(0, floor(min(a.y, b.y) - r - 1).toInt() - top)
            val y1 = min(h, ceil(max(a.y, b.y) + r + 1).toInt() - top)
            val x0 = max(0, floor(min(a.x, b.x) - r - 1).toInt() - left)
            val x1 = min(w, ceil(max(a.x, b.x) + r + 1).toInt() - left)
            for (y in y0 until y1) for (x in x0 until x1) {
                val px = left + x + 0.5 - a.x
                val py = top + y + 0.5 - a.y
                val t = if (long == 0.0) 0.0 else ((px * vx + py * vy) / long).coerceIn(0.0, 1.0)
                val dx = px - vx * t
                val dy = py - vy * t
                val d = dx * dx + dy * dy
                if (d >= (r + 0.5) * (r + 0.5)) continue
                val k = ((r + 0.5 - sqrt(d)) / (soft + 0.5)).coerceIn(0.0, 1.0)
                val v = ((if (full > 0 && hardness > 0.95) k else k * k * (3 - 2 * k)) * 255).roundToInt()
                val at = y * w + x
                if (v > out[at]) out[at] = v
            }
        }
    }
}
