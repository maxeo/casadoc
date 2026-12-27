package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.PlainCells
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Un foglio come lo si trova scorrendo il file; [cells] sono quelle con qualcosa dentro. */
internal class OdsTable(val name: String, val hidden: Boolean) {
    var cells = 0L
}

/**
 * Scorre i fogli, che in OpenDocument stanno tutti in fila nello stesso XML: ne legge uno solo, il numero [wanted] o se è negativo il
 * primo che si vede, e degli altri conta le celle. Con [alone] si ferma appena l'ha letto.
 */
internal class OdsContent(private val styles: OdsStyles, private val wanted: Int, private val maxCells: Int, private val alone: Boolean) : DefaultHandler() {
    val tables = ArrayList<OdsTable>()

    /** Il foglio letto. */
    var sheet: Sheet? = null
        private set

    /** Se ci sono grafici, immagini o disegni. */
    var pictures = false
        private set

    /** Una cella della riga che si sta leggendo, uguale per [repeat] colonne. */
    private class Pending(val column: Int, val repeat: Int, val styleName: String?) {
        var type = Type.BLANK
        var number = 0.0
        var kind = OdsKind.OTHER
        var text = ""
        var link: String? = null
        var note = ""
        var formula = false
        var rows = 1
        var columns = 1
    }

    private enum class Type { BLANK, TEXT, NUMBER, BOOLEAN, ERROR }

    /** Righe di fila alte uguali; 0 se sono nascoste. */
    private class Run(val first: Int, val count: Int, val size: Double)

    private var reading = false
    private var found = false
    private var skipping = 0
    private var builder = SheetBuilder()
    private var row = 1
    private var column = 1
    private var rowRepeat = 1
    private var rowStyle: String? = null
    private val pending = ArrayList<Pending>()
    private var inRow = 0L
    private var emitted = 0
    private var merged = 0
    private var lastUsed = 0
    private val heights = ArrayList<Run>()
    private var nextColumn = 1
    private val columnRuns = ArrayList<Run>()
    private val columnStyles = ArrayList<Pair<Int, String?>>()

    private var cell: Pending? = null
    private var paragraphs = 0
    private var insideText = 0
    private var inNote = false
    private val text = StringBuilder()
    private val note = StringBuilder()

    fun read(input: InputStream) {
        try {
            input.use { Xml.read(it, this) }
        } catch (_: OdsStyles.Enough) {
        }
    }

    override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
        if (skipping > 0 || uri == DRAWING || localName in IGNORED) {
            if (skipping++ == 0 && (uri == DRAWING || localName == "shapes")) pictures = true
            return
        }
        if (uri == TABLE) when (localName) {
            "table" -> startTable(a)
            "table-column" -> if (reading) startColumn(a)
            "table-row" -> startRow(a)
            "table-cell", "covered-table-cell" -> startCell(a, localName[0] == 'c')
        } else if (cell != null) when (localName) {
            "annotation" -> inNote = true
            "p", "h" -> {
                if (inNote) { if (note.isNotEmpty()) note.append('\n') } else if (paragraphs++ > 0) text.append('\n')
                insideText++
            }
            "s" -> repeat(a.getValue(TEXT, "c")?.toIntOrNull()?.coerceIn(1, 1000) ?: 1) { target().append(' ') }
            "tab" -> target().append('\t')
            "line-break" -> target().append('\n')
            "a" -> if (cell!!.link == null) cell!!.link = a.getValue(XLINK, "href")
        }
    }

    private fun target() = if (inNote) note else text

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (insideText == 0 || skipping > 0) return
        val out = target()
        if (out.length > PlainCells.MAX_TEXT) return
        // come in HTML: gli spazi di fila valgono uno solo, quelli veri sono elementi a parte
        for (i in start until start + length) {
            val c = ch[i]
            if (c != ' ' && c != '\n' && c != '\t' && c != '\r') out.append(c)
            else if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
        }
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        if (skipping > 0) {
            skipping--
            return
        }
        if (uri == TABLE) when (localName) {
            "table" -> endTable()
            "table-row" -> endRow()
            "table-cell", "covered-table-cell" -> endCell()
        } else when (localName) {
            "annotation" -> inNote = false
            "p", "h" -> if (insideText > 0) insideText--
        }
    }

    private fun startTable(a: Attributes) {
        val hidden = styles.isHidden(a.getValue(TABLE, "style-name"))
        tables += OdsTable(a.getValue(TABLE, "name") ?: tr(R.string.office_sheet), hidden)
        reading = !found && (if (wanted < 0) !hidden else tables.size - 1 == wanted)
        row = 1
        if (!reading) return
        found = true
        builder = SheetBuilder(styles.cells)
    }

    private fun startColumn(a: Attributes) {
        val count = repeat(a, "number-columns-repeated", Sheet.MAX_COLUMNS)
        val shown = (a.getValue(TABLE, "visibility") ?: "visible") == "visible"
        columnRuns += Run(nextColumn, count, if (shown) styles.width(a.getValue(TABLE, "style-name")) ?: Sheet.DEFAULT_COLUMN_WIDTH else 0.0)
        nextColumn = minOf(nextColumn + count, Sheet.MAX_COLUMNS + 1)
        columnStyles += nextColumn - 1 to a.getValue(TABLE, "default-cell-style-name")
    }

    private fun startRow(a: Attributes) {
        rowRepeat = repeat(a, "number-rows-repeated", Sheet.MAX_ROWS)
        rowStyle = a.getValue(TABLE, "default-cell-style-name")
        column = 1
        inRow = 0
        if (!reading) return
        pending.clear()
        val shown = (a.getValue(TABLE, "visibility") ?: "visible") == "visible"
        heights += Run(row, rowRepeat, if (shown) styles.height(a.getValue(TABLE, "style-name")) ?: Sheet.DEFAULT_ROW_HEIGHT else 0.0)
    }

    private fun repeat(a: Attributes, name: String, most: Int) = a.getValue(TABLE, name)?.toIntOrNull()?.coerceIn(1, most) ?: 1

    private fun startCell(a: Attributes, covered: Boolean) {
        val times = repeat(a, "number-columns-repeated", Sheet.MAX_COLUMNS)
        val type = a.getValue(OFFICE, "value-type")
        if (!covered && type != null) inRow += times
        val at = column
        column = minOf(column + times, Sheet.MAX_COLUMNS + 1)
        // le celle coperte da una unita possono avere un valore, che non si vede
        if (!reading || covered || at > Sheet.MAX_COLUMNS) return
        val style = a.getValue(TABLE, "style-name") ?: rowStyle ?: columnStyles.firstOrNull { at <= it.first }?.second
        val c = Pending(at, column - at, style)
        cell = c
        paragraphs = 0
        insideText = 0
        inNote = false
        text.setLength(0)
        note.setLength(0)
        c.rows = repeat(a, "number-rows-spanned", Sheet.MAX_ROWS)
        c.columns = repeat(a, "number-columns-spanned", Sheet.MAX_COLUMNS)
        c.formula = a.getValue(TABLE, "formula") != null

        fun number(value: Double?, kind: OdsKind) {
            if (value == null || !value.isFinite()) return
            c.type = Type.NUMBER
            c.number = value
            c.kind = kind
        }
        when (type) {
            "float" -> number(a.getValue(OFFICE, "value")?.toDoubleOrNull(), OdsKind.OTHER)
            "percentage" -> number(a.getValue(OFFICE, "value")?.toDoubleOrNull(), OdsKind.PERCENT)
            "currency" -> number(a.getValue(OFFICE, "value")?.toDoubleOrNull(), OdsKind.CURRENCY)
            "date" -> a.getValue(OFFICE, "date-value").orEmpty().let { number(date(it), if ('T' in it) OdsKind.DATE_TIME else OdsKind.DATE) }
            "time" -> number(duration(a.getValue(OFFICE, "time-value").orEmpty()), OdsKind.TIME)
            "boolean" -> {
                c.type = Type.BOOLEAN
                c.number = if (a.getValue(OFFICE, "boolean-value") == "true") 1.0 else 0.0
            }
            "string" -> c.text = a.getValue(OFFICE, "string-value").orEmpty()
        }
        // gli errori delle formule LibreOffice li dice in un attributo suo, Excel li scrive e basta
        if ((0 until a.length).any { a.getLocalName(it) == "value-type" && a.getURI(it) != OFFICE && a.getValue(it) == "error" }) c.type = Type.ERROR
    }

    private fun endCell() {
        val c = cell ?: return
        cell = null
        if (text.isNotEmpty() || c.text.isEmpty()) c.text = text.toString()
        c.note = note.toString().trim()
        if (c.type == Type.BLANK && c.text.isNotEmpty()) c.type = if (c.formula && c.text in ERRORS) Type.ERROR else Type.TEXT
        pending += c
    }

    private fun endRow() {
        tables.lastOrNull()?.let { it.cells += inRow * rowRepeat }
        if (reading) {
            // uno sfondo su righe o colonne vuote fino in fondo al foglio si taglia: si vede lo stesso per un bel pezzo
            val empty = pending.all { it.type == Type.BLANK && it.note.isEmpty() && it.rows == 1 && it.columns == 1 }
            val rows = minOf(rowRepeat, Sheet.MAX_ROWS - row + 1, if (empty) BLANK_ROWS else Int.MAX_VALUE)
            val useful = pending.filter { it.type != Type.BLANK || it.note.isNotEmpty() || styles.cells[styles.cell(it.styleName, it.kind)].hasVisibleBox || it.rows > 1 || it.columns > 1 }
            // raggiunto il limite di celle il foglio è chiuso
            if (useful.isNotEmpty()) for (r in row until row + rows) for (c in useful) if (reading) emit(r, c, c === pending.last()) else return
        }
        row = minOf(row.toLong() + rowRepeat, Sheet.MAX_ROWS + 1L).toInt()
    }

    private fun emit(row: Int, c: Pending, last: Boolean) {
        val style = styles.cell(c.styleName, c.kind)
        if ((c.rows > 1 || c.columns > 1) && merged++ >= maxCells) return full()
        if (c.rows > 1 || c.columns > 1) builder.merge(CellRange(row, c.column, minOf(row + c.rows - 1, Sheet.MAX_ROWS), minOf(c.column + c.columns - 1, Sheet.MAX_COLUMNS)))
        if (c.type == Type.BLANK && c.note.isEmpty() && !styles.cells[style].hasVisibleBox) return
        lastUsed = row
        for (column in c.column until c.column + if (last && c.type == Type.BLANK) minOf(c.repeat, BLANK_COLUMNS) else c.repeat) {
            if (emitted++ >= maxCells) return full()
            when (c.type) {
                Type.BLANK -> builder.blank(row, column, style)
                Type.TEXT -> builder.text(row, column, c.text, style)
                Type.NUMBER -> builder.number(row, column, c.number, style)
                Type.BOOLEAN -> builder.boolean(row, column, c.number != 0.0, style)
                Type.ERROR -> builder.error(row, column, c.text.ifEmpty { "#VALUE!" }, style)
            }
            c.link?.let { builder.links[CellName.key(row, column)] = it }
            if (c.note.isNotEmpty()) {
                builder.notes[CellName.key(row, column)] = c.note
                builder.extend(row, column)
            }
        }
    }

    private fun full() {
        builder.truncated = true
        finish()
        reading = false
        if (alone) throw OdsStyles.Enough
    }

    private fun endTable() {
        if (!reading) return
        reading = false
        finish()
        if (alone) throw OdsStyles.Enough
    }

    private fun finish() {
        // la misura solita non è scritta: è quella di più righe, e di più colonne
        usual(heights)?.let { builder.defaultRowHeight = it }
        usual(columnRuns)?.let { builder.defaultColumnWidth = it }
        for (run in columnRuns) builder.columnWidth(run.first, run.first + run.count - 1, run.size)
        val end = lastUsed + EXTRA_ROWS
        for (run in heights) for (r in run.first..minOf(run.first + run.count - 1, end, Sheet.MAX_ROWS)) builder.rowHeight(r, run.size)
        sheet = builder.build()
        builder = SheetBuilder()
    }

    private fun usual(runs: List<Run>): Double? = runs.filter { it.size > 0 }.groupBy { it.size }.maxByOrNull { (_, same) -> same.sumOf { it.count.toLong() } }?.key

    companion object {
        private const val OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
        private const val TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
        private const val TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
        private const val DRAWING = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
        private const val XLINK = "http://www.w3.org/1999/xlink"

        /** Dentro ci sono altre celle e altri testi, che non sono del foglio. */
        private val IGNORED = setOf("tracked-changes", "shapes", "forms", "dde-links", "table-source", "scenario")
        private val ERRORS = setOf("#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A")
        private const val BLANK_ROWS = 500
        private const val BLANK_COLUMNS = 60
        private const val EXTRA_ROWS = 100
        private val EPOCH: LocalDateTime = LocalDateTime.of(1899, 12, 30, 0, 0)
        private val DURATION = Regex("(-?)P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:[.,]\\d+)?)S)?)?")

        /** Una data scritta per esteso, nel conto dei giorni di Excel, che ha un 29 febbraio 1900 mai esistito. */
        internal fun date(text: String): Double? = try {
            val date = if ('T' in text) LocalDateTime.parse(text.removeSuffix("Z")) else LocalDate.parse(text).atStartOfDay()
            val days = ChronoUnit.MILLIS.between(EPOCH, date) / 86_400_000.0
            if (days >= 1 && days < 61) days - 1 else days
        } catch (_: DateTimeParseException) {
            null
        }

        /** `PT12H30M00S` in giorni. */
        internal fun duration(text: String): Double? {
            val (minus, days, hours, minutes, seconds) = DURATION.matchEntire(text)?.destructured ?: return null
            fun n(s: String) = s.replace(',', '.').toDoubleOrNull() ?: 0.0
            return (n(days) + (n(hours) * 3600 + n(minutes) * 60 + n(seconds)) / 86_400) * if (minus.isEmpty()) 1 else -1
        }
    }
}
