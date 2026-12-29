package net.maxeo.casadoc.vision

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Un volto: il riquadro in punti dell'immagine, mai fuori dai bordi, e quanto è sicuro da 0 a 1. */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val score: Float)

/** Un pezzo dell'immagine, in punti. */
internal data class Piece(val x: Int, val y: Int, val width: Int, val height: Int)

/** I conti della ricerca dei volti, senza Android. */
internal object FaceMath {
    /** Il lato dell'immagine che il modello guarda. */
    const val SIDE = 640

    /** L'immagine intera si guarda anche piccola: un volto che la riempie, il modello lo perde. */
    val SIDES = listOf(SIDE, 320, 200)
    private const val SURE = .6f

    /** Tre pezzi sul lato lungo e due sul corto, sovrapposti di un quinto: ingranditi, i volti piccoli bastano al modello. */
    fun pieces(width: Int, height: Int): List<Piece> {
        val (nx, ny) = if (width >= height) 3 to 2 else 2 to 3
        val w = min(width, ceil(width / (nx - (nx - 1) * .2f)).toInt())
        val h = min(height, ceil(height / (ny - (ny - 1) * .2f)).toInt())
        return (0 until ny).flatMap { j -> (0 until nx).map { i -> Piece(i * (width - w) / (nx - 1), j * (height - h) / (ny - 1), w, h) } }
    }

    /**
     * I volti nei risultati del modello, in punti dell'immagine guardata. I primi tre sono la certezza che sia un volto, poi tre volte quella
     * che ci sia qualcosa, poi i riquadri: uno per ogni passo della griglia, 8, 16 e 32 punti.
     */
    fun decode(out: List<FloatArray>): List<FaceBox> = STEPS.flatMapIndexed { l, step ->
        val row = SIDE / step
        val box = out[6 + l]
        out[l].indices.mapNotNull { i ->
            val score = out[l][i] * out[3 + l][i]
            if (score < SURE) return@mapNotNull null
            val (cx, cy) = (box[i * 4] + i % row) * step to (box[i * 4 + 1] + i / row) * step
            val (w, h) = exp(box[i * 4 + 2]) * step to exp(box[i * 4 + 3]) * step
            FaceBox(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, score)
        }
    }

    /** Un volto tagliato dal bordo del pezzo si vede intero in un altro, o nell'immagine intera; al bordo dell'immagine invece vale. */
    fun whole(f: FaceBox, p: Piece, width: Int, height: Int): Boolean {
        val (mx, my) = width * .005f to height * .005f
        return (p.x == 0 || f.left > p.x + mx) && (p.y == 0 || f.top > p.y + my) &&
            (p.x + p.width >= width - 1 || f.right < p.x + p.width - mx) && (p.y + p.height >= height - 1 || f.bottom < p.y + p.height - my)
    }

    /** Un volto trovato più volte resta uno, il più sicuro. */
    fun single(all: List<FaceBox>): List<FaceBox> {
        val out = ArrayList<FaceBox>()
        for (f in all.sortedByDescending { it.score }) if (out.none { overlap(it, f) > .4f }) out += f
        return out
    }

    /** Quanto si sovrappongono; conta anche un riquadro piccolo dentro uno grande. */
    private fun overlap(a: FaceBox, b: FaceBox): Float {
        val both = max(0f, min(a.right, b.right) - max(a.left, b.left)) * max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val (sa, sb) = area(a) to area(b)
        return if (both <= 0) 0f else max(both / (sa + sb - both), both / min(sa, sb) * .6f)
    }

    private fun area(f: FaceBox) = (f.right - f.left) * (f.bottom - f.top)

    private val STEPS = listOf(8, 16, 32)
}
