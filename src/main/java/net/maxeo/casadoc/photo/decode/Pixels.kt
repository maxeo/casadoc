package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException

/** Un'immagine che non si può mostrare: il messaggio, in italiano, si mostra così com'è. */
class PhotoException(override val text: UiText) : IOException(), ShownProblem {
    override val message get() = text.toString()
}

/**
 * Un'immagine letta: colori ARGB non premoltiplicati, riga per riga. [sourceWidth] e [sourceHeight] sono le misure scritte nel file, più
 * grandi se si è ridotto; [partial] dice che il file si è interrotto e il resto è vuoto.
 */
class Pixels(val width: Int, val height: Int, val argb: IntArray, val sourceWidth: Int = width, val sourceHeight: Int = height, val partial: Boolean = false) {
    /** Girata in senso orario di [quarters] quarti di giro. */
    fun turned(quarters: Int): Pixels {
        val q = quarters and 3
        if (q == 0) return this
        val swap = q != 2
        val (w, h) = if (swap) height to width else width to height
        val out = IntArray(argb.size)
        for (y in 0 until height) for (x in 0 until width) {
            val at = when (q) {
                1 -> x * w + (w - 1 - y)
                2 -> (h - 1 - y) * w + (w - 1 - x)
                else -> (h - 1 - x) * w + y
            }
            out[at] = argb[y * width + x]
        }
        return Pixels(w, h, out, if (swap) sourceHeight else sourceWidth, if (swap) sourceWidth else sourceHeight, partial)
    }

    /** Specchiata da sinistra a destra. */
    fun mirrored() = Pixels(width, height, IntArray(argb.size) { argb[it / width * width + (width - 1 - it % width)] }, sourceWidth, sourceHeight, partial)

    /** Raddrizzata secondo l'orientamento EXIF (1-8). */
    fun oriented(exif: Int): Pixels = when (exif) {
        2 -> mirrored()
        3 -> turned(2)
        4 -> mirrored().turned(2)
        5 -> mirrored().turned(3)
        6 -> turned(1)
        7 -> mirrored().turned(1)
        8 -> turned(3)
        else -> this
    }
}

/**
 * Raccoglie un'immagine di [width] × [height] riga per riga e la riduce man mano (media dei punti) se passa i [max] pixel, così in
 * memoria non c'è mai quella intera. Le righe di uno stesso gruppo di riduzione devono arrivare di seguito, dall'alto o dal basso.
 */
class Raster(val width: Int, val height: Int, max: Int) {
    /** Di quanto si riduce ogni lato. */
    val step: Int

    /** La riga da riempire e poi passare a [put]. */
    val row: IntArray
    private val w: Int
    private val h: Int
    private val out: IntArray
    private val sums: LongArray?
    private var group = -1
    private var count = 0
    private var rows = 0

    init {
        checkSize(width.toLong(), height.toLong())
        var s = 1
        while (((width + s - 1) / s).toLong() * ((height + s - 1) / s) > max) s++
        step = s
        w = (width + s - 1) / s
        h = (height + s - 1) / s
        row = IntArray(width)
        out = IntArray(w * h)
        sums = if (s > 1) LongArray(w * 4) else null
    }

    fun put(y: Int, line: IntArray = row) {
        if (y !in 0 until height) return
        rows++
        if (sums == null) {
            System.arraycopy(line, 0, out, y * w, w)
            return
        }
        if (y / step != group) {
            flush()
            group = y / step
        }
        count++
        // il colore pesa quanto è opaco: il bordo di una figura non si sporca col colore di ciò che è trasparente
        for (x in 0 until width) {
            val c = line[x]
            val a = c ushr 24
            val i = x / step * 4
            sums[i] += a.toLong()
            sums[i + 1] += (a * (c shr 16 and 0xff)).toLong()
            sums[i + 2] += (a * (c shr 8 and 0xff)).toLong()
            sums[i + 3] += (a * (c and 0xff)).toLong()
        }
    }

    private fun flush() {
        if (sums == null || group < 0 || count == 0) return
        for (x in 0 until w) {
            val i = x * 4
            val a = sums[i]
            val n = count.toLong() * minOf(step, width - x * step)
            out[group * w + x] = if (a == 0L) 0 else argb(((a + n / 2) / n).toInt(), ((sums[i + 1] + a / 2) / a).toInt(), ((sums[i + 2] + a / 2) / a).toInt(), ((sums[i + 3] + a / 2) / a).toInt())
        }
        sums.fill(0)
        count = 0
    }

    /** Esegue [block], che riempie le righe; se si interrompe dopo averne date alcune si tengono quelle. */
    inline fun fill(block: Raster.() -> Unit): Pixels {
        var broken = false
        try {
            block()
        } catch (e: Exception) {
            if (e is PhotoException || e is TooSlowException || isEmpty()) throw e
            broken = true
        }
        return finish(broken)
    }

    fun isEmpty() = rows == 0

    fun finish(broken: Boolean = false): Pixels {
        flush()
        return Pixels(w, h, out, width, height, broken)
    }

    companion object {
        /** Rifiuta le misure impossibili prima di prendere memoria. */
        fun checkSize(width: Long, height: Long) {
            if (width <= 0 || height <= 0) throw IOException("misure sbagliate")
            if (width > 300_000 || height > 300_000 || width * height > 1_200_000_000L) throw PhotoException(UiText(R.string.photo_too_large_claimed, width, height))
        }
    }
}

fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
fun rgb(r: Int, g: Int, b: Int) = OPAQUE or (r shl 16) or (g shl 8) or b
fun gray(v: Int) = OPAQUE or (v * 0x010101)
fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

const val OPAQUE = 0xff shl 24
