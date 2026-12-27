package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.ColumnWidths
import net.maxeo.casadoc.view.sheet.PlainCells
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.TextPool
import net.maxeo.casadoc.view.sheet.Workbook
import java.io.File

/** Database SQLite, letti dal formato del file: un foglio con l'elenco delle tabelle e uno per tabella (di più se è grande). */
object DatabaseReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = workbook(file).let { book ->
        try {
            SheetPage(book)
        } catch (e: Throwable) {
            book.close()
            throw e
        }
    }

    internal fun workbook(file: File, pieceCells: Int = PlainCells.PIECE_CELLS, maxPages: Int = MAX_PAGES): Workbook = workbook(file.content(), pieceCells, maxPages)

    internal fun workbook(file: Content, pieceCells: Int = PlainCells.PIECE_CELLS, maxPages: Int = MAX_PAGES): Workbook {
        val database = SqliteFile.open(file)
        try {
            return Contents(database, pieceCells, maxPages).workbook()
        } catch (e: Throwable) {
            database.close()
            throw if (e is IndexOutOfBoundsException) SqliteFile.damaged() else e
        }
    }

    /** Quante pagine si scorrono all'apertura per contare le righe, in tutto il file. */
    private const val MAX_PAGES = 100_000

    /** Una voce dell'elenco: tabella, vista o tabella virtuale. */
    private class Item(val name: String, val sql: String, val rows: String, val rowCount: Long?)

    /** Un pezzo di tabella, che diventa un foglio; [before] sono le righe dei pezzi prima. */
    private class Piece(val table: SqliteTable, val tree: SqliteTree, val steps: IntRange, val before: Int = 0)

    private class Contents(private val database: SqliteFile, private val pieceCells: Int, private var pages: Int) {
        private val leastPages = minOf(MIN_PAGES, pages)
        private val items = ArrayList<Item>()
        private val pieces = ArrayList<Piece>()
        private val names = arrayListOf(tr(R.string.data_tables))
        private val warnings = ArrayList<String>()

        fun workbook(): Workbook {
            val schema = SqliteTree(database, 1)
            if (schema.damaged && schema.rowCount == 0L) throw SqliteFile.damaged()
            val rows = ArrayList<List<Any?>>()
            schema.read(0 until schema.stepCount) { _, values -> if (values.size >= 5 && values[0] in KINDS && rows.size <= MAX_TABLES) rows += values }
            // le tabelle sqlite_… sono di servizio
            val shown = rows.filter { !it[1].toString().startsWith("sqlite_") }.take(MAX_TABLES)
            if (rows.size > MAX_TABLES) warnings += tr(R.string.data_too_many_tables, MAX_TABLES)
            if (schema.damaged) warnings += tr(R.string.data_table_list_damaged)
            shown.forEachIndexed { i, row -> add(row, shown.size - i) }
            return Workbook(names, warnings = warnings, file = database) { i ->
                try {
                    if (i == 0) list() else read(pieces[i - 1])
                } catch (_: IndexOutOfBoundsException) {
                    throw SqliteFile.damaged()
                }
            }
        }

        private fun add(row: List<Any?>, left: Int) {
            val name = row[1].toString()
            val sql = row[4] as? String ?: ""
            val root = (row[3] as? Long)?.toInt() ?: 0
            if (row[0] == "view" || root == 0) {
                items += Item(name, sql, tr(if (row[0] == "view") R.string.data_view else R.string.data_virtual), null)
                return
            }
            val table = SqliteTable.parse(sql)
            if (table == null) {
                items += Item(name, sql, "", null)
                warnings += tr(R.string.data_table_unreadable, name)
                return
            }
            // le pagine da scorrere si dividono fra le tabelle, perché la prima non se le prenda tutte
            val tree = SqliteTree(database, root, maxOf(leastPages, pages / left))
            pages -= tree.pagesRead
            items += Item(name, sql, "", tree.rowCount)
            if (tree.truncated) warnings += trCount(R.plurals.data_table_large, Formats.quantity(tree.rowCount), name, count(tree.rowCount))
            if (tree.damaged) warnings += tr(R.string.data_table_damaged, name)
            split(name, table, tree)
        }

        private fun split(name: String, table: SqliteTable, tree: SqliteTree) {
            val most = minOf(maxOf(1, pieceCells / table.columns.size), Sheet.MAX_ROWS - 1)
            if (tree.rowCount <= most) {
                names += name
                pieces += Piece(table, tree, 0 until tree.stepCount)
                return
            }
            var from = 0
            var rows = 0
            var first = 1L
            for (step in 0 until tree.stepCount) {
                rows += tree.rowsAt(step)
                val last = step == tree.stepCount - 1
                if (!last && rows + tree.rowsAt(step + 1) <= most) continue
                names += "$name ${count(first)}–${count(first + rows - 1)}"
                pieces += Piece(table, tree, from..step, (first - 1).toInt())
                from = step + 1
                first += rows
                rows = 0
            }
        }

        private fun list(): Sheet {
            val sheet = SheetBuilder(STYLES)
            val widths = ColumnWidths()
            listOf(R.string.common_name, R.string.data_rows, R.string.data_creation_command).forEachIndexed { i, title -> sheet.text(1, i + 1, tr(title), HEADER) }
            items.forEachIndexed { i, item ->
                val row = i + 2
                sheet.text(row, 1, item.name, TOP)
                widths.add(1, item.name)
                if (item.rowCount != null) sheet.number(row, 2, item.rowCount.toDouble(), COUNT) else sheet.text(row, 2, item.rows, KIND)
                sheet.text(row, 3, item.sql, WRAPPED)
                val lines = item.sql.lineSequence().sumOf { it.length / SQL_CHARACTERS + 1 }
                if (lines > 1) sheet.rowHeight(row, minOf(lines, MAX_LINES) * 18.0 + 3)
            }
            widths.apply(sheet)
            sheet.columnWidth(2, 2, 80.0)
            sheet.columnWidth(3, 3, 520.0)
            return sheet.build()
        }

        private fun read(piece: Piece): Sheet {
            val sheet = SheetBuilder(STYLES)
            val widths = ColumnWidths()
            val pool = TextPool()
            val columns = piece.table.columns
            sheet.repeatsHeader = true
            sheet.rowShift = piece.before
            columns.forEachIndexed { i, c ->
                sheet.text(1, i + 1, c.name, HEADER)
                widths.add(i + 1, c.name + " ")
            }
            var row = 1
            piece.tree.read(piece.steps) { rowId, values ->
                row++
                piece.table.arrange(rowId, values).forEachIndexed { i, value ->
                    val column = i + 1
                    fun text(text: String, style: Int) {
                        sheet.text(row, column, text, style)
                        widths.add(column, text)
                    }
                    when (value) {
                        null -> if (columns[i].virtual) text(tr(R.string.data_computed), NOTE)
                        // oltre le 15 cifre un numero di Excel le perde
                        is Long -> if (Math.abs(value) < 1_000_000_000_000_000 && value != Long.MIN_VALUE) {
                            sheet.number(row, column, value.toDouble(), INTEGER)
                            widths.add(column, value.toString())
                        } else text(value.toString(), LONG)
                        is Double -> if (value.isInfinite()) text(if (value > 0) "∞" else "-∞", LONG) else {
                            sheet.number(row, column, value)
                            widths.add(column, value.toString().take(12))
                        }
                        is SqliteBlob -> text("(${Formats.size(value.size)})", NOTE)
                        else -> text(pool.of(value as String), TEXT)
                    }
                }
            }
            widths.apply(sheet)
            return sheet.build()
        }
    }

    private fun count(n: Long) = Formats.number(n)

    private val KINDS = setOf<Any?>("table", "view")
    private const val MAX_TABLES = 500
    private const val MIN_PAGES = 100
    private const val SQL_CHARACTERS = 72
    private const val MAX_LINES = 15

    private const val TEXT = 0
    private const val HEADER = 1
    private const val INTEGER = 2
    private const val LONG = 3
    private const val NOTE = 4
    private const val TOP = 5
    private const val COUNT = 6
    private const val WRAPPED = 7
    private const val KIND = 8
    private val STYLES = listOf(
        CellStyle.DEFAULT, CellStyle(bold = true, fillColor = "#E8EEF7"), CellStyle("0"), CellStyle(horizontalAlign = "right"),
        CellStyle(italic = true, fontColor = "#777777", horizontalAlign = "right"),
        // quelli dell'elenco: senza «a capo» un testo sta sempre a metà della riga
        CellStyle(wrap = true, verticalAlign = "top"), CellStyle("#,##0", wrap = true, verticalAlign = "top"), CellStyle(wrap = true, verticalAlign = "top"),
        CellStyle(italic = true, fontColor = "#777777", horizontalAlign = "right", wrap = true, verticalAlign = "top"),
    )
}
