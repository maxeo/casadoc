package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.i64
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder

/** Quello che si sa di un foglio scorrendolo senza leggerlo. */
internal class XlsSurvey(val cells: Int, val pictures: Boolean, val bytes: Long = 0)

/** Legge un foglio di un file BIFF, record per record. */
internal class XlsSheet(private val book: XlsWorkbook, private val maxCells: Int) {
    private val sheet = SheetBuilder(book.styles)
    private var cells = 0
    private var linked = 0

    // il testo delle note sta in un disegno, che la nota richiama per numero
    private var drawing = -1
    private val texts = HashMap<Int, String>()
    private val notes = ArrayList<Triple<Int, Int, Int>>()

    /** La formula che aspetta il suo testo, scritto in un record dopo. */
    private var waiting: IntArray? = null

    fun read(start: Long): Sheet {
        try {
            book.records(start).use { r -> forEach(r) { if (cells <= maxCells) record(r) } }
        } catch (_: IndexOutOfBoundsException) {
            throw XlsRecords.damaged()
        }
        sheet.truncated = cells > maxCells
        for ((row, column, id) in notes) texts[id]?.let { sheet.notes[CellName.key(row, column)] = it }
        // una nota può stare su una cella vuota, anche oltre le altre
        for (key in sheet.notes.keys) sheet.extend(CellName.row(key), CellName.column(key))
        return sheet.build()
    }

    private fun record(r: XlsRecords) {
        val b = r.data
        when (r.id) {
            XlsRecords.LABELSST -> cell(b) { row, column, style -> sheet.text(row, column, book.strings.getOrNull(b.i32(6)).orEmpty(), style) }
            XlsRecords.LABEL, XlsRecords.RSTRING -> cell(b) { row, column, style -> sheet.text(row, column, XlsText(r, book.biff8, book.charset, 6).text(), style) }
            XlsRecords.NUMBER -> cell(b) { row, column, style -> number(row, column, Double.fromBits(b.i64(6)), style) }
            XlsRecords.RK -> cell(b) { row, column, style -> number(row, column, rk(b.i32(6)), style) }
            XlsRecords.MULRK -> for (i in 0 until (b.size - 6) / 6) {
                cells++
                number(b.u16(0) + 1, b.u16(2) + 1 + i, rk(b.i32(6 + i * 6)), b.u16(4 + i * 6))
            }
            XlsRecords.BLANK -> cell(b) { row, column, style -> sheet.blank(row, column, style) }
            XlsRecords.MULBLANK -> for (i in 0 until (b.size - 6) / 2) {
                cells++
                sheet.blank(b.u16(0) + 1, b.u16(2) + 1 + i, b.u16(4 + i * 2))
            }
            XlsRecords.BOOLERR -> cell(b) { row, column, style -> booleanOrError(row, column, b.u8(6), b.u8(7) == 1, style) }
            XlsRecords.FORMULA -> cell(b) { row, column, style -> formula(b, row, column, style) }
            XlsRecords.STRING -> waiting?.let { (row, column, style) ->
                waiting = null
                sheet.text(row, column, XlsText(r, book.biff8, book.charset, 0).text(), style)
            }
            XlsRecords.ROW -> {
                val height = b.u16(6)
                if (b.u16(12) and 0x20 != 0) sheet.rowHeight(b.u16(0) + 1, 0.0)
                else if (height and 0x8000 == 0 && height > 0) sheet.rowHeight(b.u16(0) + 1, height / TWIPS)
            }
            XlsRecords.DEFAULTROWHEIGHT -> b.u16(2).let { if (it in 1..8190) sheet.defaultRowHeight = it / TWIPS }
            XlsRecords.DEFCOLWIDTH -> b.u16(0).let { if (it in 1..255 && it != 8) sheet.defaultColumnWidth = it * CHARACTER + 5 }
            XlsRecords.STANDARDWIDTH -> b.u16(0).let { if (it > 0) sheet.defaultColumnWidth = it / 256.0 * CHARACTER }
            XlsRecords.COLINFO -> sheet.columnWidth(b.u16(0) + 1, minOf(b.u16(2) + 1, MAX_COLUMNS), if (b.u16(8) and 1 != 0) 0.0 else b.u16(4) / 256.0 * CHARACTER)
            XlsRecords.MERGEDCELLS -> for (i in 0 until b.u16(0)) (2 + i * 8).let { at ->
                val (first, last) = b.u16(at) + 1 to b.u16(at + 2) + 1
                val (left, right) = b.u16(at + 4) + 1 to b.u16(at + 6) + 1
                if (last >= first && right in left..MAX_COLUMNS) sheet.merge(CellRange(first, left, last, right))
            }
            XlsRecords.HLINK -> if (linked <= MAX_LINKS) linkAddress(b)?.let { address ->
                for (row in b.u16(0)..minOf(b.u16(2), b.u16(0) + MAX_LINKED)) for (column in b.u16(4)..minOf(b.u16(6), b.u16(4) + MAX_LINKED)) if (++linked <= MAX_LINKS) sheet.links[CellName.key(row + 1, column + 1)] = address
            }
            XlsRecords.OBJ -> drawing = if (b.size >= 8 && b.u16(0) == 0x15) b.u16(6) else -1
            XlsRecords.TXO -> {
                val length = b.u16(10)
                if (book.biff8 && length > 0 && r.more() != null) texts[drawing] = XlsText(r, true, book.charset, 1).characters(length, r.data.u8(0) and 1 != 0).trim()
            }
            XlsRecords.NOTE -> note(b)
        }
    }

    private inline fun cell(b: ByteArray, action: (row: Int, column: Int, style: Int) -> Unit) {
        cells++
        waiting = null
        action(b.u16(0) + 1, b.u16(2) + 1, b.u16(4))
    }

    private fun number(row: Int, column: Int, value: Double, style: Int) {
        if (value.isFinite()) sheet.number(row, column, value, style) else sheet.error(row, column, "#NUM!", style)
    }

    private fun booleanOrError(row: Int, column: Int, value: Int, error: Boolean, style: Int) {
        if (error) sheet.error(row, column, ERRORS[value] ?: "#N/A", style) else sheet.boolean(row, column, value != 0, style)
    }

    // il risultato è un numero, o un numero impossibile che dice di che altro tipo è
    private fun formula(b: ByteArray, row: Int, column: Int, style: Int) {
        if (b.u16(12) != 0xFFFF) number(row, column, Double.fromBits(b.i64(6)), style)
        else when (b.u8(6)) {
            0 -> waiting = intArrayOf(row, column, style)
            1 -> booleanOrError(row, column, b.u8(8), false, style)
            2 -> booleanOrError(row, column, b.u8(8), true, style)
            else -> sheet.blank(row, column, style)
        }
    }

    private fun note(b: ByteArray) {
        val (row, column) = b.u16(0) + 1 to b.u16(2) + 1
        if (book.biff8) notes += Triple(row, column, b.u16(6))
        else {
            // prima di Excel 97 il testo è qui, e se è lungo continua in altre note con la riga -1
            val text = String(b, 6, b.size - 6, book.charset)
            val key = if (row == 0x10000) sheet.notes.keys.lastOrNull() else CellName.key(row, column)
            if (key != null) sheet.notes[key] = sheet.notes[key].orEmpty() + text
        }
    }

    companion object {
        private const val TWIPS = 15.0
        private const val CHARACTER = 7.0
        private const val MAX_COLUMNS = 256
        private const val MAX_LINKED = 200
        private const val MAX_LINKS = 2_000_000
        private val ERRORS = mapOf(0 to "#NULL!", 7 to "#DIV/0!", 15 to "#VALUE!", 23 to "#REF!", 29 to "#NAME?", 36 to "#NUM!", 42 to "#N/A")

        private fun rk(n: Int): Double {
            val value = if (n and 2 != 0) (n shr 2).toDouble() else Double.fromBits((n and 3.inv()).toLong() shl 32)
            return if (n and 1 != 0) value / 100 else value
        }

        /** I record del foglio, saltando i grafici che ci stanno dentro come fogli nel foglio. */
        private inline fun forEach(r: XlsRecords, action: () -> Unit) {
            if (!r.next() || r.id != XlsRecords.BOF) throw XlsRecords.damaged()
            var depth = 1
            while (depth > 0 && r.next()) when (r.id) {
                XlsRecords.BOF -> depth++
                XlsRecords.EOF -> depth--
                else -> if (depth == 1) action()
            }
        }

        fun survey(book: XlsWorkbook, start: Long): XlsSurvey {
            var cells = 0
            var pictures = false
            var bytes = 0L
            try {
                book.records(start).use { r ->
                    forEach(r) {
                        bytes += r.data.size + 4
                        when (r.id) {
                            XlsRecords.LABELSST, XlsRecords.LABEL, XlsRecords.RSTRING, XlsRecords.NUMBER, XlsRecords.RK, XlsRecords.BLANK, XlsRecords.BOOLERR, XlsRecords.FORMULA -> cells++
                            XlsRecords.MULRK -> cells += (r.data.size - 6) / 6
                            XlsRecords.MULBLANK -> cells += (r.data.size - 6) / 2
                            // 5 è un grafico, 8 un'immagine
                            XlsRecords.OBJ -> if (book.biff8 && r.data.size >= 6 && (r.data.u16(4) == 5 || r.data.u16(4) == 8)) pictures = true
                        }
                    }
                }
            } catch (_: Exception) {
                // un foglio rovinato lo dice quando lo si apre
            }
            return XlsSurvey(cells, pictures, bytes)
        }
    }
}
