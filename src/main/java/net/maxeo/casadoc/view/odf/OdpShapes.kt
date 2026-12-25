package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.ShapeOutline
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import net.maxeo.casadoc.view.powerpoint.css
import net.maxeo.casadoc.view.powerpoint.model.ChartElement
import net.maxeo.casadoc.view.powerpoint.model.Crop
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Media
import net.maxeo.casadoc.view.powerpoint.model.MissingElement
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import kotlin.math.abs

/** Dagli elementi di una pagina (`draw:page` o mastro) a quelli del modello. */
internal class OdpShapes(private val context: OdpContext, private val styles: OdpStyles) {
    private val text = OdpText(context, styles)

    fun read(page: XmlNode): List<SlideElement> = ArrayList<SlideElement>().also { out -> page.children.forEach { read(it, null, 0, out) } }

    /** Le forme di una pagina mastro: dei segnaposto si vedono solo quelli di servizio che la slide chiede ([shown]). */
    fun master(page: XmlNode, shown: (String) -> Boolean): List<SlideElement> = ArrayList<SlideElement>().also { out ->
        for (n in page.children) {
            val kind = n["class"]
            if (kind == null || kind in SERVICE && shown(kind)) read(n, null, 0, out)
        }
    }

    private fun read(n: XmlNode, outer: Link?, depth: Int, out: MutableList<SlideElement>) {
        if (n.name == "g" || n.name == "a") {
            if (!context.room(depth < SlideLimits.MAX_DEPTH)) return
            // i figli di un gruppo sono già nelle coordinate della pagina
            val link = (if (n.name == "a") n["href"]?.let(context.target) else link(n)) ?: outer
            for (c in n.children) read(c, link, depth + 1, out)
            return
        }
        // i segnaposto vuoti dicono solo «fare clic per aggiungere…»
        if (n.name !in KNOWN || n["placeholder"] == "true" || !context.roomForElement()) return
        val look = look(n)
        val link = link(n) ?: outer
        when (n.name) {
            "line", "connector", "measure" -> line(n, look, link)?.let { out += it }
            "frame" -> frame(n, look, link)?.let { out += it }
            else -> shape(n, look, link)?.let { out += it }
        }
    }

    /** Gli stili di una forma, dal suo a quello predefinito. */
    private fun look(n: XmlNode): List<XmlNode> {
        val families = if (n["class"] != null) listOf("presentation", "graphic") else listOf("graphic", "presentation")
        return families.map { styles.chain(it, n["style-name"]) }.firstOrNull { it.isNotEmpty() }.orEmpty() + styles.default("graphic")
    }

    private fun link(n: XmlNode): Link? {
        val listener = n.child("event-listeners")?.children("event-listener")?.firstOrNull { it["action"] != null } ?: return null
        val slide = when (listener["action"]) {
            "first-page" -> "#page1"
            "next-page" -> "#page${context.index + 2}"
            "previous-page" -> "#page${context.index}"
            "show" -> listener["href"]
            else -> null
        }
        return slide?.let(context.target)
    }

    // ---------------------------------------------------------------- posizione

    /** Posizione e misura; null se manca la larghezza. Con `draw:transform` la forma parte da dove dice lei e poi si sposta. */
    private fun place(n: XmlNode, look: List<XmlNode>): Frame? {
        val radius = OdfUnits.px(n["r"])
        val rx = OdfUnits.px(n["rx"]) ?: radius
        val ry = OdfUnits.px(n["ry"]) ?: radius
        val width = OdfUnits.px(n["width"]) ?: rx?.times(2) ?: OdfUnits.px(look.property(GRAPHIC, "min-width")) ?: return null
        val height = OdfUnits.px(n["height"]) ?: ry?.times(2) ?: OdfUnits.px(look.property(GRAPHIC, "min-height") ?: n.child("text-box")?.get("min-height")) ?: 0.0
        val x = OdfUnits.px(n["x"]) ?: OdfUnits.px(n["cx"])?.minus(rx ?: 0.0) ?: 0.0
        val y = OdfUnits.px(n["y"]) ?: OdfUnits.px(n["cy"])?.minus(ry ?: 0.0) ?: 0.0
        val geometry = n.child("enhanced-geometry")
        val flipH = geometry?.get("mirror-horizontal") == "true"
        val flipV = geometry?.get("mirror-vertical") == "true"
        val transform = n["transform"] ?: return Frame(x, y, maxOf(0.0, width), maxOf(0.0, height), 0.0, flipH, flipV)
        return Matrix.parse(transform).frame(x, y, maxOf(0.0, width), maxOf(0.0, height), flipH, flipV)
    }

    /** Una trasformazione del piano: (x, y) va in (a·x + c·y + e, b·x + d·y + f). */
    private class Matrix(val a: Double = 1.0, val b: Double = 0.0, val c: Double = 0.0, val d: Double = 1.0, val e: Double = 0.0, val f: Double = 0.0) {
        /** Questa e poi [o]. */
        fun then(o: Matrix) = Matrix(o.a * a + o.c * b, o.b * a + o.d * b, o.a * c + o.c * d, o.b * c + o.d * d, o.a * e + o.c * f + o.e, o.b * e + o.d * f + o.f)

        fun frame(x: Double, y: Double, width: Double, height: Double, flipH: Boolean, flipV: Boolean): Frame {
            val w = width * Math.hypot(a, b)
            val h = height * Math.hypot(c, d)
            val centerX = a * (x + width / 2) + c * (y + height / 2) + e
            val centerY = b * (x + width / 2) + d * (y + height / 2) + f
            return Frame(centerX - w / 2, centerY - h / 2, w, h, Math.toDegrees(Math.atan2(b, a)), flipH, flipV != (a * d - b * c < 0))
        }

        companion object {
            private val STEP = Regex("(matrix|translate|rotate|scale|skewX|skewY)\\s*\\(([^)]*)\\)")

            fun parse(transform: String): Matrix = STEP.findAll(transform).take(20).fold(Matrix()) { m, step ->
                val v = step.groupValues[2].split(' ', ',').filter { it.isNotEmpty() }
                fun number(i: Int) = v.getOrNull(i)?.removeSuffix("deg")?.toDoubleOrNull()?.takeIf { it.isFinite() }
                fun length(i: Int) = OdfUnits.px(v.getOrNull(i)) ?: 0.0
                fun angle() = (number(0) ?: 0.0).let { if (v[0].endsWith("deg")) Math.toRadians(it) else it }
                if (v.isEmpty()) m else m.then(
                    when (step.groupValues[1]) {
                        "translate" -> Matrix(e = length(0), f = length(1))
                        // in senso antiorario, con y che scende
                        "rotate" -> angle().let { Matrix(Math.cos(it), -Math.sin(it), Math.sin(it), Math.cos(it)) }
                        "scale" -> Matrix(a = number(0) ?: 1.0, d = number(1) ?: number(0) ?: 1.0)
                        "skewX" -> Matrix(c = Math.tan(angle()))
                        "skewY" -> Matrix(b = Math.tan(angle()))
                        else -> Matrix(number(0) ?: 1.0, number(1) ?: 0.0, number(2) ?: 0.0, number(3) ?: 1.0, length(4), length(5))
                    }
                )
            }
        }
    }

    // ---------------------------------------------------------------- forme

    private fun shape(n: XmlNode, look: List<XmlNode>, link: Link?): ShapeElement? {
        val frame = place(n, look) ?: return null
        val rect = ShapeOutline(Geometry.RECT)
        val outline = when (n.name) {
            "custom-shape" -> n.child("enhanced-geometry")?.let { OdpOutline.enhanced(it, frame.width, frame.height) { context.room(false) } }
            "rect", "caption" -> OdfUnits.px(n["corner-radius"])?.takeIf { it > 0 }?.let { ShapeOutline(Geometry.ROUND_RECT, cornerRadius = minOf(it, frame.width / 2, frame.height / 2)) }
            "ellipse", "circle" -> OdpOutline.ellipse(n, frame.width, frame.height)
            "path" -> OdpOutline.svg(n, frame.width, frame.height)
            "polygon", "polyline" -> OdpOutline.polygon(n, frame.width, frame.height, n.name == "polygon")
            "regular-polygon" -> regular(n)
            else -> null
        } ?: rect
        // una forma senza altezza è una riga
        val geometry = if (outline.geometry == Geometry.PATH && (frame.width < 1 || frame.height < 1)) Geometry.LINE else outline.geometry
        val shape = ShapeElement(
            frame, geometry, if (geometry == Geometry.PATH) outline.paths else emptyList(), outline.cornerRadius,
            OdpFills.fill(look, GRAPHIC, styles, context.file), OdpFills.line(look, styles), text.body(n, look, outline = false),
            arrow(look, "marker-start"), arrow(look, "marker-end"), link,
        )
        return shape.takeIf { it.fill != null || it.line != null || it.text?.hasText == true }
    }

    private fun regular(n: XmlNode): ShapeOutline {
        val count = (n.long("corners") ?: 5).coerceIn(3, 200).toInt()
        val inner = if (n["concave"] == "true") 1 - (OdfUnits.percent(n["sharpness"]) ?: 0.5) else null
        val points = (0 until if (inner == null) count else count * 2).map { i ->
            val angle = 2 * Math.PI * i / (if (inner == null) count else count * 2) - Math.PI / 2
            val radius = if (inner != null && i % 2 == 1) 50 * inner else 50.0
            "${css(50 + radius * Math.cos(angle))},${css(50 + radius * Math.sin(angle))}"
        }
        return ShapeOutline(Geometry.PATH, listOf(ShapePath("M" + points.joinToString("L") + "Z", 100.0, 100.0)))
    }

    private fun arrow(look: List<XmlNode>, end: String) = !look.property(GRAPHIC, end).isNullOrEmpty()

    private fun line(n: XmlNode, look: List<XmlNode>, link: Link?): ShapeElement? {
        val stroke = OdpFills.line(look, styles) ?: return null
        val x1 = OdfUnits.px(n["x1"]) ?: return null
        val y1 = OdfUnits.px(n["y1"]) ?: return null
        val x2 = OdfUnits.px(n["x2"]) ?: return null
        val y2 = OdfUnits.px(n["y2"]) ?: return null
        val frame = Frame(minOf(x1, x2), minOf(y1, y2), abs(x2 - x1), abs(y2 - y1), flipH = x2 < x1, flipV = y2 < y1)
        val path = if (n.name == "connector") connector(n, x1, y1, x2, y2) else null
        val start = arrow(look, "marker-start")
        val end = arrow(look, "marker-end")
        if (path == null) return ShapeElement(frame, Geometry.LINE, line = stroke, headArrow = start, tailArrow = end, link = link)
        // il tracciato parte dal primo punto, che può non essere l'angolo in alto a sinistra
        val origin = Frame(x1, y1, 100.0, 100.0)
        return ShapeElement(origin, Geometry.PATH, listOf(path), line = stroke, headArrow = start, tailArrow = end, link = link)
    }

    /** Un connettore a gomito o curvo, in coordinate che partono dal primo punto; null se è dritto. */
    private fun connector(n: XmlNode, x1: Double, y1: Double, x2: Double, y2: Double): ShapePath? {
        if (n["type"] == "line") return null
        // LibreOffice ne scrive il percorso, in centesimi di millimetro della pagina: dopo il primo punto è tutto relativo
        RELATIVE.matchEntire(n["d"].orEmpty().trim())?.let {
            val unit = 100 * 2540 / 96.0
            return ShapePath("M0,0" + it.groupValues[1], unit, unit, filled = false)
        }
        val dx = x2 - x1
        val dy = y2 - y1
        if (abs(dx) < 1 || abs(dy) < 1) return null
        // i punti di attacco 0 e 2 stanno sopra e sotto, 1 e 3 ai lati
        val vertical = n["start-glue-point"].let { it == "0" || it == "2" }
        val sideways = n["end-glue-point"].let { if (it == null) !vertical else it == "1" || it == "3" }
        val corners = when {
            !vertical && sideways -> listOf(dx / 2 to 0.0, dx / 2 to dy)
            vertical && !sideways -> listOf(0.0 to dy / 2, dx to dy / 2)
            vertical -> listOf(0.0 to dy)
            else -> listOf(dx to 0.0)
        }
        fun at(p: Pair<Double, Double>) = "${css(p.first)},${css(p.second)}"
        val end = dx to dy
        val data = if (n["type"] == "curve") (if (corners.size == 2) "C" else "Q") + (corners + end).joinToString(" ", transform = ::at) else (corners + end).joinToString("") { "L" + at(it) }
        return ShapePath("M0,0$data", 100.0, 100.0, filled = false)
    }

    // ---------------------------------------------------------------- riquadri

    /** Un `draw:frame`: ha dentro lo stesso contenuto in più forme, dalla migliore a quella di riserva. */
    private fun frame(n: XmlNode, look: List<XmlNode>, link: Link?): SlideElement? {
        val frame = place(n, look) ?: return null
        n.child("text-box")?.let { box ->
            val body = text.body(box, look, n["class"] == "outline")
            val fill = OdpFills.fill(look, GRAPHIC, styles, context.file)
            val line = OdpFills.line(look, styles)
            return if (!body.hasText && fill == null && line == null) null else ShapeElement(frame, fill = fill, line = line, text = body, link = link)
        }
        n.child("table")?.let { return OdpTables(context, styles, text).read(it, frame) }
        val data = n.child("object")
        if (data != null) chart(data, frame)?.let { return it }
        val media = n.child("plugin")?.let { p -> if (AUDIO.any { p["href"].orEmpty().endsWith(it, true) }) Media.AUDIO else Media.VIDEO }
        val pictures = n.children("image")
        for (picture in pictures) context.file.image(picture)?.let { address ->
            return PictureElement(frame, address, n.child("desc")?.text.orEmpty(), crop(look, picture), OdpFills.line(look, styles), media, link)
        }
        return when {
            data != null || n.child("object-ole") != null -> MissingElement(frame, tr(R.string.office_object_not_shown))
            media != null -> PictureElement(frame, null, "", media = media, link = link)
            pictures.isNotEmpty() -> PictureElement(frame, null, tr(R.string.office_image_unavailable), link = link)
            else -> null
        }
    }

    // un oggetto rovinato lascia il posto alla sua immagine
    private fun chart(data: XmlNode, frame: Frame): ChartElement? = try {
        OdpCharts.svg(context.file.embedded(data), frame.width, frame.height)?.let { ChartElement(frame, it) }
    } catch (e: Exception) {
        null
    }

    /** `rect(alto, destra, basso, sinistra)`, in lunghezze dell'immagine alla sua misura naturale. */
    private fun crop(look: List<XmlNode>, picture: XmlNode): Crop? {
        val clip = look.property(GRAPHIC, "clip")?.takeIf { it.startsWith("rect(") } ?: return null
        val sides = clip.removePrefix("rect(").removeSuffix(")").split(' ', ',').filter { it.isNotEmpty() }.map { OdfUnits.px(it) ?: 0.0 }
        if (sides.size != 4 || sides.all { abs(it) < 0.5 }) return null
        val (width, height) = OdpImageSize.of(context.file.imageStart(picture)) ?: return null
        return Crop(sides[3] / width, sides[0] / height, sides[1] / width, sides[2] / height)
    }

    private companion object {
        const val GRAPHIC = "graphic-properties"
        val KNOWN = setOf("custom-shape", "rect", "caption", "ellipse", "circle", "path", "polygon", "polyline", "regular-polygon", "line", "connector", "measure", "frame")
        val SERVICE = setOf("header", "footer", "date-time", "page-number")
        val AUDIO = listOf(".mp3", ".wav", ".ogg", ".oga", ".m4a", ".aac", ".flac", ".wma", ".mid")
        val RELATIVE = Regex("[Mm]\\s*-?[0-9.]++[\\s,]*+-?[0-9.]++\\s*+([lhvcsqtz][lhvcsqtz0-9., -]*+)")
    }
}
