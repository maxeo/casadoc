package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.CellPlace
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.SheetPart
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.SheetGeometry.Companion.HEADER_HEIGHT
import net.maxeo.casadoc.view.sheet.SheetGeometry.Companion.ROW_HEADER_WIDTH
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import net.maxeo.casadoc.view.sheet.formula.Calculator
import net.maxeo.casadoc.view.sheet.formula.FormulaError
import net.maxeo.casadoc.view.sheet.formula.Values
import java.io.IOException

/**
 * Mostra una cartella di fogli, di qualunque formato sia: disegna il pezzo di griglia che si guarda e cerca nel testo come si vede.
 * Il primo foglio si legge subito, così un file rovinato lo dice all'apertura.
 */
class SheetPage(private val workbook: Workbook) : SheetSource() {
    override val info = PageInfo(Layout.SHEET, "excel", workbook.names, warnings = workbook.warnings, locate = true)

    private val calculator = Calculator(workbook)
    private var index = 0
    private var sheet = workbook.sheet(0)
    private var geometry = SheetGeometry(sheet)
    private var tables = TableFormat(sheet, geometry)
    private var conditions = ConditionFormat(sheet, index, calculator)

    private var matcher: TextMatcher? = null
    private var hits = emptyList<Long>()
    private var hit = -1

    // cambia a ogni ricerca: due ricerche che trovano lo stesso numero di celle non vanno confuse
    private var searches = 0

    override fun select(index: Int): Box {
        this.index = index
        sheet = try {
            workbook.sheet(index)
        } catch (e: UnreadableException) {
            damaged(e.message!!)
        } catch (e: IOException) {
            damaged(tr(R.string.office_sheet_damaged))
        }
        geometry = SheetGeometry(sheet)
        tables = TableFormat(sheet, geometry)
        conditions = ConditionFormat(sheet, index, calculator)
        clear()
        return Box(0.0, 0.0, (ROW_HEADER_WIDTH + geometry.totalWidth).toDouble(), (HEADER_HEIGHT + geometry.totalHeight).toDouble())
    }

    private fun damaged(message: String) = SheetBuilder().apply { text(1, 1, message) }.build()

    override fun find(query: String): Int {
        clear()
        val m = TextMatcher(query.trim().ifEmpty { return 0 })
        val found = ArrayList<Long>()
        run {
            sheet.forEach { row, column, i ->
                if (geometry.rowHeight(row) == 0 || geometry.columnWidth(column) == 0) return@forEach
                repeat(m.offsets(shown(sheet.cell(i), row, column).text).size) {
                    if (found.size == MAX_HITS) return@run
                    found += CellName.key(row, column)
                }
            }
        }
        matcher = m
        hits = found
        return found.size
    }

    private fun clear() {
        matcher = null
        hits = emptyList()
        hit = -1
        searches++
    }

    override fun goTo(hit: Int): Box {
        this.hit = hit
        val (row, column) = CellName.row(hits[hit]) to CellName.column(hits[hit])
        return box(CellRange(row, column, row, column))
    }

    // quello che è nascosto non occupa posto
    private fun box(r: CellRange): Box {
        val (left, top) = geometry.columnLeft(r.firstColumn) to geometry.rowTop(r.firstRow)
        return Box(left.toDouble(), top.toDouble(), (geometry.columnLeft(r.lastColumn + 1) - left).toDouble(), (geometry.rowTop(r.lastRow + 1) - top).toDouble())
    }

    override fun locate(reference: String): CellPlace? {
        val key = CellName.typed(reference) ?: return null
        val row = sheet.rowNumbered(CellName.row(key))
        // una riga da sola: la sua prima cella che si vede
        val column = CellName.column(key).takeIf { it > 0 } ?: (1..geometry.totalColumns).firstOrNull { geometry.columnWidth(it) > 0 } ?: 1
        if (row !in 1..geometry.totalRows || column > geometry.totalColumns) return null
        val cells = sheet.merges.firstOrNull { it.contains(row, column) } ?: CellRange(row, column, row, column)
        val box = box(cells)
        if (box.width == 0.0 || box.height == 0.0) return CellPlace("", box)
        // il nome che le dà GridWindow
        val shown = CellName.ofColumn((cells.firstColumn..cells.lastColumn).first { geometry.columnWidth(it) > 0 }) + sheet.rowNumber((cells.firstRow..cells.lastRow).first { geometry.rowHeight(it) > 0 })
        return CellPlace(shown, box)
    }

    override fun window(view: Box, known: String): SheetPart? {
        // si disegna anche un po' intorno, per scorrere senza vedere il bianco; meno se le celle sono troppe
        val area = BUFFERS.map { b ->
            CellRange(geometry.rowAt(view.top - view.height * b), geometry.columnAt(view.left - view.width * b), geometry.rowAt(view.top + view.height * (1 + b)), geometry.columnAt(view.left + view.width * (1 + b)))
        }.let { areas -> areas.firstOrNull { (it.lastRow - it.firstRow + 1L) * (it.lastColumn - it.firstColumn + 1) <= MAX_DRAWN } ?: areas.last() }
        val range = with(area) { "$index:$firstRow-$lastRow:$firstColumn-$lastColumn:$searches:$hit" }
        return if (range == known) null else SheetPart(range, draw(area))
    }

    private fun draw(area: CellRange): String {
        val window = GridWindow(sheet, geometry, area, MAX_DRAWN)
        val rules = conditions.within(CellRange(window.rows.first(), window.columns.first(), window.rows.last(), window.columns.last()))
        return buildString(64 * 1024) {
            append("<table class=\"sky-xlsx-grid\" style=\"left:").append(geometry.columnLeft(window.columns[0])).append("px;top:").append(geometry.rowTop(window.rows[0]))
            append("px;width:").append(ROW_HEADER_WIDTH + window.columns.sumOf { geometry.columnWidth(it).toLong() }).append("px\"><colgroup><col style=\"width:${ROW_HEADER_WIDTH}px\">")
            for (c in window.columns) append("<col style=\"width:").append(geometry.columnWidth(c)).append("px\">")
            append("</colgroup><thead><tr style=\"height:${HEADER_HEIGHT}px;line-height:${HEADER_HEIGHT - 1}px\"><th class=\"sky-xlsx-corner\"></th>")
            for (c in window.columns) append("<th class=\"sky-xlsx-colhead\">").append(CellName.ofColumn(c)).append("</th>")
            append("</tr></thead><tbody>")
            for (row in window.rows) {
                val height = geometry.rowHeight(row)
                append("<tr style=\"height:").append(height).append("px;line-height:").append(height - 1).append("px\"><th class=\"sky-xlsx-rowhead\">").append(sheet.rowNumber(row)).append("</th>")
                for (column in window.columns) if (CellName.key(row, column) !in window.covered) drawCell(window, rules, row, column)
                append("</tr>")
            }
            append("</tbody></table>")
        }
    }

    private fun StringBuilder.drawCell(window: GridWindow, rules: ConditionFormat.Drawer, row: Int, column: Int) {
        val span = window.spans[CellName.key(row, column)]
        // di una cella unita tagliata si disegna il contenuto della sua prima cella
        val (fromRow, fromColumn) = if (span == null) row to column else span.row to span.column
        val i = sheet.find(fromRow, fromColumn)
        val cell = if (i < 0) null else sheet.cell(i)
        val shown = cell?.let { shown(it, fromRow, fromColumn) }
        val key = CellName.key(fromRow, fromColumn)

        append("<td data-at=\"").append(CellName.ofColumn(column)).append(sheet.rowNumber(row)).append("\" class=\"sky-xlsx-cell")
        if (shown?.error == true) append(" sky-xlsx-error")
        append('"')
        if (span != null && span.rows > 1) append(" rowspan=\"").append(span.rows).append('"')
        if (span != null && span.columns > 1) append(" colspan=\"").append(span.columns).append('"')
        sheet.notes[key]?.let { append(" title=\"").append(Html.attribute(it)).append('"') }
        val style = tables.css(row, column) + (cell?.style?.css ?: "") + rules.css(fromRow, fromColumn, if (cell == null) null else ConditionFormat.value(sheet, i, index, fromRow, fromColumn, calculator)) +
            (shown?.align?.let { "text-align:$it;" } ?: "") + (shown?.color?.let { "color:$it;" } ?: "")
        if (style.isNotEmpty()) append(" style=\"").append(Html.attribute(style)).append('"')
        append('>')
        if (cell != null && shown != null) {
            val clip = cell.style.wrap
            if (clip) {
                val last = if (span == null) row else window.rows[window.rows.indexOf(row) + span.rows - 1]
                append("<div class=\"sky-xlsx-clip\" style=\"max-height:").append(geometry.rowTop(last + 1) - geometry.rowTop(row) - 1).append("px\">")
            }
            val link = sheet.links[key]?.let(Html::link)
            if (link != null) append("<a href=\"").append(link).append("\">")
            append(matcher?.markup(shown.text, if (hit >= 0 && hits[hit] == key) hit - hits.indexOf(key) else -1) ?: Html.text(shown.text))
            if (link != null) append("</a>")
            if (clip) append("</div>")
        }
        append("</td>")
    }

    /** Il contenuto di una cella come si vede. */
    private class Shown(val text: String, val align: String?, val color: String? = null, val error: Boolean = false)

    private fun shown(cell: Cell, row: Int, column: Int): Shown = when (cell.kind) {
        CellKind.EMPTY -> Shown("", cell.style.horizontalAlign)
        CellKind.TEXT -> text(cell.text, cell.style)
        CellKind.NUMBER -> number(cell.number, cell.style)
        CellKind.BOOLEAN -> Shown(Values.logical(cell.number != 0.0), cell.style.horizontalAlign ?: "center")
        CellKind.ERROR -> error(cell.text, cell.style)
        CellKind.FORMULA -> when (val result = calculator.result(index, row, column)) {
            is Double -> number(result, cell.style)
            is FormulaError -> error(result.code, cell.style)
            is Boolean -> Shown(Values.logical(result), cell.style.horizontalAlign ?: "center")
            is String -> text(result, cell.style)
            null -> Shown("", cell.style.horizontalAlign)
            else -> Shown("=", cell.style.horizontalAlign)
        }
    }

    private fun number(value: Double, style: CellStyle) = NumberFormat.format(value, style.numberFormat, workbook.date1904).let { Shown(it.text, style.horizontalAlign ?: "right", it.color) }

    private fun text(value: String, style: CellStyle) =
        if (style.numberFormat == CellStyle.GENERAL) Shown(value, style.horizontalAlign) else NumberFormat.formatText(value, style.numberFormat).let { Shown(it.text, style.horizontalAlign, it.color) }

    private fun error(code: String, style: CellStyle) = Shown(code, style.horizontalAlign ?: "center", error = true)

    override fun close() = workbook.close()

    private companion object {
        val BUFFERS = listOf(0.75, 0.4, 0.15, 0.0)
        const val MAX_DRAWN = 2500
        const val MAX_HITS = 10_000
    }
}
