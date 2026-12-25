package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Shape
import kotlin.math.max

/** I disegni di Word (`drawing`): immagini, grafici, caselle di testo, forme e gruppi. Degli SmartArt si dice solo che ci sono. */
internal class DrawingReader(private val context: WordContext) {
    fun read(drawing: XmlNode): Inline? {
        val anchor = drawing.child("anchor")
        val frame = drawing.child("inline") ?: anchor ?: return null
        val extent = frame.child("extent")
        val properties = frame.child("docPr")
        val alt = properties?.get("descr") ?: properties?.get("name") ?: ""
        val data = frame.path("graphic", "graphicData")
        val uri = data?.get("uri").orEmpty()
        val content = data?.children?.firstOrNull { it.name in SHAPES && it.name != "pic" }
        val angle = content?.path("spPr", "xfrm")?.double("rot") ?: 0.0
        val spot = Spot(extent.emu("cx") ?: DEFAULT_SIZE, extent.emu("cy") ?: DEFAULT_SIZE, anchor?.let(::placement), angle = angle / ANGLE)
        return when {
            uri.endsWith("/chart") || "chartex" in uri -> chart(data, spot, alt) ?: placeholder(tr(R.string.office_chart_not_shown), spot, alt)
            uri.endsWith("/diagram") -> placeholder(tr(R.string.office_smartart_diagram_not_shown), spot, alt)
            content != null -> shape(content, spot, 0)
            else -> image(data, spot, alt) ?: null.also { context.warn(tr(R.string.office_shapes_not_shown)) }
        }
    }

    private fun placeholder(reason: String, spot: Spot, alt: String): Inline {
        context.warn("$reason.")
        return Image(null, spot.width, spot.height, alt, spot.image(context.area), reason, spot.floats(context.area))
    }

    private fun chart(data: XmlNode?, spot: Spot, alt: String): Inline? {
        val address = context.chart(data?.child("chart")?.get("r:id"), spot.width, spot.height) ?: return null
        return Image(address, spot.width, spot.height, alt, spot.image(context.area), floating = spot.floats(context.area))
    }

    private fun image(node: XmlNode?, spot: Spot, alt: String): Image? {
        val blip = node?.descendants()?.firstOrNull { it.name == "blip" } ?: return null
        // si preferisce l'SVG, se c'è: il PNG di ripiego può non avere il testo
        val svg = blip.descendants().firstOrNull { it.name == "svgBlip" }?.get("r:embed")
        val address = context.image(svg) ?: context.image(blip["r:embed"])
        val crop = node.descendants().firstOrNull { it.name == "srcRect" }?.let(::crop).orEmpty()
        return Image(address, spot.width, spot.height, alt, spot.image(context.area) + crop, floating = spot.floats(context.area))
    }

    // il pezzo tagliato via con «Ritaglia», in millesimi di punto percentuale per lato
    private fun crop(node: XmlNode): String {
        val sides = listOf("t", "r", "b", "l").map { max(0.0, (node.double(it) ?: 0.0) / 1000) }
        if (sides.all { it == 0.0 } || sides[0] + sides[2] >= 100 || sides[1] + sides[3] >= 100) return ""
        return sides.joinToString(" ", "object-view-box:inset(", ");") { Css.number(it) + "%" }
    }

    private fun placement(anchor: XmlNode): Placement {
        fun axis(name: String): Axis {
            val p = anchor.child(name)
            return Axis(p?.get("relativeFrom").orEmpty(), p?.child("align")?.text?.trim(), p?.child("posOffset")?.text?.trim()?.toDoubleOrNull()?.let { it / EMU_PER_PIXEL })
        }
        val wrap = when {
            anchor.children.any { it.name == "wrapSquare" || it.name == "wrapTight" || it.name == "wrapThrough" } -> Wrap.SIDE
            anchor.child("wrapTopAndBottom") != null -> Wrap.LINES
            else -> Wrap.NONE
        }
        val margins = Margins(anchor.emu("distT") ?: 0.0, anchor.emu("distR") ?: 0.0, anchor.emu("distB") ?: 0.0, anchor.emu("distL") ?: 0.0)
        return Placement(wrap, axis("positionH"), axis("positionV"), margins, anchor.bool("behindDoc") == true)
    }

    private fun shape(node: XmlNode, spot: Spot, depth: Int): Inline? = when (node.name) {
        "wsp" -> box(node, spot)
        "pic" -> image(node, spot, node.path("nvPicPr", "cNvPr")?.get("descr").orEmpty())
        else -> group(node, spot, depth)
    }

    private fun group(node: XmlNode, spot: Spot, depth: Int): Inline? {
        if (depth > MAX_GROUPS) return null
        val frame = node.path("grpSpPr", "xfrm")
        val origin = frame?.child("chOff")
        val size = frame?.child("chExt")
        fun scale(length: Double, inside: Double?) = if (inside == null || inside <= 0) 1 / EMU_PER_PIXEL else length / inside
        val scaleX = scale(spot.width, size?.double("cx"))
        val scaleY = scale(spot.height, size?.double("cy"))
        val shapes = node.children.filter { it.name in SHAPES }.mapNotNull { child ->
            val place = (child.child("spPr") ?: child.child("grpSpPr"))?.child("xfrm") ?: return@mapNotNull null
            val left = ((place.child("off")?.double("x") ?: 0.0) - (origin?.double("x") ?: 0.0)) * scaleX
            val top = ((place.child("off")?.double("y") ?: 0.0) - (origin?.double("y") ?: 0.0)) * scaleY
            val width = (place.child("ext")?.double("cx") ?: 0.0) * scaleX
            val height = (place.child("ext")?.double("cy") ?: 0.0) * scaleY
            shape(child, Spot(width, height, inGroup = left to top, angle = (place.double("rot") ?: 0.0) / ANGLE), depth + 1)
        }
        return if (shapes.isEmpty()) null else Shape(spot.shape(context.area), shapes = shapes, floating = spot.floating)
    }

    private fun box(node: XmlNode, spot: Spot): Inline? {
        val properties = node.child("spPr")
        val style = node.child("style")
        val text = node.path("txbx", "txbxContent")
        if (text == null && properties?.child("blipFill") != null) return image(properties, spot, "")
        val kind = when (properties?.child("prstGeom")?.get("prst")) {
            "rect" -> ShapeLook.Kind.RECTANGLE
            "roundRect" -> ShapeLook.Kind.ROUNDED
            "ellipse" -> ShapeLook.Kind.OVAL
            "line", "straightConnector1" -> ShapeLook.Kind.LINE
            else -> ShapeLook.Kind.OTHER
        }
        val body = node.child("bodyPr")
        val margins = Margins(body.emu("tIns") ?: 4.8, body.emu("rIns") ?: 9.6, body.emu("bIns") ?: 4.8, body.emu("lIns") ?: 9.6)
        val direction = when (body?.get("vert")) {
            "vert", "eaVert" -> "writing-mode:vertical-rl;"
            "vert270" -> "writing-mode:vertical-rl;transform:rotate(180deg);"
            else -> ""
        }
        val color = style?.child("fontRef")?.let(context.colors::resolve)?.let { "color:$it;" }.orEmpty()
        return ShapeLook(fill(properties, style), line(properties, style), kind).shape(context, spot, text, ShapeLook.text(margins, body?.get("anchor")) + direction + color)
    }

    private fun fill(properties: XmlNode?, style: XmlNode?): String? {
        for (p in properties?.children.orEmpty()) when (p.name) {
            "noFill" -> return null
            "solidFill" -> return context.colors.resolve(p)
            "gradFill" -> return p.path("gsLst", "gs")?.let(context.colors::resolve)
        }
        return style?.child("fillRef")?.takeIf { it["idx"] != "0" }?.let(context.colors::resolve)
    }

    private fun line(properties: XmlNode?, style: XmlNode?): String? {
        val ln = properties?.child("ln")
        if (ln?.child("noFill") != null) return null
        val color = ln?.child("solidFill")?.let(context.colors::resolve) ?: style?.child("lnRef")?.takeIf { it["idx"] != "0" }?.let(context.colors::resolve) ?: return null
        val dash = ln?.value("prstDash")
        return Css.border(ln.emu("w") ?: 1.0, if (dash == null || dash == "solid") "solid" else if (dash.endsWith("ot")) "dotted" else "dashed", color)
    }

    private companion object {
        const val DEFAULT_SIZE = 96.0
        const val ANGLE = 60_000.0
        const val MAX_GROUPS = 8
        val SHAPES = setOf("wsp", "wgp", "grpSp", "wpc", "pic")
    }
}
