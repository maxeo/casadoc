package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.Html
import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Il foglio su cui disegnano gli EMF e i WMF: tiene penna, pennello, misure e ritaglio, e scrive l'SVG. Le coordinate che riceve sono
 * quelle del disegno; nell'SVG finiscono già trasformate in punti del dispositivo.
 */
internal class MetafileCanvas {
    var s = State()
        private set
    private val saved = ArrayList<State>()
    private val body = StringBuilder()
    private val defs = StringBuilder()
    private val clips = HashMap<String, Int>()
    private var ids = 0
    private var images = 0

    /** Il disegno è troppo grande: chi legge si ferma. */
    val full get() = body.length + defs.length > MAX_SVG

    /** Punti del dispositivo per millimetro, per i modi di misura in millimetri e pollici. */
    var dotsX = 96 / 25.4
    var dotsY = 96 / 25.4

    /** La linea più sottile che si vede. */
    var hairline = 1.0

    // ------------------------------------------------------------ misure

    fun remap() {
        val s = s
        var sx = 1.0
        var sy = 1.0
        if (s.mode in 2..6) {
            val mm = when (s.mode) { 2 -> 0.1; 3 -> 0.01; 4 -> 0.254; 5 -> 0.0254; else -> 25.4 / 1440 }
            sx = dotsX * mm
            sy = -dotsY * mm
        } else if (s.mode == 7 || s.mode == 8) {
            if (s.windowWidth != 0.0 && s.viewWidth != 0.0) sx = s.viewWidth / s.windowWidth
            if (s.windowHeight != 0.0 && s.viewHeight != 0.0) sy = s.viewHeight / s.windowHeight
            if (s.mode == 7) min(abs(sx), abs(sy)).let { sx = if (sx < 0) -it else it; sy = if (sy < 0) -it else it }
        }
        s.matrix = s.world.then(Matrix(sx, 0.0, 0.0, sy, s.viewX - s.windowX * sx, s.viewY - s.windowY * sy))
    }

    fun save() {
        if (saved.size < 1000) saved += s.copy()
    }

    /** [level] negativo conta all'indietro, positivo è il numero del salvataggio. */
    fun restore(level: Int) {
        val at = if (level < 0) saved.size + level else level - 1
        if (at !in saved.indices) return
        s = saved[at]
        while (saved.size > at) saved.removeAt(saved.size - 1)
    }

    // ------------------------------------------------------------ tracciati

    private var path: StringBuilder? = null
    private var pathOpen = false
    private var joined = false
    private val line = StringBuilder()

    var left = Double.MAX_VALUE; private set
    var top = Double.MAX_VALUE; private set
    var right = -Double.MAX_VALUE; private set
    var bottom = -Double.MAX_VALUE; private set

    private fun StringBuilder.point(x: Double, y: Double): StringBuilder {
        val px = s.matrix.x(x, y)
        val py = s.matrix.y(x, y)
        left = min(left, px); right = max(right, px); top = min(top, py); bottom = max(bottom, py)
        return append(n(px)).append(' ').append(n(py)).append(' ')
    }

    fun beginPath() {
        path = StringBuilder()
        pathOpen = true
        joined = false
    }

    fun endPath() {
        pathOpen = false
    }

    fun abortPath() {
        path = null
        pathOpen = false
    }

    fun closeFigure() {
        if (joined) path?.append('Z')
        joined = false
    }

    fun drawPath(fill: Boolean, stroke: Boolean) {
        val d = path.toString()
        val any = path != null
        abortPath()
        if (any) shape(d, fill, stroke)
    }

    fun clipPath(mode: Int) {
        val d = path?.toString() ?: return
        abortPath()
        if (mode == 5) s.clip = null
        clip(d, s.winding)
    }

    private fun shape(d: String, fill: Boolean, stroke: Boolean) {
        if (d.isEmpty()) return
        if (pathOpen) {
            path!!.append(d)
            joined = false
            return
        }
        val brush = if (fill) s.brush.fill else null
        val pen = if (stroke) s.pen.color else null
        if (brush == null && pen == null) return
        body.append("<path d=\"").append(d.trimEnd()).append("\" fill=\"").append(brush ?: "none").append('"')
        if (brush != null && !s.winding) body.append(" fill-rule=\"evenodd\"")
        if (pen != null) stroke(pen)
        body.append(clipAttribute()).append("/>")
    }

    private fun stroke(color: String) {
        val p = s.pen
        val width = max(p.width * s.matrix.scale, hairline)
        body.append(" stroke=\"").append(color).append("\" stroke-width=\"").append(n(width)).append('"')
        val dashes = when (p.style and 0xF) { 1 -> "6 3"; 2 -> "1.5 1.5"; 3 -> "6 2 1.5 2"; 4 -> "6 2 1.5 2 1.5 2"; else -> null }
        if (dashes != null) body.append(" stroke-dasharray=\"").append(dashes.split(' ').joinToString(" ") { n(it.toDouble() * width) }).append('"')
        else if (p.style and 0xF00 != 0x200) body.append(if (p.style and 0xF00 == 0x100) " stroke-linecap=\"square\"" else " stroke-linecap=\"round\"")
        if (p.style and 0xF000 != 0x2000) body.append(if (p.style and 0xF000 == 0x1000) " stroke-linejoin=\"bevel\"" else " stroke-linejoin=\"round\"")
    }

    fun moveTo(x: Double, y: Double) {
        s.x = x
        s.y = y
        joined = false
    }

    /** Continua dalla posizione corrente; le linee di fila fanno un tracciato solo, finché non arriva altro ([flush]). */
    private fun continued(points: DoubleArray, curve: Boolean) {
        if (points.isEmpty()) return
        val out = if (pathOpen) path!! else line
        if (if (pathOpen) !joined else line.isEmpty()) out.append('M').point(s.x, s.y)
        joined = pathOpen
        out.append(if (curve) 'C' else 'L').points(points, 0, points.size)
        s.x = points[points.size - 2]
        s.y = points[points.size - 1]
    }

    /** Scrive le linee messe da parte: va chiamato prima di ogni comando che non le continua. */
    fun flush() {
        if (line.isEmpty()) return
        val d = line.toString()
        line.clear()
        shape(d, false, true)
    }

    fun lineTo(x: Double, y: Double) = continued(doubleArrayOf(x, y), false)

    fun linesTo(points: DoubleArray) = continued(points, false)

    fun curvesTo(points: DoubleArray) = continued(points.copyOf(points.size - points.size % 6), true)

    private fun StringBuilder.points(points: DoubleArray, from: Int, to: Int): StringBuilder {
        for (i in from until to - 1 step 2) point(points[i], points[i + 1])
        return this
    }

    /** Linee spezzate o poligoni: [counts] dice quanti punti ha ciascuno. */
    fun polygons(points: DoubleArray, counts: IntArray, closed: Boolean) {
        val d = StringBuilder()
        var at = 0
        for (c in counts) {
            if (c >= 2) {
                d.append('M').points(points, at, at + 2).append('L').points(points, at + 2, at + c * 2)
                if (closed) d.append('Z')
            }
            at += c * 2
        }
        shape(d.toString(), closed, true)
    }

    fun curves(points: DoubleArray) {
        if (points.size < 8) return
        shape(StringBuilder("M").points(points, 0, 2).append('C').points(points, 2, points.size - (points.size - 2) % 6).toString(), false, true)
    }

    fun rectangle(l: Double, t: Double, r: Double, b: Double, fill: Boolean = true, stroke: Boolean = true) = shape(box(l, t, r, b), fill, stroke)

    private fun box(l: Double, t: Double, r: Double, b: Double) = StringBuilder("M").point(l, t).append('L').point(r, t).point(r, b).point(l, b).append('Z').toString()

    fun roundRectangle(l: Double, t: Double, r: Double, b: Double, width: Double, height: Double) {
        val rx = min(abs(width), abs(r - l)) / 2 * if (r < l) -1 else 1
        val ry = min(abs(height), abs(b - t)) / 2 * if (b < t) -1 else 1
        if (rx == 0.0 || ry == 0.0) return rectangle(l, t, r, b)
        val d = StringBuilder()
        d.arc(r - rx, t + ry, rx, ry, -PI / 2, PI / 2, 'M')
        d.arc(r - rx, b - ry, rx, ry, 0.0, PI / 2, 'L')
        d.arc(l + rx, b - ry, rx, ry, PI / 2, PI / 2, 'L')
        d.arc(l + rx, t + ry, rx, ry, PI, PI / 2, 'L')
        shape(d.append('Z').toString(), true, true)
    }

    fun ellipse(l: Double, t: Double, r: Double, b: Double) =
        shape(StringBuilder().apply { arc((l + r) / 2, (t + b) / 2, (r - l) / 2, (b - t) / 2, 0.0, 2 * PI, 'M') }.append('Z').toString(), true, true)

    enum class Arc { OPEN, CHORD, PIE, JOINED }

    /** L'arco dell'ellisse nel riquadro, dalla direzione di (x1, y1) a quella di (x2, y2). */
    fun arc(l: Double, t: Double, r: Double, b: Double, x1: Double, y1: Double, x2: Double, y2: Double, kind: Arc) {
        val cx = (l + r) / 2
        val cy = (t + b) / 2
        val rx = (r - l) / 2
        val ry = (b - t) / 2
        if (rx == 0.0 || ry == 0.0) return
        val from = atan2((y1 - cy) / ry, (x1 - cx) / rx)
        var sweep = atan2((y2 - cy) / ry, (x2 - cx) / rx) - from
        // il verso è quello che si vede, e si rovescia se le misure sono allo specchio
        if (s.clockwise == s.matrix.determinant > 0) { while (sweep <= 1e-9) sweep += 2 * PI } else while (sweep >= -1e-9) sweep -= 2 * PI
        arc(cx, cy, rx, ry, from, sweep, kind)
    }

    /** L'arco attorno a un centro, con gli angoli in radianti. */
    fun arc(cx: Double, cy: Double, rx: Double, ry: Double, from: Double, sweep: Double, kind: Arc) {
        if (kind == Arc.JOINED) {
            lineTo(cx + rx * cos(from), cy + ry * sin(from))
            val points = ArrayList<Double>()
            bezier(cx, cy, rx, ry, from, sweep) { x, y -> points += x; points += y }
            curvesTo(points.toDoubleArray())
            return
        }
        val d = StringBuilder()
        d.arc(cx, cy, rx, ry, from, sweep, 'M')
        if (kind == Arc.PIE) d.append('L').point(cx, cy)
        if (kind != Arc.OPEN) d.append('Z')
        shape(d.toString(), kind != Arc.OPEN, true)
    }

    private fun StringBuilder.arc(cx: Double, cy: Double, rx: Double, ry: Double, from: Double, sweep: Double, start: Char) {
        append(start).point(cx + rx * cos(from), cy + ry * sin(from)).append('C')
        bezier(cx, cy, rx, ry, from, sweep) { x, y -> point(x, y) }
    }

    private inline fun bezier(cx: Double, cy: Double, rx: Double, ry: Double, from: Double, sweep: Double, point: (Double, Double) -> Unit) {
        val steps = ceil(abs(sweep) / (PI / 2) - 1e-9).toInt().coerceIn(1, 64)
        val step = sweep / steps
        val k = 4.0 / 3 * tan(step / 4)
        for (i in 0 until steps) {
            val a = from + i * step
            val b = a + step
            point(cx + rx * (cos(a) - k * sin(a)), cy + ry * (sin(a) + k * cos(a)))
            point(cx + rx * (cos(b) + k * sin(b)), cy + ry * (sin(b) - k * cos(b)))
            point(cx + rx * cos(b), cy + ry * sin(b))
        }
    }

    // ------------------------------------------------------------ riempimenti

    /** Riempie un rettangolo; [fill] null non fa niente. */
    fun fill(l: Double, t: Double, r: Double, b: Double, fill: String?) {
        if (fill == null || pathOpen) return
        body.append("<path d=\"").append(box(l, t, r, b)).append("\" fill=\"").append(fill).append('"').append(clipAttribute()).append("/>")
    }

    /** Con che cosa riempie un comando di copia senza immagine. */
    fun patternFill(rop: Int): String? = when (rop) {
        0x00F00021 -> s.brush.fill
        0x00FF0062 -> "#ffffff"
        0x00000042 -> "#000000"
        else -> null
    }

    /** Il riempimento da un colore a un altro, in orizzontale o in verticale. */
    fun gradient(l: Double, t: Double, r: Double, b: Double, from: String, to: String, vertical: Boolean) {
        val x2 = if (vertical) l else r
        val y2 = if (vertical) b else t
        val m = s.matrix
        val id = ++ids
        defs.append("<linearGradient id=\"g$id\" gradientUnits=\"userSpaceOnUse\" x1=\"${n(m.x(l, t))}\" y1=\"${n(m.y(l, t))}\" x2=\"${n(m.x(x2, y2))}\" y2=\"${n(m.y(x2, y2))}\">")
            .append("<stop stop-color=\"$from\"/><stop offset=\"1\" stop-color=\"$to\"/></linearGradient>")
        fill(l, t, r, b, "url(#g$id)")
    }

    fun region(region: Region, fill: String?) = region.boxes.forEach { (l, t, r, b) -> fill(l, t, r, b, fill) }

    fun brush(style: Int, color: Int, hatch: Int): Brush = when (style) {
        0 -> Brush(color(color))
        2 -> {
            val d = when (hatch) { 0 -> "M0 4H8"; 1 -> "M4 0V8"; 2 -> "M0 0L8 8"; 3 -> "M0 8L8 0"; 4 -> "M0 4H8M4 0V8"; else -> "M0 0L8 8M0 8L8 0" }
            val id = ++ids
            val back = if (s.opaque) "<path d=\"M0 0H8V8H0Z\" fill=\"${s.backColor}\"/>" else ""
            defs.append("<pattern id=\"g$id\" width=\"8\" height=\"8\" patternUnits=\"userSpaceOnUse\" patternTransform=\"scale(${n(hairline)})\">$back<path d=\"$d\" stroke=\"${color(color)}\"/></pattern>")
            Brush("url(#g$id)")
        }
        else -> Brush(null)
    }

    fun brush(bitmap: MetafileBitmap?): Brush {
        val b = bitmap ?: return Brush("#808080")
        if (b.size > MAX_SVG - defs.length) return Brush("#808080")
        val id = ++ids
        defs.append("<pattern id=\"g$id\" width=\"${b.width}\" height=\"${b.height}\" patternUnits=\"userSpaceOnUse\" patternTransform=\"scale(${n(hairline)})\"><image width=\"${b.width}\" height=\"${b.height}\" href=\"")
        address(defs, b)
        defs.append("\"/></pattern>")
        return Brush("url(#g$id)")
    }

    // ------------------------------------------------------------ immagini

    /** Mette il pezzo [sx], [sy], [sw], [sh] dell'immagine nel riquadro; [rop] dice come si mescola con quello che c'è sotto. */
    fun image(b: MetafileBitmap, x: Double, y: Double, w: Double, h: Double, sx: Double, sy: Double, sw: Double, sh: Double, rop: Int = SRCCOPY, opacity: Double = 1.0) =
        image(b, doubleArrayOf(x, y, x + w, y, x, y + h), sx, sy, sw, sh, rop, opacity)

    /** Come sopra, con i tre angoli (alto a sinistra, alto a destra, basso a sinistra) di un parallelogramma. */
    fun image(b: MetafileBitmap, corners: DoubleArray, sx: Double, sy: Double, sw: Double, sh: Double, rop: Int = SRCCOPY, opacity: Double = 1.0) {
        if (sw == 0.0 || sh == 0.0 || rop == NOTHING || pathOpen || ++images > MAX_IMAGES || b.size > MAX_SVG - body.length) return
        val m = s.matrix
        val (x0, y0, x1, y1, x2) = corners
        val y2 = corners[5]
        val px = m.x(x0, y0)
        val py = m.y(x0, y0)
        StringBuilder().point(x0, y0).point(x1, y1).point(x2, y2)
        val a = Matrix((m.x(x1, y1) - px) / sw, (m.y(x1, y1) - py) / sw, (m.x(x2, y2) - px) / sh, (m.y(x2, y2) - py) / sh, px, py)
        // una maschera e poi l'immagine: così si disegnavano le icone trasparenti
        val blend = when (rop) { SRCAND -> "multiply"; SRCPAINT -> "screen"; SRCINVERT -> "difference"; else -> null }
        body.append("<g").append(clipAttribute())
        if (blend != null) body.append(" style=\"mix-blend-mode:$blend\"")
        if (opacity < 1) body.append(" opacity=\"${n(opacity)}\"")
        body.append("><g transform=\"matrix(${listOf(a.a, a.b, a.c, a.d, a.e, a.f).joinToString(" ") { precise(it) }})\">")
        val left = min(sx, sx + sw)
        val top = min(sy, sy + sh)
        val whole = left <= 0 && top <= 0 && left + abs(sw) >= b.width && top + abs(sh) >= b.height
        if (!whole) body.append("<svg x=\"${n(left - sx)}\" y=\"${n(top - sy)}\" width=\"${n(abs(sw))}\" height=\"${n(abs(sh))}\" viewBox=\"${n(left)} ${n(top)} ${n(abs(sw))} ${n(abs(sh))}\">")
        body.append("<image ").append(if (whole) "x=\"${n(-sx)}\" y=\"${n(-sy)}\" " else "").append("width=\"${b.width}\" height=\"${b.height}\" preserveAspectRatio=\"none\" href=\"")
        address(body, b)
        body.append("\"/>").append(if (whole) "" else "</svg>").append("</g></g>")
    }

    private fun address(out: StringBuilder, b: MetafileBitmap) {
        out.append("data:").append(b.type).append(";base64,").append(Base64.getEncoder().encodeToString(b.bytes))
    }

    // ------------------------------------------------------------ ritaglio

    fun intersectClip(l: Double, t: Double, r: Double, b: Double) {
        if (turned()) return clip(box(l, t, r, b), true)
        val box = device(l, t, r, b)
        clip { it.mapNotNull { a -> common(a, box) } }
    }

    fun excludeClip(l: Double, t: Double, r: Double, b: Double) {
        if (turned()) return clip("M-1000000 -1000000H1000000V1000000H-1000000Z" + box(l, t, r, b), false)
        exclude(listOf(device(l, t, r, b)))
    }

    /** Il ritaglio con una regione già in punti del dispositivo; [mode] come in Windows: 1 interseca, 2 aggiunge, 4 toglie, 5 sostituisce. */
    fun clipRegion(region: Region?, mode: Int) {
        if (mode == 5) s.clip = null
        val boxes = region?.boxes?.take(MAX_BOXES)?.map { ordered(it[0], it[1], it[2], it[3]) } ?: return
        if (tired(boxes.size)) return
        when (mode) {
            1, 5 -> clip { now -> if (now.size == 1) boxes.mapNotNull { common(it, now[0]) } else now.flatMap { a -> boxes.mapNotNull { common(a, it) } } }
            2 -> if (s.clip?.boxes != null) clip { it + boxes }
            4 -> exclude(boxes)
        }
    }

    // ogni ritaglio si confronta con quello che c'è: tanti, e di tanti pezzi, non finirebbero più, e allora si vede qualcosa in più del dovuto
    private var compared = 0L

    private fun tired(boxes: Int): Boolean {
        compared += boxes.toLong() * (s.clip?.boxes?.size ?: 1)
        return compared > MAX_COMPARED
    }

    private fun turned() = abs(s.matrix.b) > 1e-9 || abs(s.matrix.c) > 1e-9

    private fun ordered(l: Double, t: Double, r: Double, b: Double) = doubleArrayOf(min(l, r), min(t, b), max(l, r), max(t, b))

    private fun device(l: Double, t: Double, r: Double, b: Double) = s.matrix.let { ordered(it.x(l, t), it.y(l, t), it.x(r, b), it.y(r, b)) }

    private fun common(a: DoubleArray, b: DoubleArray) = doubleArrayOf(max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])).takeIf { it[0] < it[2] && it[1] < it[3] }

    /** Toglie dei rettangoli: di ognuno che c'è restano le strisce attorno a quello tolto. */
    private fun exclude(boxes: List<DoubleArray>) = if (tired(boxes.size)) Unit else clip { now ->
        boxes.fold(now) { left, x ->
            if (left.size > MAX_BOXES) left else left.flatMap { a ->
                val c = common(a, x)
                if (c == null) listOf(a) else listOf(
                    doubleArrayOf(a[0], a[1], a[2], c[1]), doubleArrayOf(a[0], c[1], c[0], c[3]), doubleArrayOf(c[2], c[1], a[2], c[3]), doubleArrayOf(a[0], c[3], a[2], a[3]),
                ).filter { it[0] < it[2] && it[1] < it[3] }
            }
        }
    }

    private fun clip(change: (List<DoubleArray>) -> List<DoubleArray>) {
        val now = s.clip
        val boxes = change(now?.boxes ?: listOf(doubleArrayOf(-1e6, -1e6, 1e6, 1e6)))
        if (boxes.size <= MAX_BOXES) s.clip = Clip(boxes, "", true, if (now?.boxes != null) now.outer else now)
    }

    private fun clip(path: String, winding: Boolean) {
        // un file rovinato può metterne uno dentro l'altro senza fine
        if ((s.clip?.depth ?: 0) < 30) s.clip = Clip(null, path, winding, s.clip)
    }

    private fun clipAttribute() = s.clip?.let { " clip-path=\"url(#g${id(it)})\"" }.orEmpty()

    private fun id(c: Clip): Int {
        if (c.id != 0) return c.id
        val outer = if (c.outer == null) "" else " clip-path=\"url(#g${id(c.outer)})\""
        val d = c.boxes?.joinToString("") { b -> "M${n(b[0])} ${n(b[1])}H${n(b[2])}V${n(b[3])}H${n(b[0])}Z" } ?: c.path.trimEnd()
        c.id = clips.getOrPut("$outer ${c.winding} $d") {
            defs.append("<clipPath id=\"g${++ids}\"").append(outer).append("><path d=\"").append(d).append(if (c.winding) "\"" else "\" clip-rule=\"evenodd\"").append("/></clipPath>")
            ids
        }
        return c.id
    }

    // ------------------------------------------------------------ testo

    /**
     * Scrive [text]; [advance] è la larghezza voluta, 0 se il file non la dice. [options] e [box] sono quelli di ExtTextOut:
     * 2 riempie il riquadro, 4 ritaglia dentro.
     */
    fun text(text: String, atX: Double, atY: Double, advance: Double, options: Int = 0, box: DoubleArray? = null) {
        val s = s
        if (pathOpen) return
        if (box != null && options and 2 != 0) fill(box[0], box[1], box[2], box[3], s.backColor)
        val font = s.font
        val shown = MetafileText.printable(if (font.symbol) MetafileText.symbols(text) else text)
        val follow = s.align and 1 != 0
        val x = if (follow) s.x else atX
        val y = if (follow) s.y else atY
        if (follow) s.x += advance
        if (shown.isBlank()) return
        val outer = s.clip
        if (box != null && options and 4 != 0) intersectClip(box[0], box[1], box[2], box[3])

        val m = s.matrix
        // senza un'altezza decide la larghezza, se c'è
        val size = if (font.height != 0.0) font.size * m.scaleY else if (advance > 0) advance * m.scaleX / shown.length / 0.55 else 12 * hairline
        val drop = when (s.align and 24) { 24 -> 0.0; 8 -> -size * 0.2; else -> size * 0.9 }
        // la scritta resta dritta anche se le misure vanno verso l'alto; gira solo se lo chiedono il carattere o il disegno
        val angle = Math.toDegrees(atan2(s.world.b, s.world.a)) - font.angle
        StringBuilder().point(x, y)
        val px = m.x(x, y)
        val py = m.y(x, y)
        body.append("<text x=\"${n(px)}\" y=\"${n(py + drop)}\" font-family=\"").append(if (font.symbol) "serif" else MetafileText.family(font.face)).append("\" font-size=\"${n(size)}\" fill=\"${s.textColor}\" xml:space=\"preserve\"")
        if (font.weight >= 600) body.append(" font-weight=\"bold\"")
        if (font.italic) body.append(" font-style=\"italic\"")
        if (font.underline || font.strike) body.append(" text-decoration=\"").append(listOfNotNull("underline".takeIf { font.underline }, "line-through".takeIf { font.strike }).joinToString(" ")).append('"')
        when (s.align and 6) { 6 -> body.append(" text-anchor=\"middle\""); 2 -> body.append(" text-anchor=\"end\"") }
        if (advance > 0) body.append(" textLength=\"${n(advance * m.scaleX)}\" lengthAdjust=\"spacingAndGlyphs\"")
        if (abs(angle) > 0.01) {
            // il ritaglio sta fuori, se no girerebbe con la scritta
            body.insert(body.lastIndexOf("<text"), "<g${clipAttribute()}>").append(" transform=\"rotate(${n(angle)} ${n(px)} ${n(py)})\">").append(Html.text(shown)).append("</text></g>")
        } else body.append(clipAttribute()).append('>').append(Html.text(shown)).append("</text>")
        s.clip = outer
    }

    /** L'SVG col riquadro dato, in punti del dispositivo, e la grandezza naturale in pixel; null se non si è disegnato niente. */
    fun svg(x: Double, y: Double, width: Double, height: Double, naturalWidth: Double, naturalHeight: Double): String? {
        flush()
        if (body.isEmpty() || !(width > 0 && height > 0)) return null
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${n(naturalWidth)}\" height=\"${n(naturalHeight)}\" viewBox=\"${n(x)} ${n(y)} ${n(width)} ${n(height)}\" preserveAspectRatio=\"none\">" +
            (if (defs.isEmpty()) "" else "<defs>$defs</defs>") + body + "</svg>"
    }

    companion object {
        const val SRCCOPY = 0x00CC0020
        const val SRCAND = 0x008800C6
        const val SRCPAINT = 0x00EE0086
        const val SRCINVERT = 0x00660046
        const val NOTHING = 0x00AA0029
        private const val MAX_SVG = 24 shl 20
        private const val MAX_IMAGES = 2000
        private const val MAX_BOXES = 2000
        private const val MAX_COMPARED = 100_000_000L

        /** Un colore di Windows: rosso nel byte più basso. */
        fun color(c: Int): String = "#%06x".format(c and 0xFF shl 16 or (c and 0xFF00) or (c shr 16 and 0xFF))

        private fun n(v: Double) = Html.number(v.coerceIn(-1e9, 1e9))

        // le scale di un'immagine grande in un disegno piccolo hanno bisogno di più cifre
        private fun precise(v: Double) = if (v.isNaN() || v.isInfinite()) "0" else java.math.BigDecimal(v).round(java.math.MathContext(8)).toPlainString()
    }
}
