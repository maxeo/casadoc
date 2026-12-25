package net.maxeo.casadoc.pdf

/** Un punto; dentro una firma o una pagina va da 0 a 1, dall'angolo in alto a sinistra. */
data class Spot(val x: Float, val y: Float)

/** Un rettangolo in parti della pagina come la si vede. */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** Il posto più grande, al centro, per un disegno largo [aspect] volte la sua altezza, su una pagina larga [page] volte la sua. */
    fun fit(aspect: Float, page: Float): Area {
        val w = minOf(right - left, (bottom - top) * aspect / page)
        val h = w * page / aspect
        val x = (left + right - w) / 2
        val y = (top + bottom - h) / 2
        return Area(x, y, x + w, y + h)
    }
}

/** Una firma disegnata: i tratti nel loro riquadro, quanto è largo rispetto all'altezza e lo spessore rispetto alla larghezza. */
class Signature(val strokes: List<List<Spot>>, val aspect: Float, val pen: Float) {
    companion object {
        /** Dai tratti così come sono venuti, ritagliati sul disegno; null se non c'è niente. */
        fun of(strokes: List<List<Spot>>, pen: Float): Signature? {
            val all = strokes.flatten()
            if (all.isEmpty()) return null
            val left = all.minOf { it.x } - pen
            val top = all.minOf { it.y } - pen
            val width = all.maxOf { it.x } + pen - left
            val height = all.maxOf { it.y } + pen - top
            return Signature(strokes.filter { it.isNotEmpty() }.map { s -> s.map { Spot((it.x - left) / width, (it.y - top) / height) } }, width / height, pen / width)
        }
    }
}

/** Che cosa si aggiunge a una pagina. */
sealed interface Content {
    /** [raw] sono i tratti come sono stati disegnati, per poterli cambiare; [signature] null finché il riquadro è vuoto. */
    class Ink(val raw: List<List<Spot>>, val signature: Signature?) : Content

    /** [em] è quanto è largo e alto il testo, in altezze del carattere. */
    class Text(val text: String, val em: Spot) : Content
    class Check(val cross: Boolean) : Content
    data object Highlight : Content
}

/** Un elemento aggiunto: la pagina (il suo numero nel PDF di partenza, da 0) e il riquadro in parti della pagina come la si vede. */
data class Mark(val id: Int, val page: Int, val left: Float, val top: Float, val width: Float, val height: Float, val content: Content)

/** Una pagina del PDF che esce: quale era ([index], da 0) e di quanti gradi la si è girata. */
data class Leaf(val index: Int, val turn: Int = 0)

/** I tratti della spunta e della crocetta. */
object CheckShape {
    const val PEN = 0.11f
    val check = listOf(listOf(Spot(0.1f, 0.55f), Spot(0.38f, 0.85f), Spot(0.9f, 0.15f)))
    val cross = listOf(listOf(Spot(0.14f, 0.14f), Spot(0.86f, 0.86f)), listOf(Spot(0.86f, 0.14f), Spot(0.14f, 0.86f)))
}

/** Il riquadro visibile di una pagina nelle sue misure, che partono dal basso, e di quanti gradi va girata per leggerla. */
class PageFrame(val x: Float, val y: Float, val width: Float, val height: Float, rotation: Int) {
    private val turn = ((rotation % 360) + 360) % 360

    /** Le misure della pagina come la si vede. */
    val shownWidth get() = if (turn == 90 || turn == 270) height else width
    val shownHeight get() = if (turn == 90 || turn == 270) width else height

    /** Da un punto della pagina come la si vede (0–1, dall'alto) alle misure del PDF. */
    fun map(u: Float, v: Float): Spot = when (turn) {
        90 -> Spot(x + v * width, y + u * height)
        180 -> Spot(x + (1 - u) * width, y + v * height)
        270 -> Spot(x + (1 - v) * width, y + (1 - u) * height)
        else -> Spot(x + u * width, y + (1 - v) * height)
    }

    /** Il contrario di [map]. */
    fun unmap(px: Float, py: Float): Spot {
        val a = (px - x) / width
        val b = (py - y) / height
        return when (turn) {
            90 -> Spot(b, a)
            180 -> Spot(1 - a, b)
            270 -> Spot(1 - b, 1 - a)
            else -> Spot(a, 1 - b)
        }
    }
}
