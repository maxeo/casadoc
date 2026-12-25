package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.Workbook
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import net.maxeo.casadoc.view.sheet.formula.Calculator
import net.maxeo.casadoc.view.sheet.formula.FormulaError

/** I fogli di una cartella di lavoro, coi risultati al posto delle formule. */
internal class BookTables(private val book: Workbook, private val progress: Progress, private val notes: Notes) {
    private val calculator = Calculator(book)
    private val shapes = HashMap<String, Shape>()

    fun read(sink: TableSink) {
        book.warnings.forEach { notes.add(UiText.plain(it)) }
        var problem: UnreadableException? = null
        var read = 0
        book.names.forEachIndexed { i, name ->
            progress.step(i.toLong(), book.names.size.toLong(), name)
            try {
                sheet(i, name, sink)
                read++
            } catch (e: UnreadableException) {
                // un foglio rovinato non toglie gli altri
                problem = e
                notes.add(UiText(R.string.convert_note_sheet_left_out, name))
            }
        }
        if (read == 0) throw problem ?: return
    }

    private fun sheet(index: Int, name: String, sink: TableSink) {
        val sheet = book.sheet(index)
        if (sheet.truncated) notes.add(UiText(R.string.convert_note_sheet_cut, name))
        // le celle vuote ma colorate non sono dati
        var rows = 0
        var columns = 0
        sheet.forEach { row, column, i ->
            if (sheet.kind(i) != CellKind.EMPTY) {
                rows = row
                if (column > columns) columns = column
            }
        }
        sink.table(name)
        val blank = List<Value>(columns) { Value.Empty }
        val line = arrayOfNulls<Value>(columns)
        var current = 1
        fun flush(until: Int) {
            while (current < until) {
                sink.row(if (line.all { it == null }) blank else line.map { it ?: Value.Empty })
                line.fill(null)
                if (current++ % 200 == 0) progress.step(0, 0, name)
            }
        }
        sheet.forEach { row, column, i ->
            if (row > rows || column > columns) return@forEach
            flush(row)
            val cell = sheet.cell(i)
            val code = cell.style.numberFormat
            line[column - 1] = when (cell.kind) {
                CellKind.EMPTY -> null
                CellKind.TEXT, CellKind.ERROR -> Value.Text(cell.text)
                CellKind.BOOLEAN -> Value.Bool(cell.number != 0.0)
                CellKind.NUMBER -> number(cell.number, code)
                CellKind.FORMULA -> when (val r = calculator.result(index, row, column)) {
                    null -> null
                    is Double -> number(r, code)
                    is Boolean -> Value.Bool(r)
                    is String -> Value.Text(r)
                    is FormulaError -> Value.Text(r.code)
                    else -> null.also { notes.add(UiText(R.string.convert_note_formulas_missing)) }
                }
            }
        }
        flush(rows + 1)
    }

    private fun number(value: Double, code: String): Value {
        if (!value.isFinite()) return Value.Text(NumberFormat.format(value, code).text)
        val raw = Numbers.raw(value)
        if (code == CellStyle.GENERAL) return Value.Number(raw)
        val shape = shapes.getOrPut(code) { Shape.of(code) }
        val written = { NumberFormat.format(value, code, book.date1904).text }
        return when (shape) {
            Shape.PLAIN -> Value.Number(raw, code)
            Shape.WRITTEN -> Value.Number(raw, code, written())
            else -> Moments.of(value, book.date1904, code, shape == Shape.TIME) ?: Value.Number(raw, code, written())
        }
    }
}
