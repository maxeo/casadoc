package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.odf.OdpStyles.Companion.anyProperty
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.TableCell
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import net.maxeo.casadoc.view.powerpoint.model.TableRow

/** Le tabelle: lo stile di una cella è il suo, poi quello che il modello di tabella dà alla sua posizione. */
internal class OdpTables(private val context: OdpContext, private val styles: OdpStyles, private val text: OdpText) {
    fun read(table: XmlNode, frame: Frame): TableElement {
        val columns = ArrayList<XmlNode>()
        for (c in inside(table, "table-column")) repeat(repeated(c, "number-columns-repeated")) { if (columns.size < MAX_COLUMNS) columns += c }
        val rows = inside(table, "table-row").asSequence().flatMap { r -> generateSequence { r }.take(repeated(r, "number-rows-repeated")) }.take(MAX_ROWS + 1).toList().let { all -> all.take(MAX_ROWS).also { context.room(it.size == all.size) } }
        val widths = columns.map { c -> OdfUnits.px(styles.chain("table-column", c["style-name"]).property("table-column-properties", "column-width")) ?: (frame.width / columns.size) }
        val template = styles.find("table-template", table["template-name"])
        val grid = rows.mapIndexed { r, row ->
            val look = styles.chain("table-row", row["style-name"])
            val height = OdfUnits.px(look.property("table-row-properties", "row-height") ?: look.property("table-row-properties", "min-row-height")) ?: 0.0
            val cells = ArrayList<TableCell>()
            var column = 0
            for (c in row.children) {
                val count = repeated(c, "number-columns-repeated")
                if (c.name == "table-cell") for (i in 0 until count) {
                    if (!context.roomForCell()) break
                    cells += cell(c, row, columns.getOrNull(column + i), template?.let { parts(it, table, r, column + i, rows.size, columns.size) }.orEmpty(), columns.size - column - i, rows.size - r)
                }
                column += count
            }
            TableRow(height, cells)
        }
        return TableElement(frame, widths, grid)
    }

    private fun cell(c: XmlNode, row: XmlNode, column: XmlNode?, template: List<String>, columnsLeft: Int, rowsLeft: Int): TableCell {
        val name = c["style-name"] ?: row["default-cell-style-name"]?.takeIf { it.isNotEmpty() } ?: column?.get("default-cell-style-name")
        val look = styles.chain("table-cell", name) + template.flatMap { styles.chain("table-cell", it) } + styles.default("table-cell") + styles.default("graphic")
        fun border(side: String) = OdpFills.border(look.firstNotNullOfOrNull { s -> s.children.firstNotNullOfOrNull { it["border-$side"] ?: it["border"] } })
        return TableCell(
            text.body(c, look, outline = false),
            (c.long("number-columns-spanned") ?: 1).coerceIn(1, maxOf(1, columnsLeft).toLong()).toInt(),
            (c.long("number-rows-spanned") ?: 1).coerceIn(1, maxOf(1, rowsLeft).toLong()).toInt(),
            // lo sfondo sta in un posto o nell'altro secondo il programma: vale il più vicino alla cella
            look.firstNotNullOfOrNull { s ->
                if (s.child("graphic-properties")?.get("fill").let { it != null && it != "none" }) OdpFills.fill(listOf(s), "graphic-properties", styles, context.file)
                else listOf(s).anyProperty("background-color")?.let { OdfUnits.color(it) }
            },
            border("left"), border("right"), border("top"), border("bottom"),
        )
    }

    /** Gli stili di cella che un modello dà a una posizione, uno sopra l'altro: quello di tutto il corpo è in fondo. Quelli che la tabella non chiede non valgono. */
    private fun parts(template: XmlNode, table: XmlNode, row: Int, column: Int, rows: Int, columns: Int): List<String> {
        fun wanted(part: String) = table["use-$part-styles"] == "true"
        val names = buildList {
            if (row == 0 && wanted("first-row")) add("first-row")
            if (row == rows - 1 && wanted("last-row")) add("last-row")
            if (column == 0 && wanted("first-column")) add("first-column")
            if (column == columns - 1 && wanted("last-column")) add("last-column")
            // le strisce si contano dopo l'intestazione
            if (wanted("banding-rows")) add(if ((row - if (wanted("first-row")) 1 else 0) % 2 == 0) "odd-rows" else "even-rows")
            if (wanted("banding-columns")) add(if (column % 2 == 0) "odd-columns" else "even-columns")
            add("body")
        }
        return names.mapNotNull { template.child(it)?.get("style-name") }
    }

    private fun repeated(n: XmlNode, attribute: String) = (n.long(attribute) ?: 1).coerceIn(1, MAX_ROWS.toLong()).toInt()

    companion object {
        private const val MAX_COLUMNS = 500
        private const val MAX_ROWS = 2000

        /** Righe o colonne di una tabella, anche quelle raccolte in intestazioni e gruppi. */
        fun inside(table: XmlNode, name: String): List<XmlNode> = table.children.flatMap { c ->
            if (c.name == name) listOf(c) else if (c.name.startsWith("table-row") || c.name.startsWith("table-column") || c.name.startsWith("table-header")) inside(c, name) else emptyList()
        }
    }
}
