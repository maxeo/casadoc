package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.photo.decode.Pixels
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * L'impronta di una foto, già raddrizzata: abbastanza per dire se due foto sono quasi uguali senza riaprirle. [luma] è la luce in
 * [SIDE] × [SIDE] celle, [chroma] i due colori in 8 × 8. [taken] è l'istante dello scatto in millisecondi, 0 se non viene da una fotocamera.
 */
class PhotoPrint(
    val width: Int, val height: Int, val taken: Long,
    /** Quanto sono netti i particolari rispetto ai contrasti; NaN se la foto è troppo piccola per dirlo. */
    val sharpness: Float,
    /** Ha larghe zone di un colore esatto: una schermata o un disegno, non uno scatto. */
    val graphic: Boolean,
    /** Il formato non perde niente: due file così, con le stesse misure, non sono uno la copia dell'altro. */
    val lossless: Boolean,
    val luma: ByteArray, val chroma: ByteArray,
) {
    val pixels get() = width.toLong() * height
    val aspect get() = width.toFloat() / height

    /** I riquadri, dei 16, in cui c'è qualcosa da riconoscere. */
    val textured: Int

    /** Un muro, il cielo, una sfumatura: assomigliano a troppe altre foto e non si confrontano. */
    val plain: Boolean

    /** pHash: i segni delle 64 onde più larghe. */
    val hash: Long

    init {
        var mask = 0
        val cells = FloatArray(BLOCK * BLOCK)
        for (b in 0 until 16) if (block(b, 0, 0, cells) && deviation(cells) >= TEXTURE) mask = mask or (1 shl b)
        textured = mask
        plain = Integer.bitCount(mask) < MIN_TEXTURED
        hash = hashOf(luma)
    }

    /** Non ha niente di netto, eppure qualcosa ci si dovrebbe vedere. */
    val blurred get() = !graphic && sharpness < BLURRED && Integer.bitCount(textured) >= MIN_TEXTURED_BLUR

    /**
     * Mette in [out] il riquadro [b] spostato di ([dx], [dy]) mezze celle, tolte le medie di righe e colonne: così le righe di testo, le
     * liste e gli orizzonti, che si assomigliano tutti, non contano. Falso se esce dalla foto.
     */
    fun block(b: Int, dx: Int, dy: Int, out: FloatArray): Boolean {
        val x0 = b % 4 * BLOCK + (dx shr 1)
        val y0 = b / 4 * BLOCK + (dy shr 1)
        val right = dx and 1
        val down = dy and 1
        if (x0 < 0 || y0 < 0 || x0 + BLOCK + right > SIDE || y0 + BLOCK + down > SIDE) return false
        val rows = FloatArray(BLOCK)
        val columns = FloatArray(BLOCK)
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            val i = (y0 + y) * SIDE + x0 + x
            val v = if (right + down == 0) light(i).toFloat() else (light(i) + light(i + right) + light(i + down * SIDE) + light(i + right + down * SIDE)) / 4f
            out[y * BLOCK + x] = v
            rows[y] += v / BLOCK
            columns[x] += v / BLOCK
        }
        val mean = rows.average().toFloat()
        for (i in out.indices) out[i] += mean - rows[i / BLOCK] - columns[i % BLOCK]
        return true
    }

    fun light(i: Int) = luma[i].toInt() and 255

    companion object {
        const val SIDE = 32
        const val BLOCK = 8
        const val COLORS = 8

        /** Il lato lungo a cui si misura la nitidezza, uguale per tutte. */
        const val SHARP_SIDE = 400
        private const val TEXTURE = 4f
        private const val MIN_TEXTURED = 5
        private const val MIN_TEXTURED_BLUR = 7
        const val BLURRED = 0.01f

        /** L'impronta di [p], già dritta; le misure vere sono in [Pixels.sourceWidth] e [Pixels.sourceHeight]. */
        fun of(p: Pixels, taken: Long, lossless: Boolean): PhotoPrint {
            // un piano solo per la luce: i colori si sommano direttamente nelle loro 8 × 8 celle
            val y = FloatArray(p.argb.size)
            val u = FloatArray(COLORS * COLORS)
            val v = FloatArray(COLORS * COLORS)
            val count = IntArray(COLORS * COLORS)
            for (i in y.indices) {
                val c = p.argb[i]
                val a = c ushr 24
                var r = c shr 16 and 255
                var g = c shr 8 and 255
                var b = c and 255
                // il trasparente si guarda sul bianco
                if (a != 255) {
                    r = 255 + (r - 255) * a / 255
                    g = 255 + (g - 255) * a / 255
                    b = 255 + (b - 255) * a / 255
                }
                val light = 0.299f * r + 0.587f * g + 0.114f * b
                y[i] = light
                val cell = i / p.width * COLORS / p.height * COLORS + i % p.width * COLORS / p.width
                u[cell] += b - light
                v[cell] += r - light
                count[cell]++
            }
            fun colors(sums: FloatArray, scale: Float) = ByteArray(sums.size) { (128 + sums[it] / count[it].coerceAtLeast(1) * scale).roundToInt().coerceIn(0, 255).toByte() }
            val long = maxOf(p.width, p.height)
            val sharp = if (long < SHARP_SIDE) null else {
                val w = (p.width * SHARP_SIDE / long.toFloat()).roundToInt().coerceAtLeast(1)
                val h = (p.height * SHARP_SIDE / long.toFloat()).roundToInt().coerceAtLeast(1)
                Sharpness.of(if (w == p.width && h == p.height) y else shrink(y, p.width, p.height, w, h), w, h)
            }
            val small = shrink(y, p.width, p.height, SIDE, SIDE)
            return PhotoPrint(p.sourceWidth, p.sourceHeight, taken, sharp ?: Float.NaN, Sharpness.graphic(y, p.width, p.height), lossless, ByteArray(small.size) { small[it].roundToInt().coerceIn(0, 255).toByte() }, colors(u, 0.564f) + colors(v, 0.713f))
        }

        /** Riduce a [w] × [h] pesando anche i punti a cavallo di due celle: misure diverse della stessa foto danno gli stessi numeri. */
        fun shrink(from: FloatArray, fromW: Int, fromH: Int, w: Int, h: Int): FloatArray {
            // le quote di ogni punto si preparano prima: la foto si legge una riga alla volta, che per la memoria è molto più veloce
            val most = w + fromW
            val cells = IntArray(most)
            val points = IntArray(most)
            val parts = FloatArray(most)
            var n = 0
            for (x in 0 until w) spread(x, w, fromW) { at, weight ->
                cells[n] = x
                points[n] = at
                parts[n++] = weight
            }
            val half = FloatArray(w * fromH)
            for (y in 0 until fromH) for (k in 0 until n) half[y * w + cells[k]] += from[y * fromW + points[k]] * parts[k]
            val out = FloatArray(w * h)
            for (y in 0 until h) spread(y, h, fromH) { at, weight -> for (x in 0 until w) out[y * w + x] += half[at * w + x] * weight }
            return out
        }

        private inline fun spread(cell: Int, cells: Int, points: Int, add: (Int, Float) -> Unit) {
            val start = cell.toDouble() * points / cells
            val end = (cell + 1.0) * points / cells
            var i = start.toInt()
            while (i < end && i < points) {
                val part = minOf(end, i + 1.0) - maxOf(start, i.toDouble())
                if (part > 0) add(i, (part / (end - start)).toFloat())
                i++
            }
        }

        fun deviation(cells: FloatArray): Float {
            var sum = 0f
            for (c in cells) sum += c * c
            return sqrt(sum / cells.size)
        }

        private val WAVES = Array(8) { k -> FloatArray(SIDE) { cos(PI * (k + 1) * (2 * it + 1) / (2 * SIDE)).toFloat() } }

        private fun hashOf(luma: ByteArray): Long {
            val half = FloatArray(8 * SIDE)
            for (y in 0 until SIDE) for (k in 0 until 8) {
                var s = 0f
                for (x in 0 until SIDE) s += (luma[y * SIDE + x].toInt() and 255) * WAVES[k][x]
                half[y * 8 + k] = s
            }
            var hash = 0L
            for (j in 0 until 8) for (k in 0 until 8) {
                var s = 0f
                for (y in 0 until SIDE) s += half[y * 8 + k] * WAVES[j][y]
                if (s > 0) hash = hash or (1L shl (j * 8 + k))
            }
            return hash
        }
    }
}
