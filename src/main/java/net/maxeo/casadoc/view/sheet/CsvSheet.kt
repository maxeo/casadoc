package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/**
 * Tabelle scritte come testo (csv, tsv, psv, ssv). All'apertura si scorre il file e si segna dove comincia ogni pezzo; un file grande
 * diventa più fogli, e in memoria c'è solo quello che si guarda.
 */
object CsvSheet {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = workbook(file, name).let { book ->
        try {
            SheetPage(book)
        } catch (e: Throwable) {
            book.close()
            throw e
        }
    }

    internal fun workbook(file: File, name: String, pieceCells: Int = PlainCells.pieceCells): Workbook = workbook(file.content(), name, pieceCells)

    internal fun workbook(file: Content, name: String, pieceCells: Int = PlainCells.pieceCells): Workbook {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        val input = file.input()
        try {
            val format = CsvFormat.detect(input, FileTypes.extensionOf(name))
            val pieces = pieces(input, format, pieceCells)
            val header = hasHeader(input, format)
            if (pieces.size == 1) return Workbook(listOf(name.substringBeforeLast('.').ifEmpty { name }), file = input) { read(input, format, pieces[0], header, false) }
            val names = pieces.map { tr(R.string.office_rows, Formats.number(it.firstRow), Formats.number(it.firstRow + it.rows - 1)) }
            val warning = tr(R.string.office_csv_split, pieces.size)
            val finder = SheetFinder { query, from, stopped, found -> find(file, format, pieces, header, TextMatcher(query), from, stopped, found) }
            return Workbook(names, warnings = listOf(warning), file = input, finder = finder) { read(input, format, pieces[it], header, it > 0) }
        } catch (e: Throwable) {
            input.close()
            throw e
        }
    }

    /** Righe intere del file, dal byte [start]. */
    private class Piece(val start: Long, val firstRow: Long, val rows: Int)

    private fun pieces(file: ContentInput, format: CsvFormat, pieceCells: Int): List<Piece> {
        val out = ArrayList<Piece>()
        val cells = CsvTokenizer(file, format)
        var start = format.start
        var firstRow = 1L
        var rows = 0
        var count = 0
        while (cells.next()) {
            count++
            if (!cells.endsRow) continue
            rows++
            // una riga di posto, per ripetere l'intestazione
            if (count >= pieceCells || rows >= Sheet.MAX_ROWS - 1 || cells.position - start >= PIECE_BYTES) {
                out += Piece(start, firstRow, rows)
                start = cells.position
                firstRow += rows
                rows = 0
                count = 0
            }
        }
        if (rows > 0) out += Piece(start, firstRow, rows)
        return out.ifEmpty { throw UnreadableException(tr(R.string.common_file_empty)) }
    }

    /**
     * La prima riga è un'intestazione se ha un testo in ogni cella e, sotto almeno uno di questi testi, ci sono solo numeri, date,
     * codici o indirizzi: due righe di nomi non bastano per dirlo.
     */
    private fun hasHeader(file: ContentInput, format: CsvFormat): Boolean {
        val cells = CsvTokenizer(file, format)
        val titles = ArrayList<String>()
        while (cells.next()) {
            titles += cells.text().trim()
            if (cells.endsRow || titles.size == Sheet.MAX_COLUMNS) break
        }
        if (titles.dropLastWhile { it.isEmpty() }.any { it.isEmpty() || isData(it) }) return false
        val filled = IntArray(titles.size)
        val data = IntArray(titles.size)
        var row = 0
        var column = 0
        while (row < SAMPLE_ROWS && cells.next()) {
            if (column < titles.size && cells.length > 0) {
                filled[column]++
                if (isData(cells.text())) data[column]++
            }
            column++
            if (cells.endsRow) {
                row++
                column = 0
            }
        }
        return titles.indices.any { titles[it].isNotEmpty() && filled[it] > 0 && data[it] == filled[it] }
    }

    private fun isData(text: String) = text.isNotEmpty() && (PlainCells.isNumber(text) || '@' in text || text.count { it.isDigit() } * 2 >= text.length)

    /** Conta nei pezzi quello che [read] mostrerebbe, senza costruirli, cominciando da quello dopo [from]. */
    private fun find(
        file: Content, format: CsvFormat, pieces: List<Piece>, header: Boolean, matcher: TextMatcher, from: Int,
        stopped: () -> Boolean, found: (sheet: Int, count: Int) -> Unit,
    ) = file.input().use { input ->
        var cellsRead = 0

        fun count(start: Long, rows: Int): Int {
            val cells = CsvTokenizer(input, format, start)
            var total = 0
            var row = 0
            var column = 0
            while (row < rows && cells.next()) {
                if (++cellsRead and 0x3FFF == 0 && stopped()) break
                if (++column <= Sheet.MAX_COLUMNS && cells.length > 0) total += cells.count(matcher)
                if (!cells.endsRow) continue
                row++
                column = 0
            }
            return total
        }

        // l'intestazione si ripete in testa a ogni pezzo dopo il primo, e lì la ricerca la trova
        val title = if (header) count(format.start, 1) else 0
        for (i in pieces.indices) {
            val n = (from + 1 + i) % pieces.size
            if (stopped()) break
            val total = count(pieces[n].start, pieces[n].rows) + if (n > 0) title else 0
            if (!stopped()) found(n, minOf(total, SheetSearch.MAX_HITS))
        }
    }

    private fun read(file: ContentInput, format: CsvFormat, piece: Piece, header: Boolean, repeatHeader: Boolean): Sheet {
        val sheet = SheetBuilder(STYLES)
        val widths = ColumnWidths()
        val pool = TextPool()

        fun rows(cells: CsvTokenizer, first: Int, count: Int, title: Boolean) {
            var row = first
            var column = 0
            var lines = 1
            while (row < first + count && cells.next()) {
                column++
                if (cells.length > 0) {
                    val text = pool.of(cells.text().take(PlainCells.MAX_TEXT))
                    val breaks = if ('\n' in text) text.count { it == '\n' } else 0
                    lines = maxOf(lines, minOf(breaks + 1, MAX_LINES))
                    sheet.text(row, column, text, if (title) HEADER else if (breaks > 0) WRAPPED else if (PlainCells.isNumber(text)) RIGHT else NORMAL)
                    widths.add(column, text)
                }
                if (!cells.endsRow) continue
                if (lines > 1) sheet.rowHeight(row, (lines * LINE + 3).toDouble())
                row++
                column = 0
                lines = 1
            }
        }

        val above = if (header && repeatHeader) 1 else 0
        sheet.repeatsHeader = above > 0
        sheet.rowShift = (piece.firstRow - 1 - above).toInt()
        if (above > 0) rows(CsvTokenizer(file, format), 1, 1, true)
        val cells = CsvTokenizer(file, format, piece.start)
        if (header && !repeatHeader) rows(cells, 1, 1, true)
        val done = if (header && !repeatHeader) 1 else 0
        rows(cells, 1 + above + done, piece.rows - done, false)
        widths.apply(sheet)
        return sheet.build()
    }

    private const val PIECE_BYTES = 32L shl 20
    private const val SAMPLE_ROWS = 50
    private const val LINE = 18
    private const val MAX_LINES = 8

    private const val NORMAL = 0
    private const val RIGHT = 1
    private const val HEADER = 2
    private const val WRAPPED = 3
    private val STYLES = listOf(CellStyle.DEFAULT, CellStyle(horizontalAlign = "right"), CellStyle(bold = true), CellStyle(wrap = true, verticalAlign = "top"))
}
