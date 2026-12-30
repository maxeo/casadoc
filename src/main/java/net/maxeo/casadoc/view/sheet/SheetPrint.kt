package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException

/**
 * Una cartella di fogli tutta intera, una parte per foglio, su pagine in proporzione A4 larghe quanto il foglio più largo: così le colonne non
 * si spezzano mai fra due pagine.
 */
internal class SheetPrint(private val page: SheetPage) : PageSource() {
    // un foglio vuoto non lascia una pagina bianca; appena sono troppi ci si ferma, senza leggere gli altri pezzi di un foglio enorme
    private val sheets = buildList {
        var cells = 0L
        for (i in page.info.parts.indices) {
            val area = page.used(i) ?: continue
            cells += area.lastRow.toLong() * area.lastColumn
            if (cells > MAX_CELLS) throw UnreadableException(tr(R.string.convert_sheet_too_large))
            add(i to area)
        }
    }

    override val info: PageInfo

    init {
        if (sheets.isEmpty()) throw UnreadableException(tr(R.string.convert_no_data))
        val content = sheets.maxOf { (i, area) ->
            page.used(i)
            page.width(area)
        } + 2.0 * MARGIN
        val wide = content > A4_SHORT
        val width = maxOf(content, if (wide) A4_LONG else A4_SHORT)
        info = PageInfo(Layout.PAPER, "workbook", sheets.map { page.info.parts[it.first] }, width, if (wide) width * A4_SHORT / A4_LONG else width * A4_LONG / A4_SHORT, page.info.warnings)
    }

    override fun html(part: Int): String {
        val index = sheets[part].first
        val area = page.used(index)!!
        return (if (sheets.size > 1) "<h1>${Html.text(info.parts[part])}</h1>" else "") + page.whole(area)
    }

    override fun close() = page.close()

    companion object {
        /** Il margine della carta, in pixel: un centimetro. */
        const val MARGIN = 38
        private const val A4_SHORT = 794.0
        private const val A4_LONG = 1123.0

        /** Oltre, la pagina non starebbe nella memoria di un telefono. */
        private const val MAX_CELLS = 200_000
    }
}
