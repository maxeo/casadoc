package net.maxeo.casadoc.view.sheet

import java.util.Arrays

/** Dove sta ogni riga e ogni colonna del foglio, in pixel, senza contare le intestazioni. Un foglio piccolo si mostra comunque grande quanto la vista. */
class SheetGeometry(sheet: Sheet) {
    val totalRows = maxOf(sheet.lastRow, BASE_ROWS)
    val totalColumns = maxOf(sheet.lastColumn, BASE_COLUMNS)
    private val usual = SheetBuilder.pixels(sheet.defaultRowHeight)

    // le righe diverse dalle altre sono poche: di ognuna si tiene quanto sposta tutte quelle dopo
    private val rows = sheet.sizedRows
    private val heights = sheet.rowHeights
    private val shifts = LongArray(rows.size + 1).also { s -> for (i in rows.indices) s[i + 1] = s[i] + heights[i] - usual }

    private val widths = IntArray(totalColumns + 1) { SheetBuilder.pixels(sheet.defaultColumnWidth) }.also { w ->
        for (c in sheet.columnSizes.asReversed()) for (column in c.first..minOf(c.last, totalColumns)) w[column] = if (c.width <= 0) 0 else SheetBuilder.pixels(c.width)
    }
    private val lefts = LongArray(totalColumns + 2).also { l -> for (c in 1..totalColumns) l[c + 1] = l[c] + widths[c] }

    val totalHeight get() = rowTop(totalRows + 1)
    val totalWidth get() = columnLeft(totalColumns + 1)

    /** 0 se la riga è nascosta. */
    fun rowHeight(row: Int): Int = Arrays.binarySearch(rows, row).let { if (it < 0) usual else heights[it] }

    /** 0 se la colonna è nascosta. */
    fun columnWidth(column: Int): Int = widths[column]

    fun rowTop(row: Int): Long {
        val i = Arrays.binarySearch(rows, row)
        return (row - 1L) * usual + shifts[if (i < 0) i.inv() else i]
    }

    fun columnLeft(column: Int): Long = lefts[column]

    /** La riga che sta all'altezza [y]; la prima o l'ultima se si è fuori. */
    fun rowAt(y: Double): Int = firstWhere(totalRows) { rowTop(it + 1) > y }

    fun columnAt(x: Double): Int = firstWhere(totalColumns) { columnLeft(it + 1) > x }

    private inline fun firstWhere(last: Int, test: (Int) -> Boolean): Int {
        var low = 1
        var high = last
        while (low < high) {
            val middle = (low + high) ushr 1
            if (test(middle)) high = middle else low = middle + 1
        }
        return low
    }

    companion object {
        const val HEADER_HEIGHT = 22
        const val ROW_HEADER_WIDTH = 46
        const val BASE_ROWS = 35
        const val BASE_COLUMNS = 20
    }
}
