package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Marker
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.PageNumber
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Symbols
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.TextRun
import kotlin.math.max

/** Un paragrafo o un titolo: stile, numero dell'elenco e contenuto. */
internal class OdtParagraphs(private val context: OdtContext, private val styles: OdfStyles, private val blocks: OdtBlocks) {
    /** Il testo da mettere all'inizio del prossimo paragrafo: il numero di una nota. */
    var opening: TextRun? = null

    fun read(node: XmlNode): Paragraph {
        val styleName = node["style-name"]
        val chain = styles.chain("paragraph", styleName)
        val format = ParagraphFormat()
        for (style in chain) style.child("paragraph-properties")?.let(format::apply)
        val run = RunFormat()
        run.apply(chain, styles)
        val outline = if (node.name == "h") (node["outline-level"]?.toIntOrNull() ?: 1).coerceIn(1, 9) else 0
        val marker = marker(node, chain, format, run, outline)
        format.tabsFromEdge()
        if (format.pageBreak) context.area.top = null
        val baseCss = run.css()
        val bookmarks = context.bookmarks.toList()
        context.bookmarks.clear()
        val content = Content(run, baseCss, bookmarks)
        opening?.let(content.inlines::add)
        opening = null
        content.read(node, run, null)
        content.trim()
        return Paragraph(
            css = format.css() + baseCss,
            level = if (outline == 0 && chain.any { it["name"] == "Title" }) 1 else outline,
            marker = marker,
            pageBreak = format.pageBreak,
            tabs = format.tabStops(marker != null),
            bookmarks = content.bookmarks,
            inlines = content.inlines,
        )
    }

    private fun marker(node: XmlNode, chain: List<XmlNode>, format: ParagraphFormat, run: RunFormat, outline: Int): Marker? {
        val item = blocks.lists.item
        val text: String
        val level: OdtLevel
        if (item != null) {
            val style = item.style ?: chain.lastOrNull { it["list-style-name"] != null }?.get("list-style-name")
            level = blocks.lists.level(style, item.depth) ?: return null
            // il rientro scritto nel paragrafo, o in uno stile più preciso di quello che ha scelto l'elenco, conta di più
            val from = max(chain.indexOfLast { it["list-style-name"] != null }, 0)
            level.place(format) { name -> chain.drop(from).any { s -> (s["list-style-name"] != null || s === chain.last()) && s.child("paragraph-properties").let { it?.get(name) ?: it?.get("margin")?.takeIf { _ -> name == "margin-left" } } != null } }
            if (!item.numbered || item.numbering == null) return null
            item.numbered = false
            text = item.numbering.next(item.depth, item.start, item.start != null)
        } else {
            level = (if (outline > 0 && node["is-list-header"] != "true") blocks.lists.heading(outline) else null) ?: return null
            level.place(format) { chain.lastOrNull()?.child("paragraph-properties")?.get(it) != null }
            text = blocks.lists.nextHeading(outline, node["start-value"]?.toIntOrNull())
        }
        if (text.isEmpty()) return null
        val own = run.copy()
        own.apply(styles.chain("text", level.styleName).drop(1), styles, fonts = false)
        level.text?.let { own.apply(it, styles, fonts = false) }
        val css = own.css().let { if (it == run.css()) "" else it }
        return if (level.tabbed) Marker(text, max(-(format.first ?: 0.0), MIN_MARKER), css) else Marker(if (level.spaced) "$text " else text, 0.0, css)
    }

    private inner class Content(private val base: RunFormat, private val baseCss: String, bookmarks: List<String>) {
        val inlines = ArrayList<Inline>()
        val bookmarks = ArrayList(bookmarks)
        private var floating = 0

        // gli spazi di seguito, e quelli all'inizio, valgono per uno solo: gli altri il documento li scrive con «s»
        private var spaced = true

        fun read(parent: XmlNode, format: RunFormat, link: String?) {
            text(parent.lead, format, link)
            for (node in parent.children) {
                if (node.name !in SKIPPED) child(node, format, link)
                text(node.tail, format, link)
            }
        }

        private fun child(node: XmlNode, format: RunFormat, link: String?) {
            when (node.name) {
                "span" -> read(node, styled(format, node["style-name"]), link)
                "a" -> read(node, if (node["style-name"] == null) format else styled(format, node["style-name"]), address(node["href"]) ?: link)
                "s" -> literal(" ".repeat((node["c"]?.toIntOrNull() ?: 1).coerceIn(1, 1000)), format, link)
                "tab" -> put(TabStop)
                "line-break" -> put(Break(Break.Kind.LINE))
                "soft-page-break" -> context.area.top = null
                "bookmark", "bookmark-start", "reference-mark", "reference-mark-start" -> node["name"]?.let(bookmarks::add)
                "bookmark-ref", "reference-ref", "note-ref", "sequence-ref" -> read(node, format, node["ref-name"]?.let { "#$it" } ?: link)
                "page-number" -> put(PageNumber(cssOf(format)))
                "note" -> note(node, format)
                "ruby" -> node.child("ruby-base")?.let { read(it, format, link) }
                "hidden-text", "hidden-paragraph" -> if (node["is-hidden"] == "false") read(node, format, link)
                "drop-down" -> text(node.children.lastOrNull()?.tail ?: node.lead, format, link)
                "control" -> {
                    context.warnings += tr(R.string.office_form_fields_not_shown)
                    literal("▭", format, link)
                }
                else -> if (node.name in OdtFrames.NAMES) blocks.frames.read(node)?.let(::put) else read(node, format, link)
            }
        }

        private fun styled(format: RunFormat, name: String?) = format.copy().also { it.apply(styles.chain("text", name).filter { s -> s.name == "style" }, styles) }

        private fun cssOf(format: RunFormat) = format.css().let { if (it == baseCss) "" else it }

        private fun put(inline: Inline) {
            // le posizioni delle forme fuori dal testo si misurano dall'inizio del paragrafo
            if (inline.floating) inlines.add(floating++, inline) else {
                inlines += inline
                spaced = false
            }
        }

        private fun text(s: String, format: RunFormat, link: String?) {
            if (s.isEmpty()) return
            val out = StringBuilder(s.length)
            for (c in s) if (c == ' ' || c == '\n' || c == '\t' || c == '\r') {
                if (!spaced) out.append(' ')
                spaced = true
            } else {
                out.append(c)
                spaced = false
            }
            add(out.toString(), format, link)
        }

        private fun literal(s: String, format: RunFormat, link: String?) {
            add(s, format, link)
            spaced = false
        }

        private fun add(s: String, format: RunFormat, link: String?) {
            if (s.isEmpty() || format.hidden == true) return
            val css = cssOf(format)
            val last = inlines.lastOrNull()
            val shown = Symbols.text(s, format.font)
            if (last is TextRun && last.css == css && last.link == link) inlines[inlines.size - 1] = TextRun(last.text + shown, css, link)
            else inlines += TextRun(shown, css, link)
        }

        // lo spazio rimasto in fondo per come è scritto l'XML
        fun trim() {
            val last = inlines.lastOrNull()
            if (spaced && last is TextRun && last.text.endsWith(' ')) {
                inlines.removeAt(inlines.size - 1)
                if (last.text.length > 1) inlines += TextRun(last.text.dropLast(1), last.css, last.link)
            }
        }

        private fun note(node: XmlNode, format: RunFormat) {
            val end = node["note-class"] == "endnote"
            val settings = styles.notes[if (end) "endnote" else "footnote"]
            // Word scrive sempre la citazione in cifre, qualunque sia il modo di numerare
            val numbers = OdtLevel.format(settings?.get("num-format") ?: "1")
            val citation = node.child("note-citation")?.let { c -> c["label"] ?: c.text.trim().let { t -> t.toIntOrNull()?.let { Lists.number(it, numbers) } ?: t } }.orEmpty()
            val mark = styled(format, settings?.get("citation-body-style-name"))
            if (mark.script == null || mark.script == RunFormat.Script.NONE) mark.script = RunFormat.Script.SUPER
            add(citation, mark, null)
            spaced = false
            val body = node.child("note-body") ?: return
            val sign = RunFormat(script = RunFormat.Script.SUPER)
            sign.apply(styles.chain("text", settings?.get("citation-style-name")), styles)
            val read = context.inside(context.area.columnWidth) { blocks.isolated { opening = TextRun("$citation ", sign.css()); blocks.read(body) } }
            opening = null
            if (read.isNotEmpty()) (if (end) context.endnotes else context.footnotes) += Note(read)
        }
    }

    // «#Titolo|outline» è un collegamento a un titolo dal suo testo, che nel documento non ha un segnalibro
    private fun address(href: String?): String? = href?.takeIf { it.isNotBlank() }?.let { a -> if (a.startsWith("#")) a.substringBefore('|') else a }

    private companion object {
        const val MIN_MARKER = 24.0

        /** Commenti, revisioni e pezzi che non sono testo. */
        val SKIPPED = setOf("annotation", "annotation-end", "change", "change-start", "change-end", "bookmark-end", "reference-mark-end", "tracked-changes", "script", "title-source", "alphabetical-index-mark", "toc-mark", "user-index-mark", "event-listeners", "desc", "forms")
    }
}
