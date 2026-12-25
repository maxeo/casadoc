package net.maxeo.casadoc.photo.similar

import kotlin.math.abs
import kotlin.math.roundToInt

/** Quanto è netta una foto, dalla varianza del laplaciano a una misura fissa. */
object Sharpness {
    private const val TILES = 8

    /**
     * La varianza della derivata seconda contro quella della luce, nei riquadri più netti: lo sfondo sfocato di un ritratto non conta, e
     * il contrasto nemmeno. Si guarda in quattro direzioni e vale la peggiore, perché una foto mossa resta netta lungo il movimento.
     */
    fun of(luma: FloatArray, w: Int, h: Int): Float {
        if (w < TILES * 4 || h < TILES * 4) return Float.NaN
        val detail = Array(DIRECTIONS.size) { FloatArray(TILES * TILES) }
        val contrast = FloatArray(TILES * TILES)
        for (t in 0 until TILES * TILES) {
            val left = maxOf(1, t % TILES * w / TILES)
            val right = minOf(w - 1, (t % TILES + 1) * w / TILES)
            val top = maxOf(1, t / TILES * h / TILES)
            val bottom = minOf(h - 1, (t / TILES + 1) * h / TILES)
            contrast[t] = variance(left, right, top, bottom) { x, y -> luma[y * w + x] }
            DIRECTIONS.forEachIndexed { d, (dx, dy) ->
                val step = dy * w + dx
                detail[d][t] = variance(left, right, top, bottom) { x, y -> (y * w + x).let { luma[it - step] + luma[it + step] - 2 * luma[it] } }
            }
        }
        return detail.minOf(::high) / (high(contrast) + 1)
    }

    /** Vero se quasi metà dei punti è uguale ai vicini e se bastano quattro toni a fare gran parte dell'immagine: una foto liscia ne ha di più. */
    fun graphic(luma: FloatArray, w: Int, h: Int): Boolean {
        val tones = IntArray(256)
        for (v in luma) tones[v.roundToInt().coerceIn(0, 255)]++
        if (tones.sortedDescending().take(4).sum() < luma.size * 0.4f) return false
        var same = 0
        for (y in 1 until h) for (x in 1 until w) {
            val i = y * w + x
            if (abs(luma[i] - luma[i - 1]) < 0.3f && abs(luma[i] - luma[i - w]) < 0.3f) same++
        }
        return same > luma.size * 0.4f
    }

    private val DIRECTIONS = listOf(1 to 0, 0 to 1, 1 to 1, -1 to 1)

    // il valore che solo un riquadro su dieci supera
    private fun high(tiles: FloatArray) = tiles.sorted()[tiles.size * 9 / 10]

    private inline fun variance(left: Int, right: Int, top: Int, bottom: Int, value: (Int, Int) -> Float): Float {
        var sum = 0.0
        var squares = 0.0
        for (y in top until bottom) for (x in left until right) {
            val v = value(x, y)
            sum += v
            squares += v * v
        }
        val n = (right - left) * (bottom - top)
        return (squares / n - sum / n * (sum / n)).toFloat()
    }
}
