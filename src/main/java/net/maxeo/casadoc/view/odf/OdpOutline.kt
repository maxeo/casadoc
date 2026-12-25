package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.ShapeOutline
import net.maxeo.casadoc.view.powerpoint.ShapePen
import net.maxeo.casadoc.view.powerpoint.css
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.ShapePath

/** I contorni delle forme OpenDocument. */
internal object OdpOutline {
    private const val MAX_TOKENS = 400_000
    private val TOKEN = Regex("[A-Za-z]+|[?$][A-Za-z0-9_]+|-?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?")
    private val SVG = Regex("[MmLlHhVvCcSsQqTtAaZz0-9.,eE+\\-\\s]*")
    private val NUMBER = Regex("-?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?")

    /** Una forma libera (`draw:enhanced-geometry`) larga [width] × [height] pixel; [cut] è chiamato se è troppo lunga. */
    fun enhanced(g: XmlNode, width: Double, height: Double, cut: () -> Unit): ShapeOutline? {
        val box = numbers(g["viewBox"])
        // chi viene da Office scrive un riquadro vuoto: le misure sono quelle vere, in centesimi di millimetro
        val real = 2540 / 96.0
        val left = box.getOrElse(0) { 0.0 }
        val top = box.getOrElse(1) { 0.0 }
        val ownWidth = box.getOrElse(2) { 21600.0 }.let { if (it > 0) it else maxOf(1.0, width * real) }
        val ownHeight = box.getOrElse(3) { 21600.0 }.let { if (it > 0) it else maxOf(1.0, height * real) }
        // con un punto di stiramento gli angoli non si deformano: è lo spazio in mezzo che si allarga
        val ratio = if (width > 0 && height > 0) width * ownHeight / (height * ownWidth) else 1.0
        val w = ownWidth * if (g["path-stretchpoint-x"] != null) maxOf(1.0, ratio) else 1.0
        val h = ownHeight * if (g["path-stretchpoint-y"] != null) maxOf(1.0, 1 / ratio) else 1.0
        val formulas = OdpFormulas(
            g, mapOf(
                "left" to left, "top" to top, "right" to left + w, "bottom" to top + h, "width" to w, "height" to h, "xstretch" to 0.0, "ystretch" to 0.0,
                "hasstroke" to 1.0, "hasfill" to 1.0, "logwidth" to width * real, "logheight" to height * real,
            )
        )
        val pen = ShapePen(left, top, width / w, height / h, width, height)
        val tokens = TOKEN.findAll(g["enhanced-path"] ?: return null).map { it.value }.take(MAX_TOKENS + 1).toList()
        if (tokens.size > MAX_TOKENS) cut()
        var command = ""
        val values = ArrayList<Double>()
        for (t in tokens) {
            if (t[0].isLetter()) {
                pen.draw(command, values)
                command = t
                values.clear()
                continue
            }
            val v = formulas.value(t)
            // il bordo destro e quello basso seguono l'allargamento anche quando sono scritti come numeri
            val horizontal = values.size % 2 == 0
            values += if (t[0] == '?' || t[0] == '$') v else if (horizontal && v == left + ownWidth) left + w else if (!horizontal && v == top + ownHeight) top + h else v
        }
        pen.draw(command, values)
        return pen.outline()
    }

    /** Un tracciato SVG (`draw:path`) con la sua `svg:viewBox`. */
    fun svg(n: XmlNode, width: Double, height: Double): ShapeOutline? {
        val d = n["d"]?.takeIf { SVG.matches(it) && it.length <= MAX_TOKENS * 8 } ?: return null
        val box = numbers(n["viewBox"])
        return ShapeOutline(Geometry.PATH, listOf(ShapePath(d, box.getOrElse(2) { width }.coerceAtLeast(1.0), box.getOrElse(3) { height }.coerceAtLeast(1.0), filled = 'z' in d || 'Z' in d)))
    }

    /** I punti di un poligono, chiuso o no. */
    fun polygon(n: XmlNode, width: Double, height: Double, closed: Boolean): ShapeOutline? {
        val points = numbers(n["points"]).chunked(2).filter { it.size == 2 }
        if (points.size < 2) return null
        val box = numbers(n["viewBox"])
        val d = "M" + points.joinToString("L") { (x, y) -> "${css(x)},${css(y)}" } + if (closed) "Z" else ""
        return ShapeOutline(Geometry.PATH, listOf(ShapePath(d, box.getOrElse(2) { width }.coerceAtLeast(1.0), box.getOrElse(3) { height }.coerceAtLeast(1.0), filled = closed)))
    }

    /** Un'ellisse intera, o un pezzo: spicchio (`section`), segmento (`cut`) o arco. */
    fun ellipse(n: XmlNode, width: Double, height: Double): ShapeOutline {
        val kind = n["kind"]
        val start = n["start-angle"]?.let { it.removeSuffix("deg").toDoubleOrNull() }
        val end = n["end-angle"]?.let { it.removeSuffix("deg").toDoubleOrNull() }
        if (kind == null || kind == "full" || start == null || end == null) return ShapeOutline(Geometry.ELLIPSE)
        val pen = ShapePen(0.0, 0.0, 1.0, 1.0, width, height)
        // questi angoli girano in senso antiorario
        pen.arc(width / 2, height / 2, width / 2, height / 2, -Math.toRadians(start), -Math.toRadians((end - start).mod(360.0)), true)
        if (kind == "section") pen.draw("L", listOf(width / 2, height / 2))
        if (kind != "arc") pen.draw("Z", emptyList())
        pen.filled = kind != "arc"
        return pen.outline() ?: ShapeOutline(Geometry.ELLIPSE)
    }

    fun numbers(list: String?): List<Double> = NUMBER.findAll(list.orEmpty()).take(MAX_TOKENS).map { it.value.toDoubleOrNull() ?: 0.0 }.toList()
}
