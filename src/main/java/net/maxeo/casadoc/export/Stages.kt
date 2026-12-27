package net.maxeo.casadoc.export

import net.maxeo.casadoc.retouch.StripWriter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

// I passaggi fra chi disegna l'immagine a strisce e chi la scrive. I punti sono come in StripWriter: rosso nel byte basso, trasparenza in quello alto.

/** Raccoglie le righe e le passa a gruppi di [most], sempre a multipli di otto tranne le ultime: il JPEG li vuole così. */
private class Rows(private val next: StripWriter, private val width: Int, private val most: Int = 64) {
    private val held = IntArray(width * most)
    private var count = 0

    fun add(row: IntArray) {
        row.copyInto(held, count * width, 0, width)
        if (++count == most) flush()
    }

    fun flush() {
        if (count > 0) next.rows(held, count)
        count = 0
    }
}

/** I pesi con cui ogni punto d'arrivo prende quelli di partenza, su un lato. */
private class Weights(from: Int, to: Int, support: Double, kernel: (Double) -> Double) {
    val first = IntArray(to)
    val values: Array<FloatArray>

    init {
        val step = from.toDouble() / to
        // rimpicciolendo il filtro si allarga, se no si saltano dei punti
        val scale = maxOf(1.0, step)
        values = Array(to) { i ->
            val center = (i + 0.5) * step - 0.5
            val low = ceil(center - support * scale).toInt().coerceIn(0, from - 1)
            val high = floor(center + support * scale).toInt().coerceIn(low, from - 1)
            first[i] = low
            val w = DoubleArray(high - low + 1) { kernel((low + it - center) / scale) }
            val sum = w.sum()
            FloatArray(w.size) { if (sum == 0.0) 1f / w.size else (w[it] / sum).toFloat() }
        }
    }
}

private fun sinc(x: Double) = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
private fun lanczos(x: Double) = if (abs(x) < 3) sinc(x) * sinc(x / 3) else 0.0

/** Un filtro separato nei due versi, riga per riga: in memoria restano solo le righe che servono alla prossima. La trasparenza pesa i colori. */
private class Filtered(
    private val next: StripWriter, private val fromWidth: Int, private val fromHeight: Int, width: Int, height: Int, support: Double, kernel: (Double) -> Double,
) : StripWriter {
    private val across = Weights(fromWidth, width, support, kernel)
    private val down = Weights(fromHeight, height, support, kernel)
    private val width = width
    private val height = height
    private val held = HashMap<Int, FloatArray>()
    private val out = Rows(next, width)
    private val row = IntArray(width)
    private var read = 0
    private var written = 0

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            held[read] = narrow(pixels, y * fromWidth)
            read++
            emit()
        }
    }

    private fun narrow(pixels: IntArray, at: Int): FloatArray {
        val line = FloatArray(width * 4)
        for (x in 0 until width) {
            val w = across.values[x]
            var r = 0f
            var g = 0f
            var b = 0f
            var a = 0f
            for (i in w.indices) {
                val p = pixels[at + across.first[x] + i]
                val alpha = (p ushr 24) * w[i]
                r += (p and 255) * alpha
                g += (p shr 8 and 255) * alpha
                b += (p shr 16 and 255) * alpha
                a += alpha
            }
            line[x * 4] = r
            line[x * 4 + 1] = g
            line[x * 4 + 2] = b
            line[x * 4 + 3] = a
        }
        return line
    }

    private fun emit() {
        while (written < height && down.first[written] + down.values[written].size <= read) {
            val w = down.values[written]
            val first = down.first[written]
            val lines = Array(w.size) { held.getValue(first + it) }
            for (x in 0 until width) {
                var r = 0f
                var g = 0f
                var b = 0f
                var a = 0f
                for (i in w.indices) {
                    val l = lines[i]
                    r += l[x * 4] * w[i]
                    g += l[x * 4 + 1] * w[i]
                    b += l[x * 4 + 2] * w[i]
                    a += l[x * 4 + 3] * w[i]
                }
                row[x] = if (a <= 0f) 0 else {
                    fun c(v: Float) = (v / a).roundToInt().coerceIn(0, 255)
                    c(r) or (c(g) shl 8) or (c(b) shl 16) or (a.roundToInt().coerceIn(0, 255) shl 24)
                }
            }
            out.add(row)
            written++
            // le righe sopra la prossima non servono più
            val keep = if (written < height) down.first[written] else read
            held.keys.removeAll { it < keep }
        }
    }

    override fun finish() {
        out.flush()
        next.finish()
    }
}

/** Copia il punto più vicino, senza sfumare: per disegni e schermate. */
private class Dotted(private val next: StripWriter, private val fromWidth: Int, private val fromHeight: Int, private val width: Int, private val height: Int) : StripWriter {
    private val out = Rows(next, width)
    private val row = IntArray(width)
    private val columns = IntArray(width) { ((it + 0.5) * fromWidth / width).toInt().coerceAtMost(fromWidth - 1) }
    private var read = 0
    private var written = 0

    private fun source(y: Int) = ((y + 0.5) * fromHeight / height).toInt().coerceAtMost(fromHeight - 1)

    override fun rows(pixels: IntArray, count: Int) {
        while (written < height && source(written) < read + count) {
            val at = (source(written) - read) * fromWidth
            for (x in 0 until width) row[x] = pixels[at + columns[x]]
            out.add(row)
            written++
        }
        read += count
    }

    override fun finish() {
        out.flush()
        next.finish()
    }
}

/** [next] riceve [width] × [height] punti partendo da [fromWidth] × [fromHeight], coi contorni netti o a punti. */
fun resized(next: StripWriter, fromWidth: Int, fromHeight: Int, width: Int, height: Int, how: Resample): StripWriter = when (how) {
    Resample.DOTS -> Dotted(next, fromWidth, fromHeight, width, height)
    else -> Filtered(next, fromWidth, fromHeight, width, height, 3.0, ::lanczos)
}

/** Una sfocatura leggera, col raggio [radius] da 0 a 2 punti: toglie la grana fine, che nel JPG pesa molto. */
fun blurred(next: StripWriter, width: Int, height: Int, radius: Float): StripWriter {
    if (radius <= 0f) return next
    val sigma = radius.toDouble() / 2
    return Filtered(next, width, height, width, height, ceil(sigma * 3)) { exp(-it * it / (2 * sigma * sigma)) }
}
