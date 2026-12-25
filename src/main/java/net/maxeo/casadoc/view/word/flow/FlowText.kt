package net.maxeo.casadoc.view.word.flow

import net.maxeo.casadoc.view.word.WordFields
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Marker
import net.maxeo.casadoc.view.word.model.PageNumber
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Symbols
import net.maxeo.casadoc.view.word.model.TextRun

/** Il contenuto di un paragrafo di rtf e doc mentre si legge: i formati si sanno già, quello del paragrafo solo alla fine. */
internal class FlowText(private val fields: WordFields) {
    private class Piece(val text: String, val format: RunFormat, val link: String?)

    // i pezzi di testo restano col loro formato finché non si conosce quello del paragrafo
    private val pieces = ArrayList<Any>()
    private var floating = 0
    val bookmarks = ArrayList<String>()

    val isEmpty: Boolean get() = pieces.isEmpty()

    fun text(s: String, format: RunFormat) {
        if (s.isEmpty() || format.hidden == true || fields.inPageNumber) return
        val shown = Symbols.text(s, format.font)
        val last = pieces.lastOrNull()
        val link = fields.link
        if (last is Piece && last.format == format && last.link == link) pieces[pieces.size - 1] = Piece(last.text + shown, last.format, link)
        else pieces += Piece(shown, format.copy(), link)
    }

    fun pageNumber(format: RunFormat) {
        pieces += Piece("", format.copy(), PAGE)
    }

    fun add(inline: Inline) {
        // le forme fuori dal testo si misurano dall'inizio del paragrafo
        if (inline.floating) pieces.add(floating++, inline) else pieces += inline
    }

    fun breaks(kind: Break.Kind) = add(Break(kind))

    /** Il paragrafo finito; [base] è il formato del suo segno di fine. */
    fun paragraph(format: ParagraphFormat, base: RunFormat, level: Int, marker: Marker?): Paragraph {
        val baseCss = base.css()
        val css = HashMap<RunFormat, String>()
        fun cssOf(f: RunFormat) = css.getOrPut(f) { f.css().let { if (it == baseCss) "" else it } }
        val inlines = pieces.map { p -> if (p is Piece) (if (p.link === PAGE) PageNumber(cssOf(p.format)) else TextRun(p.text, cssOf(p.format), p.link)) else p as Inline }
        val out = Paragraph(format.css() + baseCss, level, marker, format.pageBreak, format.tabStops(marker != null), bookmarks.toList(), inlines)
        pieces.clear()
        bookmarks.clear()
        floating = 0
        return out
    }

    private companion object {
        // un segno, non un collegamento: si confronta per identità
        val PAGE = String(charArrayOf('#'))
    }
}
