package net.maxeo.casadoc.edit

import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.view.sheet.CsvFormat
import java.io.File

/**
 * Una tabella CSV da modificare. Di ogni cella si tiene anche com'è scritta nel file: quello che non si tocca torna uguale,
 * virgolette e a capo compresi. Non cambia mai: ogni modifica dà una tabella nuova, che con quella di prima ha in comune il resto.
 */
class CsvTable private constructor(
    val separator: Char,
    /** La riga `sep=;` di Excel, se c'è. */
    private val head: String,
    private val rows: List<Row>,
    private val newline: String,
    /** È nata vuota: le righe e le colonne in fondo mai riempite non si scrivono. */
    private val blank: Boolean,
) {
    private class Cell(val text: String, val raw: String)
    private class Row(val cells: List<Cell>, val end: String) {
        val empty get() = cells.all { it.raw.isEmpty() }
    }

    val rowCount get() = rows.size
    val columnCount = rows.maxOfOrNull { it.cells.size } ?: 0

    /** Le caselle scritte: una riga può averne meno delle colonne. */
    val cellCount get() = rows.sumOf { it.cells.size }

    operator fun get(row: Int, column: Int): String = rows.getOrNull(row)?.cells?.getOrNull(column)?.text.orEmpty()

    /** Il file intero. */
    fun text(): String = buildString {
        append(head)
        val filled = if (blank) rows.dropLastWhile { it.empty } else rows
        val width = if (blank) filled.maxOfOrNull { r -> r.cells.indexOfLast { it.raw.isNotEmpty() } + 1 } ?: 0 else Int.MAX_VALUE
        for (r in filled) {
            r.cells.take(width).forEachIndexed { i, c ->
                if (i > 0) append(separator)
                append(c.raw)
            }
            append(r.end)
        }
    }

    fun set(row: Int, column: Int, text: String): CsvTable {
        if (this[row, column] == text || row !in rows.indices) return this
        val cells = rows[row].cells.toMutableList()
        while (cells.size <= column) cells += EMPTY
        cells[column] = Cell(text, written(text, cells[column].raw.startsWith('"')))
        return with(rows.toMutableList().also { it[row] = Row(cells, rows[row].end) })
    }

    private fun written(text: String, quoted: Boolean) =
        if (quoted || text.any { it == separator || it == '"' || it == '\n' || it == '\r' }) "\"${text.replace("\"", "\"\"")}\"" else text

    fun insertRow(at: Int): CsvTable {
        val new = rows.toMutableList()
        val last = new.lastOrNull()
        var end = newline
        // il file non finiva con un a capo: continua a non averlo
        if (at == new.size && last != null && last.end.isEmpty()) {
            new[new.lastIndex] = Row(last.cells, newline)
            end = ""
        }
        new.add(at, Row(List(maxOf(1, columnCount)) { EMPTY }, end))
        return with(new)
    }

    fun deleteRow(at: Int): CsvTable {
        val new = rows.toMutableList()
        val gone = new.removeAt(at)
        if (gone.end.isEmpty() && new.isNotEmpty()) new[new.lastIndex] = Row(new.last().cells, "")
        return with(new)
    }

    fun insertColumn(at: Int): CsvTable = if (rows.isEmpty()) insertRow(0) else with(rows.map { r ->
        // le righe più corte lì non hanno niente da spostare
        if (at < r.cells.size || r.cells.size == columnCount) Row(r.cells.toMutableList().also { it.add(at, EMPTY) }, r.end) else r
    })

    fun deleteColumn(at: Int): CsvTable = if (columnCount <= 1) with(emptyList()) else with(rows.map { r ->
        if (at < r.cells.size) Row(r.cells.toMutableList().also { it.removeAt(at) }.ifEmpty { listOf(EMPTY) }, r.end) else r
    })

    private fun with(new: List<Row>) = CsvTable(separator, head, new, newline, blank)

    companion object {
        /** Oltre, si modifica come testo. */
        const val MAX_CELLS = 20_000
        const val MAX_COLUMNS = 100
        private const val MAX_BROKEN = 50
        private val EMPTY = Cell("", "")

        /** Una tabella nuova, con qualche casella già pronta. */
        fun empty(separator: Char) = CsvTable(separator, "", List(5) { Row(List(3) { EMPTY }, "\n") }, "\n", blank = true)

        /** Il separatore di [file], o quello solito della sua estensione; null se le colonne sono fatte con gli spazi. */
        fun separatorOf(file: File, extension: String): Char? {
            val found = file.content().input().use { CsvFormat.detect(it, extension).separator }
            return when {
                found == ' '.code -> null
                found != 0 -> found.toChar()
                extension == "tsv" || extension == "tab" -> '\t'
                extension == "psv" -> '|'
                extension == "ssv" -> null
                else -> ';'
            }
        }

        /** Legge [raw] con le stesse regole del visore (view/sheet/CsvTokenizer); null se è troppo grande per la griglia. */
        fun parse(raw: String, separator: Char): CsvTable? {
            if (raw.isEmpty()) return empty(separator)
            val head = Regex("^sep=[^\r\n](\r\n|\r|\n|$)", RegexOption.IGNORE_CASE).find(raw)?.value.orEmpty()
            val rows = ArrayList<Row>()
            var cells = ArrayList<Cell>()
            var count = 0
            var broken = 0
            var at = head.length
            while (at < raw.length || cells.isNotEmpty()) {
                val start = at
                val text = StringBuilder()
                if (raw.getOrNull(at) == '"') {
                    val close = quoted(raw, at + 1, text)
                    // virgolette mai chiuse: erano solo un segno
                    if (close < 0) {
                        text.setLength(0)
                        if (++broken > MAX_BROKEN) return null
                        text.append('"')
                        at++
                    } else at = close
                }
                while (at < raw.length && raw[at] != separator && raw[at] != '\n' && raw[at] != '\r') text.append(raw[at++])
                cells += Cell(text.toString(), raw.substring(start, at))
                if (++count > MAX_CELLS || cells.size > MAX_COLUMNS) return null
                if (raw.getOrNull(at) == separator) {
                    at++
                    continue
                }
                val end = if (raw.startsWith("\r\n", at)) "\r\n" else raw.substring(at, minOf(at + 1, raw.length))
                at += end.length
                rows += Row(cells, end)
                cells = ArrayList()
            }
            val newline = rows.map { it.end }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: head.takeLastWhile { it == '\r' || it == '\n' }.ifEmpty { "\n" }
            return CsvTable(separator, head, rows, newline, blank = false)
        }

        /** Mette in [text] quello che c'è fra le virgolette e dà dove finiscono, o -1. */
        private fun quoted(raw: String, from: Int, text: StringBuilder): Int {
            var i = from
            while (i < raw.length) {
                if (raw[i] == '"') {
                    if (raw.getOrNull(i + 1) != '"') return i + 1
                    i++
                }
                text.append(raw[i++])
            }
            return -1
        }

        /** Il nome di una colonna: A, B… Z, AA. */
        fun columnName(index: Int): String = if (index < 26) ('A' + index).toString() else columnName(index / 26 - 1) + ('A' + index % 26)
    }
}
