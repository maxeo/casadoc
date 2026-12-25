package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Il contorno di una forma come lo vuole il modello. */
internal class ShapeOutline(val geometry: Geometry, val paths: List<ShapePath> = emptyList(), val cornerRadius: Double = 0.0)

/**
 * Traduce in SVG, in pixel della forma, i comandi dei tracciati di OpenDocument, che sono quelli dei vecchi disegni di Office. Le
 * coordinate partono da ([left], [top]) e si moltiplicano per [scaleX] e [scaleY].
 */
internal class ShapePen(private val left: Double, private val top: Double, private val scaleX: Double, private val scaleY: Double, private val width: Double, private val height: Double) {
    private val paths = ArrayList<ShapePath>()
    private var data = StringBuilder()
    var filled = true
    private var stroked = true
    private var x = 0.0
    private var y = 0.0

    // per riconoscere rettangoli ed ellissi, che il modello disegna meglio di un tracciato
    private val corners = HashSet<Pair<Int, Int>>()
    private var onlyCorners = true
    private var onlyEdges = true
    private var curves = 0
    private val turns = ArrayList<DoubleArray>()

    fun draw(command: String, v: List<Double>) {
        when (command) {
            "M" -> points(v, 1) { p -> move(p[0], p[1]) }
            "L" -> points(v, 1) { p -> line(p[0], p[1]) }
            "C" -> points(v, 3) { p -> curve('C', p) }
            "Q" -> points(v, 2) { p -> curve('Q', p) }
            "Z" -> if (data.isNotEmpty()) data.append('Z')
            "N" -> finish()
            "F" -> filled = false
            "S" -> stroked = false
            "T", "U" -> points(v, 3) { p -> arc(p[0], p[1], p[2], p[3], Math.toRadians(p[4]), Math.toRadians(p[5] - p[4]), command == "U") }
            "A", "B", "W", "V" -> points(v, 4) { p -> between(p, command == "W" || command == "V", command == "B" || command == "V") }
            "X", "Y" -> v.chunked(2).filter { it.size == 2 }.forEachIndexed { i, p -> quadrant(p[0], p[1], (command == "X") == (i % 2 == 0)) }
            "G" -> points(v, 2) { p -> follow(p[0], p[1], p[2], p[3]) }
        }
    }

    private fun points(v: List<Double>, count: Int, each: (List<Double>) -> Unit) = v.chunked(count * 2).forEach { if (it.size == count * 2) each(it) }

    private fun px(v: Double) = (v - left) * scaleX
    private fun py(v: Double) = (v - top) * scaleY

    private fun move(toX: Double, toY: Double) = point('M', toX, toY)

    private fun line(toX: Double, toY: Double) = point('L', toX, toY)

    private fun point(letter: Char, toX: Double, toY: Double) {
        data.append(letter).append("${css(px(toX))},${css(py(toY))}")
        x = toX
        y = toY
        val atX = edge(px(toX), width)
        val atY = edge(py(toY), height)
        if (atX != null && atY != null) corners += atX to atY else onlyCorners = false
        if (atX == null && atY == null) onlyEdges = false
    }

    private fun edge(v: Double, size: Double) = if (abs(v) < 0.5) 0 else if (abs(v - size) < 0.5) 1 else null

    private fun curve(letter: Char, p: List<Double>) {
        curves++
        data.append(letter).append(p.chunked(2).joinToString(" ") { (a, b) -> "${css(px(a))},${css(py(b))}" })
        x = p[p.size - 2]
        y = p[p.size - 1]
    }

    /** Un arco d'ellisse da [start] per [sweep] radianti, in senso orario se è positivo; [fresh] comincia un tratto nuovo. */
    fun arc(cx: Double, cy: Double, rx: Double, ry: Double, start: Double, sweep: Double, fresh: Boolean) {
        if (rx <= 0 || ry <= 0 || !start.isFinite() || !sweep.isFinite()) return
        val fromX = cx + rx * cos(start)
        val fromY = cy + ry * sin(start)
        if (fresh || data.isEmpty()) raw('M', fromX, fromY) else if (abs(px(fromX) - px(x)) > 0.01 || abs(py(fromY) - py(y)) > 0.01) raw('L', fromX, fromY)
        val turn = sweep.coerceIn(-2 * PI, 2 * PI)
        // un giro quasi intero non si scrive con un arco solo
        val steps = if (abs(turn) > 1.5 * PI) 2 else 1
        for (i in 1..steps) {
            val at = start + turn * i / steps
            x = cx + rx * cos(at)
            y = cy + ry * sin(at)
            data.append("A${css(rx * scaleX)},${css(ry * scaleY)} 0 ${if (abs(turn / steps) > PI) 1 else 0} ${if (turn > 0) 1 else 0} ${css(px(x))},${css(py(y))}")
        }
        turns += doubleArrayOf(rx * scaleX, ry * scaleY, abs(turn))
    }

    private fun raw(letter: Char, toX: Double, toY: Double) {
        data.append(letter).append("${css(px(toX))},${css(py(toY))}")
        x = toX
        y = toY
    }

    /** L'arco dentro il rettangolo dei primi due punti, dalla direzione del terzo a quella del quarto. */
    private fun between(p: List<Double>, clockwise: Boolean, fresh: Boolean) {
        val rx = abs(p[2] - p[0]) / 2
        val ry = abs(p[3] - p[1]) / 2
        if (rx == 0.0 || ry == 0.0) return
        val cx = (p[0] + p[2]) / 2
        val cy = (p[1] + p[3]) / 2
        val start = atan2((p[5] - cy) / ry, (p[4] - cx) / rx)
        val end = atan2((p[7] - cy) / ry, (p[6] - cx) / rx)
        val sweep = if (clockwise) (end - start).mod(2 * PI).let { if (it < 1e-6) 2 * PI else it } else -(start - end).mod(2 * PI).let { if (it < 1e-6) 2 * PI else it }
        arc(cx, cy, rx, ry, start, sweep, fresh)
    }

    /** Un quarto d'ellisse fino a un punto, che parte in orizzontale o in verticale. */
    private fun quadrant(toX: Double, toY: Double, horizontal: Boolean) {
        val dx = toX - x
        val dy = toY - y
        if (dx == 0.0 || dy == 0.0) return line(toX, toY)
        val clockwise = (dx * dy > 0) == horizontal
        data.append("A${css(abs(dx) * scaleX)},${css(abs(dy) * scaleY)} 0 0 ${if (clockwise) 1 else 0} ${css(px(toX))},${css(py(toY))}")
        turns += doubleArrayOf(abs(dx) * scaleX, abs(dy) * scaleY, PI / 2)
        x = toX
        y = toY
        if (edge(px(x), width) == null && edge(py(y), height) == null) onlyEdges = false
    }

    /** L'arco di OOXML: raggi, angolo di partenza e ampiezza in gradi, dal punto dove si è. */
    private fun follow(rx: Double, ry: Double, startAngle: Double, sweepAngle: Double) {
        if (rx <= 0 || ry <= 0) return
        fun parametric(degrees: Double) = Math.toRadians(degrees).let { atan2(sin(it) / ry, cos(it) / rx) }
        val start = parametric(startAngle)
        var sweep = parametric(startAngle + sweepAngle) - start
        if (abs(sweepAngle) >= 360) sweep = if (sweepAngle > 0) 2 * PI else -2 * PI
        else if (sweepAngle > 0 && sweep < 0) sweep += 2 * PI
        else if (sweepAngle < 0 && sweep > 0) sweep -= 2 * PI
        arc(x - rx * cos(start), y - ry * sin(start), rx, ry, start, sweep, data.isEmpty())
    }

    private fun finish() {
        if (data.isNotEmpty()) paths += ShapePath(data.toString(), maxOf(width, 1.0), maxOf(height, 1.0), filled, stroked)
        data = StringBuilder()
        filled = true
        stroked = true
    }

    fun outline(): ShapeOutline? {
        finish()
        val only = paths.singleOrNull()?.takeIf { it.filled && it.stroked && curves == 0 } ?: return if (paths.isEmpty()) null else ShapeOutline(Geometry.PATH, paths)
        if (turns.isEmpty() && onlyCorners && corners.size == 4) return ShapeOutline(Geometry.RECT)
        fun near(a: Double, b: Double) = abs(a - b) < 0.5
        // le ellissi di PowerPoint si fermano un soffio prima del giro intero
        if (corners.isEmpty() && turns.sumOf { it[2] } > 1.98 * PI && turns.all { near(it[0], width / 2) && near(it[1], height / 2) }) return ShapeOutline(Geometry.ELLIPSE)
        val radius = turns.firstOrNull()?.get(0) ?: 0.0
        if (turns.size == 4 && onlyEdges && corners.isEmpty() && turns.all { near(it[2], PI / 2) && near(it[0], radius) && near(it[1], radius) }) return ShapeOutline(Geometry.ROUND_RECT, cornerRadius = radius)
        return ShapeOutline(Geometry.PATH, listOf(only))
    }
}
