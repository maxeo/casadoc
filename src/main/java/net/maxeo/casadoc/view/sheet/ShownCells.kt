package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.sheet.format.NumberFormat
import net.maxeo.casadoc.view.sheet.formula.FormulaError
import net.maxeo.casadoc.view.sheet.formula.Values

/** Il contenuto di una cella come si vede. */
internal class Shown(val text: String, val align: String?, val color: String? = null, val error: Boolean = false, val pending: Boolean = false)

/**
 * Che cosa mostra ogni cella: lo usano il foglio aperto e la ricerca nelle altre parti, che così contano le stesse cose.
 * [formula] dà il risultato di una formula di cui il file non l'ha salvato.
 */
internal class ShownCells(private val date1904: Boolean, private val formula: (sheet: Int, row: Int, column: Int) -> Any?) {
    fun of(cell: Cell, index: Int, row: Int, column: Int): Shown = when (cell.kind) {
        CellKind.EMPTY -> Shown("", cell.style.horizontalAlign)
        CellKind.TEXT -> text(cell.text, cell.style)
        CellKind.NUMBER -> number(cell.number, cell.style)
        CellKind.BOOLEAN -> Shown(Values.logical(cell.number != 0.0), cell.style.horizontalAlign ?: "center")
        CellKind.ERROR -> error(cell.text, cell.style)
        CellKind.FORMULA -> when (val result = formula(index, row, column)) {
            is Double -> number(result, cell.style)
            is FormulaError -> error(result.code, cell.style)
            is Boolean -> Shown(Values.logical(result), cell.style.horizontalAlign ?: "center")
            is String -> text(result, cell.style)
            null -> Shown("", cell.style.horizontalAlign)
            else -> Shown("=", cell.style.horizontalAlign, pending = true)
        }
    }

    /** Il testo delle celle di [sheet] che si vedono, riga per riga: quelle di righe e colonne nascoste no. */
    inline fun each(sheet: Sheet, geometry: SheetGeometry, index: Int, action: (row: Int, column: Int, text: String) -> Unit) = sheet.forEach { row, column, i ->
        if (geometry.rowHeight(row) != 0 && geometry.columnWidth(column) != 0) action(row, column, of(sheet.cell(i), index, row, column).text)
    }

    private fun number(value: Double, style: CellStyle) = NumberFormat.format(value, style.numberFormat, date1904).let { Shown(it.text, style.horizontalAlign ?: "right", it.color) }

    private fun text(value: String, style: CellStyle) =
        if (style.numberFormat == CellStyle.GENERAL) Shown(value, style.horizontalAlign) else NumberFormat.formatText(value, style.numberFormat).let { Shown(it.text, style.horizontalAlign, it.color) }

    private fun error(code: String, style: CellStyle) = Shown(code, style.horizontalAlign ?: "center", error = true)
}
