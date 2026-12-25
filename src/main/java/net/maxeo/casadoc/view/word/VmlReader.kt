package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.Shape
import net.maxeo.casadoc.view.word.model.TextRun

/** I vecchi disegni VML (`pict`) e l'anteprima degli oggetti incorporati (`object`), che non si aprono mai. */
internal class VmlReader(private val context: WordContext) {
    /** Lo stile di una forma: «width:12pt;margin-left:3pt;…». */
    private class Style(text: String?) {
        private val values = text.orEmpty().split(';').associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }

        operator fun get(name: String) = values[name]
        fun length(name: String): Double? = values[name]?.let { net.maxeo.casadoc.view.word.length(it) }
        fun plain(name: String): Double = values[name]?.toDoubleOrNull() ?: 0.0
    }

    fun read(container: XmlNode): Inline? {
        val node = container.children.firstOrNull { it.name in SHAPES } ?: container.descendants().firstOrNull { it.name in SHAPES }
        val style = Style(node?.get("style"))
        val spot = Spot(style.length("width") ?: DEFAULT_SIZE, style.length("height") ?: DEFAULT_SIZE, node?.let { placement(it, style) }, angle = style.plain("rotation"))
        if (container.name == "object" && node?.child("imagedata") == null) {
            context.warn("${tr(R.string.office_object_not_shown)}.")
            return Image(null, spot.width, spot.height, css = spot.image(context.area), reason = tr(R.string.office_object_not_shown), floating = spot.floats(context.area))
        }
        return node?.let { shape(it, spot, 0) }
    }

    private fun placement(node: XmlNode, style: Style): Placement? {
        val wrap = when (node.child("wrap")?.get("type")) {
            "square", "tight", "through" -> Wrap.SIDE
            "topAndBottom" -> Wrap.LINES
            else -> if (style["position"] == "absolute") Wrap.NONE else return null
        }
        fun axis(name: String, margin: String) = Axis(style["mso-position-$name-relative"] ?: "text", style["mso-position-$name"]?.lowercase()?.takeIf { it != "absolute" }, style.length(margin))
        fun distance(side: String) = style.length("mso-wrap-distance-$side") ?: 0.0
        val margins = Margins(distance("top"), distance("right"), distance("bottom"), distance("left"))
        return Placement(wrap, axis("horizontal", "margin-left"), axis("vertical", "margin-top"), margins, style["z-index"].orEmpty().startsWith("-"))
    }

    private fun shape(node: XmlNode, spot: Spot, depth: Int): Inline? {
        if (node.name == "group") return group(node, spot, depth)
        val image = node.child("imagedata")
        if (image != null) return Image(context.image(image["r:id"]), spot.width, spot.height, image["title"].orEmpty(), spot.image(context.area), floating = spot.floats(context.area))
        node.child("textpath")?.get("string")?.let { return writing(it, node, spot) }
        // la riga orizzontale di Word
        if (node["hr"].isOn()) return Shape("display:inline-block;width:100%;min-height:${Css.px(maxOf(1.0, spot.height))};background-color:${color(node["fillcolor"]) ?: "#a0a0a0"};")
        val box = node.child("textbox")
        val inset = box?.get("inset").orEmpty().split(',').map { length(it) }
        val margins = Margins(inset.getOrNull(1) ?: 4.8, inset.getOrNull(2) ?: 9.6, inset.getOrNull(3) ?: 4.8, inset.getOrNull(0) ?: 9.6)
        val kind = when (node.name) {
            "rect" -> ShapeLook.Kind.RECTANGLE
            "roundrect" -> ShapeLook.Kind.ROUNDED
            "oval" -> ShapeLook.Kind.OVAL
            "line" -> ShapeLook.Kind.LINE
            else -> if (node["type"].orEmpty().endsWith("_t202")) ShapeLook.Kind.RECTANGLE else ShapeLook.Kind.OTHER
        }
        val fill = if (node["filled"].isOff() || kind == ShapeLook.Kind.LINE) null else color(node["fillcolor"]) ?: if (node["fillcolor"] == null) "#ffffff" else null
        val opacity = node.child("fill")?.get("opacity")?.let(::fraction)
        val line = if (node["stroked"].isOff()) null else Css.border(node["strokeweight"]?.let(::length) ?: 1.0, "solid", color(node["strokecolor"]) ?: "#000000")
        val at = if (kind == ShapeLook.Kind.LINE) lineSpot(node, spot) else spot
        return ShapeLook(fill?.let { Css.faded(it, opacity) }, line, kind).shape(context, at, box?.child("txbxContent"), ShapeLook.text(margins, Style(node["style"])["v-text-anchor"]))
    }

    // le linee dicono da dove a dove vanno, non quanto sono grandi
    private fun lineSpot(node: XmlNode, spot: Spot): Spot {
        val (x1, y1) = point(node["from"]) ?: return spot
        val (x2, y2) = point(node["to"]) ?: return spot
        val old = spot.placement ?: return spot
        val at = Placement(old.wrap, Axis("text", null, minOf(x1, x2)), Axis("text", null, minOf(y1, y2)), Margins(0.0, 0.0, 0.0, 0.0), false)
        return Spot(Math.abs(x2 - x1), Math.abs(y2 - y1), at)
    }

    private fun point(s: String?): Pair<Double, Double>? {
        val (x, y) = s.orEmpty().split(',').takeIf { it.size == 2 } ?: return null
        return (length(x) ?: return null) to (length(y) ?: return null)
    }

    // una scritta deformata, di solito la filigrana: si vede dritta o ruotata, grande quanto il suo riquadro
    private fun writing(text: String, node: XmlNode, spot: Spot): Inline {
        val size = minOf(spot.height, spot.width / maxOf(1, text.length) * 1.8)
        val line = Paragraph("text-align:center;white-space:nowrap;line-height:${Css.px(spot.height)};font-size:${Css.px(size)};color:${color(node["fillcolor"]) ?: "#c0c0c0"};opacity:.5;", inlines = listOf(TextRun(text)))
        return Shape(spot.shape(context.area), listOf(line), floating = spot.floating)
    }

    private fun group(node: XmlNode, spot: Spot, depth: Int): Inline? {
        if (depth > MAX_GROUPS) return null
        fun pair(name: String, default: Double) = node[name].orEmpty().split(',').map { it.trim().toDoubleOrNull() }.let { (it.getOrNull(0) ?: default) to (it.getOrNull(1) ?: default) }
        val origin = pair("coordorigin", 0.0)
        val size = pair("coordsize", 1000.0)
        val scaleX = if (size.first > 0) spot.width / size.first else 1.0
        val scaleY = if (size.second > 0) spot.height / size.second else 1.0
        val shapes = node.children.filter { it.name in SHAPES }.mapNotNull { child ->
            val s = Style(child["style"])
            val at = (s.plain("left") - origin.first) * scaleX to (s.plain("top") - origin.second) * scaleY
            shape(child, Spot(s.plain("width") * scaleX, s.plain("height") * scaleY, inGroup = at, angle = s.plain("rotation")), depth + 1)
        }
        return if (shapes.isEmpty()) null else Shape(spot.shape(context.area), shapes = shapes, floating = spot.floating)
    }

    // qui sì e no si scrivono «t» e «f»
    private fun String?.isOn() = this == "t" || this == "true" || this == "1"

    private fun String?.isOff() = this == "f" || this == "false" || this == "0"

    // «0.5», «50%» o «32768f», in sessantacinquemillesimi
    private fun fraction(s: String): Double? = when (s.lastOrNull()) {
        'f' -> s.dropLast(1).toDoubleOrNull()?.div(65536)
        '%' -> s.dropLast(1).toDoubleOrNull()?.div(100)
        else -> s.toDoubleOrNull()
    }

    // «#4f81bd [3204]», «#fff», «red»
    private fun color(value: String?): String? {
        val s = value?.trim()?.substringBefore(' ')?.lowercase() ?: return null
        return when {
            s == "windowtext" -> "#000000"
            s == "window" -> "#ffffff"
            s == "none" -> null
            s.startsWith("#") && s.length == 4 -> Css.hex(s.drop(1).map { "$it$it" }.joinToString(""))
            s.startsWith("#") -> Css.hex(s.drop(1))
            else -> s.takeIf { it.length in 3..20 && it.all { c -> c in 'a'..'z' } }
        }
    }

    private companion object {
        const val DEFAULT_SIZE = 96.0
        const val MAX_GROUPS = 8
        val SHAPES = setOf("shape", "rect", "roundrect", "oval", "line", "group")
    }
}
