package net.maxeo.casadoc.code

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Come si prepara l'immagine prima di darla a ZXing: tutto quello che si può cambiare per leggere di più sta qui, il resto di [CodeReader]
 * non ne sa niente. Il bianco su nero lo prova ZXing da sé (l'indizio ALSO_INVERTED in [CodeReader]).
 */
internal object CodePrep {
    /** Come ZXing separa il nero dal bianco: punto per punto coi vicini, o con una soglia sola per tutta l'immagine. */
    enum class Black { LOCAL, GLOBAL }

    /** Un tentativo: l'immagine preparata, e come si riporta un punto trovato lì (in parti dell'immagine) a quella di partenza. */
    class Attempt(val image: Gray, val black: Black = Black.LOCAL, val back: (Float, Float) -> Pair<Float, Float> = { x, y -> x to y })

    // gradi a cui si prova a raddrizzare un codice a barre storto; il quarto di giro lo prova già ZXing
    private val ANGLES = intArrayOf(45, -45, 22, -22, 68, -68)
    private const val SMALL = 800
    private const val LEAST = 60

    /** Un fotogramma dal vivo: un tentativo solo, ne arriva subito un altro. */
    fun frame(image: Gray) = sequenceOf(Attempt(image))

    /** Una foto: si insiste, dal tentativo che costa meno. Si preparano solo quelli che servono davvero. */
    fun photo(image: Gray): Sequence<Attempt> = sequence {
        yield(Attempt(image))
        yield(Attempt(image, Black.GLOBAL))
        // rimpicciolita contro lo sfocato e il disturbo
        for (by in intArrayOf(2, 4)) if (minOf(image.width, image.height) / by >= LEAST) {
            val small = shrunk(image, by)
            yield(Attempt(small))
            yield(Attempt(small, Black.GLOBAL))
        }
        // ingrandita per i codici minuscoli
        if (maxOf(image.width, image.height) <= SMALL) yield(Attempt(doubled(image)))
        contrasted(image)?.let { yield(Attempt(it)) }
        // affilata contro lo sfocato, a tutta grandezza e a metà
        yield(Attempt(sharpened(image, maxOf(2, image.width / 400))))
        if (minOf(image.width, image.height) / 2 >= LEAST) yield(Attempt(sharpened(shrunk(image, 2), 3)))
        for (angle in ANGLES) yield(turned(image, angle))
    }

    /** Rimpicciolita facendo la media dei quadrati di lato [by]. */
    fun shrunk(image: Gray, by: Int): Gray {
        val w = image.width / by
        val h = image.height / by
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (j in 0 until by) for (i in 0 until by) sum += image.at(x * by + i, y * by + j)
            out[y * w + x] = (sum / (by * by)).toByte()
        }
        return Gray(w, h, out)
    }

    fun doubled(image: Gray): Gray {
        val w = image.width * 2
        val h = image.height * 2
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = image.luma[y / 2 * image.width + x / 2]
        return Gray(w, h, out)
    }

    /** I grigi usati (meno l'uno per cento ai due estremi) stirati da nero a bianco; null se lo sono già. */
    fun contrasted(image: Gray): Gray? {
        val count = IntArray(256)
        val size = image.width * image.height
        for (i in 0 until size) count[image.luma[i].toInt() and 0xff]++
        fun edge(values: IntProgression): Int {
            var sum = 0
            for (v in values) {
                sum += count[v]
                if (sum > size / 100) return v
            }
            return values.last
        }
        val low = edge(0..255)
        val high = edge(255 downTo 0)
        if (high - low !in 8..200) return null
        return Gray(image.width, image.height, ByteArray(size) { (((image.luma[it].toInt() and 0xff) - low) * 255 / (high - low)).coerceIn(0, 255).toByte() })
    }

    /** Ogni punto allontanato dalla media del quadrato di raggio [radius] che ha intorno: i bordi molli tornano netti. */
    fun sharpened(image: Gray, radius: Int): Gray {
        val w = image.width
        val h = image.height
        // le somme dall'angolo in alto a sinistra: la media di un quadrato costa quattro letture
        val sums = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                row += image.at(x, y)
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row
            }
        }
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val left = maxOf(0, x - radius)
            val right = minOf(w, x + radius + 1)
            val top = maxOf(0, y - radius)
            val bottom = minOf(h, y + radius + 1)
            val sum = sums[bottom * (w + 1) + right] - sums[top * (w + 1) + right] - sums[bottom * (w + 1) + left] + sums[top * (w + 1) + left]
            val here = image.at(x, y)
            out[y * w + x] = (here + 3 * (here - sum / ((right - left) * (bottom - top)))).coerceIn(0, 255).toByte()
        }
        return Gray(w, h, out)
    }

    /** L'immagine ruotata di [degrees] su un fondo bianco. */
    fun turned(image: Gray, degrees: Int): Attempt {
        val a = Math.toRadians(degrees.toDouble())
        val cos = cos(a).toFloat()
        val sin = sin(a).toFloat()
        val w = ceil(image.width * abs(cos) + image.height * abs(sin)).toInt()
        val h = ceil(image.width * abs(sin) + image.height * abs(cos)).toInt()
        val out = ByteArray(w * h) { -1 }
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - w / 2f
            val dy = y - h / 2f
            val sx = dx * cos + dy * sin + image.width / 2f
            val sy = -dx * sin + dy * cos + image.height / 2f
            if (sx < 0 || sy < 0 || sx > image.width - 1 || sy > image.height - 1) continue
            val left = sx.toInt()
            val top = sy.toInt()
            val right = minOf(left + 1, image.width - 1)
            val bottom = minOf(top + 1, image.height - 1)
            val fx = sx - left
            val fy = sy - top
            val upper = image.at(left, top) * (1 - fx) + image.at(right, top) * fx
            val lower = image.at(left, bottom) * (1 - fx) + image.at(right, bottom) * fx
            out[y * w + x] = (upper * (1 - fy) + lower * fy).toInt().toByte()
        }
        return Attempt(Gray(w, h, out)) { x, y ->
            val dx = x * w - w / 2f
            val dy = y * h - h / 2f
            (dx * cos + dy * sin) / image.width + .5f to (-dx * sin + dy * cos) / image.height + .5f
        }
    }
}
