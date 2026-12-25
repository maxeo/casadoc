package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Html.number
import net.maxeo.casadoc.view.ooxml.XmlNode

/** I pennelli di XPS: tinta unita, sfumature, immagini e disegni ripetuti. */
internal class XpsBrushes(private val page: XpsPage, private val images: XpsImages) {
    private class Box(val x: Double, val y: Double, val width: Double, val height: Double)

    /** Il valore per `fill` e `stroke`; null se il pennello non si può usare. */
    fun paint(brush: XmlNode): Paint? {
        val opacity = brush.double("Opacity") ?: 1.0
        return when (brush.name) {
            "SolidColorBrush" -> XpsColors.parse(brush["Color"])?.let { Paint(it.color, it.opacity * opacity) }
            "LinearGradientBrush", "RadialGradientBrush" -> gradient(brush)?.let { Paint("url(#$it)", opacity) }
            "ImageBrush", "VisualBrush" -> pattern(brush)?.let { Paint("url(#$it)", opacity) }
            else -> null
        }
    }

    /** Una maschera d'opacità: della tinta conta solo la trasparenza. */
    fun mask(brush: XmlNode): String? = paint(brush)?.let { p ->
        page.define { "<mask id=\"$it\" maskUnits=\"userSpaceOnUse\" x=\"-20000\" y=\"-20000\" width=\"40000\" height=\"40000\" style=\"mask-type:alpha\"><rect x=\"-20000\" y=\"-20000\" width=\"40000\" height=\"40000\" fill=\"${p.color}\"${XpsColors.opacity("fill-opacity", p.opacity)}/></mask>" }
    }

    private fun gradient(b: XmlNode): String? {
        val stops = b.child("${b.name}.GradientStops")?.children("GradientStop").orEmpty().take(200).mapNotNull { s -> XpsColors.parse(s["Color"])?.let { (s.double("Offset") ?: 0.0) to it } }.sortedBy { it.first }
        if (stops.isEmpty()) return null
        val inside = stops.joinToString("") { (at, c) -> "<stop offset=\"${number(at)}\" stop-color=\"${c.color}\"${XpsColors.opacity("stop-opacity", c.opacity)}/>" }
        val spread = when (b["SpreadMethod"]) { "Reflect" -> " spreadMethod=\"reflect\""; "Repeat" -> " spreadMethod=\"repeat\""; else -> "" }
        val mode = if (b["ColorInterpolationMode"] == "ScRgbLinearInterpolation") " color-interpolation=\"linearRGB\"" else ""
        val transform = page.matrix(b).orEmpty()
        if (b.name == "LinearGradientBrush") {
            val from = pair(b["StartPoint"]) ?: return null
            val to = pair(b["EndPoint"]) ?: return null
            return page.define { id ->
                "<linearGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" x1=\"${number(from.first)}\" y1=\"${number(from.second)}\" x2=\"${number(to.first)}\" y2=\"${number(to.second)}\"$spread$mode${transform(transform)}>$inside</linearGradient>"
            }
        }
        val center = pair(b["Center"]) ?: return null
        val origin = pair(b["GradientOrigin"]) ?: center
        val rx = b.double("RadiusX")?.takeIf { it > 0 } ?: return null
        val ry = b.double("RadiusY")?.takeIf { it > 0 } ?: rx
        // un'ellisse è un cerchio schiacciato attorno al suo centro
        val squash = if (rx == ry) "" else " translate(0 ${number(center.second)}) scale(1 ${java.math.BigDecimal(ry / rx).round(java.math.MathContext(8)).toPlainString()}) translate(0 ${number(-center.second)})"
        val fy = center.second + (origin.second - center.second) * rx / ry
        return page.define { id ->
            "<radialGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" cx=\"${number(center.first)}\" cy=\"${number(center.second)}\" fx=\"${number(origin.first)}\" fy=\"${number(fy)}\" r=\"${number(rx)}\"$spread$mode${transform((transform + squash).trim())}>$inside</radialGradient>"
        }
    }

    private fun transform(t: String) = if (t.isEmpty()) "" else " gradientTransform=\"$t\""

    /** Un'immagine che riempie una forma senza ripetersi, il caso di quasi tutte le foto: disegnata così resta nitida. */
    fun picture(brush: XmlNode): String? {
        if (brush.name != "ImageBrush" || brush["TileMode"].let { it != null && it != "None" }) return null
        val tile = tile(brush) ?: return null
        val attributes = page.matrix(brush)?.let { " transform=\"$it\"" }.orEmpty() + XpsColors.opacity("opacity", brush.double("Opacity") ?: 1.0)
        return "<g$attributes>$tile</g>"
    }

    private fun pattern(b: XmlNode): String? {
        val port = box(b["Viewport"]) ?: return null
        val tile = tile(b) ?: return null
        val mode = b["TileMode"].orEmpty()
        val flipX = mode == "FlipX" || mode == "FlipXY"
        val flipY = mode == "FlipY" || mode == "FlipXY"
        val copies = StringBuilder(tile)
        if (flipX) copies.append("<g transform=\"matrix(-1 0 0 1 ${number(2 * (port.x + port.width))} 0)\">$tile</g>")
        if (flipY) copies.append("<g transform=\"matrix(1 0 0 -1 0 ${number(2 * (port.y + port.height))})\">$tile</g>")
        if (flipX && flipY) copies.append("<g transform=\"matrix(-1 0 0 -1 ${number(2 * (port.x + port.width))} ${number(2 * (port.y + port.height))})\">$tile</g>")
        // senza ripetizione il riquadro resta uno: il passo è più grande di qualunque pagina
        val step = if (mode.isEmpty() || mode == "None") 40_000.0 else 0.0
        val width = maxOf(step, if (flipX) port.width * 2 else port.width)
        val height = maxOf(step, if (flipY) port.height * 2 else port.height)
        val matrix = page.matrix(b)?.let { " patternTransform=\"$it\"" }.orEmpty()
        return page.define { id ->
            "<pattern id=\"$id\" patternUnits=\"userSpaceOnUse\" x=\"${number(port.x)}\" y=\"${number(port.y)}\" width=\"${number(width)}\" height=\"${number(height)}\"$matrix><g transform=\"translate(${number(-port.x)} ${number(-port.y)})\">$copies</g></pattern>"
        }
    }

    // il pezzo Viewbox del contenuto, portato nel riquadro Viewport
    private fun tile(b: XmlNode): String? {
        val port = box(b["Viewport"]) ?: return null
        val view = box(b["Viewbox"]) ?: return null
        val content = if (b.name == "ImageBrush") image(b, view) else (b.child("VisualBrush.Visual")?.children?.firstOrNull())?.let(page::inside)
        if (content.isNullOrEmpty()) return null
        return "<svg x=\"${number(port.x)}\" y=\"${number(port.y)}\" width=\"${number(port.width)}\" height=\"${number(port.height)}\" viewBox=\"${number(view.x)} ${number(view.y)} ${number(view.width)} ${number(view.height)}\" preserveAspectRatio=\"none\">$content</svg>"
    }

    private fun image(b: XmlNode, view: Box): String? {
        // «{ColorConvertedBitmap immagine profilo}»
        val source = b["ImageSource"]?.trim()?.let { if (it.startsWith("{")) it.trim('{', '}').split(' ').getOrNull(1) else it } ?: return null
        val name = page.imageName(source)
        val address = images.address(name) ?: return null
        val size = images.size(name)
        val (width, height) = if (size != null) size.width to size.height else view.x + view.width to view.y + view.height
        return "<image href=\"$address\" width=\"${number(width)}\" height=\"${number(height)}\" preserveAspectRatio=\"none\"/>"
    }

    private fun box(s: String?): Box? = XpsGeometry.numbers(s).takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }?.let { Box(it[0], it[1], it[2], it[3]) }

    private fun pair(s: String?): Pair<Double, Double>? = XpsGeometry.numbers(s).takeIf { it.size == 2 }?.let { it[0] to it[1] }
}
