package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.DocumentSection
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.PageNumber
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.Shape
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.Table
import net.maxeo.casadoc.view.word.model.TextDocument
import net.maxeo.casadoc.view.word.model.TextRun
import java.io.Closeable
import kotlin.math.max

/**
 * Un documento di testo, di qualunque formato fosse il file, come pagina (word.css e word.js). I titoli hanno un `id`, t1, t2… nell'ordine.
 *
 * [resources] dà le immagini e i caratteri che il documento richiama; [file] si chiude con la pagina.
 */
class WordPage(
    private val document: TextDocument,
    warnings: List<String> = emptyList(),
    private val resources: (String) -> PageResource? = { null },
    private val file: Closeable? = null,
    /** Scrive in `data-p` quale paragrafo del file è ognuno, per chi li corregge. */
    private val marked: Boolean = false,
) : PageSource() {
    override val info = PageInfo(Layout.PAPER, "word", width = document.width, warnings = warnings, script = true)

    override fun html(part: Int): String = Writer().document()

    override fun resource(name: String): PageResource? = resources(name)

    override fun close() {
        file?.close()
    }

    private inner class Writer {
        private val out = StringBuilder()
        private var number = ""
        private var headings = 0

        // intestazioni e piè di pagina si ripetono: gli id no
        private var ids = true

        fun document(): String {
            if (document.fonts.isNotEmpty()) fonts()
            out.append("<div class=\"sky-docx-doc\" data-default-tab=\"").append(Css.number(document.defaultTab)).append("\">")
            document.pages.forEachIndexed { i, page -> page(page, if (i == document.pages.size - 1) document.endnotes else emptyList()) }
            return out.append("</div>").toString()
        }

        private fun fonts() {
            out.append("<style>")
            for (f in document.fonts) out.append("@font-face{font-family:'").append(Css.fontName(f.name)).append("';font-weight:").append(if (f.bold) 700 else 400)
                .append(";font-style:").append(if (f.italic) "italic" else "normal").append(";src:url('").append(f.address.filter { it !in "'\\<>\n" }).append("');}")
            out.append("</style>")
        }

        private fun open(tag: String, type: String, css: String = "", more: String = "") {
            out.append('<').append(tag)
            if (type.isNotEmpty()) out.append(" class=\"").append(type).append('"')
            if (css.isNotEmpty()) out.append(" style=\"").append(Html.attribute(css)).append('"')
            out.append(more).append('>')
        }

        private fun close(tag: String) {
            out.append("</").append(tag).append('>')
        }

        private fun page(p: DocumentPage, endnotes: List<Note>) {
            number = p.number
            open("div", "sky-docx-page", "width:${Css.px(p.width)};min-height:${Css.px(p.height)};padding:${Css.px(p.headerDistance)} ${Css.px(p.marginRight)} ${Css.px(p.footerDistance)} ${Css.px(p.marginLeft)};--head:${Css.px(p.headerDistance)};--foot:${Css.px(p.footerDistance)};" + p.background?.let { "background-color:$it;" }.orEmpty())
            edge("sky-docx-header", p.marginTop - p.headerDistance, p.header)
            open("div", "sky-docx-body")
            p.sections.forEach(::section)
            notes(tr(R.string.office_endnotes), endnotes)
            close("div")
            notes(tr(R.string.office_footnotes), p.footnotes)
            edge("sky-docx-footer", p.marginBottom - p.footerDistance, p.footer)
            close("div")
        }

        private fun edge(type: String, height: Double, blocks: List<Block>) {
            ids = false
            // l'altezza sta dentro: in stampa quello di fuori è la testata di una tabella, che le altezze minime non le guarda
            open("div", type)
            open("div", "", "min-height:${Css.px(max(0.0, height))}")
            blocks.forEach(::block)
            close("div")
            close("div")
            ids = true
        }

        private fun section(s: DocumentSection) {
            open("div", "sky-docx-section", if (s.columns <= 1) "" else "column-count:${s.columns};column-gap:${Css.px(s.columnGap)};" + if (s.columnLine) "column-rule:1px solid #000;" else "")
            s.blocks.forEach(::block)
            close("div")
        }

        private fun notes(label: String, notes: List<Note>) {
            if (notes.isEmpty()) return
            open("div", "sky-docx-notes", more = " role=\"note\" aria-label=\"$label\"")
            for (n in notes) n.blocks.forEach(::block)
            close("div")
        }

        private fun block(b: Block) = when (b) {
            is Paragraph -> paragraph(b)
            is Table -> table(b)
        }

        private fun paragraph(p: Paragraph) {
            val more = buildString {
                if (marked) append(" data-p=\"").append(p.source).append('"')
                if (p.level > 0) {
                    if (ids) append(" id=\"t").append(++headings).append('"')
                    append(" role=\"heading\" aria-level=\"").append(p.level).append('"')
                }
                if (p.tabs.isNotEmpty()) append(" data-tabs=\"").append(p.tabs.joinToString(";") { "${Css.number(it.position)}:${it.align}:${it.leader}" }).append('"')
            }
            open("div", if (p.pageBreak) "sky-docx-p sky-docx-pb" else "sky-docx-p", p.css, more)
            if (ids) for (name in p.bookmarks) out.append("<span id=\"").append(Html.attribute(target(name))).append("\"></span>")
            p.marker?.let {
                open("span", "sky-docx-marker", "min-width:${Css.px(it.width)};${it.css}")
                out.append(Html.text(it.text))
                close("span")
            }
            p.inlines.forEach { inline(it, false) }
            // una riga vuota è alta quanto le altre
            if (p.marker == null && p.inlines.all { it.floating }) out.append("<br>")
            close("div")
        }

        private fun inline(i: Inline, grouped: Boolean) {
            when (i) {
                is TextRun -> text(i)
                is TabStop -> out.append("<span class=\"sky-docx-tab\"></span>")
                is PageNumber -> text(TextRun(number, i.css))
                is Break -> out.append(when (i.kind) {
                    Break.Kind.LINE -> "<br>"
                    Break.Kind.COLUMN -> "<span class=\"sky-docx-colbreak\"></span>"
                    Break.Kind.PAGE -> "<span class=\"sky-docx-pagebreak\"></span>"
                })
                is Image -> image(i)
                is Shape -> {
                    open("div", if (grouped) "sky-docx-shape" else if (i.floating) "sky-docx-shape sky-docx-box sky-docx-float" else "sky-docx-shape sky-docx-box", i.css)
                    i.blocks.forEach(::block)
                    i.shapes.forEach { inline(it, true) }
                    close("div")
                }
            }
        }

        private fun text(t: TextRun) {
            val inside = t.link?.takeIf { it.startsWith("#") }?.let { "#" + Html.attribute(target(it.drop(1))) }
            val link = inside ?: t.link?.let(Html::link)
            if (link == null) open("span", "sky-docx-t", t.css)
            else open("a", if (inside != null) "sky-docx-t sky-docx-jump" else "sky-docx-t", t.css, " href=\"$link\"" + if (inside == null) " target=\"_blank\" rel=\"noopener noreferrer\"" else "")
            out.append(Html.text(t.text))
            close(if (link == null) "span" else "a")
        }

        private fun image(i: Image) {
            if (i.address == null) {
                open("span", if (i.floating) "sky-docx-placeholder sky-docx-float" else "sky-docx-placeholder", "width:${Css.px(i.width)};height:${Css.px(i.height)};${i.css}")
                out.append(Html.text(i.reason))
                close("span")
                return
            }
            // le proporzioni tengono il posto finché l'immagine non è arrivata
            val ratio = if (i.width >= 1 && i.height >= 1) "aspect-ratio:auto ${Css.number(i.width)}/${Css.number(i.height)};" else ""
            // quella fuori dal testo può essere più larga della colonna
            open("img", if (i.floating) "sky-docx-float" else "", "width:${Css.px(i.width)};${if (i.floating) "" else "max-width:100%;"}height:auto;$ratio${i.css}", " src=\"${Html.attribute(i.address)}\" alt=\"${Html.attribute(i.alt)}\"")
        }

        private fun table(t: Table) {
            open("table", "sky-docx-table", t.css)
            out.append("<colgroup>")
            for (width in t.columns) out.append("<col style=\"width:").append(Css.px(width)).append("\">")
            out.append("</colgroup><tbody>")
            for (row in t.rows) {
                open("tr", "", row.height?.let { "height:${Css.px(it)}" }.orEmpty())
                for (cell in row.cells) {
                    open("td", "", cell.css, " colspan=\"${cell.columns}\" rowspan=\"${cell.rows}\"")
                    cell.blocks.forEach(::block)
                    close("td")
                }
                close("tr")
            }
            out.append("</tbody></table>")
        }

        // Word non distingue maiuscole e minuscole nei nomi dei segnalibri
        private fun target(name: String) = "s-" + name.lowercase()
    }
}
