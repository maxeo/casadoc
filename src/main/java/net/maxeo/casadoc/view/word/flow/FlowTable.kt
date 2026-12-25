package net.maxeo.casadoc.view.word.flow

import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Table
import net.maxeo.casadoc.view.word.model.TableCell
import net.maxeo.casadoc.view.word.model.TableRow
import kotlin.math.max

internal val SIDES = listOf("top", "right", "bottom", "left")

/** Una cella come la descrive la sua riga. Le misure sono in pixel dal bordo del testo; [right] è il suo lato destro. */
internal class CellFormat(var right: Double) {
    enum class Merge { NONE, FIRST, NEXT }

    /** Unita con quella accanto, e con quella sopra. */
    var across = Merge.NONE
    var down = Merge.NONE

    /** Bordi già in CSS, per lato. */
    val borders = HashMap<String, String>()
    val margins = HashMap<String, Double>()
    var shade: String? = null

    /** top, middle o bottom. */
    var align = "top"
}

/** La descrizione di una riga. */
internal class RowFormat {
    /** Il lato sinistro della prima cella. */
    var left = 0.0
    var height = 0.0

    /** left, center o right. */
    var align = "left"
    var cells = ArrayList<CellFormat>()

    /** I bordi della tabella: i quattro lati, `insideH` e `insideV`. */
    val borders = HashMap<String, String>()
    val margins = HashMap<String, Double>()
}

/** Mette insieme le righe: ognuna ha le sue celle, e le colonne sono tutti i lati di tutte. */
internal class FlowTable(private val rows: List<FlowRow>) {
    private val edges = edges()

    // la cella unita con quelle sotto ancora aperta su ogni colonna
    private val open = arrayOfNulls<TableCell>(edges.size)

    fun build(): Table {
        val columns = edges.zipWithNext { a, b -> b - a }
        val read = rows.mapIndexed { i, row -> row(row, i) }
        val css = buildString {
            append("table-layout:fixed;border-collapse:collapse;width:").append(Css.px(columns.sum())).append(';')
            when (rows.first().format.align) {
                "center" -> append("margin-left:auto;margin-right:auto;")
                "right" -> append("margin-left:auto;")
                else -> if (edges[0] != 0.0) append("margin-left:").append(Css.px(edges[0])).append(';')
            }
        }
        return Table(css, columns, read)
    }

    // i lati vicini sono lo stesso: le righe di una tabella raramente coincidono al decimo di punto
    private fun edges(): List<Double> {
        val all = ArrayList<Double>()
        for (row in rows) {
            all += row.format.left
            var last = row.format.left
            // le celle di cui non si dice niente sono larghe come una colonna qualunque
            for (i in row.cells.indices) last = max(last, row.format.cells.getOrNull(i)?.right ?: (last + DEFAULT_WIDTH)).also(all::add)
        }
        val out = ArrayList<Double>()
        for (x in all.sorted()) if (out.isEmpty() || x - out.last() > SAME && out.size < MAX_EDGES) out += x
        if (out.size == 1) out += out[0] + DEFAULT_WIDTH
        return out
    }

    private fun column(x: Double): Int {
        val i = edges.binarySearch(x).let { if (it >= 0) it else -it - 1 }
        // il lato tenuto per tutti quelli vicini è il primo
        return when {
            i in edges.indices && edges[i] - x < 0.001 -> i
            i > 0 -> i - 1
            else -> 0
        }
    }

    private fun row(row: FlowRow, index: Int): TableRow {
        val cells = ArrayList<TableCell>()
        val first = column(row.format.left)
        if (first > 0) cells += TableCell(first)
        var from = first
        var right = row.format.left
        var i = 0
        while (i < row.cells.size) {
            val format = row.format.cells.getOrNull(i) ?: CellFormat(right + DEFAULT_WIDTH)
            val blocks = ArrayList(row.cells[i])
            right = max(right, format.right)
            i++
            // di quelle unite di fianco conta il lato dell'ultima
            while (format.across != CellFormat.Merge.NONE && row.format.cells.getOrNull(i)?.across == CellFormat.Merge.NEXT && i < row.cells.size) right = max(right, row.format.cells[i++].right)
            val to = column(right).coerceIn(from, edges.size - 1)
            val span = to - from
            if (span == 0 && blocks.isEmpty()) continue
            val above = open.getOrNull(from)
            if (format.down == CellFormat.Merge.NEXT && above != null) above.rows++
            else {
                val cell = TableCell(max(1, span), css(row.format, format, index, from, to), blocks)
                cells += cell
                for (c in from until max(to, from + 1)) if (c in open.indices) open[c] = if (format.down == CellFormat.Merge.NONE) null else cell
            }
            from = to
        }
        return TableRow(row.format.height.takeIf { it > 0 }?.coerceAtMost(2000.0), cells)
    }

    private fun css(row: RowFormat, cell: CellFormat, index: Int, from: Int, to: Int) = buildString {
        fun edge(side: String, outer: Boolean, inner: String) {
            (cell.borders[side] ?: row.borders[if (outer) side else inner])?.let { append("border-").append(side).append(':').append(it).append(';') }
        }
        edge("top", index == 0, "insideH")
        edge("right", to == edges.size - 1, "insideV")
        edge("bottom", index == rows.size - 1, "insideH")
        edge("left", from == 0, "insideV")
        cell.shade?.let { append("background-color:").append(it).append(';') }
        append("padding:").append(SIDES.joinToString(" ") { Css.px((cell.margins[it] ?: row.margins[it] ?: 0.0).coerceIn(0.0, 200.0)) }).append(';')
        if (cell.align != "top") append("vertical-align:").append(cell.align).append(';')
    }

    private companion object {
        const val SAME = 2.0
        const val DEFAULT_WIDTH = 96.0
        const val MAX_EDGES = 400
    }
}
