package net.maxeo.casadoc.vision

import java.io.Closeable
import kotlin.math.roundToInt

/** Un punto della foto, da 0 a 1 per lato. */
data class Dot(val x: Float, val y: Float)

/**
 * Riconosce la cosa toccata in una foto, sul telefono e tutto in memoria. La foto si guarda una volta ([look]), e poi ogni tocco è svelto. Aperto
 * tiene occupate centinaia di megabyte: si chiude appena non serve. Bloccante, e da un thread per volta.
 */
class CutoutEngine(model: CutoutModel) : Closeable {
    private val encoder: LiteModel
    private val decoder: LiteModel
    private var seen: List<FloatArray> = emptyList()
    private val found = HashMap<Pair<Dot, List<Dot>>, FloatArray>()

    init {
        val (first, second) = model.checked()
        encoder = LiteModel(first)
        decoder = try {
            LiteModel(second)
        } catch (e: Throwable) {
            encoder.close()
            throw e
        }
    }

    /** Guarda la foto, stirata in un quadrato di [SIDE] punti: rosso, verde e blu da 0 a 1, dal byte più basso di ognuno. */
    fun look(pixels: IntArray) {
        found.clear()
        // quello che è trasparente vale grigio
        seen = encoder.run(FloatArray(SIDE * SIDE * 3) { i ->
            val p = pixels[i / 3]
            val a = p ushr 24
            ((p ushr i % 3 * 8 and 255) * a + 128 * (255 - a)) / 65025f
        })
    }

    /** Dove sta la cosa toccata in [at], senza quello che c'è nei punti [without]: da 0 a 1, [SIDE] per [SIDE]. */
    fun thing(at: Dot, without: List<Dot> = emptyList()): FloatArray = found.getOrPut(at to without) {
        // i tocchi si disegnano: tre punti per lato, nel primo canale quello che si vuole e nel secondo quello che no
        val canvas = FloatArray(SIDE * SIDE * 3)
        fun draw(d: Dot, channel: Int) {
            val (cx, cy) = (d.x * SIDE).roundToInt() to (d.y * SIDE).roundToInt()
            for (y in cy - 1..cy + 1) for (x in cx - 1..cx + 1) if (x in 0 until SIDE && y in 0 until SIDE) canvas[(y * SIDE + x) * 3 + channel] = 1f
        }
        draw(at, 0)
        without.forEach { draw(it, 1) }
        decoder.run(canvas, *seen.toTypedArray())[0]
    }

    override fun close() {
        encoder.close()
        decoder.close()
    }

    companion object {
        const val SIDE = 768
    }
}
