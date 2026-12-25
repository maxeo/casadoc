package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Html.number
import net.maxeo.casadoc.view.book.BookHtml
import net.maxeo.casadoc.view.ooxml.XmlNode

/** Disegna una pagina come SVG: ogni elemento di XPS ha quasi sempre il suo corrispondente. */
internal class XpsPage(private val parts: XpsParts, private val fonts: XpsFonts, private val images: XpsImages, private val name: String, private val index: Int) {
    private val out = StringBuilder()
    private val defs = StringBuilder()
    private val usedFonts = LinkedHashSet<Int>()
    private val resources = ArrayList<Map<String, XmlNode>>()
    private var ids = 0
    private val brushes = XpsBrushes(this, images)
    private val glyphs = XpsGlyphs(fonts, usedFonts)

    fun render(root: XmlNode, width: Double, height: Double): String {
        withResources(root, name) { children(root, 0) }
        // la pagina può avere una misura diversa dalla prima: si centra e si adatta al riquadro
        val box = "0 0 ${number(root.double("Width") ?: width)} ${number(root.double("Height") ?: height)}"
        val faces = usedFonts.joinToString("") { "@font-face{font-family:xps$it;src:url(res/font/$it)}" }
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"$box\"${language(root)}>${if (faces.isEmpty()) "" else "<style>$faces</style>"}<defs>$defs</defs>$out</svg>"
    }

    private fun language(root: XmlNode) = root["lang"]?.takeIf(BookHtml::isLanguage)?.let { " lang=\"$it\"" }.orEmpty()

    // ---------------------------------------------------------------- elementi

    private fun children(node: XmlNode, depth: Int) {
        if (depth > MAX_DEPTH) return
        for (n in node.children) {
            if (out.length + defs.length > MAX_LENGTH) return
            when (n.name) {
                "Canvas" -> withResources(n, name) { group(n) { children(n, depth + 1) } }
                "Path" -> group(n) { path(n) }
                "Glyphs" -> group(n) { glyphs(n) }
                // versioni diverse dello stesso disegno: quella per chi non conosce le estensioni
                "AlternateContent" -> n.child("Fallback")?.let { children(it, depth + 1) }
            }
        }
    }

    /** Quello che vale per ogni elemento: trasformazione, ritaglio, opacità, collegamento. */
    private fun group(n: XmlNode, content: () -> Unit) {
        val attributes = StringBuilder()
        matrix(n)?.let { attributes.append(" transform=\"").append(it).append('"') }
        geometry(n, "Clip")?.let { attributes.append(" clip-path=\"url(#").append(clip(it)).append(")\"") }
        n.double("Opacity")?.let { attributes.append(XpsColors.opacity("opacity", it)) }
        property(n, "OpacityMask")?.let { brushes.mask(it)?.let { id -> attributes.append(" mask=\"url(#").append(id).append(")\"") } }
        val link = n["FixedPage.NavigateUri"]?.let(Html::link)
        if (link != null) out.append("<a href=\"").append(link).append("\">")
        if (attributes.isNotEmpty()) out.append("<g").append(attributes).append('>')
        content()
        if (attributes.isNotEmpty()) out.append("</g>")
        if (link != null) out.append("</a>")
    }

    private fun path(n: XmlNode) {
        val shape = geometry(n, "Data") ?: return
        if (shape.path.isBlank()) return
        val fill = property(n, "Fill")
        val picture = fill?.let { brushes.picture(it) }
        if (picture != null) out.append("<g clip-path=\"url(#").append(clip(shape)).append(")\">").append(picture).append("</g>")
        val stroke = property(n, "Stroke")?.let(brushes::paint)
        val paint = if (picture == null) fill?.let(brushes::paint) else null
        if (paint == null && stroke == null) return
        out.append("<path d=\"").append(shape.path).append('"')
        shape.transform?.let { out.append(" transform=\"").append(it).append('"') }
        out.append(" fill=\"").append(paint?.color ?: "none").append('"')
        if (paint != null) out.append(XpsColors.opacity("fill-opacity", paint.opacity)).append(if (shape.nonZero) "" else " fill-rule=\"evenodd\"")
        if (stroke != null) stroke(n, stroke)
        out.append("/>")
    }

    private fun stroke(n: XmlNode, paint: Paint) {
        val width = n.double("StrokeThickness") ?: 1.0
        val dashes = XpsGeometry.numbers(n["StrokeDashArray"]).filter { it >= 0 }.take(50)
        val cap = if (dashes.isEmpty()) n["StrokeStartLineCap"] ?: n["StrokeEndLineCap"] else n["StrokeDashCap"]
        out.append(" stroke=\"").append(paint.color).append('"').append(XpsColors.opacity("stroke-opacity", paint.opacity)).append(" stroke-width=\"").append(number(width)).append('"')
        when (cap) {
            "Round" -> out.append(" stroke-linecap=\"round\"")
            "Square" -> out.append(" stroke-linecap=\"square\"")
        }
        when (n["StrokeLineJoin"]) {
            "Round" -> out.append(" stroke-linejoin=\"round\"")
            "Bevel" -> out.append(" stroke-linejoin=\"bevel\"")
            else -> out.append(" stroke-miterlimit=\"").append(number(maxOf(1.0, n.double("StrokeMiterLimit") ?: 10.0))).append('"')
        }
        // i tratti si contano in spessori della linea
        if (dashes.isNotEmpty()) out.append(" stroke-dasharray=\"").append(dashes.joinToString(" ") { number(it * width) }).append("\" stroke-dashoffset=\"").append(number((n.double("StrokeDashOffset") ?: 0.0) * width)).append('"')
    }

    private fun glyphs(n: XmlNode) {
        val paint = property(n, "Fill")?.let(brushes::paint) ?: return
        val font = n["FontUri"]?.let { parts.resolve(name, it) }
        out.append("<g fill=\"").append(paint.color).append('"').append(XpsColors.opacity("fill-opacity", paint.opacity)).append('>')
        glyphs.draw(n, font, paint, out)
        out.append("</g>")
    }

    // ---------------------------------------------------------------- pezzi comuni, usati anche dai pennelli

    fun define(content: (String) -> String): String {
        val id = "x$index-${ids++}"
        defs.append(content(id))
        return id
    }

    private fun clip(s: Shape) = define { "<clipPath id=\"$it\"><path d=\"${s.path}\"${s.transform?.let { t -> " transform=\"$t\"" }.orEmpty()}${if (s.nonZero) "" else " clip-rule=\"evenodd\""}/></clipPath>" }

    /** Il disegno contenuto in un pennello, che non va nella pagina ma nella sua trama. */
    fun inside(visual: XmlNode): String {
        if (nested >= MAX_NESTED) return ""
        nested++
        val from = out.length
        children(XmlNode("Visual", emptyArray()).also { it.children = listOf(visual) }, 0)
        nested--
        return out.substring(from).also { out.setLength(from) }
    }

    private var nested = 0

    fun imageName(source: String) = parts.resolve(name, source)

    fun matrix(n: XmlNode): String? = (n["RenderTransform"] ?: n["Transform"])?.let { key(it)?.get("Matrix") ?: it }.let(XpsGeometry::matrix)
        ?: (n.child("${n.name}.RenderTransform") ?: n.child("${n.name}.Transform"))?.child("MatrixTransform")?.get("Matrix")?.let(XpsGeometry::matrix)

    private fun geometry(n: XmlNode, property: String): Shape? {
        val value = n[property] ?: return n.child("${n.name}.$property")?.child("PathGeometry")?.let(XpsGeometry::of)
        return if (value.trimStart().startsWith("{")) key(value)?.let(XpsGeometry::of) else XpsGeometry.abbreviated(value)
    }

    /** Il pennello di una proprietà, scritto come colore, richiamato per nome o disteso in un elemento. */
    private fun property(n: XmlNode, property: String): XmlNode? {
        val value = n[property] ?: return n.child("${n.name}.$property")?.children?.firstOrNull()
        return if (value.trimStart().startsWith("{")) key(value) else XmlNode("SolidColorBrush", arrayOf("Color", value))
    }

    // «{StaticResource nome}»
    private fun key(value: String): XmlNode? {
        val name = value.trim().takeIf { it.startsWith("{StaticResource") }?.removePrefix("{StaticResource")?.removeSuffix("}")?.trim() ?: return null
        return resources.asReversed().firstNotNullOfOrNull { it[name] }
    }

    private fun withResources(n: XmlNode, from: String, content: () -> Unit) {
        val dictionary = n.child("${n.name}.Resources")?.child("ResourceDictionary") ?: return content()
        val whole = dictionary["Source"]?.let { parts.xml(parts.resolve(from, it)) } ?: dictionary
        resources += whole.children.mapNotNull { e -> e["Key"]?.let { it to e } }.toMap()
        content()
        resources.removeAt(resources.size - 1)
    }

    private companion object {
        const val MAX_DEPTH = 100
        const val MAX_NESTED = 4
        const val MAX_LENGTH = 24_000_000
    }
}
