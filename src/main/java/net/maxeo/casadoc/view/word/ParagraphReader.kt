package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Marker
import net.maxeo.casadoc.view.word.model.PageNumber
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Symbols
import net.maxeo.casadoc.view.word.model.Tab
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.TextRun
import kotlin.math.max

/** Le proprietà che una tabella passa ai paragrafi delle sue celle: stanno fra quelle generali e lo stile del paragrafo. */
internal class TableText(val paragraph: List<XmlNode>, val run: List<XmlNode>)

/** Un paragrafo: sovrappone i formati, numera gli elenchi e ne legge il contenuto. */
internal class ParagraphReader(private val context: WordContext) {
    private class Base(val paragraph: ParagraphFormat, val run: RunFormat, val list: ListReference)

    /** Null se il paragrafo è vuoto ed è stato eliminato con una revisione. */
    fun read(node: XmlNode, inherited: TableText?): Paragraph? {
        val own = node.child("pPr")
        val styleId = own.value("pStyle") ?: context.styles.defaultParagraphStyle
        val base = base(styleId, inherited)
        val format = base.paragraph
        format.apply(own)
        base.list.apply(own)
        val marker = marker(own, base)
        val baseCss = context.css(base.run)
        if (format.pageBreak) context.area.top = null
        val bookmarks = context.bookmarks.toList()
        context.bookmarks.clear()
        val content = Content(base.run, baseCss, bookmarks)
        content.read(node, null)
        if (content.inlines.isEmpty() && own?.child("rPr")?.child("del") != null) return null
        val tabs = format.tabStops(marker != null)
        return Paragraph(
            css = format.css() + baseCss,
            level = context.styles.headingLevel(styleId, format.outline),
            marker = marker,
            pageBreak = format.pageBreak,
            tabs = if (content.tabs.isEmpty()) tabs else (tabs + content.tabs).sortedBy { it.position },
            bookmarks = content.bookmarks,
            inlines = content.inlines,
            source = if (context.part == context.main) node.order else -1,
        )
    }

    private fun base(styleId: String?, inherited: TableText?): Base {
        val base = Base(ParagraphFormat(), RunFormat(), ListReference())
        fun add(paragraph: XmlNode?, run: XmlNode?) {
            base.paragraph.apply(paragraph)
            base.list.apply(paragraph)
            base.run.apply(run, context.theme)
        }
        add(context.styles.defaultParagraph, context.styles.defaultRun)
        inherited?.paragraph?.forEach { add(it, null) }
        inherited?.run?.forEach { add(null, it) }
        for (style in context.styles.chain(styleId)) add(style.paragraph, style.run)
        return base
    }

    private fun marker(own: XmlNode?, base: Base): Marker? {
        if ((base.list.id ?: 0) <= 0) return null
        val level = context.numbering.level(base.list) ?: return null
        // quello che il paragrafo dice del suo rientro conta più del livello, che conta più degli stili
        level.indent?.let(base.paragraph::indent)
        own?.child("ind")?.let(base.paragraph::indent)
        val text = context.numbering.next(base.list) ?: return null
        // il testo dell'elenco ha il formato del segno di paragrafo, poi quello del livello; non il suo carattere, perché i pallini sono già Unicode
        val format = base.run.copy()
        format.apply(own?.child("rPr"), context.theme)
        format.apply(level.run, context.theme, fonts = false)
        return Marker(text, max(-(base.paragraph.first ?: 0.0), MIN_MARKER), context.css(format).let { if (it == context.css(base.run)) "" else it })
    }

    private inner class Content(private val baseRun: RunFormat, private val baseCss: String, bookmarks: List<String>) {
        val inlines = ArrayList<Inline>()
        val bookmarks = ArrayList(bookmarks)

        /** Le tabulazioni che portano al centro o al bordo destro senza che il paragrafo le dichiari (`ptab`). */
        val tabs = ArrayList<Tab>()
        private var floating = 0

        fun read(parent: XmlNode, link: String?) {
            for (node in parent.children) when (node.name) {
                "r" -> run(node, link)
                "hyperlink" -> read(node, address(node) ?: link)
                "fldSimple" -> if (WordFields.isPage(node["instr"])) inlines += PageNumber(cssOf(format(node.child("r")?.child("rPr")))) else read(node, WordFields.link(node["instr"]) ?: link)
                "bookmarkStart" -> node["name"]?.takeIf { it != "_GoBack" }?.let(bookmarks::add)
                "oMath", "oMathPara" -> math(node, link)
                in WRAPPERS -> read(node, link)
            }
        }

        private fun format(properties: XmlNode?): RunFormat {
            if (properties == null) return baseRun
            val format = baseRun.copy()
            for (style in context.styles.chain(properties.value("rStyle"))) format.apply(style.run, context.theme)
            format.apply(properties, context.theme)
            return format
        }

        private fun cssOf(format: RunFormat) = context.css(format).let { if (it == baseCss) "" else it }

        private fun add(text: CharSequence, css: String, link: String?) {
            if (text.isEmpty()) return
            val last = inlines.lastOrNull()
            // Word spezza le parole a ogni correzione: i pezzi uguali tornano insieme
            if (last is TextRun && last.css == css && last.link == link) inlines[inlines.size - 1] = TextRun(last.text + text, css, link)
            else inlines += TextRun(text.toString(), css, link)
        }

        private fun run(node: XmlNode, outer: String?) {
            val format = format(node.child("rPr"))
            if (format.hidden == true) return
            val css = cssOf(format)
            val text = StringBuilder()
            fun flush() {
                add(text, css, outer ?: context.fields.link)
                text.clear()
            }
            fun put(inline: Inline) {
                flush()
                // Word misura le forme fuori dal testo dall'inizio del paragrafo
                if (inline.floating) inlines.add(floating++, inline) else inlines += inline
            }
            for (c in node.children.flatMap(::choose)) when (c.name) {
                "t" -> if (!context.fields.inPageNumber) text.append(Symbols.text(c.text, format.font))
                "sym" -> text.append(Symbols.char((c["char"]?.toIntOrNull(16) ?: 0) and 0xFF, c["font"]))
                "noBreakHyphen" -> text.append('\u2011')
                "softHyphen" -> text.append('\u00AD')
                "tab" -> put(TabStop)
                "ptab" -> {
                    val width = context.area.columnWidth
                    if (c["alignment"] == "center") tabs += Tab(width / 2, "center") else if (c["alignment"] == "right") tabs += Tab(width, "right")
                    put(TabStop)
                }
                "br" -> put(Break(when (c["type"]) {
                    "page" -> Break.Kind.PAGE.also { context.area.top = null }
                    "column" -> Break.Kind.COLUMN
                    else -> Break.Kind.LINE
                }))
                "cr" -> put(Break(Break.Kind.LINE))
                "lastRenderedPageBreak" -> context.area.top = null
                "fldChar" -> {
                    flush()
                    if (field(c)) inlines += PageNumber(css)
                    c.path("ffData", "checkBox")?.let { box -> add(if ((box.child("checked") ?: box.child("default"))?.isOn() == true) "☒" else "☐", css, null) }
                }
                "instrText" -> context.fields.code(c.text)
                "drawing" -> context.drawings.read(c)?.let(::put)
                "pict", "object" -> context.vml.read(c)?.let(::put)
                "footnoteReference", "endnoteReference" -> text.append(context.notes.reference(c))
                "footnoteRef", "endnoteRef" -> text.append(context.notes.mark.orEmpty())
            }
            flush()
        }

        private fun field(node: XmlNode): Boolean {
            when (node["fldCharType"]) {
                "begin" -> context.fields.begin()
                "separate" -> return context.fields.separate()
                "end" -> return context.fields.end()
            }
            return false
        }

        private fun math(node: XmlNode, link: String?) {
            for (piece in MathText.read(node)) {
                val format = baseRun.copy(font = "Cambria Math")
                if (piece.script != null) format.script = piece.script
                add(piece.text, cssOf(format), link)
            }
        }
    }

    // le forme nuove hanno accanto il vecchio disegno VML, più povero; per il resto si prende il ripiego, che è fatto per chi non sa il nuovo
    private fun choose(node: XmlNode): List<XmlNode> {
        if (node.name != "AlternateContent") return listOf(node)
        val choice = node.children("Choice").firstOrNull { it["Requires"] in SHAPES }
        return (choice ?: node.child("Fallback") ?: node.child("Choice"))?.children.orEmpty()
    }

    private fun address(node: XmlNode): String? {
        val bookmark = node["anchor"]?.let { "#$it" }.orEmpty()
        return ((context.relationship(node["r:id"])?.takeIf { it.external }?.target).orEmpty() + bookmark).ifEmpty { null }
    }

    private companion object {
        const val MIN_MARKER = 24.0
        val SHAPES = setOf("wps", "wpg", "wpc")
    }
}
