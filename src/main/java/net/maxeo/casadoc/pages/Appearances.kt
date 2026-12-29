package net.maxeo.casadoc.pages

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Gli aspetti di una pagina, sul posto. Lavorano su una griglia ridotta per il fondo, così costano poco anche su pagine grandi. */
internal object Appearances {
    /** Carta bianca e ombre tolte: il fondo stimato a blocchi divide ogni canale, così inchiostri e colori restano. */
    fun document(p: Pixels) {
        val grid = Background(p)
        val curve = IntArray(256) { i ->
            // il quasi bianco diventa bianco, gli inchiostri si scuriscono appena
            val x = (i / 255.0 / 0.9).coerceAtMost(1.0)
            (x.pow(1.15) * 255).roundToInt()
        }
        val a = p.argb
        for (y in 0 until p.height) for (x in 0 until p.width) {
            val i = y * p.width + x
            val v = a[i]
            val bg = grid.at(x, y)
            val r = curve[min(255, (v shr 16 and 255) * 255 / max(1, bg shr 16 and 255))]
            val g = curve[min(255, (v shr 8 and 255) * 255 / max(1, bg shr 8 and 255))]
            val b = curve[min(255, (v and 255) * 255 / max(1, bg and 255))]
            a[i] = -0x1000000 or (r shl 16) or (g shl 8) or b
        }
    }

    /** Grigi sulla carta già pulita. */
    fun grey(p: Pixels) {
        document(p)
        val a = p.argb
        for (i in 0 until p.width * p.height) a[i] = grey(luma(a[i]))
    }

    /** Carta pulita e colori più accesi: ogni canale si allontana dal grigio dello stesso punto, così i grigi restano grigi. */
    fun vivid(p: Pixels) {
        document(p)
        val a = p.argb
        for (i in 0 until p.width * p.height) {
            val v = a[i]
            val l = luma(v)
            fun far(c: Int) = (l + (c - l) * VIVID / 10).coerceIn(0, 255)
            a[i] = -0x1000000 or (far(v shr 16 and 255) shl 16) or (far(v shr 8 and 255) shl 8) or far(v and 255)
        }
    }

    /**
     * Bianco e nero con una soglia locale: ogni punto si confronta con la media dei vicini, non con un valore uguale per tutta la pagina.
     * Il passaggio fra i due è una rampa breve, così i bordi delle lettere restano morbidi; il rumore sulla carta non arriva alla soglia.
     */
    fun blackWhite(p: Pixels) {
        document(p)
        val a = p.argb
        val n = p.width * p.height
        for (i in 0 until n) a[i] = luma(a[i])
        val mean = LocalMean(a, p.width, p.height)
        for (y in 0 until p.height) for (x in 0 until p.width) {
            val i = y * p.width + x
            val v = a[i]
            val threshold = min(mean.at(x, y) * 0.86, 215.0)
            val t = ((v - (threshold - SOFT)) / (2 * SOFT)).coerceIn(0.0, 1.0)
            // abbastanza scuro è inchiostro anche in mezzo a una macchia grande
            val level = if (v < 70) 0 else (t * t * (3 - 2 * t) * 255).roundToInt()
            a[i] = grey(level)
        }
    }

    private const val SOFT = 14.0

    /** In decimi: quanto si allontanano i colori dal grigio. */
    private const val VIVID = 16

    private fun luma(v: Int) = ((v shr 16 and 255) * 77 + (v shr 8 and 255) * 150 + (v and 255) * 29 + 128) shr 8
    private fun grey(l: Int) = -0x1000000 or (l shl 16) or (l shl 8) or l

    /** Il colore della carta in ogni punto: il chiaro di ogni blocco, allargato ai vicini più chiari e poi ammorbidito. */
    private class Background(p: Pixels) {
        private val cols: Int
        private val rows: Int
        private val cellW: Double
        private val cellH: Double
        private val color: IntArray

        init {
            val long = max(p.width, p.height)
            val cell = max(4, long / 48)
            cols = max(1, (p.width + cell - 1) / cell)
            rows = max(1, (p.height + cell - 1) / cell)
            cellW = p.width.toDouble() / cols
            cellH = p.height.toDouble() / rows
            val hist = IntArray(cols * rows * 3 * 64)
            val count = IntArray(cols * rows)
            for (y in 0 until p.height) {
                val row = min(rows - 1, (y / cellH).toInt())
                for (x in 0 until p.width) {
                    val c = row * cols + min(cols - 1, (x / cellW).toInt())
                    val v = p.argb[y * p.width + x]
                    val base = c * 192
                    hist[base + (v shr 18 and 63)]++
                    hist[base + 64 + (v shr 10 and 63)]++
                    hist[base + 128 + (v shr 2 and 63)]++
                    count[c]++
                }
            }
            // il novantesimo percentile di ogni canale: la carta, anche dove ci sono righe di testo
            val raw = Array(3) { IntArray(cols * rows) }
            for (c in 0 until cols * rows) for (ch in 0 until 3) {
                val want = count[c] * 0.9
                var seen = 0
                var bin = 0
                while (bin < 63 && seen + hist[c * 192 + ch * 64 + bin] < want) seen += hist[c * 192 + ch * 64 + bin++]
                raw[ch][c] = bin * 4 + 2
            }
            val luma = IntArray(cols * rows) { (raw[0][it] * 77 + raw[1][it] * 150 + raw[2][it] * 29) shr 8 }
            val paper = luma.sorted()[luma.size * 3 / 4].coerceAtLeast(32)
            fun near(r: Int, c: Int) = (max(0, r - 1)..min(rows - 1, r + 1)).flatMap { rr -> (max(0, c - 1)..min(cols - 1, c + 1)).map { rr * cols + it } }
            val wide = Array(3) { IntArray(cols * rows) }
            for (r in 0 until rows) for (c in 0 until cols) {
                // un blocco molto più scuro dei vicini è tutto inchiostro o una foto: prende la carta del vicino più chiaro. Un'ombra scende
                // piano e resta sua, così si toglie anche vicino al bordo dell'ombra
                val i = r * cols + c
                val best = near(r, c).maxBy { luma[it] }
                val from = if (luma[i] < luma[best] * 0.72) best else i
                for (ch in 0 until 3) wide[ch][i] = raw[ch][from].coerceAtLeast(paper / 2)
            }
            color = IntArray(cols * rows)
            for (r in 0 until rows) for (c in 0 until cols) {
                // una media leggera, col blocco stesso che pesa di più
                var weight = 0
                val ch = IntArray(3)
                for (j in near(r, c)) {
                    val k = if (j == r * cols + c) 8 else 1
                    weight += k
                    for (x in 0 until 3) ch[x] += wide[x][j] * k
                }
                color[r * cols + c] = ((ch[0] / weight) shl 16) or ((ch[1] / weight) shl 8) or (ch[2] / weight)
            }
        }

        /** Fra i centri dei blocchi, in linea retta. */
        fun at(x: Int, y: Int): Int {
            val fx = ((x + 0.5) / cellW - 0.5).coerceIn(0.0, cols - 1.0)
            val fy = ((y + 0.5) / cellH - 0.5).coerceIn(0.0, rows - 1.0)
            val c0 = fx.toInt()
            val r0 = fy.toInt()
            val c1 = min(c0 + 1, cols - 1)
            val r1 = min(r0 + 1, rows - 1)
            val ax = ((fx - c0) * 256).toInt()
            val ay = ((fy - r0) * 256).toInt()
            val p00 = color[r0 * cols + c0]
            val p10 = color[r0 * cols + c1]
            val p01 = color[r1 * cols + c0]
            val p11 = color[r1 * cols + c1]
            var out = 0
            var shift = 16
            while (shift >= 0) {
                val top = (p00 shr shift and 255) * (256 - ax) + (p10 shr shift and 255) * ax
                val bottom = (p01 shr shift and 255) * (256 - ax) + (p11 shr shift and 255) * ax
                out = out or (((top * (256 - ay) + bottom * ay + 32768) shr 16) shl shift)
                shift -= 8
            }
            return out
        }
    }

    /** La media dei grigi intorno a ogni punto, su una griglia ridotta di un fattore e poi riletta in linea retta. */
    private class LocalMean(grey: IntArray, width: Int, height: Int) {
        private val f = max(1, max(width, height) / 400)
        private val w = (width + f - 1) / f
        private val h = (height + f - 1) / f
        private val mean = FloatArray(w * h)

        init {
            val small = FloatArray(w * h)
            val count = IntArray(w * h)
            for (y in 0 until height) for (x in 0 until width) {
                val i = (y / f) * w + x / f
                small[i] += grey[y * width + x].toFloat()
                count[i]++
            }
            for (i in small.indices) small[i] /= max(1, count[i])
            val radius = max(2, max(w, h) / 40)
            // due passate di una media scorrevole, prima per righe e poi per colonne
            val across = FloatArray(w * h)
            for (y in 0 until h) {
                var sum = 0f
                var n = 0
                for (x in -radius until w + radius) {
                    val add = x + radius
                    if (add in 0 until w) { sum += small[y * w + add]; n++ }
                    val drop = x - radius - 1
                    if (drop in 0 until w) { sum -= small[y * w + drop]; n-- }
                    if (x in 0 until w) across[y * w + x] = sum / n
                }
            }
            for (x in 0 until w) {
                var sum = 0f
                var n = 0
                for (y in -radius until h + radius) {
                    val add = y + radius
                    if (add in 0 until h) { sum += across[add * w + x]; n++ }
                    val drop = y - radius - 1
                    if (drop in 0 until h) { sum -= across[drop * w + x]; n-- }
                    if (y in 0 until h) mean[y * w + x] = sum / n
                }
            }
        }

        fun at(x: Int, y: Int): Double {
            val fx = ((x + 0.5) / f - 0.5).coerceIn(0.0, w - 1.0)
            val fy = ((y + 0.5) / f - 0.5).coerceIn(0.0, h - 1.0)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, w - 1)
            val y1 = min(y0 + 1, h - 1)
            val ax = fx - x0
            val ay = fy - y0
            val top = mean[y0 * w + x0] * (1 - ax) + mean[y0 * w + x1] * ax
            val bottom = mean[y1 * w + x0] * (1 - ax) + mean[y1 * w + x1] * ax
            return top * (1 - ay) + bottom * ay
        }
    }
}
