package net.maxeo.casadoc.view.sheet

/** Una tabella dentro il foglio, col suo stile a righe alterne. */
class Table(
    /** Intestazione e totali compresi. */
    val range: CellRange,
    val style: TableStyle?,
    val headerRow: Boolean = true,
    val totalsRow: Boolean = false,
    val rowStripes: Boolean = false,
    val columnStripes: Boolean = false,
    val firstColumn: Boolean = false,
    val lastColumn: Boolean = false,
) {
    val firstDataRow = range.firstRow + if (headerRow) 1 else 0
    val lastDataRow = range.lastRow - if (totalsRow) 1 else 0
}

/** Le parti di uno stile, che si sovrappongono in quest'ordine: tutta, colonne e righe alterne, prima e ultima colonna, intestazione, totali. */
class TableStyle(
    val whole: StylePart? = null,
    val header: StylePart? = null,
    val total: StylePart? = null,
    val firstColumn: StylePart? = null,
    val lastColumn: StylePart? = null,
    val firstRowStripe: StylePart? = null,
    val secondRowStripe: StylePart? = null,
    val firstColumnStripe: StylePart? = null,
    val secondColumnStripe: StylePart? = null,
)

/** Il CSS che le tabelle del foglio danno alle celle. Ogni cella disegna solo i bordi sotto e a destra, come la griglia. */
class TableFormat(sheet: Sheet, private val geometry: SheetGeometry) {
    private val tables = sheet.tables.filter { it.style != null }
    private val stripes = HashMap<Table, IntArray>()

    fun css(row: Int, column: Int): String {
        if (tables.isEmpty()) return ""
        var fill: String? = null
        var font: String? = null
        var bold: Boolean? = null
        var bottom: String? = null
        var right: String? = null
        layers(row, column) { part, area ->
            fill = part.fill ?: fill
            font = part.fontColor ?: font
            bold = part.bold ?: bold
            bottom = (if (row == area.lastRow) part.bottom else part.insideHorizontal) ?: bottom
            right = (if (column == area.lastColumn) part.right else part.insideVertical) ?: right
        }
        // il bordo di sopra delle parti che cominciano nella riga dopo, e quello sinistro di quelle che cominciano nella colonna dopo
        layers(row + 1, column) { part, area -> if (area.firstRow == row + 1) bottom = part.top ?: bottom }
        layers(row, column + 1) { part, area -> if (area.firstColumn == column + 1) right = part.left ?: right }
        return buildString {
            rule("background-color", fill)
            rule("color", font)
            bold?.let { rule("font-weight", if (it) "bold" else "normal") }
            rule("border-bottom", bottom)
            rule("border-right", right)
        }
    }

    // le parti dello stile che toccano la cella, con l'intervallo su cui valgono i loro bordi
    private inline fun layers(row: Int, column: Int, action: (StylePart, CellRange) -> Unit) {
        val table = tables.firstOrNull { it.range.contains(row, column) } ?: return
        val style = table.style!!
        val all = table.range
        val wide = CellRange(row, all.firstColumn, row, all.lastColumn)
        val tall = CellRange(all.firstRow, column, all.lastRow, column)
        style.whole?.let { action(it, all) }
        if (row in table.firstDataRow..table.lastDataRow) {
            if (table.columnStripes) (if ((column - all.firstColumn) % 2 == 0) style.firstColumnStripe else style.secondColumnStripe)?.let { action(it, CellRange(table.firstDataRow, column, table.lastDataRow, column)) }
            if (table.rowStripes) (if (stripe(table, row) % 2 == 0) style.firstRowStripe else style.secondRowStripe)?.let { action(it, wide) }
        }
        if (table.firstColumn && column == all.firstColumn) style.firstColumn?.let { action(it, tall) }
        if (table.lastColumn && column == all.lastColumn) style.lastColumn?.let { action(it, tall) }
        if (table.headerRow && row == all.firstRow) style.header?.let { action(it, wide) }
        if (table.totalsRow && row == all.lastRow) style.total?.let { action(it, wide) }
    }

    // le righe alterne si contano fra quelle che si vedono
    private fun stripe(table: Table, row: Int): Int = stripes.getOrPut(table) {
        var visible = 0
        IntArray(table.lastDataRow - table.firstDataRow + 1) { i -> visible.also { if (geometry.rowHeight(table.firstDataRow + i) > 0) visible++ } }
    }[row - table.firstDataRow]
}
