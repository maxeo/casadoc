package net.maxeo.casadoc.hide

import net.maxeo.casadoc.ocr.OcrWord
import net.maxeo.casadoc.pdf.Spot
import net.maxeo.casadoc.retouch.StripWriter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Come si copre: [SOLID] è un colore pieno. */
enum class CoverStyle { SOLID, PIXELS, BLUR }

/** Una zona da coprire: un quadrilatero convesso, anche storto, in punti dell'immagine; [corners] nell'ordine in cui si girano. */
class Zone(val corners: List<Spot>) {
    val left = corners.minOf { it.x }
    val top = corners.minOf { it.y }
    val right = corners.maxOf { it.x }
    val bottom = corners.maxOf { it.y }

    // l'area con il segno dice da che parte si girano gli angoli
    private val way = corners.indices.sumOf { i -> corners[i].let { a -> corners[(i + 1) % corners.size].let { b -> (a.x * b.y - b.x * a.y).toDouble() } } }.let { if (it < 0) -1f else 1f }

    /** Dentro la zona, o a meno di [margin] punti dai suoi lati. */
    fun near(x: Float, y: Float, margin: Float = 0f): Boolean {
        if (x < left - margin || x > right + margin || y < top - margin || y > bottom + margin) return false
        return corners.indices.all { i ->
            val (a, b) = corners[i] to corners[(i + 1) % corners.size]
            val long = hypot(b.x - a.x, b.y - a.y)
            long < 1e-3f || ((b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)) * way / long >= -margin
        }
    }

    /** Da dove a dove arriva fra le altezze [from] e [to], tutto compreso; null se lì non passa. */
    fun span(from: Float, to: Float): Pair<Float, Float>? {
        if (to <= top || from >= bottom) return null
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        fun take(x: Float) {
            low = min(low, x)
            high = max(high, x)
        }
        for (i in corners.indices) {
            val (a, b) = corners[i] to corners[(i + 1) % corners.size]
            if (a.y in from..to) take(a.x)
            for (y in floatArrayOf(from, to)) if (y > min(a.y, b.y) && y < max(a.y, b.y)) take(a.x + (b.x - a.x) * (y - a.y) / (b.y - a.y))
        }
        return if (low <= high) low to high else null
    }

    /** La stessa zona in un'immagine [scale] volte più grande, che comincia in ([x], [y]). */
    fun moved(scale: Float, x: Float, y: Float) = Zone(corners.map { Spot(it.x * scale + x, it.y * scale + y) })

    companion object {
        fun of(left: Float, top: Float, right: Float, bottom: Float) = Zone(listOf(Spot(left, top), Spot(right, top), Spot(right, bottom), Spot(left, bottom)))

        /** Le parole [words] di una riga, anche storta, con un margine: il riquadro del riconoscimento a volte taglia il bordo delle lettere. */
        fun of(words: List<OcrWord>): Zone {
            val (a, b) = words.first().corners to words.last().corners
            var (ux, uy) = (b[1].x + b[2].x - a[0].x - a[3].x) to (b[1].y + b[2].y - a[0].y - a[3].y)
            hypot(ux, uy).let { if (it < 1e-3f) { ux = 1f; uy = 0f } else { ux /= it; uy /= it } }
            val all = words.flatMap { it.corners }
            val along = all.map { it.x * ux + it.y * uy }
            val across = all.map { it.y * ux - it.x * uy }
            val margin = max(MIN_MARGIN, (across.max() - across.min()) * MARGIN)
            val (l, r) = along.min() - margin to along.max() + margin
            val (t, d) = across.min() - margin to across.max() + margin
            return Zone(listOf(l to t, r to t, r to d, l to d).map { (p, q) -> Spot(p * ux - q * uy, p * uy + q * ux) })
        }

        /** Un volto trovato: intorno restano capelli, orecchie e mento, che lo fanno riconoscere. */
        fun face(left: Float, top: Float, right: Float, bottom: Float) = ((right - left) * FACE_MARGIN to (bottom - top) * FACE_MARGIN).let { (x, y) -> of(left - x, top - y, right + x, bottom + y) }

        private const val MARGIN = .3f
        private const val MIN_MARGIN = 3f
        private const val FACE_MARGIN = .2f
    }
}

/**
 * La forza minima di «Pixela» e «Sfoca», decisa solo qui: anche i video la prendono da qui.
 *
 * I quadretti o le sfumature di sempre, anche grossi, dicono qualcosa di quello che c'è sotto: una cifra in un riquadro tutto suo si
 * riconosce da pochi quadretti, e chi sa che carattere cercare prova tutte le combinazioni. Quindi quello che sta sotto non si guarda proprio:
 * i colori vengono da intorno alla zona, che si vede già, con un disegno sempre uguale che fa capire che lì c'è qualcosa di nascosto. Così il
 * risultato è lo stesso qualunque cosa ci sia sotto, a ogni grandezza della foto e del riquadro.
 */
object CoverStrength {
    /** Quadretti sul lato lungo della zona. */
    const val CELLS = 12

    /** Quanto stare lontani da ogni zona nascosta, in punti dell'immagine da cui si prendono i colori: rimpicciolendola i bordi si mescolano. */
    const val APART = 5f

    /** Quanto il disegno si stacca dai colori intorno. */
    const val PATTERN = .34f
    private const val SIDES = 8

    /** Quanti punti al massimo dà [around]. */
    const val AROUND = SIDES * 4

    /** I quadretti di una zona di [width] × [height] punti: quanti per riga e quanti in altezza. */
    fun grid(width: Float, height: Float): Pair<Int, Int> {
        val side = max(width, height) / CELLS
        return ceil(width / side - 1e-3f).toInt().coerceIn(1, CELLS) to ceil(height / side - 1e-3f).toInt().coerceIn(1, CELLS)
    }

    /** Quanto il quadretto [column], [row] va verso il grigio. */
    fun toward(column: Int, row: Int) = PATTERN * ((column * 7 + row * 11 + column * row * 3) % 10) / 9f

    /**
     * I punti di un'immagine di [width] × [height] da cui una zona, che sta in questo riquadro, prende i colori: intorno a lei, i più vicini che si
     * vedono. [hidden] dice quali sono di una delle zone nascoste, o a meno di [APART] da lei: quelli non si guardano mai.
     */
    fun around(left: Float, top: Float, right: Float, bottom: Float, width: Int, height: Int, hidden: (Float, Float) -> Boolean): List<Pair<Int, Int>> {
        val (w, h) = right - left to bottom - top
        val seen = ArrayList<Pair<Int, Int>>()
        var out = APART + 1.5f
        while (seen.isEmpty() && out < max(width, height)) {
            for (i in 0 until SIDES) {
                val t = (i + .5f) / SIDES
                for ((x, y) in listOf(left + w * t to top - out, left + w * t to bottom + out, left - out to top + h * t, right + out to top + h * t)) {
                    val (px, py) = floor(x).toInt() to floor(y).toInt()
                    if (px < 0 || py < 0 || px >= width || py >= height || hidden(px + .5f, py + .5f)) continue
                    seen += px to py
                }
            }
            out *= 2
        }
        return seen
    }

    /**
     * I colori dei quadretti di [zone] (rosso nel byte basso), in punti di un'immagine di [width] × [height]. [color] dà quello di un punto, e non
     * si chiede mai di uno che sta in una delle zone nascoste [all], o vicino.
     */
    fun colors(zone: Zone, all: List<Zone>, width: Int, height: Int, color: (Int, Int) -> Int): IntArray {
        val (columns, rows) = grid(zone.right - zone.left, zone.bottom - zone.top)
        val (w, h) = zone.right - zone.left to zone.bottom - zone.top
        val seen = around(zone.left, zone.top, zone.right, zone.bottom, width, height) { x, y -> all.any { it.near(x, y, APART) } }.map { (px, py) ->
            val c = color(px, py)
            floatArrayOf(px + .5f, py + .5f, (c and 255).toFloat(), (c shr 8 and 255).toFloat(), (c shr 16 and 255).toFloat())
        }
        return IntArray(columns * rows) { i ->
            val (cx, cy) = zone.left + w * (i % columns + .5f) / columns to zone.top + h * (i / columns + .5f) / rows
            var weight = 0f
            val sum = FloatArray(3)
            for (s in seen) {
                val k = 1 / ((s[0] - cx) * (s[0] - cx) + (s[1] - cy) * (s[1] - cy) + 1)
                weight += k
                for (c in 0..2) sum[c] += s[2 + c] * k
            }
            // verso il grigio, ogni quadretto di un tanto: il disegno dipende solo dal posto
            val toward = toward(i % columns, i / columns)
            (0..2).fold(255 shl 24) { v, c -> (if (weight == 0f) 128f else sum[c] / weight).let { it + (128 - it) * toward }.toInt().coerceIn(0, 255) shl 8 * c or v }
        }
    }
}

/**
 * Le zone [zones] coperte alla maniera [style] in un'immagine di [width] × [height] punti. I colori intorno si prendono da una sua copia più
 * piccola, di [smallWidth] × [smallHeight] punti, con [small]. Anteprima e copia passano dallo stesso codice.
 */
class Covering(val zones: List<Zone>, private val style: CoverStyle, val width: Int, val height: Int, smallWidth: Int, smallHeight: Int, small: (Int, Int) -> Int) {
    private class Patch(val zone: Zone, val columns: Int, val rows: Int, val colors: IntArray)

    private val patches = if (style == CoverStyle.SOLID) zones.map { Patch(it, 1, 1, intArrayOf(BLACK)) } else {
        val (sx, sy) = smallWidth.toFloat() / width to smallHeight.toFloat() / height
        val placed = zones.map { z -> Zone(z.corners.map { Spot(it.x * sx, it.y * sy) }) }
        zones.zip(placed) { z, p ->
            val (columns, rows) = CoverStrength.grid(p.right - p.left, p.bottom - p.top)
            Patch(z, columns, rows, CoverStrength.colors(p, placed, smallWidth, smallHeight, small))
        }
    }

    /** Copre le righe da [first] di un'immagine larga [across] punti e alta [down], che può essere questa rimpicciolita. In [pixels] ce ne sono [count]. */
    fun rows(pixels: IntArray, first: Int, count: Int, across: Int = width, down: Int = height) {
        val (sx, sy) = width.toFloat() / across to height.toFloat() / down
        for (p in patches) {
            val z = p.zone
            val from = max(first, floor(z.top / sy).toInt())
            val to = min(first + count, ceil(z.bottom / sy).toInt())
            for (y in from until to) {
                val (low, high) = z.span(y * sy, (y + 1) * sy) ?: continue
                val (l, r) = max(0, floor(low / sx).toInt()) to min(across, ceil(high / sx).toInt())
                val at = (y - first) * across
                if (style == CoverStyle.SOLID) {
                    if (l < r) pixels.fill(BLACK, at + l, at + r)
                    continue
                }
                val v = ((y + .5f) * sy - z.top) / (z.bottom - z.top) * p.rows
                for (x in l until r) {
                    val u = ((x + .5f) * sx - z.left) / (z.right - z.left) * p.columns
                    pixels[at + x] = if (style == CoverStyle.PIXELS) p.colors[v.toInt().coerceIn(0, p.rows - 1) * p.columns + u.toInt().coerceIn(0, p.columns - 1)] else mixed(p, u - .5f, v - .5f)
                }
            }
        }
    }

    private fun mixed(p: Patch, u: Float, v: Float): Int {
        val (x, y) = floor(u).toInt() to floor(v).toInt()
        fun soft(t: Float) = t * t * (3 - 2 * t)
        val (fx, fy) = soft(u - x) to soft(v - y)
        fun at(i: Int, j: Int) = p.colors[(y + j).coerceIn(0, p.rows - 1) * p.columns + (x + i).coerceIn(0, p.columns - 1)]
        val (a, b, c, d) = intArrayOf(at(0, 0), at(1, 0), at(0, 1), at(1, 1))
        fun part(s: Int) = (((a shr s and 255) * (1 - fx) + (b shr s and 255) * fx) * (1 - fy) + ((c shr s and 255) * (1 - fx) + (d shr s and 255) * fx) * fy + .5f).toInt()
        return BLACK or part(0) or (part(8) shl 8) or (part(16) shl 16)
    }

    /** Scrive in [writer] l'immagine che gli passa, con le zone già coperte: a chi comprime quello che c'era sotto non arriva mai. */
    fun writer(writer: StripWriter) = object : StripWriter {
        private var line = 0

        override fun rows(pixels: IntArray, count: Int) {
            this@Covering.rows(pixels, line, count)
            line += count
            writer.rows(pixels, count)
        }

        override fun finish() = writer.finish()
    }

    private companion object {
        const val BLACK = 255 shl 24
    }
}
