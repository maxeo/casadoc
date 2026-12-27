package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.powerpoint.model.ChartElement
import net.maxeo.casadoc.view.powerpoint.model.Dash
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Media
import net.maxeo.casadoc.view.powerpoint.model.MissingElement
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.Presentation
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import net.maxeo.casadoc.view.powerpoint.model.Slide
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import net.maxeo.casadoc.view.powerpoint.model.Stroke
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import net.maxeo.casadoc.view.powerpoint.model.TextBody
import net.maxeo.casadoc.view.powerpoint.model.TextRun
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** La pagina di una presentazione di qualunque formato: una parte per slide, letta quando la si chiede. */
class SlidePage(private val presentation: Presentation) : PageSource() {
    override val info = PageInfo(Layout.SLIDES, "powerpoint", presentation.titles, presentation.width, presentation.height, presentation.warnings, script = true)

    override fun html(part: Int): String {
        val slide = try {
            presentation.slide(part)
        } catch (e: Exception) {
            broken()
        } catch (e: StackOverflowError) {
            broken()
        }
        return SlideWriter(part).write(slide, presentation.width, presentation.height)
    }

    // una slide rovinata non deve togliere le altre
    private fun broken() = Slide("#ffffff", emptyList(), warnings = listOf(tr(R.string.office_slide_damaged)))

    override fun resource(name: String) = presentation.resource(name)

    override fun close() = presentation.close()
}

private class SlideWriter(private val part: Int) {
    private val out = StringBuilder()
    private var markers = 0

    fun write(slide: Slide, width: Double, height: Double): String {
        out.append("<style>").append(FontFaces.css(slide.elements)).append("</style>")
        open("div", "sky-pptx-surface", "width:${css(width)}px;height:${css(height)}px;background:${slide.background};")
        slide.elements.forEach(::element)
        out.append("</div>")
        if (slide.notes.isNotEmpty()) out.append("<details class=\"notes\"><summary>${tr(R.string.office_speaker_notes)}</summary><div>").append(Html.text(slide.notes)).append("</div></details>")
        if (slide.warnings.isNotEmpty()) out.append("<p class=\"warning\">").append(Html.text(slide.warnings.joinToString("\n"))).append("</p>")
        return out.toString()
    }

    private fun open(tag: String, classes: String, style: String, attributes: String = "") {
        out.append("<$tag class=\"$classes\" style=\"").append(Html.attribute(style)).append("\"$attributes>")
    }

    private fun element(e: SlideElement) {
        when (e) {
            is GroupElement -> {
                open("div", "sky-pptx-el", SlideCss.box(e.frame))
                e.children.forEach(::element)
                cover(e.link)
                out.append("</div>")
            }
            is ShapeElement -> if (e.geometry == Geometry.LINE) line(e) else shape(e)
            is PictureElement -> picture(e)
            is TableElement -> table(e)
            is ChartElement -> {
                open("div", "sky-pptx-el sky-pptx-chart", SlideCss.box(e.frame))
                out.append(e.svg).append("</div>")
            }
            is MissingElement -> {
                open("div", "sky-pptx-el sky-pptx-missing", SlideCss.box(e.frame))
                out.append(Html.text(e.label)).append("</div>")
            }
        }
    }

    private fun line(e: ShapeElement) {
        val f = e.frame
        // un tratto dritto ha un lato nullo, e un svg largo zero non si disegna
        val width = maxOf(f.width, 1.0)
        val height = maxOf(f.height, 1.0)
        val (x1, x2) = if (f.flipH) f.width to 0.0 else 0.0 to f.width
        val (y1, y2) = if (f.flipV) f.height to 0.0 else 0.0 to f.height
        val stroke = e.line ?: Stroke(1.0, "#000000")
        open("svg", "sky-pptx-el sky-pptx-line", SlideCss.box(f, width, height), " viewBox=\"0 0 ${css(width)} ${css(height)}\" overflow=\"visible\"")
        val arrows = arrows(e, stroke)
        out.append("<line x1=\"${css(x1)}\" y1=\"${css(y1)}\" x2=\"${css(x2)}\" y2=\"${css(y2)}\" stroke=\"${stroke.color}\" stroke-width=\"${css(stroke.width)}\"${dashes(stroke)}$arrows></line></svg>")
    }

    /** Scrive la punta di freccia, se serve, e dà gli attributi che la mettono sul tratto. */
    private fun arrows(e: ShapeElement, stroke: Stroke): String {
        if (!e.headArrow && !e.tailArrow) return ""
        val id = "sky-pptx-m$part-${markers++}"
        out.append("<defs><marker id=\"$id\" markerWidth=\"6\" markerHeight=\"6\" refX=\"5\" refY=\"3\" orient=\"auto-start-reverse\" markerUnits=\"strokeWidth\"><path d=\"M0,0 L6,3 L0,6 z\" fill=\"${stroke.color}\"></path></marker></defs>")
        return (if (e.headArrow) " marker-start=\"url(#$id)\"" else "") + if (e.tailArrow) " marker-end=\"url(#$id)\"" else ""
    }

    private fun dashes(stroke: Stroke?) = when (stroke?.dash) {
        Dash.DASHED -> " stroke-dasharray=\"6 4\""
        Dash.DOTTED -> " stroke-dasharray=\"1.5 3\""
        else -> ""
    }

    private fun shape(e: ShapeElement) {
        val own = if (e.geometry == Geometry.PATH) "" else SlideCss.background(e.fill) + when (e.geometry) {
            Geometry.ELLIPSE -> "border-radius:50%;"
            Geometry.ROUND_RECT -> "border-radius:${css(e.cornerRadius)}px;"
            else -> ""
        } + SlideCss.border(e.line)
        open("div", "sky-pptx-el sky-pptx-shape", SlideCss.box(e.frame) + own)
        if (e.geometry == Geometry.PATH) e.paths.forEach { path(e, it) }
        e.text?.takeIf { it.hasText }?.let {
            open("div", "sky-pptx-text", SlideCss.textBox(it))
            text(it)
            out.append("</div>")
        }
        cover(e.link)
        out.append("</div>")
    }

    private fun path(e: ShapeElement, p: ShapePath) {
        val stroke = e.line?.takeIf { p.stroked }
        val flip = SlideCss.flip(e.frame).let { if (it.isEmpty()) "" else " style=\"$it\"" }
        out.append("<svg class=\"sky-pptx-geometry\"$flip viewBox=\"0 0 ${css(p.width)} ${css(p.height)}\" preserveAspectRatio=\"none\" overflow=\"visible\">")
        val arrows = if (stroke != null && !p.filled) arrows(e, stroke) else ""
        val fill = if (p.filled) gradient(e.fill, p, e.frame.width, e.frame.height) ?: SlideCss.svgFill(e.fill) else "none"
        out.append("<path d=\"${p.data}\" fill=\"$fill\" stroke=\"${stroke?.color ?: "none"}\" stroke-width=\"${css(e.line?.width ?: 1.0)}\" stroke-linejoin=\"round\" vector-effect=\"non-scaling-stroke\"${dashes(e.line)}$arrows></path></svg>")
    }

    /** Scrive per un tracciato la sfumatura [fill], che in CSS riempie solo rettangoli, e dà come richiamarla; null se non è una sfumatura dritta. */
    private fun gradient(fill: String?, p: ShapePath, width: Double, height: Double): String? {
        val angle = Math.toRadians(fill?.let(LINEAR::find)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null)
        val stops = STOP.findAll(fill).toList()
        if (stops.size < 2 || width <= 0 || height <= 0) return null
        // come nel CSS: gli estremi stanno dove la perpendicolare tocca gli angoli. Si misura sulla forma vera, perché il tracciato può avere altre proporzioni
        val (dx, dy) = sin(angle) to -cos(angle)
        val half = (abs(width * dx) + abs(height * dy)) / 2
        val id = "sky-pptx-g$part-${markers++}"
        out.append("<defs><linearGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" gradientTransform=\"scale(${p.width / width} ${p.height / height})\" " +
            "x1=\"${css(width / 2 - dx * half)}\" y1=\"${css(height / 2 - dy * half)}\" x2=\"${css(width / 2 + dx * half)}\" y2=\"${css(height / 2 + dy * half)}\">")
        for (s in stops) out.append("<stop offset=\"${s.groupValues[2]}%\" stop-color=\"${s.groupValues[1]}\"></stop>")
        out.append("</linearGradient></defs>")
        return "url(#$id)"
    }

    private fun picture(e: PictureElement) {
        open("div", "sky-pptx-el sky-pptx-picture", SlideCss.box(e.frame) + SlideCss.border(e.line))
        if (e.source == null) {
            out.append("<div class=\"sky-pptx-missing\">").append(Html.text(e.label)).append("</div>")
        } else {
            // l'immagine è più grande del suo riquadro, che ne lascia vedere solo la parte non tagliata
            val width = maxOf(0.01, 1 - (e.crop?.left ?: 0.0) - (e.crop?.right ?: 0.0))
            val height = maxOf(0.01, 1 - (e.crop?.top ?: 0.0) - (e.crop?.bottom ?: 0.0))
            val style = "left:${css(-(e.crop?.left ?: 0.0) / width * 100)}%;top:${css(-(e.crop?.top ?: 0.0) / height * 100)}%;width:${css(100 / width)}%;height:${css(100 / height)}%;" + SlideCss.flip(e.frame)
            out.append("<img src=\"${e.source}\" alt=\"${Html.attribute(e.label)}\" draggable=\"false\" style=\"$style\">")
        }
        when (e.media) {
            Media.VIDEO -> out.append("<span class=\"media\">▶ ${tr(R.string.office_video)}</span>")
            Media.AUDIO -> out.append("<span class=\"media\">♪ ${tr(R.string.common_audio)}</span>")
            null -> {}
        }
        cover(e.link)
        out.append("</div>")
    }

    private fun table(e: TableElement) {
        open("table", "sky-pptx-el sky-pptx-table", "left:${css(e.frame.x)}px;top:${css(e.frame.y)}px;width:${css(e.columns.sum())}px;" + SlideCss.rotation(e.frame))
        out.append("<colgroup>")
        for (w in e.columns) out.append("<col style=\"width:${css(w)}px\">")
        out.append("</colgroup><tbody>")
        for (row in e.rows) {
            out.append("<tr style=\"height:${css(row.height)}px\">")
            for (c in row.cells) {
                out.append("<td colspan=\"${c.columnSpan}\" rowspan=\"${c.rowSpan}\" style=\"").append(Html.attribute(SlideCss.cell(c))).append("\">")
                text(c.text)
                out.append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</tbody></table>")
    }

    private fun text(body: TextBody) {
        for (p in body.paragraphs) {
            open("div", "sky-pptx-p", SlideCss.paragraph(p, body.wrap))
            if (p.bullet != null) {
                open("span", "sky-pptx-bullet", SlideCss.bullet(p))
                out.append(Html.text(p.bullet)).append("</span>")
            }
            if (p.runs.isEmpty()) out.append("<br>")
            p.runs.forEach(::run)
            out.append("</div>")
        }
    }

    private fun run(r: TextRun) {
        if (r.lineBreak) {
            out.append("<br>")
            return
        }
        val target = r.link?.let(::target)
        val tag = if (target == null) "span" else "a"
        out.append("<$tag${target.orEmpty()} style=\"").append(Html.attribute(SlideCss.run(r))).append("\">").append(Html.text(r.text)).append("</$tag>")
    }

    /** Un collegamento che copre tutto l'elemento; quelli scritti nel testo restano sopra (powerpoint.css). */
    private fun cover(link: Link?) {
        link?.let(::target)?.let { out.append("<a class=\"cover\"$it></a>") }
    }

    // i salti fra slide li fa powerpoint.js
    private fun target(link: Link): String? = when (link) {
        is Link.Web -> Html.link(link.address)?.let { " href=\"$it\"" }
        is Link.ToSlide -> " data-slide=\"${link.index}\""
    }

    private companion object {
        val LINEAR = Regex("^linear-gradient\\((-?[0-9.]+)deg")
        val STOP = Regex("(#[0-9a-fA-F]{6}|rgba\\([0-9.,]+\\)) (-?[0-9.]+)%")
    }
}
