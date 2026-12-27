package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.UnreadableException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Un disegno pronto: l'SVG, i suoi livelli e quanto vale nella realtà un'unità dell'SVG ([scale], in [unit]). */
class Drawing(val svg: String, val layers: List<Pair<String, String>>, val width: Double, val height: Double, val scale: Double, val unit: String, val elements: Int, val warnings: List<String>)

/** Una trasformazione del piano: x' = ax + cy + e, y' = bx + dy + f. */
internal class Flat(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun x(x: Double, y: Double) = a * x + c * y + e

    fun y(x: Double, y: Double) = b * x + d * y + f

    /** Prima [o], poi questa. */
    operator fun times(o: Flat) = Flat(a * o.a + c * o.b, b * o.a + d * o.b, a * o.c + c * o.d, b * o.c + d * o.d, x(o.e, o.f), y(o.e, o.f))

    companion object {
        val SAME = Flat(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        val MIRROR = Flat(-1.0, 0.0, 0.0, 1.0, 0.0, 0.0)

        fun turn(angle: Double) = Flat(cos(angle), sin(angle), -sin(angle), cos(angle), 0.0, 0.0)
    }
}

/** Trasforma gli elementi di un DXF in linee spezzate e testi, livello per livello, e alla fine in SVG. */
internal class DxfDrawing(private val layers: Map<String, DxfLayer>, private val blocks: Map<String, DxfBlock>) {
    /** Linee dello stesso colore: coordinate a coppie, con NaN dove si stacca la penna. */
    private class Strokes {
        var at = DoubleArray(64)
        var size = 0

        fun add(x: Double, y: Double) {
            if (size + 2 > at.size) at = at.copyOf(at.size * 2)
            at[size++] = x
            at[size++] = y
        }
    }

    private class Text(val x: Double, val y: Double, val height: Double, val angle: Double, val anchor: String, val color: Int, val lines: List<String>)

    private class Sheet {
        val strokes = LinkedHashMap<Int, Strokes>()
        val fills = LinkedHashMap<Int, Strokes>()
        val texts = ArrayList<Text>()
    }

    private val sheets = LinkedHashMap<String, Sheet>()
    private var points = 0
    private var elements = 0

    // anche quello che non si disegna: un blocco può ripetere all'infinito cose che non si vedono
    private var steps = 0
    private var unknown = 0
    private var minX = Double.POSITIVE_INFINITY
    private var minY = Double.POSITIVE_INFINITY
    private var maxX = Double.NEGATIVE_INFINITY
    private var maxY = Double.NEGATIVE_INFINITY

    /** Vero se il file finisce prima del disegno. */
    var cut = false

    // il colore e il livello di chi contiene l'elemento che si sta disegnando
    private var sheet = Sheet()
    private var color = 0

    fun draw(e: DxfEntity) = draw(e, Flat.SAME, null, 0)

    private fun draw(e: DxfEntity, outer: Flat, owner: Pair<String, Int>?, depth: Int) {
        step()
        // 67 = sta sul foglio di stampa e non nel disegno; 60 = invisibile
        if (e.int(67) == 1 || e.int(60) == 1) return
        val own = e.text(8).orEmpty()
        val layer = if (owner != null && own == "0") owner.first else own
        if (layers[layer]?.hidden == true) return
        val index = e.int(62, 256)
        color = when {
            e.has(420) -> DxfColors.exact(e.int(420))
            index == 0 -> owner?.second ?: DxfColors.of(7)
            index == 256 -> layers[layer]?.color ?: DxfColors.of(7)
            else -> DxfColors.of(abs(index))
        }
        sheet = sheets.getOrPut(if (sheets.size < MAX_LAYERS) layer else sheets.keys.last()) { Sheet() }
        val m = if (e.number(230, 1.0) < 0 && e.type !in WORLD) outer * Flat.MIRROR else outer
        if (++elements > MAX_ELEMENTS) throw UnreadableException(tr(R.string.model_drawing_too_many))
        when (e.type) {
            "LINE" -> line(m, listOf(doubleArrayOf(e.number(10), e.number(20)), doubleArrayOf(e.number(11), e.number(21))))
            "LWPOLYLINE" -> lightPolyline(e, m)
            "POLYLINE" -> polyline(e, m)
            "CIRCLE" -> arc(m, e.number(10), e.number(20), e.number(40), 0.0, 2 * PI)
            "ARC" -> {
                val from = Math.toRadians(e.number(50))
                arc(m, e.number(10), e.number(20), e.number(40), from, sweep(from, Math.toRadians(e.number(51))))
            }
            "ELLIPSE" -> ellipse(e, m)
            "SPLINE" -> line(m, if (e.has(10)) DxfCurves.spline(e.int(71, 3), e.points(10), numbers(e, 40), numbers(e, 41)) else e.points(11))
            "LEADER" -> line(m, e.points())
            "POINT" -> line(m, e.points().take(1).let { it + it })
            "SOLID", "TRACE" -> fill(m, listOf(10, 11, 13, 12).filter(e::has).map { doubleArrayOf(e.number(it), e.number(it + 10)) })
            "3DFACE" -> line(m, listOf(10, 11, 12, 13, 10).filter(e::has).map { doubleArrayOf(e.number(it), e.number(it + 10)) })
            "HATCH" -> DxfCurves.hatch(e).let { paths -> if (e.int(70) == 1) fill(m, paths) else for (p in paths) line(m, p) }
            "TEXT", "ATTRIB" -> if (e.int(70) and 1 == 0 || e.type == "TEXT") text(e, m)
            "MTEXT" -> longText(e, m)
            "INSERT" -> insert(e, m, layer, depth)
            "DIMENSION" -> blocks[e.text(2).orEmpty()]?.let { block(it, outer, layer to color, depth) }
            in SILENT -> elements--
            else -> {
                unknown++
                elements--
            }
        }
    }

    private fun step() {
        if (++steps > MAX_STEPS) throw UnreadableException(tr(R.string.model_drawing_too_many))
    }

    private fun insert(e: DxfEntity, m: Flat, layer: String, depth: Int) {
        val b = blocks[e.text(2).orEmpty()] ?: return
        val mine = layer to color
        val columns = e.int(70, 1).coerceIn(1, 500)
        val rows = e.int(71, 1).coerceIn(1, 500)
        val turn = Flat.turn(Math.toRadians(e.number(50)))
        val place = m * Flat(1.0, 0.0, 0.0, 1.0, e.number(10), e.number(20)) * turn
        val size = Flat(e.number(41, 1.0), 0.0, 0.0, e.number(42, 1.0), 0.0, 0.0) * Flat(1.0, 0.0, 0.0, 1.0, -b.x, -b.y)
        val right = e.number(44); val up = e.number(45)
        for (r in 0 until rows) for (c in 0 until columns) {
            step()
            block(b, place * Flat(1.0, 0.0, 0.0, 1.0, c * right, r * up) * size, mine, depth)
        }
        for (a in e.inner) draw(a, m, mine, depth + 1)
    }

    private fun block(b: DxfBlock, m: Flat, owner: Pair<String, Int>, depth: Int) {
        // un blocco può contenere sé stesso
        if (depth > 16) return
        for (x in b.entities) draw(x, m, owner, depth + 1)
    }

    private fun numbers(e: DxfEntity, code: Int) = (0 until e.size).filter { e.code(it) == code }.map(e::real)

    private fun lightPolyline(e: DxfEntity, m: Flat) {
        val at = ArrayList<DoubleArray>()
        for (i in 0 until e.size) when (e.code(i)) {
            10 -> at += doubleArrayOf(e.real(i), 0.0, 0.0)
            20 -> at.lastOrNull()?.set(1, e.real(i))
            42 -> at.lastOrNull()?.set(2, e.real(i))
        }
        line(m, DxfCurves.bulged(at, e.int(70) and 1 != 0))
    }

    private fun polyline(e: DxfEntity, m: Flat) {
        val flags = e.int(70)
        if (flags and (16 or 64) != 0) { // superfici a maglia
            unknown++
            return
        }
        // 16 = un punto di controllo della curva, non un punto del disegno
        val at = e.inner.filter { it.int(70) and 16 == 0 }.map { doubleArrayOf(it.number(10), it.number(20), it.number(42)) }
        line(m, DxfCurves.bulged(at, flags and 1 != 0))
    }

    private fun arc(m: Flat, x: Double, y: Double, r: Double, from: Double, sweep: Double) = line(m, DxfCurves.arc(x, y, r, from, sweep))

    private fun ellipse(e: DxfEntity, m: Flat) {
        val ux = e.number(11); val uy = e.number(21)
        val k = e.number(40, 1.0) * if (e.number(230, 1.0) < 0) -1 else 1
        val from = e.number(41)
        line(m, DxfCurves.arc(0.0, 0.0, 1.0, from, sweep(from, e.number(42, 2 * PI))).map { doubleArrayOf(e.number(10) + ux * it[0] - uy * k * it[1], e.number(20) + uy * it[0] + ux * k * it[1]) })
    }

    private fun sweep(from: Double, to: Double) = ((to - from) % (2 * PI)).let { if (it <= 1e-9) it + 2 * PI else it }

    private fun line(m: Flat, at: List<DoubleArray>) = put(sheet.strokes.getOrPut(color) { Strokes() }, m, at)

    private fun fill(m: Flat, at: List<DoubleArray>) = put(sheet.fills.getOrPut(color) { Strokes() }, m, at)

    @JvmName("fillPaths")
    private fun fill(m: Flat, paths: List<List<DoubleArray>>) = paths.forEach { fill(m, it) }

    private fun put(to: Strokes, m: Flat, at: List<DoubleArray>) {
        if (at.size < 2) return
        points += at.size
        if (points > MAX_POINTS) throw UnreadableException(tr(R.string.model_drawing_too_many))
        if (to.size > 0) to.add(Double.NaN, Double.NaN)
        for (p in at) {
            val x = m.x(p[0], p[1]); val y = m.y(p[0], p[1])
            if (!(abs(x) < 1e12 && abs(y) < 1e12)) continue
            to.add(x, y)
            grow(x, y)
        }
    }

    private fun grow(x: Double, y: Double) {
        minX = minOf(minX, x)
        maxX = maxOf(maxX, x)
        minY = minOf(minY, y)
        maxY = maxOf(maxY, y)
    }

    private fun text(e: DxfEntity, m: Flat) {
        val across = e.int(72)
        val moved = (across != 0 || e.int(73) != 0) && e.has(11) && across != 3 && across != 5
        val x = e.number(if (moved) 11 else 10); val y = e.number(if (moved) 21 else 20)
        val height = e.number(40, 1.0)
        // 73: 1 in basso, 2 a metà, 3 in alto rispetto al punto
        val down = when (e.int(73)) { 2 -> 0.35; 3 -> 0.72; else -> if (across == 4) 0.35 else 0.0 }
        val angle = Math.toRadians(e.number(50))
        val anchor = when (across) { 1, 4 -> "middle"; 2 -> "end"; else -> "start" }
        put(e.text(1).orEmpty().let(DxfCurves::symbols).split('\n').take(1), m, x + sin(angle) * height * down, y - cos(angle) * height * down, height, angle, anchor)
    }

    private fun longText(e: DxfEntity, m: Flat) {
        val lines = DxfCurves.plain((0 until e.size).filter { e.code(it) == 3 || e.code(it) == 1 }.sortedBy { if (e.code(it) == 3) 0 else 1 }.joinToString("") { e.value(it) }).split('\n').take(200)
        val height = e.number(40, 1.0)
        val angle = if (e.has(11)) atan2(e.number(21), e.number(11)) else Math.toRadians(e.number(50))
        val place = e.int(71, 1).coerceIn(1, 9) - 1 // tre righe (in alto, a metà, in basso) per tre colonne
        val tall = height * (1 + (lines.size - 1) * LINE)
        val down = when (place / 3) { 0 -> height; 1 -> height - tall / 2; else -> height - tall }
        put(lines, m, e.number(10) + sin(angle) * down, e.number(20) - cos(angle) * down, height, angle, listOf("start", "middle", "end")[place % 3])
    }

    private fun put(lines: List<String>, m: Flat, x: Double, y: Double, height: Double, angle: Double, anchor: String) {
        if (lines.all { it.isBlank() } || height <= 0) return
        val px = m.x(x, y); val py = m.y(x, y)
        if (!(abs(px) < 1e12 && abs(py) < 1e12)) return
        val dx = m.a * cos(angle) + m.c * sin(angle); val dy = m.b * cos(angle) + m.d * sin(angle)
        val tall = height * sqrt(abs(m.a * m.d - m.b * m.c))
        sheet.texts += Text(px, py, tall, atan2(dy, dx), anchor, color, lines.map { it.take(2000) })
        // quanto è largo un testo lo sa solo chi lo disegna: qui basta non tagliarlo
        val wide = lines.maxOf { it.length } * tall * 0.6
        val start = when (anchor) { "middle" -> -wide / 2; "end" -> -wide; else -> 0.0 }
        val l = hypot(dx, dy).takeIf { it > 0 } ?: 1.0
        for (k in doubleArrayOf(start, start + wide)) grow(px + dx / l * k, py + dy / l * k)
        grow(px, py + tall)
    }

    fun finish(unit: Int): Drawing {
        if (minX > maxX) throw UnreadableException(if (unknown > 0) tr(R.string.model_drawing_only_3d) else tr(R.string.model_drawing_empty))
        // le coordinate vere possono essere enormi: si riportano fra 0 e 10000 perché il disegno resti preciso
        val size = maxOf(maxX - minX, maxY - minY).let { if (it > 0) it else 1.0 }
        val k = SIZE / size
        val all = sheets.filterValues { it.strokes.isNotEmpty() || it.fills.isNotEmpty() || it.texts.isNotEmpty() }.entries.sortedBy { it.key.lowercase() }
        fun x(v: Double) = Html.number(Math.round((v - minX) * k * 10) / 10.0)
        fun y(v: Double) = Html.number(Math.round((maxY - v) * k * 10) / 10.0)
        fun path(s: Strokes) = buildString(s.size * 7) {
            var pen = 'M'
            for (i in 0 until s.size step 2) if (s.at[i].isNaN()) pen = 'M' else {
                append(pen).append(x(s.at[i])).append(' ').append(y(s.at[i + 1]))
                pen = 'L'
            }
        }
        val svg = buildString {
            append("<svg class=\"drawing\" viewBox=\"0 0 ${Html.number(maxOf((maxX - minX) * k, 1.0))} ${Html.number(maxOf((maxY - minY) * k, 1.0))}\" role=\"img\" aria-label=\"${tr(R.string.model_drawing)}\">")
            all.forEachIndexed { i, (_, s) ->
                append("<g data-group=\"$i\">")
                for ((c, f) in s.fills) append("<path class=\"solid\" fill=\"${css(c)}\" d=\"${path(f)}\"/>")
                for ((c, f) in s.strokes) append("<path stroke=\"${css(c)}\" d=\"${path(f)}\"/>")
                for (t in s.texts) {
                    append("<text fill=\"${css(t.color)}\" text-anchor=\"${t.anchor}\" font-size=\"${Html.number(t.height * k * 1.38)}\" transform=\"translate(${x(t.x)} ${y(t.y)}) rotate(${Html.number(-Math.toDegrees(t.angle))})\">")
                    if (t.lines.size == 1) append(Html.text(t.lines[0])) else t.lines.forEachIndexed { n, l -> append("<tspan x=\"0\" y=\"${Html.number(n * LINE * t.height * k)}\">${Html.text(l)}</tspan>") }
                    append("</text>")
                }
                append("</g>")
            }
            append("</svg>")
        }
        val warnings = listOfNotNull(
            tr(R.string.model_drawing_cut).takeIf { cut },
            tr(R.string.model_drawing_hidden).takeIf { unknown > 0 },
        )
        // 1 pollici, 2 piedi, 4 mm, 5 cm, 6 m: le misure si dicono sempre in millimetri
        val real = when (unit) { 1 -> 25.4; 2 -> 304.8; 4 -> 1.0; 5 -> 10.0; 6 -> 1000.0; else -> null }
        val f = real ?: 1.0
        return Drawing(svg, all.map { (name, s) -> name.ifEmpty { "0" } to css(s.strokes.keys.firstOrNull() ?: s.fills.keys.firstOrNull() ?: s.texts[0].color) }, (maxX - minX) * f, (maxY - minY) * f, f / k, if (real == null) tr(R.string.model_drawing_units) else "mm", elements, warnings)
    }

    private fun css(c: Int) = "#%06x".format(c)

    private companion object {
        const val SIZE = 10_000.0
        const val LINE = 1.66
        const val MAX_POINTS = 4_000_000
        const val MAX_ELEMENTS = 2_000_000
        const val MAX_STEPS = 20_000_000
        const val MAX_LAYERS = 300

        /** Gli elementi già in coordinate del disegno, che la direzione 210-230 non specchia. */
        val WORLD = setOf("LINE", "ELLIPSE", "SPLINE", "POINT", "3DFACE", "LEADER", "MTEXT", "DIMENSION")
        val SILENT = setOf("VIEWPORT", "ATTDEF", "XLINE", "RAY", "SEQEND", "VERTEX", "ACAD_PROXY_ENTITY", "LIGHT", "SUN")
    }
}

/** Le curve del DXF come spezzate, e i suoi testi in chiaro. */
internal object DxfCurves {
    fun arc(x: Double, y: Double, r: Double, from: Double, sweep: Double): List<DoubleArray> {
        val steps = ceil(abs(sweep) / (PI / 60)).toInt().coerceIn(1, 120)
        return List(steps + 1) { (from + sweep * it / steps).let { a -> doubleArrayOf(x + r * cos(a), y + r * sin(a)) } }
    }

    /** Una spezzata dove il terzo numero di ogni punto, se non è zero, piega in arco il lato che ne parte. */
    fun bulged(at: List<DoubleArray>, closed: Boolean): List<DoubleArray> {
        if (at.isEmpty()) return at
        val out = arrayListOf(at[0])
        for (i in 0 until if (closed) at.size else at.size - 1) {
            val a = at[i]
            val b = at[(i + 1) % at.size]
            val bulge = a[2]
            val d = hypot(b[0] - a[0], b[1] - a[1])
            if (abs(bulge) > 1e-6 && d > 0) {
                val sweep = 4 * atan(bulge)
                val h = d * (1 - bulge * bulge) / (4 * bulge)
                val cx = (a[0] + b[0]) / 2 - (b[1] - a[1]) / d * h
                val cy = (a[1] + b[1]) / 2 + (b[0] - a[0]) / d * h
                out += arc(cx, cy, hypot(a[0] - cx, a[1] - cy), atan2(a[1] - cy, a[0] - cx), sweep).drop(1).dropLast(1)
            }
            out += b
        }
        return out
    }

    /** Una curva NURBS; se i nodi non tornano, i suoi punti di controllo. */
    fun spline(degree: Int, control: List<DoubleArray>, knots: List<Double>, weights: List<Double>): List<DoubleArray> {
        val n = control.size
        if (degree !in 1..10 || n <= degree || knots.size != n + degree + 1 || (1 until knots.size).any { knots[it] < knots[it - 1] }) return control
        val w = if (weights.size == n) weights else List(n) { 1.0 }
        val steps = (n * 8).coerceIn(16, 4000)
        val from = knots[degree]
        val to = knots[n]
        var span = degree
        return List(steps + 1) { s ->
            val u = from + (to - from) * s / steps
            while (span < n - 1 && u >= knots[span + 1]) span++
            val d = Array(degree + 1) { j -> (span - degree + j).let { doubleArrayOf(control[it][0] * w[it], control[it][1] * w[it], w[it]) } }
            for (r in 1..degree) for (j in degree downTo r) {
                val i = span - degree + j
                val wide = knots[i + degree - r + 1] - knots[i]
                val a = if (wide > 0) (u - knots[i]) / wide else 0.0
                for (k in 0..2) d[j][k] = (1 - a) * d[j - 1][k] + a * d[j][k]
            }
            d[degree].let { p -> if (p[2] != 0.0) doubleArrayOf(p[0] / p[2], p[1] / p[2]) else control[span] }
        }
    }

    /** I contorni di un tratteggio. */
    fun hatch(e: DxfEntity): List<List<DoubleArray>> {
        val out = ArrayList<List<DoubleArray>>()
        var i = (0 until e.size).firstOrNull { e.code(it) == 91 } ?: return out
        val paths = e.value(i++).toIntOrNull() ?: 0

        // il valore della prossima voce, se ha il codice atteso
        fun next(code: Int): Double? = if (i < e.size && e.code(i) == code) e.real(i++) else null
        fun point(code: Int = 10) = doubleArrayOf(next(code) ?: 0.0, next(code + 10) ?: 0.0)
        fun edge(): List<DoubleArray> = when (next(72)?.toInt()) {
            1 -> listOf(point(), point(11))
            2 -> {
                val c = point(); val r = next(40) ?: 0.0; val a = Math.toRadians(next(50) ?: 0.0); val b = Math.toRadians(next(51) ?: 360.0)
                val sign = if (next(73) == 0.0) -1 else 1
                arc(c[0], c[1], r, sign * a, sign * (b - a))
            }
            3 -> {
                val c = point(); val u = point(11); val k = next(40) ?: 1.0; val a = Math.toRadians(next(50) ?: 0.0); val b = Math.toRadians(next(51) ?: 360.0)
                val sign = if (next(73) == 0.0) -1 else 1
                arc(0.0, 0.0, 1.0, sign * a, sign * (b - a)).map { doubleArrayOf(c[0] + u[0] * it[0] - u[1] * k * it[1], c[1] + u[1] * it[0] + u[0] * k * it[1]) }
            }
            4 -> {
                val degree = next(94)?.toInt() ?: 3
                next(73)
                next(74)
                val knots = next(95)?.toInt() ?: 0
                val control = next(96)?.toInt() ?: 0
                val at = generateSequence { next(40) }.take(maxOf(0, knots)).toList()
                val weights = ArrayList<Double>()
                val points = ArrayList<DoubleArray>()
                while (points.size < control && i < e.size && e.code(i) == 10) {
                    points += point()
                    next(42)?.let { weights += it }
                }
                spline(degree, points, at, weights)
            }
            else -> emptyList()
        }
        for (p in 0 until minOf(paths, 100_000)) {
            while (i < e.size && e.code(i) != 92) i++
            val flags = next(92)?.toInt() ?: break
            if (flags and 2 != 0) {
                next(72)
                val closed = next(73) != 0.0
                val count = next(93)?.toInt() ?: 0
                val at = ArrayList<DoubleArray>()
                while (at.size < count && i < e.size && e.code(i) == 10) point().let { at += doubleArrayOf(it[0], it[1], next(42) ?: 0.0) }
                out += bulged(at, closed)
            } else {
                val edges = next(93)?.toInt() ?: 0
                val at = ArrayList<DoubleArray>()
                for (k in 0 until edges) {
                    if (i >= e.size || e.code(i) != 72) break
                    at += edge()
                }
                out += at
            }
        }
        return out
    }

    /** I segni speciali dei testi: %%c è il diametro, %%d i gradi, %%p più o meno, \U+00E8 un carattere qualunque. */
    fun symbols(s: String): String = s.replace("%%c", "Ø", true).replace("%%d", "°", true).replace("%%p", "±", true).replace("%%u", "", true).replace("%%o", "", true)
        .replace(Regex("\\\\U\\+([0-9A-Fa-f]{4})")) { it.groupValues[1].toInt(16).toChar().toString() }

    /** Un MTEXT senza le istruzioni sul carattere: «{\fArial|b0;Pianta}\Pscala 1:50». */
    fun plain(s: String): String {
        val t = symbols(s)
        val out = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i++]
            when {
                c == '{' || c == '}' -> {}
                c == '^' && i < t.length && t[i] in "IJM" -> if (t[i++] == 'J') out.append('\n') else out.append(' ')
                c != '\\' || i == t.length -> out.append(c)
                else -> when (val k = t[i++]) {
                    'P', 'X' -> out.append('\n')
                    '~' -> out.append('\u00a0')
                    '\\', '{', '}' -> out.append(k)
                    'L', 'l', 'O', 'o', 'K', 'k', 'N' -> {}
                    'S' -> { // una frazione: «\S1^2;» o «\S1#2;»
                        val end = t.indexOf(';', i).let { if (it < 0) t.length else it }
                        out.append(t.substring(i, end).replace('^', '/').replace('#', '/').replace(" ", ""))
                        i = end + 1
                    }
                    else -> i = t.indexOf(';', i).let { if (it < 0) t.length else it + 1 }
                }
            }
        }
        return out.toString()
    }
}
