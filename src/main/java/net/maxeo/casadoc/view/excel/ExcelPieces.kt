package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CompareRule
import net.maxeo.casadoc.view.sheet.Condition
import net.maxeo.casadoc.view.sheet.FormulaRule
import net.maxeo.casadoc.view.sheet.Rule
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.formula.FormulaText
import java.io.IOException
import java.io.InputStream

/*
 * I fogli troppo grandi si mostrano a pezzi di righe intere. Il taglio si fa sui byte del foglio: poi il lettore XML riceve solo l'inizio,
 * le righe del pezzo e la coda, e il resto si salta senza leggerlo.
 */

/** Le righe di un pezzo: i byte [from, to) del foglio, i numeri fra [first] e [last], e quello della riga che le precede. */
internal class Piece(val from: Long, val to: Long, val first: Int, val last: Int, val before: Int)

/**
 * Il foglio tagliato. [head] è dove comincia la prima riga, [headEnd] dove finisce, [tail] dove si chiude l'elenco delle righe (-1 se il
 * file è tagliato a metà).
 */
internal class Cut(val pieces: List<Piece>, val cells: Long, val head: Long, val headEnd: Long, val tail: Long, val firstRow: Int, val frozen: Boolean) {
    /** I byte da leggere per il pezzo [n]; con [header] anche la prima riga del foglio. */
    fun ranges(n: Int, header: Boolean): List<LongRange> {
        val out = ArrayList<LongRange>()
        out += 0 until head
        if (header) out += head until headEnd
        out += pieces[n].from until pieces[n].to
        if (tail >= 0) out += tail until Long.MAX_VALUE
        return out
    }
}

/** Conta le celle e segna dove tagliare, pezzi di [maxCells] celle al più (una riga più lunga sta da sola). Non legge l'XML. */
internal fun cut(input: InputStream, maxCells: Int): Cut {
    val scan = Scan(maxCells)
    val buffer = ByteArray(64 * 1024)
    try {
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            scan.feed(buffer, n)
        }
    } catch (_: IOException) {
        // un file tagliato a metà: valgono i pezzi contati fin qui
    }
    return scan.end()
}

private const val TEXT = 0
private const val NAME = 1
private const val ATTRIBUTES = 2

private val SHEET_DATA = "sheetData".toByteArray()
private val ROW = "row".toByteArray()
private val PANE = "pane".toByteArray()

private class Scan(private val maxCells: Int) {
    private var state = TEXT
    private var offset = 0L
    private var tagAt = 0L
    private var closing = false
    private val name = ByteArray(16)
    private var length = 0
    private var pane = false
    private val attribute = StringBuilder()
    private val value = StringBuilder()
    private var quote = 0
    private var number = 0
    private var split = 0
    private var frozenState = false

    private val pieces = ArrayList<Piece>()
    private var cells = 0L
    private var rows = 0
    private var head = -1L
    private var headEnd = -1L
    private var tail = -1L
    private var firstRow = 0

    // la riga che si sta contando: si sa quante celle ha solo quando ne comincia un'altra
    private var rowAt = -1L
    private var rowNumber = 0
    private var rowCells = 0

    private var pieceAt = -1L
    private var pieceCells = 0L
    private var pieceFirst = 0
    private var pieceLast = 0
    private var pieceBefore = 0
    private var previous = 0

    fun feed(buffer: ByteArray, n: Int) {
        var i = 0
        while (i < n) {
            val b = buffer[i].toInt() and 0xFF
            when (state) {
                TEXT -> if (b == '<'.code) {
                    state = NAME
                    length = 0
                    closing = false
                    tagAt = offset + i
                }
                NAME -> when (b) {
                    '/'.code -> if (length == 0 && !closing) closing = true else named(b)
                    ':'.code -> length = 0
                    '>'.code, ' '.code, '\n'.code, '\r'.code, '\t'.code -> named(b)
                    else -> {
                        if (length < name.size) name[length] = b.toByte()
                        length++
                    }
                }
                else -> attributes(b)
            }
            i++
        }
        offset += n
    }

    // si confrontano i byte: una stringa per ogni tag di un foglio enorme costerebbe decine di secondi
    private fun named(end: Int) {
        state = TEXT
        if (closing) {
            if (tail < 0 && isNamed(SHEET_DATA)) tail = tagAt
            return
        }
        if (length == 1 && name[0] == 'c'.code.toByte()) {
            cells++
            if (rowAt >= 0) rowCells++
            return
        }
        pane = isNamed(PANE)
        if (!pane && !isNamed(ROW)) return
        number = 0
        split = 0
        frozenState = false
        attribute.setLength(0)
        quote = 0
        if (end == '>'.code) tagEnd() else state = ATTRIBUTES
    }

    private fun isNamed(wanted: ByteArray): Boolean {
        if (length != wanted.size) return false
        for (i in wanted.indices) if (name[i] != wanted[i]) return false
        return true
    }

    private fun attributes(b: Int) {
        if (quote != 0) {
            if (b == quote) {
                quote = 0
                when (attribute.toString()) {
                    "r" -> number = value.toString().toIntOrNull() ?: 0
                    "ySplit" -> split = value.toString().toDoubleOrNull()?.toInt() ?: 0
                    "state" -> frozenState = value.startsWith("frozen")
                }
                attribute.setLength(0)
            } else if (value.length < 16) value.append(b.toChar())
            return
        }
        when (b) {
            '"'.code, '\''.code -> {
                quote = b
                value.setLength(0)
            }
            '>'.code -> {
                state = TEXT
                tagEnd()
            }
            ' '.code, '='.code, '/'.code, '\n'.code, '\r'.code, '\t'.code -> {}
            else -> if (attribute.length < 16) attribute.append(b.toChar())
        }
    }

    private var frozen = false

    private fun tagEnd() {
        if (pane) {
            if (split == 1 && frozenState) frozen = true
            return
        }
        commit()
        rowAt = tagAt
        rowNumber = if (number > 0) number else previous + 1
        rowCells = 0
        rows++
        if (rows == 1) {
            head = tagAt
            firstRow = rowNumber
        }
        if (rows == 2) headEnd = tagAt
    }

    private fun commit() {
        if (rowAt < 0) return
        if (pieceAt >= 0 && pieceCells + rowCells > maxCells && pieceCells > 0) close(rowAt)
        if (pieceAt < 0) {
            pieceAt = rowAt
            pieceFirst = rowNumber
            pieceLast = rowNumber
            pieceBefore = previous
        }
        pieceFirst = minOf(pieceFirst, rowNumber)
        pieceLast = maxOf(pieceLast, rowNumber)
        pieceCells += rowCells
        previous = rowNumber
        rowAt = -1
    }

    private fun close(to: Long) {
        pieces += Piece(pieceAt, to, pieceFirst, pieceLast, pieceBefore)
        pieceAt = -1
        pieceCells = 0
    }

    fun end(): Cut {
        commit()
        if (pieceAt >= 0) close(if (tail >= 0) tail else Long.MAX_VALUE)
        val start = if (head < 0) 0 else head
        return Cut(pieces, cells, start, if (headEnd >= 0) headEnd else if (tail >= 0) tail else Long.MAX_VALUE, tail, firstRow, frozen)
    }
}

/** Di [source] solo i byte delle [ranges], che sono in ordine e non si toccano. */
internal class PartsStream(private val source: InputStream, private val ranges: List<LongRange>) : InputStream() {
    private var at = 0L
    private var part = 0
    private val skipped = ByteArray(64 * 1024)

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        while (part < ranges.size) {
            val range = ranges[part]
            if (at > range.last) {
                part++
                continue
            }
            if (at < range.first) {
                val n = source.read(skipped, 0, minOf(skipped.size.toLong(), range.first - at).toInt())
                if (n < 0) return -1
                at += n
                continue
            }
            val n = source.read(b, off, minOf(len.toLong(), range.last - at + 1).toInt())
            if (n > 0) at += n
            return n
        }
        return -1
    }

    override fun close() = source.close()
}

/**
 * Le righe del foglio che un pezzo mostra: quelle da [first] a [last], e la prima del foglio se si ripete in testa. Sposta in quella del
 * pezzo ogni riga del foglio, comprese quelle delle cose che stanno fuori dall'elenco delle righe (celle unite, regole, collegamenti).
 */
internal class Window(val first: Int, val last: Int, val header: Boolean) {
    val shift = first - 1 - if (header) 1 else 0

    /** La riga del pezzo per quello che sta fuori dall'elenco delle righe (note); 0 se è di un altro pezzo. */
    fun local(row: Int) = when {
        header && row == 1 -> 1
        row in first..last -> row - shift
        else -> 0
    }

    /** La riga del pezzo per le righe che gli arrivano: tutte sue, anche se il file le scrive in disordine. */
    fun own(row: Int) = if (header && row == 1) 1 else maxOf(0, row - shift)

    fun clip(range: CellRange): CellRange? {
        val a = maxOf(range.firstRow, first)
        val b = minOf(range.lastRow, last)
        val head = header && range.firstRow == 1
        return when {
            a <= b -> CellRange(if (head) 1 else a - shift, range.firstColumn, b - shift, range.lastColumn)
            head -> CellRange(1, range.firstColumn, 1, range.lastColumn)
            else -> null
        }
    }

    /** La regola tagliata al pezzo; null se non ne tocca le righe. Le formule si spostano con le loro celle. */
    fun condition(ranges: List<CellRange>, priority: Int, rule: Rule, stop: Boolean): Condition? {
        val clipped = ranges.mapNotNull(::clip).ifEmpty { return null }
        val (was, now) = ranges.first() to clipped.first()
        val moved = { formula: String -> FormulaText.shift(formula, now.firstRow - was.firstRow, now.firstColumn - was.firstColumn) }
        // un riferimento a una riga fissa ($A$1) guarderebbe un'altra riga del pezzo: meglio senza colore che col colore sbagliato
        fun fixed(formulas: List<String>) = shift > 0 && formulas.any { FIXED_ROW.containsMatchIn(it) }
        val adjusted = when (rule) {
            is FormulaRule -> if (fixed(listOf(rule.formula))) return null else FormulaRule(moved(rule.formula), rule.part)
            is CompareRule -> if (fixed(rule.operands)) return null else CompareRule(rule.operator, rule.operands.map(moved), rule.part)
            else -> rule
        }
        return Condition(clipped, priority, adjusted, stop)
    }

    private companion object {
        val FIXED_ROW = Regex("\\$[0-9]")
    }
}

/** La finestra del pezzo [n] di [cut]: il primo comincia dalla riga 1 e l'ultimo arriva in fondo, così niente resta fuori. */
internal fun window(cut: Cut, n: Int, header: Boolean): Window {
    val piece = cut.pieces[n]
    val next = cut.pieces.getOrNull(n + 1)
    val first = if (n == 0) 1 else piece.first
    val last = if (next == null) Sheet.MAX_ROWS else maxOf(next.first - 1, piece.last)
    return Window(first, last, header)
}

/** I nomi delle celle di un commento, spostati nel pezzo; -1 se qui non c'è. */
internal fun Window?.key(key: Long): Long {
    if (this == null || key < 0) return key
    val row = local(CellName.row(key))
    return if (row == 0) -1 else CellName.key(row, CellName.column(key))
}
