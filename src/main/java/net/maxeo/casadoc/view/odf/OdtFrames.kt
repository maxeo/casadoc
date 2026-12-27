package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.border
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.color
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.percent
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.pixels
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.Axis
import net.maxeo.casadoc.view.word.Margins
import net.maxeo.casadoc.view.word.Placement
import net.maxeo.casadoc.view.word.ShapeLook
import net.maxeo.casadoc.view.word.Spot
import net.maxeo.casadoc.view.word.Wrap
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.Shape
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Cornici, immagini, forme e gruppi di un testo. */
internal class OdtFrames(private val context: OdtContext, private val styles: OdfStyles, private val blocks: OdtBlocks) {
    /** Un riquadro in pixel; [angle] in gradi, in senso orario. */
    private class Place(val x: Double, val y: Double, val width: Double, val height: Double, val angle: Double = 0.0)

    /** Un disegno che sta fra i paragrafi, ancorato alla pagina. */
    fun block(node: XmlNode): Block? = read(node)?.let { Paragraph("font-size:0;", inlines = listOf(it)) }

    fun read(node: XmlNode): Inline? = read(node, null, 0)

    /** [origin] è l'angolo del gruppo in cui sta. */
    private fun read(node: XmlNode, origin: Pair<Double, Double>?, depth: Int): Inline? {
        if (node.name == "a") return node.children.firstOrNull { it.name in NAMES }?.let { read(it, origin, depth) }
        val place = place(node, depth) ?: return null
        val style = styles.chain("graphic", node["style-name"])
        fun look(name: String) = styles.property(style, "graphic-properties", name)
        val spot = if (origin != null) Spot(place.width, place.height, inGroup = place.x - origin.first to place.y - origin.second, angle = place.angle)
        else Spot(place.width, place.height, placement(node, place, ::look), angle = place.angle)
        return when (node.name) {
            "g" -> group(node, place, spot, depth)
            "frame" -> frame(node, spot, ::look)
            else -> shape(node, spot, ::look)
        }
    }

    private fun place(node: XmlNode, depth: Int): Place? {
        if (node.name == "g") {
            if (depth > MAX_GROUPS) return null
            val inside = node.children.filter { it.name in NAMES }.mapNotNull { place(it, depth + 1) }.ifEmpty { return null }
            val (x, y) = inside.minOf { it.x } to inside.minOf { it.y }
            return Place(x, y, inside.maxOf { it.x + it.width } - x, inside.maxOf { it.y + it.height } - y)
        }
        if (node.name == "line" || node.name == "connector") {
            val (x1, y1, x2, y2) = listOf("x1", "y1", "x2", "y2").map { pixels(node[it]) ?: 0.0 }
            return Place(min(x1, x2), min(y1, y2), abs(x2 - x1), abs(y2 - y1))
        }
        val frame = node.children.firstOrNull { it.name == "text-box" }
        val width = pixels(node["width"]) ?: percent(node["rel-width"])?.times(context.area.columnWidth) ?: pixels(frame?.get("min-width")) ?: DEFAULT_SIZE
        val height = pixels(node["height"]) ?: pixels(frame?.get("min-height")) ?: 0.0
        return turned(node["transform"], width, height) ?: Place(pixels(node["x"]) ?: 0.0, pixels(node["y"]) ?: 0.0, width, height)
    }

    // «rotate (0.5) translate (2cm 3cm)»: gira attorno al suo angolo, in radianti e in senso antiorario, poi si sposta
    private fun turned(transform: String?, width: Double, height: Double): Place? {
        val angle = ROTATE.find(transform ?: return null)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val (dx, dy) = TRANSLATE.find(transform)?.destructured?.let { (x, y) -> (pixels(x) ?: 0.0) to (pixels(y) ?: 0.0) } ?: (0.0 to 0.0)
        val x = dx + width / 2 * cos(angle) + height / 2 * sin(angle) - width / 2
        val y = dy - width / 2 * sin(angle) + height / 2 * cos(angle) - height / 2
        return Place(x, y, width, height, -Math.toDegrees(angle))
    }

    private fun placement(node: XmlNode, place: Place, look: (String) -> String?): Placement? {
        if (node["anchor-type"] == "as-char") return null
        val wrap = when (look("wrap")) {
            "none" -> Wrap.LINES
            "left", "right", "parallel", "dynamic", "biggest" -> Wrap.SIDE
            // le forme disegnate, se non dicono altro, stanno davanti al testo
            null -> if (node.name == "frame") Wrap.LINES else Wrap.NONE
            else -> Wrap.NONE
        }
        val x = when (val at = look("horizontal-pos")) {
            "left", "center", "right" -> at
            "inside" -> "left"
            "outside" -> "right"
            else -> null
        }
        val y = when (val at = look("vertical-pos")) {
            "top", "bottom" -> at
            "middle" -> "center"
            else -> null
        }
        val paged = node["anchor-type"] == "page"
        val horizontal = when (look("horizontal-rel")) {
            "page" -> "page"
            "page-content" -> "margin"
            "page-start-margin" -> "leftMargin"
            "page-end-margin" -> "rightMargin"
            "char" -> "character"
            null -> if (paged) "page" else "column"
            else -> "column"
        }
        val vertical = when (look("vertical-rel")) {
            "page" -> "page"
            "page-content" -> "margin"
            "line", "char", "baseline" -> "line"
            null -> if (paged) "page" else "paragraph"
            else -> "paragraph"
        }
        fun margin(side: String) = pixels(look("margin-$side") ?: look("margin")) ?: 0.0
        return Placement(wrap, Axis(horizontal, x, place.x), Axis(vertical, y, place.y), Margins(margin("top"), margin("right"), margin("bottom"), margin("left")), look("run-through") == "background")
    }

    private fun group(node: XmlNode, place: Place, spot: Spot, depth: Int): Inline? {
        val shapes = node.children.filter { it.name in NAMES }.mapNotNull { read(it, place.x to place.y, depth + 1) }
        return if (shapes.isEmpty()) null else Shape(spot.shape(context.area), shapes = shapes, floating = spot.floating)
    }

    private fun frame(node: XmlNode, spot: Spot, look: (String) -> String?): Inline? {
        node.child("text-box")?.let { return box(it, spot, look) }
        val alt = (node.child("desc") ?: node.child("title"))?.text?.ifBlank { null } ?: node["name"].orEmpty()
        val images = node.children("image")
        val address = images.firstNotNullOfOrNull(context.files::image)
        val css = spot.image(context.area) + borders(look) + crop(look("clip"))
        if (address != null) return Image(address, spot.width, spot.height, alt, css, floating = spot.floats(context.area))
        if (images.isEmpty() && node.children.none { it.name in OBJECTS }) return null
        val reason = if (images.isEmpty() || node.children.any { it.name in OBJECTS }) tr(R.string.office_object_not_shown) else tr(R.string.office_image_unavailable)
        context.warnings += "$reason."
        return Image(null, spot.width, spot.height, alt, css, reason, spot.floats(context.area))
    }

    // il pezzo tagliato via da ogni lato, nella misura naturale dell'immagine
    private fun crop(clip: String?): String {
        val sides = clip?.substringAfter("rect(", "")?.substringBefore(')')?.split(',', ' ')?.filter { it.isNotBlank() }?.map { max(0.0, pixels(it) ?: 0.0) } ?: return ""
        return if (sides.size != 4 || sides.all { it == 0.0 }) "" else sides.joinToString(" ", "object-view-box:inset(", ");") { Css.px(it) }
    }

    private fun box(node: XmlNode, spot: Spot, look: (String) -> String?): Inline? {
        val content = read(node, spot)
        // uno sfondo «trasparente» scritto nella casella conta più del riempimento predefinito delle forme: Word lo scrive in tutte
        val background = color(look("background-color")) ?: if (look("background-color") == null && look("fill") == "solid") color(look("fill-color")) else null
        if (content.isEmpty() && background == null) return null
        return Shape(spot.shape(context.area, centered(look)) + background?.let { "background-color:${Css.faded(it, percent(look("opacity")))};" }.orEmpty() + borders(look) + text(look), content, floating = spot.floating)
    }

    private fun shape(node: XmlNode, spot: Spot, look: (String) -> String?): Inline? {
        val content = read(node, spot)
        val fill = if (look("fill").let { it == "none" || it == null && node.name == "line" }) null else color(look("fill-color"))?.let { Css.faded(it, percent(look("opacity"))) }
        val stroke = if (look("stroke") == "none") null else Css.border(pixels(look("stroke-width")) ?: 1.0, if (look("stroke") == "dash") "dashed" else "solid", color(look("stroke-color")) ?: "#000000")
        val kind = node.child("enhanced-geometry")?.get("type") ?: node.name
        val css = when {
            node.name == "line" || node.name == "connector" -> {
                // una linea in diagonale non è un bordo
                if (min(spot.width, spot.height) > THIN) return null.also { context.warnings += tr(R.string.office_shapes_not_shown) }
                "${if (spot.height <= spot.width) "border-top" else "border-left"}:${stroke ?: return null};"
            }
            kind in RECTANGLES || content.isNotEmpty() -> look(fill, stroke, "")
            "round" in kind -> look(fill, stroke, "border-radius:${Css.px(min(spot.width, spot.height) / 6)};")
            kind == "ellipse" || kind == "circle" -> look(fill, stroke, "border-radius:50%;")
            else -> return null.also { context.warnings += tr(R.string.office_shapes_not_shown) }
        }
        if (content.isEmpty() && css.isEmpty()) return null
        return Shape(spot.shape(context.area, centered(look)) + css + if (content.isEmpty()) "" else text(look), content, floating = spot.floating)
    }

    private fun look(fill: String?, stroke: String?, more: String) = fill?.let { "background-color:$it;" }.orEmpty() + stroke?.let { "border:$it;" }.orEmpty() + if (fill == null && stroke == null) "" else more

    private fun read(node: XmlNode, spot: Spot): List<Block> = context.inside(spot.width) { blocks.isolated { blocks.read(node) } }

    private fun centered(look: (String) -> String?) = look("textarea-vertical-align").let { it == "middle" || it == "bottom" }

    private fun text(look: (String) -> String?): String {
        fun side(name: String) = pixels(look("padding-$name") ?: look("padding")) ?: 0.0
        return ShapeLook.text(Margins(side("top"), side("right"), side("bottom"), side("left")), look("textarea-vertical-align"))
    }

    private fun borders(look: (String) -> String?): String = listOf("top", "right", "bottom", "left").joinToString("") { side ->
        (border(look("border-$side")) ?: border(look("border")))?.takeIf { it != "none" }?.let { "border-$side:$it;" }.orEmpty()
    }

    companion object {
        private const val DEFAULT_SIZE = 96.0
        private const val THIN = 3.0
        private const val MAX_GROUPS = 8
        private val ROTATE = Regex("rotate\\s*\\(\\s*(-?[\\d.eE+-]+)")
        private val TRANSLATE = Regex("translate\\s*\\(\\s*(-?[\\d.]+\\w*)[\\s,]+(-?[\\d.]+\\w*)")
        private val OBJECTS = setOf("object", "object-ole", "plugin", "applet", "floating-frame")
        private val RECTANGLES = setOf("rect", "rectangle", "flowchart-process", "mso-spt202", "caption", "page-thumbnail")

        /** Gli elementi che sono disegni. */
        val NAMES = setOf("frame", "g", "rect", "ellipse", "circle", "line", "connector", "custom-shape", "polygon", "polyline", "path", "regular-polygon", "measure", "caption")
    }
}
