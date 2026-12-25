package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.photo.similar.PhotoPrint.Companion.BLOCK
import net.maxeo.casadoc.photo.similar.PhotoPrint.Companion.SIDE
import kotlin.math.abs
import kotlin.math.sqrt

/** Quanto si assomigliano due foto. Nel dubbio la risposta è no: una coppia persa costa poco, due foto diverse insieme possono costare una foto. */
object Likeness {
    /** Quante delle 64 onde possono cambiare fra due copie; [HashIndex] trova tutte quelle entro questa distanza. */
    const val COPY_BITS = 7

    private const val GONE = Float.MAX_VALUE

    /** Quanto [b] si scosta da [a] se è la stessa foto ricompressa, rimpicciolita o appena schiarita; null se non lo è. */
    fun copy(a: PhotoPrint, b: PhotoPrint): Float? {
        if (a.plain || b.plain || !sameShape(a, b)) return null
        // due scatti in momenti diversi non sono la stessa foto
        if (a.taken != 0L && b.taken != 0L && (a.taken / 1000 != b.taken / 1000 || a.taken != b.taken && a.taken % 1000 != 0L && b.taken % 1000 != 0L)) return null
        val sameSize = a.width == b.width && a.height == b.height
        val graphic = a.graphic || b.graphic
        // di una schermata con le stesse misure cambia di solito poco e quel poco conta: un messaggio, un'ora, un interruttore
        if (sameSize && (graphic || a.lossless && b.lossless)) return null
        if (colors(a, b) > 7) return null
        val n = SIDE * SIDE
        var sa = 0.0
        var sb = 0.0
        var aa = 0.0
        var bb = 0.0
        var ab = 0.0
        for (i in 0 until n) {
            val x = a.light(i).toDouble()
            val y = b.light(i).toDouble()
            sa += x
            sb += y
            aa += x * x
            bb += y * y
            ab += x * y
        }
        val va = aa / n - sa / n * (sa / n)
        val vb = bb / n - sb / n * (sb / n)
        val cov = ab / n - sa / n * (sb / n)
        if (cov <= 0 || cov * cov < 0.97 * va * vb) return null
        val gain = cov / va
        if (gain !in 0.7..1.4 || abs(sa - sb) / n > 45) return null
        val offset = sb / n - gain * sa / n
        var squares = 0.0
        var worst = 0.0
        for (i in 0 until n) {
            val d = abs(b.light(i) - gain * a.light(i) - offset)
            squares += d * d
            worst = maxOf(worst, d)
        }
        val error = sqrt(squares / n)
        if (error > (if (graphic) 2.0 else 5.0) || worst > (if (graphic) 10 else 30)) return null
        val blocks = blocks(a, b, 0, 0)
        return if (blocks.any { it < 0.85f }) null else error.toFloat()
    }

    /** Vero se due scatti vicini nel tempo sono quasi uguali, anche con la mano che si è spostata un po'. */
    fun shot(a: PhotoPrint, b: PhotoPrint): Boolean {
        if (a.plain || b.plain || a.graphic || b.graphic || !sameShape(a, b) || colors(a, b) > 8) return false
        // prima a celle intere, poi a mezze intorno al punto migliore
        var best = -1f
        var x = 0
        var y = 0
        for (dy in -SHIFT..SHIFT) for (dx in -SHIFT..SHIFT) {
            val blocks = blocks(a, b, dx * 2, dy * 2)
            if (same(blocks)) return true
            val mean = blocks.filter { it != GONE }.let { if (it.size < 5) -1f else it.average().toFloat() }
            if (mean > best) {
                best = mean
                x = dx * 2
                y = dy * 2
            }
        }
        for (dy in y - 1..y + 1) for (dx in x - 1..x + 1) if ((dx or dy) and 1 != 0 && same(blocks(a, b, dx, dy))) return true
        return false
    }

    private fun same(blocks: FloatArray): Boolean {
        val seen = blocks.filter { it != GONE }
        if (seen.size < 5 || seen.count { it >= 0.6f } < seen.size * 0.7f) return false
        // ai bordi c'è spesso lo stesso tavolo o lo stesso foglio: il soggetto sta in mezzo
        val middle = MIDDLE.map { blocks[it] }.filter { it != GONE }
        return middle.size >= 2 && middle.count { it < 0.6f } <= middle.size / 4
    }

    /** Di quante celle, su 32, si cerca lo spostamento. */
    private const val SHIFT = 2
    private val MIDDLE = listOf(5, 6, 9, 10)

    private fun sameShape(a: PhotoPrint, b: PhotoPrint) = abs(a.aspect / b.aspect - 1) <= 0.02f

    private fun colors(a: PhotoPrint, b: PhotoPrint): Int {
        var sum = 0
        for (i in a.chroma.indices) sum += abs((a.chroma[i].toInt() and 255) - (b.chroma[i].toInt() and 255))
        return sum / a.chroma.size
    }

    /** La correlazione di ogni riquadro in cui almeno una delle due ha qualcosa; [GONE] se non c'è niente o se spostato esce. */
    private fun blocks(a: PhotoPrint, b: PhotoPrint, dx: Int, dy: Int): FloatArray {
        val x = FloatArray(BLOCK * BLOCK)
        val y = FloatArray(BLOCK * BLOCK)
        return FloatArray(16) { i ->
            if ((a.textured or b.textured) shr i and 1 == 0 || !a.block(i, 0, 0, x) || !b.block(i, dx, dy, y)) return@FloatArray GONE
            var xx = 0f
            var yy = 0f
            var xy = 0f
            for (j in x.indices) {
                xx += x[j] * x[j]
                yy += y[j] * y[j]
                xy += x[j] * y[j]
            }
            if (xx == 0f || yy == 0f) 0f else xy / sqrt(xx * yy)
        }
    }
}

/** Impronte da ritrovare per somiglianza senza confrontarle tutte: entro 7 differenze almeno uno degli 8 byte è uguale. */
class HashIndex<T> {
    private val bands = Array(8) { HashMap<Int, MutableList<Pair<Long, T>>>() }

    fun add(hash: Long, item: T) = bands.forEachIndexed { i, b -> b.getOrPut(byte(hash, i)) { ArrayList(1) } += hash to item }

    fun near(hash: Long, found: (T) -> Unit) = bands.forEachIndexed { i, b ->
        for ((h, item) in b[byte(hash, i)].orEmpty()) {
            val far = h xor hash
            // solo dal primo byte uguale: gli altri lo ritroverebbero
            if (java.lang.Long.bitCount(far) <= Likeness.COPY_BITS && (0 until i).none { byte(far, it) == 0 }) found(item)
        }
    }

    private fun byte(hash: Long, i: Int) = (hash ushr i * 8).toInt() and 255
}
