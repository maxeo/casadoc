package net.maxeo.casadoc.code

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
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

    private const val SMALL = 800
    private const val LEAST = 60
    // quante zone si guardano per tentativo
    private const val SPOTS = 6

    /**
     * Un fotogramma dal vivo: un tentativo solo, ne arriva subito un altro. A turno si guarda l'immagine intera e le zone di
     * [CodeSpots], rimpicciolite: nessun fotogramma costa più di prima, e si leggono anche i codici che nell'intera sfuggono.
     */
    fun frame(image: Gray, turn: Int = 0): Sequence<Attempt> =
        if (turn % 2 == 0) sequenceOf(Attempt(image)) else parts(image, CodeSpots.find(image, 1.0, SPOTS), 300)

    /**
     * Una foto: si insiste, a gruppi. Di un gruppo si provano tutti i tentativi (così di più codici non resta solo il primo) e al
     * primo che trova qualcosa si smette. In testa quelli che rendono di più per quello che costano; l'ordine e le misure vengono
     * dalle prove su foto di codici venuti male. Si preparano solo quelli che servono davvero.
     */
    fun photo(image: Gray): Sequence<Sequence<Attempt>> = sequence {
        fun one(attempt: Attempt) = sequenceOf(attempt)
        yield(one(Attempt(image)))
        val spots by lazy { CodeSpots.find(image, 1.0, SPOTS) }
        yield(parts(image, spots, 300))
        val quarter = if (minOf(image.width, image.height) / 4 >= LEAST) shrunk(image, 4) else null
        // senza ombre
        if (quarter != null) {
            val flat = flattened(quarter)
            yield(sequenceOf(Attempt(flat, Black.GLOBAL), Attempt(flat)))
        }
        yield(one(Attempt(image, Black.GLOBAL)))
        yield(parts(image, spots, 600) { adaptive(it, 8, 6) })
        // raddrizzate secondo il verso delle barre
        yield(spots.asSequence().map { turnedPart(image, it, 300) })
        if (quarter != null) yield(one(Attempt(adaptive(quarter, 24, 4), Black.GLOBAL)))
        yield(parts(image, spots, 260, Black.GLOBAL))
        yield(parts(image, spots, 300) { sharpened(it, maxOf(2, it.width / 100)) })
        yield(parts(image, spots, 600, Black.GLOBAL) { closed(it) })
        // molto piccole, per i codici a pochi moduli ripresi sfocati
        yield(parts(image, spots, 150))
        // in negativo: per le barre ZXing da sé non ci prova
        yield(parts(image, spots, 300) { inverted(it) })
        // con del bianco intorno, per i codici tagliati dal bordo della foto
        yield(spots.asSequence().map { borderedPart(image, it, 300) })
        // le etichette su bottiglie e pali: srotolate, nei due versi
        yield(parts(image, spots, 300, Black.GLOBAL) { unrolled(it, 1.1, upright = false) })
        yield(parts(image, spots, 500) { unrolled(it, .7, upright = true) })
        yield(parts(image, spots, 500) { unrolled(it, .7, upright = false) })
        // appena rimpicciolita, con la soglia unica
        if (minOf(image.width, image.height) * 3 / 4 >= LEAST) yield(one(Attempt(scaled(image, .75), Black.GLOBAL)))
        // l'immagine intera affilata contro lo sfocato, a metà e a tutta grandezza, e solo dimezzata
        if (minOf(image.width, image.height) / 2 >= LEAST) {
            yield(one(Attempt(sharpened(shrunk(image, 2), 3))))
            yield(one(Attempt(shrunk(image, 2))))
        }
        yield(one(Attempt(sharpened(image, maxOf(2, image.width / 400)))))
        // ingrandita per i codici minuscoli
        if (maxOf(image.width, image.height) <= SMALL) yield(one(Attempt(doubled(image))))
        // storta, per le barre che le zone non raddrizzano: a metà grandezza costa un quarto
        val half = if (minOf(image.width, image.height) / 2 >= LEAST) shrunk(image, 2) else image
        for (angle in intArrayOf(45, -45, 22, -22, 68, -68)) yield(one(turned(half, angle, if (abs(angle) == 22) Black.GLOBAL else Black.LOCAL)))
    }

    // la zona [spot] ritagliata e portata a un lato lungo di [side] punti, poi ritoccata con [change]
    private fun parts(image: Gray, spots: List<CodeSpots.Spot>, side: Int, black: Black = Black.LOCAL, change: (Gray) -> Gray = { it }) =
        spots.asSequence().map { spot ->
            Attempt(change(part(image, spot, side)), black) { x, y ->
                (spot.x + x * spot.width) / image.width to (spot.y + y * spot.height) / image.height
            }
        }

    // ingrandire oltre tre volte non aggiunge niente
    private fun part(image: Gray, spot: CodeSpots.Spot, side: Int) =
        scaled(cropped(image, spot.x, spot.y, spot.width, spot.height), minOf(3.0, side.toDouble() / maxOf(spot.width, spot.height)))

    private fun borderedPart(image: Gray, spot: CodeSpots.Spot, side: Int): Attempt {
        val inner = part(image, spot, side)
        val margin = side / 15
        val out = ByteArray((inner.width + 2 * margin) * (inner.height + 2 * margin)) { -1 }
        for (y in 0 until inner.height) inner.luma.copyInto(out, (y + margin) * (inner.width + 2 * margin) + margin, y * inner.width, (y + 1) * inner.width)
        val whole = Gray(inner.width + 2 * margin, inner.height + 2 * margin, out)
        return Attempt(whole, Black.GLOBAL) { x, y ->
            (spot.x + (x * whole.width - margin) / inner.width * spot.width) / image.width to
                (spot.y + (y * whole.height - margin) / inner.height * spot.height) / image.height
        }
    }

    private fun turnedPart(image: Gray, spot: CodeSpots.Spot, side: Int): Attempt {
        val turn = turned(part(image, spot, side), -spot.angle, Black.GLOBAL)
        return Attempt(turn.image, turn.black) { x, y ->
            val (u, v) = turn.back(x, y)
            (spot.x + u * spot.width) / image.width to (spot.y + v * spot.height) / image.height
        }
    }

    private fun cropped(image: Gray, left: Int, top: Int, width: Int, height: Int): Gray {
        val out = ByteArray(width * height)
        for (y in 0 until height) image.luma.copyInto(out, y * width, (top + y) * image.width + left, (top + y) * image.width + left + width)
        return Gray(width, height, out)
    }

    /** A [factor] volte la sua misura: facendo la media se si rimpicciolisce, sfumando se si ingrandisce. */
    fun scaled(image: Gray, factor: Double): Gray {
        val w = maxOf(1, (image.width * factor).roundToInt())
        val h = maxOf(1, (image.height * factor).roundToInt())
        val out = ByteArray(w * h)
        if (factor < 1) for (y in 0 until h) {
            val top = (y / factor).toInt()
            val bottom = minOf(image.height, maxOf(top + 1, ((y + 1) / factor).toInt()))
            for (x in 0 until w) {
                val left = (x / factor).toInt()
                val right = minOf(image.width, maxOf(left + 1, ((x + 1) / factor).toInt()))
                var sum = 0
                for (j in top until bottom) for (i in left until right) sum += image.at(i, j)
                out[y * w + x] = (sum / ((bottom - top) * (right - left))).toByte()
            }
        } else for (y in 0 until h) {
            val fy = ((y + .5) / factor - .5).coerceIn(0.0, image.height - 1.0)
            val top = fy.toInt()
            val bottom = minOf(image.height - 1, top + 1)
            val dy = fy - top
            for (x in 0 until w) {
                val fx = ((x + .5) / factor - .5).coerceIn(0.0, image.width - 1.0)
                val left = fx.toInt()
                val right = minOf(image.width - 1, left + 1)
                val dx = fx - left
                val upper = image.at(left, top) * (1 - dx) + image.at(right, top) * dx
                val lower = image.at(left, bottom) * (1 - dx) + image.at(right, bottom) * dx
                out[y * w + x] = (upper * (1 - dy) + lower * dy).roundToInt().toByte()
            }
        }
        return Gray(w, h, out)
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

    /** Il chiaro al posto dello scuro. */
    fun inverted(image: Gray) = Gray(image.width, image.height, ByteArray(image.width * image.height) { (255 - (image.luma[it].toInt() and 0xff)).toByte() })

    /**
     * Stende un cilindro visto di fronte: ai lati i moduli, schiacciati dalla curva, tornano larghi quanto quelli in mezzo. [half] è
     * mezzo angolo di cilindro nell'immagine, in radianti; con [upright] il cilindro è in piedi, se no coricato.
     */
    fun unrolled(image: Gray, half: Double, upright: Boolean): Gray {
        val w = image.width
        val h = image.height
        val length = if (upright) w else h
        // da dove viene ogni colonna (o riga) e quanto pesa la successiva
        val from = DoubleArray(length) { ((sin(((it + .5) / length * 2 - 1) * half) / sin(half) + 1) / 2 * length - .5).coerceIn(0.0, length - 1.0) }
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val at = from[if (upright) x else y]
            val first = at.toInt()
            val second = minOf(length - 1, first + 1)
            val part = at - first
            val a = if (upright) image.at(first, y) else image.at(x, first)
            val b = if (upright) image.at(second, y) else image.at(x, second)
            out[y * w + x] = (a * (1 - part) + b * part).roundToInt().toByte()
        }
        return Gray(w, h, out)
    }

    /** La media del quadrato di raggio [radius] intorno a ogni punto. */
    private fun blurred(image: Gray, radius: Int): Gray {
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
            out[y * w + x] = (sum / ((right - left) * (bottom - top))).toByte()
        }
        return Gray(w, h, out)
    }

    /** Ogni punto allontanato dalla media che ha intorno: i bordi molli tornano netti. */
    fun sharpened(image: Gray, radius: Int): Gray {
        val mean = blurred(image, radius)
        return Gray(image.width, image.height, ByteArray(image.width * image.height) {
            val here = image.luma[it].toInt() and 0xff
            (here + 3 * (here - (mean.luma[it].toInt() and 0xff))).coerceIn(0, 255).toByte()
        })
    }

    /** Nero quello che è più scuro della media intorno di almeno [less]; il riquadro è il lato corto diviso [parts]. */
    fun adaptive(image: Gray, parts: Int, less: Int): Gray {
        val mean = blurred(image, maxOf(4, minOf(image.width, image.height) / parts))
        return Gray(image.width, image.height, ByteArray(image.width * image.height) {
            if ((image.luma[it].toInt() and 0xff) < (mean.luma[it].toInt() and 0xff) - less) 0 else -1
        })
    }

    /** Senza ombre: ogni punto rapportato al chiaro della carta che ha intorno. */
    fun flattened(image: Gray): Gray {
        if (minOf(image.width, image.height) < 8) return image
        val small = shrunk(image, 8)
        val paper = blurred(spread(spread(small, lightest = true), lightest = true), 4)
        return Gray(image.width, image.height, ByteArray(image.width * image.height) {
            val light = paper.at(minOf(paper.width - 1, it % image.width / 8), minOf(paper.height - 1, it / image.width / 8))
            minOf(255, (image.luma[it].toInt() and 0xff) * 230 / maxOf(1, light)).toByte()
        })
    }

    /** Ricuce la stampa bucata o sbiadita: prima si allargano i chiari, poi gli scuri. */
    fun closed(image: Gray) = spread(spread(image, lightest = true), lightest = false)

    // ogni punto diventa il più chiaro (o il più scuro) dei nove che ha intorno
    private fun spread(image: Gray, lightest: Boolean): Gray {
        val out = ByteArray(image.width * image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            var best = image.at(x, y)
            for (j in maxOf(0, y - 1)..minOf(image.height - 1, y + 1)) for (i in maxOf(0, x - 1)..minOf(image.width - 1, x + 1)) {
                val v = image.at(i, j)
                if (if (lightest) v > best else v < best) best = v
            }
            out[y * image.width + x] = best.toByte()
        }
        return Gray(image.width, image.height, out)
    }

    /** L'immagine ruotata di [degrees] su un fondo bianco. */
    fun turned(image: Gray, degrees: Int, black: Black = Black.LOCAL): Attempt {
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
        return Attempt(Gray(w, h, out), black) { x, y ->
            val dx = x * w - w / 2f
            val dy = y * h - h / 2f
            (dx * cos + dy * sin) / image.width + .5f to (-dx * sin + dy * cos) / image.height + .5f
        }
    }
}
