package net.maxeo.casadoc.collage

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.retouch.Box
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Un riquadro di uno schema, in parti del disegno: da 0 a 1. */
data class Slot(val left: Double, val top: Double, val right: Double, val bottom: Double)

/** Un riquadro in punti del collage. */
data class Cell(val left: Int, val top: Int, val width: Int, val height: Int)

/** Le forme del collage, larghezza e altezza. */
enum class CollageShape(private val wide: Int, private val high: Int) {
    SQUARE(1, 1), PORTRAIT(4, 5), LANDSCAPE(5, 4);

    /** Le misure col lato lungo di [long] punti. */
    fun size(long: Int): Pair<Int, Int> = if (wide >= high) long to long * high / wide else long * wide / high to long
}

/** Come si guarda una foto nel suo riquadro: [zoom] da 1 (lo riempie appena) in su, [x] e [y] da -1 (il bordo sinistro o alto) a 1. */
data class Framing(val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun zoomed(by: Float) = copy(zoom = (zoom * by).coerceIn(1f, MOST))
    fun moved(dx: Float, dy: Float) = copy(x = (x + dx).coerceIn(-1f, 1f), y = (y + dy).coerceIn(-1f, 1f))

    companion object {
        const val MOST = 4f
    }
}

/**
 * Il pezzo di una foto che finisce in un livello: [source] in punti della foto, da leggere grande [width] × [height]. Il riquadro comincia a
 * ([offsetX], [offsetY]) da lì; il resto è un margine, che la maschera nasconde.
 */
data class Piece(val source: Box, val width: Int, val height: Int, val offsetX: Int, val offsetY: Int)

object Collage {
    const val LEAST = 2
    const val MOST = 9

    /** Il lato lungo del risultato, in punti: il 4K, come il video. */
    const val SIDE = 3840

    /** Lo spazio e gli angoli più grandi, in parti del lato corto. */
    const val GAP = 0.06f
    const val CORNERS = 0.12f

    /** Di quanto in più, per lato, si tiene ogni foto attorno al suo riquadro: nell'editor lì si può correggere la maschera. */
    private const val MARGIN = 0.1

    /** Gli schemi per [count] foto. */
    fun layouts(count: Int): List<List<Slot>> = when (count) {
        2 -> listOf(rows(2), rows(1, 1), lead(1), turned(lead(1)))
        3 -> listOf(rows(3), rows(1, 1, 1), lead(2), turned(lead(2)))
        4 -> listOf(rows(2, 2), lead(3), turned(lead(3)), rows(1, 1, 1, 1), rows(4))
        5 -> listOf(rows(2, 3), rows(3, 2), turned(rows(2, 3)), lead(4), turned(lead(4)))
        6 -> listOf(rows(3, 3), rows(2, 2, 2), corner(2, 3), rows(1, 2, 3))
        7 -> listOf(rows(2, 3, 2), rows(3, 4), turned(rows(3, 4)), rows(1, 3, 3))
        8 -> listOf(rows(3, 2, 3), rows(4, 4), rows(2, 2, 2, 2), corner(3, 4))
        9 -> listOf(rows(3, 3, 3), rows(2, 3, 4), turned(rows(2, 3, 4)), corner(4, 4))
        else -> emptyList()
    }

    /** Righe alte uguali, ognuna con tanti riquadri uguali. */
    private fun rows(vararg counts: Int) = counts.flatMapIndexed { r, n ->
        List(n) { Slot(it.toDouble() / n, r.toDouble() / counts.size, (it + 1.0) / n, (r + 1.0) / counts.size) }
    }

    private fun turned(slots: List<Slot>) = slots.map { Slot(it.top, it.left, it.bottom, it.right) }

    /** Una grande a sinistra e [others] impilate a destra. */
    private fun lead(others: Int): List<Slot> {
        val at = if (others == 1) 2.0 / 3 else 0.62
        return listOf(Slot(0.0, 0.0, at, 1.0)) + List(others) { Slot(at, it.toDouble() / others, 1.0, (it + 1.0) / others) }
    }

    /** Una grande nell'angolo, [side] alla sua destra e [under] sotto. */
    private fun corner(side: Int, under: Int): List<Slot> {
        val at = side.toDouble() / (side + 1)
        return listOf(Slot(0.0, 0.0, at, at)) + List(side) { Slot(at, at * it / side, 1.0, at * (it + 1) / side) } +
            List(under) { Slot(it.toDouble() / under, at, (it + 1.0) / under, 1.0) }
    }

    /** I riquadri in punti: fra due, e attorno, sempre [gap] punti, né uno di più né uno di meno. */
    fun cells(slots: List<Slot>, width: Int, height: Int, gap: Int): List<Cell> = slots.map { s ->
        fun at(part: Double, size: Int) = (gap + part * (size - gap)).roundToInt()
        val (l, t) = at(s.left, width) to at(s.top, height)
        Cell(l, t, (at(s.right, width) - gap - l).coerceAtLeast(1), (at(s.bottom, height) - gap - t).coerceAtLeast(1))
    }

    fun gap(amount: Float, width: Int, height: Int) = (amount.coerceIn(0f, GAP) * minOf(width, height)).roundToInt()

    /** Il raggio degli angoli di [cell]: uguale per tutti, ma mai più di mezzo riquadro. */
    fun radius(amount: Float, width: Int, height: Int, cell: Cell) = minOf((amount.coerceIn(0f, 1f) * CORNERS * minOf(width, height)).roundToInt(), minOf(cell.width, cell.height) / 2)

    private fun scale(width: Int, height: Int, cell: Cell, f: Framing) = maxOf(cell.width.toDouble() / width, cell.height.toDouble() / height) * f.zoom

    /** La parte della foto di [width] × [height] punti che si vede nel riquadro. */
    fun view(width: Int, height: Int, cell: Cell, f: Framing): Box {
        val s = scale(width, height, cell, f)
        val (w, h) = cell.width / s to cell.height / s
        val (l, t) = (width - w) * (f.x + 1) / 2 to (height - h) * (f.y + 1) / 2
        return Box(l, t, l + w, t + h)
    }

    /** La foto spostata di ([dx], [dy]) punti del riquadro, come col dito. */
    fun dragged(width: Int, height: Int, cell: Cell, f: Framing, dx: Double, dy: Double): Framing {
        val s = scale(width, height, cell, f)
        val (free, high) = width - cell.width / s to height - cell.height / s
        return f.moved(if (free > 0.5) (-2 * dx / s / free).toFloat() else 0f, if (high > 0.5) (-2 * dy / s / high).toFloat() else 0f)
    }

    /** Che cosa leggere della foto per il suo riquadro: mai tutta, solo quello che si vede e un margine, alla misura del risultato. */
    fun piece(width: Int, height: Int, cell: Cell, f: Framing): Piece {
        val s = scale(width, height, cell, f)
        val seen = view(width, height, cell, f)
        val (x, y) = (seen.left * s).roundToInt() to (seen.top * s).roundToInt()
        val (mx, my) = (cell.width * MARGIN).roundToInt() to (cell.height * MARGIN).roundToInt()
        val (left, top) = maxOf(0, x - mx) to maxOf(0, y - my)
        val right = maxOf(x + cell.width, minOf(x + cell.width + mx, (width * s).roundToInt()))
        val bottom = maxOf(y + cell.height, minOf(y + cell.height + my, (height * s).roundToInt()))
        return Piece(Box(left / s, top / s, minOf(width.toDouble(), right / s), minOf(height.toDouble(), bottom / s)), right - left, bottom - top, x - left, y - top)
    }

    /** La maschera di un riquadro con gli angoli di raggio [radius]: da 0 a 255, coi bordi morbidi. */
    fun mask(width: Int, height: Int, radius: Int): IntArray {
        val out = IntArray(width * height) { 255 }
        val r = radius.coerceIn(0, minOf(width, height) / 2)
        for (y in 0 until r) for (x in 0 until r) {
            val cover = ((r - hypot(r - x - 0.5, r - y - 0.5) + 0.5).coerceIn(0.0, 1.0) * 255).roundToInt()
            for ((cx, cy) in listOf(x to y, width - 1 - x to y, x to height - 1 - y, width - 1 - x to height - 1 - y)) out[cy * width + cx] = cover
        }
        return out
    }

    /** Il lato lungo dell'anteprima di ognuna di [count] foto: con poche stanno più grandi. */
    fun previewSide(count: Int) = if (count <= 4) 1600 else 1200

    /** La potenza di due più grande che, saltando i punti, ne lascia almeno [wanted] di [have]. */
    fun sample(have: Double, wanted: Int): Int {
        var s = 1
        while (have / (s * 2) >= wanted) s *= 2
        return s
    }
}

/** Le scelte di un collage: tutto quello che annulla e ripristina rimettono. */
data class CollageLook(
    val layout: Int = 0, val shape: CollageShape = CollageShape.SQUARE,
    /** In parti del lato corto, fino a [Collage.GAP]. */
    val gap: Float = 0.015f,
    /** Da 0 a 1. */
    val corners: Float = 0f,
    val color: Int = 0xffffff,
    val framings: List<Framing>,
) {
    fun framed(i: Int, f: Framing) = copy(framings = framings.mapIndexed { n, old -> if (n == i) f else old })

    fun cells(width: Int, height: Int): List<Cell> {
        val all = Collage.layouts(framings.size)
        return Collage.cells(all[layout.coerceIn(all.indices)], width, height, Collage.gap(gap, width, height))
    }

    fun encoded(): String = Json.compact(JsonObject(
        "layout" to JsonNumber(layout.toLong()), "shape" to JsonNumber(shape.ordinal.toLong()), "gap" to JsonNumber(gap.toDouble()), "corners" to JsonNumber(corners.toDouble()),
        "color" to JsonNumber(color.toLong()),
        "framings" to JsonArray(framings.map { JsonArray(listOf(it.zoom, it.x, it.y).map { v -> JsonNumber(v.toDouble()) }) }),
    ))

    companion object {
        /** Null se [text] non è delle scelte di [count] foto. */
        fun decode(text: String, count: Int): CollageLook? = runCatching {
            val o = Json.parse(text) as JsonObject
            fun number(name: String) = (o[name] as JsonNumber).double
            val framings = (o["framings"] as JsonArray).items.map { x -> (x as JsonArray).items.map { (it as JsonNumber).double.toFloat() }.let { (z, a, b) -> Framing(z.coerceIn(1f, Framing.MOST), a.coerceIn(-1f, 1f), b.coerceIn(-1f, 1f)) } }
            require(framings.size == count)
            CollageLook(number("layout").toInt(), CollageShape.entries[number("shape").toInt()], number("gap").toFloat(), number("corners").toFloat(), number("color").toInt(), framings)
        }.getOrNull()
    }
}

/** Annulla e ripristina delle scelte. Mentre un gesto continua il passo è uno solo ([live], poi [settle]). */
data class CollageHistory(val now: CollageLook, private val past: List<CollageLook> = emptyList(), private val future: List<CollageLook> = emptyList(), private val before: CollageLook? = null) {
    val canUndo get() = past.isNotEmpty() || before != null && before != now
    val canRedo get() = future.isNotEmpty()

    fun live(next: CollageLook) = copy(now = next, before = before ?: now)

    fun settle(): CollageHistory {
        val b = before ?: return this
        return if (b == now) copy(before = null) else CollageHistory(now, (past + b).takeLast(STEPS))
    }

    fun step(next: CollageLook) = settle().let { if (next == it.now) it else CollageHistory(next, (it.past + it.now).takeLast(STEPS)) }

    fun undo() = settle().let { if (it.past.isEmpty()) it else CollageHistory(it.past.last(), it.past.dropLast(1), listOf(it.now) + it.future) }

    fun redo() = settle().let { if (it.future.isEmpty()) it else CollageHistory(it.future.first(), it.past + it.now, it.future.drop(1)) }

    private companion object {
        const val STEPS = 100
    }
}
