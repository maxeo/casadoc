package net.maxeo.casadoc.view.sheet

/** Il pezzo di foglio da disegnare: righe e colonne che si vedono, e le celle unite tagliate ai suoi bordi. */
class GridWindow(sheet: Sheet, geometry: SheetGeometry, area: CellRange, maxCells: Int, maxColumns: Int = MAX_COLUMNS) {
    /** Una cella unita, disegnata dalla sua prima cella che sta nel pezzo; il contenuto è quello di [row] e [column]. */
    class Span(val rows: Int, val columns: Int, val row: Int, val column: Int)

    val columns: List<Int> = (area.firstColumn..area.lastColumn).asSequence().filter { geometry.columnWidth(it) > 0 }.take(maxColumns).toList().ifEmpty { listOf(area.firstColumn) }
    val rows: List<Int> = (area.firstRow..area.lastRow).asSequence().filter { geometry.rowHeight(it) > 0 }.take((maxCells / columns.size).coerceIn(1, MAX_ROWS)).toList().ifEmpty { listOf(area.firstRow) }

    /** Con la chiave di [CellName.key]. */
    val spans = HashMap<Long, Span>()

    /** Le celle coperte da una unita, da non disegnare. */
    val covered = HashSet<Long>()

    init {
        for (m in sheet.merges) {
            if (m.lastRow < rows.first() || m.firstRow > rows.last() || m.lastColumn < columns.first() || m.firstColumn > columns.last()) continue
            val inRows = rows.filter { it in m.firstRow..m.lastRow }
            val inColumns = columns.filter { it in m.firstColumn..m.lastColumn }
            if (inRows.isEmpty() || inColumns.isEmpty()) continue
            for (r in inRows) for (c in inColumns) covered += CellName.key(r, c)
            val origin = CellName.key(inRows[0], inColumns[0])
            covered -= origin
            spans[origin] = Span(inRows.size, inColumns.size, m.firstRow, m.firstColumn)
        }
    }

    companion object {
        const val MAX_COLUMNS = 100
        const val MAX_ROWS = 500
    }
}
