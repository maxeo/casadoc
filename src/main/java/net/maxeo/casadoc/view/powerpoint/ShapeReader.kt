package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.chart.Charts
import net.maxeo.casadoc.view.powerpoint.model.ChartElement
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.MissingElement
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import net.maxeo.casadoc.view.powerpoint.model.TextBody

/**
 * Dagli elementi di un disegno (`spTree`) a quelli del modello. I segnaposto della slide prendono quello che non dicono da quelli
 * di [layout] e [master].
 */
internal class ShapeReader(private val context: SlideContext, private val layout: Placeholders, private val master: Placeholders) {
    /** Dove si sta leggendo. */
    private class Place(
        /** La parte che contiene il disegno: da lì partono i collegamenti alle immagini. */
        val owner: String,
        val placement: Placement,
        /** Falso in layout e master, dove i segnaposto sono solo modelli. */
        val fillsPlaceholders: Boolean,
        val groupFill: String? = null,
        val depth: Int = 0,
    )

    fun read(tree: XmlNode?, owner: String, isSlide: Boolean): List<SlideElement> = read(tree, Place(owner, Placement.WHOLE, isSlide))

    private fun read(tree: XmlNode?, place: Place): List<SlideElement> {
        val out = ArrayList<SlideElement>()
        for (n in tree.shapes()) {
            val properties = n.children.firstOrNull { it.name.startsWith("nv") }?.child("cNvPr")
            if (properties?.bool("hidden") == true) continue
            val placeholder = Placeholder.of(n)
            if (placeholder != null && !place.fillsPlaceholders) continue
            if (n.name !in KNOWN) continue
            if (!context.roomForElement()) break
            // un segnaposto prende la posizione dal layout, che è nelle coordinate della slide
            val placement = if (placeholder == null) place.placement else Placement.WHOLE
            when (n.name) {
                "sp", "cxnSp" -> shape(n, properties, placeholder, placement, place, out)
                "pic" -> frame(n.path("spPr", "xfrm"), placeholder, placement)?.let { out += Pictures.build(n, it, context.link(properties?.child("hlinkClick"), place.owner), context, place.owner) }
                "grpSp" -> group(n, properties, place)?.let { out += it }
                "graphicFrame" -> frame(n.child("xfrm"), placeholder, placement)?.let { out += graphic(n, it, place) }
            }
        }
        return out
    }

    private fun frame(own: XmlNode?, placeholder: Placeholder?, placement: Placement): Frame? =
        placement.frame(own ?: placeholder?.let { (layout.byIndex(it) ?: layout.byType(it))?.path("spPr", "xfrm") ?: master.byType(it)?.path("spPr", "xfrm") })

    private fun group(n: XmlNode, properties: XmlNode?, place: Place): GroupElement? {
        val own = n.child("grpSpPr")
        val frame = place.placement.frame(own?.child("xfrm")) ?: return null
        if (!context.room(place.depth < SlideLimits.MAX_DEPTH)) return null
        val fill = Fills.fill(own, context, place.owner, group = place.groupFill)
        val children = read(n, Place(place.owner, place.placement.inside(own?.child("xfrm")), place.fillsPlaceholders, fill, place.depth + 1))
        return if (children.isEmpty()) null else GroupElement(frame, children, context.link(properties?.child("hlinkClick"), place.owner))
    }

    private fun shape(n: XmlNode, properties: XmlNode?, placeholder: Placeholder?, placement: Placement, place: Place, out: MutableList<SlideElement>) {
        val models = if (placeholder == null) emptyList() else listOf(layout.byIndex(placeholder) ?: layout.byType(placeholder), master.byType(placeholder))
        val all = listOf(n) + models
        val shapes = all.map { it?.child("spPr") }
        val frame = placement.frame(shapes.firstNotNullOfOrNull { it?.child("xfrm") }) ?: return
        val style = n.child("style")

        val reference = style?.child("fillRef")
        val styleColor = context.colors.first(reference)
        val fill = shapes.firstNotNullOfOrNull { Fills.fill(it, context, place.owner, styleColor, place.groupFill) } ?: styleColor.takeIf { (reference?.long("idx") ?: 0) > 0 }
        val lines = shapes.map { it?.child("ln") }
        val ends = lines.firstOrNull { it != null }
        fun arrow(end: String) = ends?.child(end)?.get("type").let { it != null && it != "none" }

        val connector = n.name == "cxnSp"
        val text = if (connector) null else text(n, placeholder, models, style, place.owner)
        val outline = outline(shapes, frame, if (connector) "line" else "rect")
        val shape = ShapeElement(
            frame, outline.geometry, outline.paths, outline.cornerRadius,
            fill?.takeIf { it != Fills.NONE },
            Fills.line(lines, style, context),
            // nel disegno di uno SmartArt il testo può avere un riquadro tutto suo, girato rispetto alla forma
            text.takeIf { n.child("txXfrm") == null },
            arrow("headEnd"), arrow("tailEnd"),
            context.link(properties?.child("hlinkClick"), place.owner),
        )
        if (shape.fill != null || shape.line != null || shape.text?.hasText == true) out += shape
        if (n.child("txXfrm") != null && text?.hasText == true) placement.frame(n.child("txXfrm"))?.let { out += ShapeElement(it.rotated(frame.rotation), text = text) }
    }

    private class Outline(val geometry: Geometry, val paths: List<ShapePath> = emptyList(), val cornerRadius: Double = 0.0)

    private fun outline(shapes: List<XmlNode?>, frame: Frame, normal: String): Outline {
        val own = shapes.first()
        own?.child("custGeom")?.let { g ->
            val paths = Geometries.custom(g, frame.width, frame.height) { context.room(false) }
            if (paths.isNotEmpty()) return Outline(Geometry.PATH, paths)
        }
        val preset = own?.child("prstGeom")
        val name = shapes.firstNotNullOfOrNull { it?.child("prstGeom")?.get("prst") } ?: normal
        fun rounded(amount: Double) = Outline(Geometry.ROUND_RECT, cornerRadius = minOf(frame.width, frame.height) * amount.coerceIn(0.0, 50_000.0) / 100_000)
        return when (name) {
            "ellipse", "flowChartConnector" -> Outline(Geometry.ELLIPSE)
            "roundRect", "flowChartAlternateProcess" -> rounded(Geometries.adjustment(preset, "adj") ?: 16_667.0)
            "flowChartTerminator" -> rounded(50_000.0)
            "blockArc" -> Outline(Geometry.PATH, Geometries.blockArc(preset, frame.width, frame.height))
            "line", "straightConnector1" -> Outline(Geometry.LINE)
            else -> {
                val connector = Geometries.connector(name, preset, frame.width, frame.height)
                if (connector != null && (frame.width < 1 || frame.height < 1)) Outline(Geometry.LINE)
                else (connector ?: Geometries.preset(name))?.let { Outline(Geometry.PATH, it) } ?: Outline(Geometry.RECT)
            }
        }
    }

    private fun text(n: XmlNode, placeholder: Placeholder?, models: List<XmlNode?>, style: XmlNode?, owner: String): TextBody? {
        val body = n.child("txBody") ?: return null
        val bodies = listOf(body) + models.map { it?.child("txBody") }
        val masterStyle = placeholder?.let {
            context.masterTextStyles?.child(when {
                it.isTitle -> "titleStyle"
                it.type == "dt" || it.type == "ftr" || it.type == "sldNum" -> "otherStyle"
                else -> "bodyStyle"
            })
        }
        val base = context.colors.first(style?.child("fontRef"))?.let { TextStyle(color = it) }
        val lists = listOf(context.defaultTextStyle, masterStyle) + bodies.asReversed().map { it?.child("lstStyle") }
        return TextReader(context, owner, bodies.map { it?.child("bodyPr") }, lists, base).read(body)
    }

    /** Tabelle, grafici, SmartArt e oggetti di altri programmi. */
    private fun graphic(n: XmlNode, frame: Frame, place: Place): SlideElement {
        val data = n.path("graphic", "graphicData")
        val content = data.shapes()
        fun content(name: String) = content.firstOrNull { it.name == name }
        content("tbl")?.let { return Tables.build(it, frame, context, place.owner) }
        // un oggetto di un altro programma porta con sé una sua immagine: si mostra quella
        content("oleObj")?.descendants()?.firstOrNull { it.name == "blip" }?.let { Pictures.source(it, context, place.owner).address }?.let { return PictureElement(frame, it) }
        content("chart")?.let { chart(it["r:id"], frame, place.owner) }?.let { return it }
        content("relIds")?.let { smartArt(it["r:dm"], frame, place) }?.let { return it }
        val kind = data?.get("uri").orEmpty()
        return MissingElement(frame, when {
            kind.contains("chart", ignoreCase = true) -> tr(R.string.office_chart_not_shown)
            kind.contains("diagram", ignoreCase = true) -> tr(R.string.office_smartart_not_shown)
            else -> tr(R.string.office_object_not_shown)
        })
    }

    private fun chart(id: String?, frame: Frame, owner: String): ChartElement? = orMissing {
        val part = context.pack.relationship(owner, id)?.takeIf { !it.external }?.target
        part?.let(context::xml)?.let { Charts.svg(it, frame.width, frame.height, context) }?.let { ChartElement(frame, it) }
    }

    /** PowerPoint salva accanto a ogni SmartArt il suo disegno già fatto (`dsp:drawing`): si mostra quello. */
    private fun smartArt(id: String?, frame: Frame, place: Place): GroupElement? = orMissing {
        val data = context.pack.relationship(place.owner, id)?.target?.let(context::xml)
        val drawing = context.pack.relationship(place.owner, data?.descendants()?.firstOrNull { it.name == "dataModelExt" }?.get("relId"))?.target
        val children = drawing?.let { read(context.xml(it)?.child("spTree"), Place(it, Placement.WHOLE, true, depth = place.depth + 1)) }
        if (children.isNullOrEmpty()) null else GroupElement(frame, children)
    }

    // un pezzo rovinato diventa un riquadro vuoto e il resto della slide si vede lo stesso
    private fun <T> orMissing(build: () -> T?): T? = try {
        build()
    } catch (e: Exception) {
        null
    }

    private companion object {
        val KNOWN = setOf("sp", "cxnSp", "pic", "grpSp", "graphicFrame")
    }
}
