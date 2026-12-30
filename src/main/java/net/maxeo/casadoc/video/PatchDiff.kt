package net.maxeo.casadoc.video

import kotlin.math.abs

/**
 * Che cosa è cambiato fra due immagini grandi uguali: una maschera di quanto ogni punto si tiene. Dove la differenza è piccola, come al bordo di una sfumatura, si tiene
 * in parte, e [color] fa tornare i conti: sul fotogramma da cui si è partiti il risultato è proprio quello che si è fatto.
 *
 * Una riga per volta, perché due fotogrammi in 4K insieme non starebbero nella memoria dell'app.
 */
class PatchDiff(private val width: Int, private val height: Int) {
    private val alpha = ByteArray(width * height)

    /** Quanta parte dell'immagine è cambiata, da 0 a 1. */
    var share = 0f
        private set

    /** Riempie [row] coi punti della riga [y], `AARRGGBB` non moltiplicati. */
    fun interface Rows {
        fun read(y: Int, row: IntArray)
    }

    /** Confronta [before] e [after]; dove [after] è trasparente si vede ancora [before]. */
    fun compare(before: Rows, after: Rows) {
        val a = IntArray(width)
        val b = IntArray(width)
        var changed = 0L
        var (left, top, right, bottom) = listOf(width, height, -1, -1)
        for (y in 0 until height) {
            before.read(y, a)
            after.read(y, b)
            for (x in 0 until width) {
                val far = far(a[x], over(b[x], a[x]))
                if (far <= NOISE) continue
                changed++
                alpha[y * width + x] = (255 * (far - NOISE) / (FULL - NOISE)).coerceIn(1, 255).toByte()
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
        }
        share = changed.toFloat() / alpha.size
        if (right >= 0) close(left, top, right, bottom)
    }

    /**
     * Chiude i buchi piccoli: dove un tratto ha per caso il colore di quello che c'era sotto la differenza non c'è, e appena il video si muove ci si vedrebbe attraverso.
     * Prima si allarga e poi si restringe altrettanto, così il bordo resta dov'era.
     */
    private fun close(left: Int, top: Int, right: Int, bottom: Int) {
        val r = minOf(width, height) / SMALL
        if (r == 0) return
        // il doppio: restringendo si deve vedere anche il vuoto intorno a quello che si è allargato
        val x0 = maxOf(0, left - 2 * r)
        val y0 = maxOf(0, top - 2 * r)
        val x1 = minOf(width - 1, right + 2 * r)
        val y1 = minOf(height - 1, bottom + 2 * r)
        for (most in listOf(true, false)) {
            val line = ByteArray(maxOf(width, height))
            for (y in y0..y1) pass(line, y * width, 1, x0, x1, r, most)
            for (x in x0..x1) pass(line, x, width, y0, y1, r, most)
        }
    }

    /** Ogni punto da [from] a [to] di una riga, o di una colonna, diventa il più pieno, o il più vuoto, di quelli a distanza [r]. */
    private fun pass(line: ByteArray, base: Int, step: Int, from: Int, to: Int, r: Int, most: Boolean) {
        var same = true
        for (i in from..to) {
            line[i] = alpha[base + i * step]
            if (line[i] != line[from]) same = false
        }
        if (same) return
        for (i in from..to) {
            var v = line[i].toInt() and 255
            for (j in maxOf(from, i - r)..minOf(to, i + r)) (line[j].toInt() and 255).let { v = if (most) maxOf(v, it) else minOf(v, it) }
            alpha[base + i * step] = v.toByte()
        }
    }

    /** Il ritocco nella riga [y], da [before] e [after] di quella riga: `AARRGGBB` non moltiplicati, in [out]. */
    fun row(y: Int, before: IntArray, after: IntArray, out: IntArray) {
        for (x in 0 until width) {
            val a = alpha[y * width + x].toInt() and 255
            out[x] = if (a == 0) 0 else color(before[x], over(after[x], before[x]), a)
        }
    }

    companion object {
        /** Fino a qui non è cambiato niente: aprendo e rifacendo l'immagine un colore si può arrotondare. */
        const val NOISE = 2

        /** Da qui in poi il punto si tiene tutto. */
        const val FULL = 12

        /** I buchi si chiudono fino a questa parte del lato corto, per parte. */
        private const val SMALL = 360

        /** Se è cambiato più di così non è un ritocco: è tutta l'immagine, per esempio con un filtro. */
        const val WHOLE = .8f

        private fun far(a: Int, b: Int) = maxOf(abs((a shr 16 and 255) - (b shr 16 and 255)), abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255)))

        private inline fun each(part: (Int) -> Int) = part(16) shl 16 or (part(8) shl 8) or part(0)

        /** [top] sopra [below], che è pieno. */
        internal fun over(top: Int, below: Int): Int {
            val a = top ushr 24
            if (a == 255) return top
            return 255 shl 24 or each { s -> ((top shr s and 255) * a + (below shr s and 255) * (255 - a) + 127) / 255 }
        }

        /** Il colore che, pieno [alpha] su 255 sopra [before], dà [after]. */
        internal fun color(before: Int, after: Int, alpha: Int) = alpha shl 24 or each { s -> (before shr s and 255).let { b -> (b + ((after shr s and 255) - b) * 255 / alpha).coerceIn(0, 255) } }
    }
}
