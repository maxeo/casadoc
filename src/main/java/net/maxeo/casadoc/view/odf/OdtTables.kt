package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.odf.OdfStyles.Companion.border
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.color
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.percent
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.pixels
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Table
import net.maxeo.casadoc.view.word.model.TableCell
import net.maxeo.casadoc.view.word.model.TableRow

/** Le tabelle dei testi: colonne, celle unite, bordi e sfondi. */
internal class OdtTables(private val context: OdtContext, private val styles: OdfStyles, private val blocks: OdtBlocks) {
    fun read(node: XmlNode): Table {
        val style = styles.chain("table", node["style-name"])
        fun property(name: String) = styles.property(style, "table-properties", name)
        val rows = ArrayList<XmlNode>().also { collect(node, "table-row", ROW_GROUPS, it) }
        val columns = columns(node, rows, pixels(property("width")) ?: context.area.columnWidth)
        val shade = color(property("background-color"))
        val read = rows.mapIndexed { i, row -> if (context.limitReached) null else row(row, columns, rows.size - i, shade) }.filterNotNull()
        val css = buildString {
            append("table-layout:fixed;border-collapse:collapse;width:")
            append(percent(property("rel-width"))?.takeIf { it in 0.01..1.0 }?.let { Css.number(it * 100) + "%" } ?: Css.px(columns.sum())).append(';')
            when (property("align")) {
                "center" -> append("margin-left:auto;margin-right:auto;")
                "right" -> append("margin-left:auto;")
                else -> pixels(property("margin-left"))?.takeIf { it != 0.0 }?.let { append("margin-left:").append(Css.px(it)).append(';') }
            }
            pixels(property("margin-top"))?.let { append("margin-top:").append(Css.px(it)).append(';') }
            pixels(property("margin-bottom"))?.let { append("margin-bottom:").append(Css.px(it)).append(';') }
        }
        return Table(css, columns, read)
    }

    private fun collect(parent: XmlNode, name: String, groups: Set<String>, target: MutableList<XmlNode>) {
        for (c in parent.children) if (c.name == name) {
            if (target.size < MAX_ROWS) target += c
        } else if (c.name in groups) collect(c, name, groups, target)
    }

    private fun columns(node: XmlNode, rows: List<XmlNode>, width: Double): List<Double> {
        val declared = ArrayList<XmlNode>().also { collect(node, "table-column", COLUMN_GROUPS, it) }
        val widths = ArrayList<Pair<Double?, Double?>>()
        for (c in declared) {
            val style = styles.chain("table-column", c["style-name"])
            val own = pixels(styles.property(style, "table-column-properties", "column-width")) to styles.property(style, "table-column-properties", "rel-column-width")?.removeSuffix("*")?.toDoubleOrNull()
            repeat((c["number-columns-repeated"]?.toIntOrNull() ?: 1).coerceIn(1, MAX_COLUMNS)) { if (widths.size < MAX_COLUMNS) widths += own }
        }
        if (widths.isEmpty()) {
            val count = rows.maxOfOrNull { r -> r.children.sumOf { it["number-columns-repeated"]?.toIntOrNull()?.coerceIn(1, MAX_COLUMNS) ?: 1 } } ?: 1
            return List(count.coerceIn(1, MAX_COLUMNS)) { width / count.coerceIn(1, MAX_COLUMNS) }
        }
        val total = widths.sumOf { it.second ?: 0.0 }
        return widths.map { (own, share) -> (own ?: share?.takeIf { total > 0 }?.let { it / total * width } ?: (width / widths.size)).coerceIn(1.0, 5000.0) }
    }

    private fun row(node: XmlNode, columns: List<Double>, rowsLeft: Int, tableShade: String?): TableRow {
        val style = styles.chain("table-row", node["style-name"])
        val height = pixels(styles.property(style, "table-row-properties", "row-height") ?: styles.property(style, "table-row-properties", "min-row-height"))
        val shade = color(styles.property(style, "table-row-properties", "background-color")) ?: tableShade
        val cells = ArrayList<TableCell>()
        var column = 0
        for (cell in node.children) {
            val repeated = (cell["number-columns-repeated"]?.toIntOrNull() ?: 1).coerceIn(1, MAX_COLUMNS)
            // quella coperta non ha niente: il suo posto lo prende la cella unita
            if (cell.name == "covered-table-cell") column += repeated
            if (cell.name != "table-cell") continue
            repeat(repeated) {
                if (column >= columns.size) return@repeat
                val span = (cell["number-columns-spanned"]?.toIntOrNull() ?: 1).coerceIn(1, columns.size - column)
                val width = columns.subList(column, column + span).sum()
                val read = context.inside(width - 2 * PADDING) { blocks.isolated { blocks.read(cell) } }
                cells += TableCell(span, css(cell, node, shade), read).also { it.rows = (cell["number-rows-spanned"]?.toIntOrNull() ?: 1).coerceIn(1, rowsLeft) }
                column++
            }
        }
        return TableRow(height?.takeIf { it > 0 }?.coerceAtMost(2000.0), cells)
    }

    private fun css(cell: XmlNode, row: XmlNode, rowShade: String?): String {
        val chain = styles.chain("table-cell", cell["style-name"] ?: row["default-cell-style-name"])
        fun property(name: String) = styles.property(chain, "table-cell-properties", name)
        return buildString {
            for (side in SIDES) (border(property("border-$side")) ?: border(property("border")))?.let { append("border-").append(side).append(':').append(it).append(';') }
            (color(property("background-color")) ?: rowShade)?.let { append("background-color:").append(it).append(';') }
            append("padding:").append(SIDES.joinToString(" ") { Css.px(pixels(property("padding-$it") ?: property("padding")) ?: 0.0) }).append(';')
            when (property("vertical-align")) {
                "middle" -> append("vertical-align:middle;")
                "bottom" -> append("vertical-align:bottom;")
            }
        }
    }

    private companion object {
        const val MAX_COLUMNS = 200
        const val MAX_ROWS = 20_000
        const val PADDING = 4.0
        val SIDES = listOf("top", "right", "bottom", "left")
        val ROW_GROUPS = setOf("table-rows", "table-header-rows", "table-row-group")
        val COLUMN_GROUPS = setOf("table-columns", "table-header-columns", "table-column-group")
    }
}
