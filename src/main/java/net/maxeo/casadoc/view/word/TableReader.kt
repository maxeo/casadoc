package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Table
import net.maxeo.casadoc.view.word.model.TableCell
import net.maxeo.casadoc.view.word.model.TableRow
import kotlin.math.max

/** Le tabelle: la griglia, le celle unite in orizzontale e in verticale, lo stile e i suoi formati di intestazione e bande. */
internal class TableReader(private val context: WordContext) {
    fun read(node: XmlNode): Table = Reading(node).table()

    private inner class Reading(private val node: XmlNode) {
        private val properties = node.child("tblPr")
        private val style = TableStyle(context.styles.chain(properties.value("tblStyle") ?: context.styles.defaultTableStyle))
        private val borders = HashMap(style.borders).also { readBorders(properties?.child("tblBorders"), it) }
        private val margins = HashMap(style.margins).also { readMargins(properties?.child("tblCellMar"), it) }
        private val look = TableLook.of(properties?.child("tblLook"))
        private val rows = node.unwrapped("tr").filter { it.child("trPr")?.child("del") == null }
        private val columns = columns()

        // la cella unita in verticale ancora aperta su ogni colonna
        private val open = arrayOfNulls<TableCell>(columns.size + 1)

        fun table(): Table {
            val read = ArrayList<TableRow>(rows.size)
            for ((i, row) in rows.withIndex()) {
                if (context.limitReached) break
                read += row(row, i)
            }
            return Table(css(), columns, read)
        }

        private fun columns(): List<Double> {
            val grid = node.child("tblGrid")?.children("gridCol").orEmpty().take(MAX_COLUMNS).map { it.twips("w") ?: DEFAULT_COLUMN }
            if (grid.isNotEmpty()) return grid
            val count = rows.maxOfOrNull { r -> r.unwrapped("tc").sumOf { span(it.child("tcPr")) } } ?: 1
            return List(count.coerceIn(1, MAX_COLUMNS)) { DEFAULT_COLUMN }
        }

        private fun span(cell: XmlNode?) = (cell.number("gridSpan") ?: 1).coerceIn(1, MAX_COLUMNS)

        private fun row(node: XmlNode, index: Int): TableRow {
            val rowProperties = node.child("trPr")
            val cells = ArrayList<TableCell>()
            var column = (rowProperties.number("gridBefore") ?: 0).coerceIn(0, columns.size)
            if (column > 0) cells += TableCell(column)
            for (cell in node.unwrapped("tc")) {
                val own = cell.child("tcPr")
                val span = span(own)
                val merge = own?.child("vMerge")
                val above = open.getOrNull(column)
                if (merge != null && merge["val"] != "restart" && above != null) {
                    above.rows++
                    column += span
                    continue
                }
                val conditionals = style.conditionals(index, column, rows.size, columns.size, look)
                val width = span.coerceAtMost(max(1, columns.size - column))
                val text = TableText(style.paragraph + conditionals.mapNotNull { it.child("pPr") }, style.run + conditionals.mapNotNull { it.child("rPr") })
                val inner = columns.drop(column).take(width).sum() - (margins["left"] ?: 0.0) - (margins["right"] ?: 0.0)
                val read = TableCell(width, cellCss(own, conditionals, index, column, width), context.inArea(context.area.inside().copy(columnWidth = max(24.0, inner))) { context.blocks.read(cell, text) })
                cells += read
                for (i in column until minOf(column + span, open.size)) open[i] = if (merge != null) read else null
                column += span
                if (column > MAX_COLUMNS * 2) break
            }
            return TableRow(rowProperties?.child("trHeight").twips("val")?.takeIf { it > 0 }, cells)
        }

        private fun cellCss(own: XmlNode?, conditionals: List<XmlNode>, row: Int, column: Int, span: Int): String {
            // dal più generale: stile della tabella, formati di righe e colonne, formato della cella
            val cellBorders = HashMap<String, String>()
            val cellMargins = HashMap(margins)
            var shade: String? = null
            for (p in conditionals.map { it.child("tcPr") } + own) {
                readBorders(p?.child("tcBorders"), cellBorders)
                readMargins(p?.child("tcMar"), cellMargins)
                p?.child("shd")?.get("fill")?.let { shade = Css.hex(it) }
            }
            return buildString {
                fun edge(side: String, outer: Boolean, inner: String) {
                    (cellBorders[side] ?: borders[if (outer) side else inner])?.let { append("border-").append(side).append(':').append(it).append(';') }
                }
                edge("top", row == 0, "insideH")
                edge("right", column + span >= columns.size, "insideV")
                edge("bottom", row == rows.size - 1, "insideH")
                edge("left", column == 0, "insideV")
                shade?.let { append("background-color:").append(it).append(';') }
                append("padding:").append(SIDES.joinToString(" ") { Css.px(cellMargins[it] ?: 0.0) }).append(';')
                when (own.value("vAlign")) {
                    "center" -> append("vertical-align:middle;")
                    "bottom" -> append("vertical-align:bottom;")
                }
            }
        }

        private fun css() = buildString {
            append("table-layout:fixed;border-collapse:collapse;")
            val width = properties?.child("tblW")
            val percent = width?.long("w")?.takeIf { width["type"] == "pct" }
            append("width:").append(if (percent != null) Css.number(percent / 50.0) + "%" else Css.px(columns.sum())).append(';')
            val indent = properties?.child("tblInd").twips("w") ?: 0.0
            if (properties.value("jc") == "center") append("margin-left:auto;margin-right:auto;")
            else if (indent != 0.0) append("margin-left:").append(Css.px(indent)).append(';')
        }
    }

    private companion object {
        const val DEFAULT_COLUMN = 96.0
        const val MAX_COLUMNS = 200
    }
}

private val SIDES = listOf("top", "right", "bottom", "left")

private fun side(name: String) = when (name) {
    "start" -> "left"
    "end" -> "right"
    else -> name
}

private fun readBorders(borders: XmlNode?, target: MutableMap<String, String>) {
    for (b in borders?.children.orEmpty()) b.border()?.let { target[side(b.name)] = it }
}

private fun readMargins(margins: XmlNode?, target: MutableMap<String, Double>) {
    for (m in margins?.children.orEmpty()) if (side(m.name) in SIDES) m.twips("w")?.let { target[side(m.name)] = it }
}

/** Uno stile di tabella con quelli da cui deriva. */
private class TableStyle(chain: List<WordStyle>) {
    val borders = HashMap<String, String>()
    val margins = hashMapOf("left" to DEFAULT_MARGIN, "right" to DEFAULT_MARGIN)
    val paragraph = chain.mapNotNull { it.paragraph }
    val run = chain.mapNotNull { it.run }
    private val conditionals = chain.flatMap { it.conditionals }.groupBy { it["type"] }

    init {
        for (style in chain) {
            readBorders(style.table?.child("tblBorders"), borders)
            readMargins(style.table?.child("tblCellMar"), margins)
        }
    }

    /** I formati che valgono per una cella, dal meno preciso: bande, colonne, righe. */
    fun conditionals(row: Int, column: Int, rows: Int, columns: Int, look: TableLook): List<XmlNode> {
        if (conditionals.isEmpty()) return emptyList()
        val bodyRow = row - if (look.firstRow) 1 else 0
        val bodyColumn = column - if (look.firstColumn) 1 else 0
        return listOfNotNull(
            if (look.columnBands && bodyColumn >= 0) (if (bodyColumn % 2 == 0) "band1Vert" else "band2Vert") else null,
            if (look.rowBands && bodyRow >= 0) (if (bodyRow % 2 == 0) "band1Horz" else "band2Horz") else null,
            if (look.lastColumn && column == columns - 1) "lastCol" else null,
            if (look.firstColumn && column == 0) "firstCol" else null,
            if (look.lastRow && row == rows - 1) "lastRow" else null,
            if (look.firstRow && row == 0) "firstRow" else null,
        ).flatMap { conditionals[it].orEmpty() }
    }

    private companion object {
        const val DEFAULT_MARGIN = 7.2
    }
}

/** Quali parti dello stile usa una tabella. */
private class TableLook(val firstRow: Boolean, val lastRow: Boolean, val firstColumn: Boolean, val lastColumn: Boolean, val rowBands: Boolean, val columnBands: Boolean) {
    companion object {
        fun of(look: XmlNode?): TableLook {
            if (look == null) return TableLook(firstRow = true, lastRow = false, firstColumn = true, lastColumn = false, rowBands = true, columnBands = false)
            val mask = look["val"]?.toIntOrNull(16) ?: 0x04A0
            fun flag(name: String, bit: Int) = look.bool(name) ?: (mask and bit != 0)
            return TableLook(flag("firstRow", 0x20), flag("lastRow", 0x40), flag("firstColumn", 0x80), flag("lastColumn", 0x100), !flag("noHBand", 0x200), !flag("noVBand", 0x400))
        }
    }
}
