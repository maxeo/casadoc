package net.maxeo.casadoc.view.sheet

import java.util.BitSet

/**
 * Raccoglie le celle di un foglio mentre si legge il file. Conviene darle in ordine (righe, poi colonne), ma non è obbligatorio; una
 * cella data due volte vale l'ultima. Lo stile è l'indice in [styles]. Righe e colonne si contano da 1, le misure sono in pixel.
 */
class SheetBuilder(private val styles: List<CellStyle> = listOf(CellStyle.DEFAULT)) {
    var defaultRowHeight = Sheet.DEFAULT_ROW_HEIGHT
    var defaultColumnWidth = Sheet.DEFAULT_COLUMN_WIDTH
    var truncated = false

    /** Se il foglio è il seguito di un altro: quanto si aggiunge ai numeri delle righe. */
    var rowShift = 0

    /** Se la prima riga è l'intestazione ripetuta, che resta la numero 1. */
    var repeatsHeader = false
    val merges = ArrayList<CellRange>()
    val tables = ArrayList<Table>()
    val conditions = ArrayList<Condition>()
    val links = HashMap<Long, String>()
    val notes = HashMap<Long, String>()

    var cellCount = 0
        private set
    private var columns = CharArray(1024)
    private var kinds = ByteArray(1024)
    private var styleIds = CharArray(1024)
    private var values = DoubleArray(1024)
    private val texts = ArrayList<String>()

    // i testi che per ora sono solo il numero di un testo condiviso
    private val pending = Ints()

    // un pezzo di riga: comincia quando la riga cambia, o quando le celle tornano indietro
    private val pieceRows = Ints()
    private val pieceStarts = Ints()
    private var row = 0
    private var column = 0
    private var ordered = true

    private val sizedRows = Ints()
    private val rowHeights = Ints()
    private val columnSizes = ArrayList<ColumnSize>()
    private var lastRow = 0
    private var lastColumn = 0
    private var hasFormulas = false

    fun number(row: Int, column: Int, value: Double, style: Int = 0) = add(row, column, CellKind.NUMBER, value, style)

    fun boolean(row: Int, column: Int, value: Boolean, style: Int = 0) = add(row, column, CellKind.BOOLEAN, if (value) 1.0 else 0.0, style)

    fun text(row: Int, column: Int, text: String, style: Int = 0) = if (text.isEmpty()) blank(row, column, style) else addText(row, column, CellKind.TEXT, text, style)

    /** Un testo condiviso di cui si sa per ora solo il numero: il testo lo mette [resolveShared], prima di [build]. */
    fun shared(row: Int, column: Int, number: Int, style: Int) {
        pending += texts.size
        addText(row, column, CellKind.TEXT, number.toString(), style)
    }

    /** I numeri dei testi ancora da mettere. */
    fun sharedUsed(): BitSet = BitSet().also { used -> for (i in pending.toArray()) used.set(texts[i].toInt()) }

    fun resolveShared(text: (Int) -> String?) {
        for (i in pending.toArray()) texts[i] = text(texts[i].toInt()).orEmpty()
        pending.clear()
    }

    /** Un errore di calcolo: `#DIV/0!`. */
    fun error(row: Int, column: Int, code: String, style: Int = 0) = addText(row, column, CellKind.ERROR, code, style)

    /** Una formula di cui il file non dà il risultato: lo si calcola mostrandola. */
    fun formula(row: Int, column: Int, formula: String, style: Int = 0) {
        hasFormulas = true
        addText(row, column, CellKind.FORMULA, formula, style)
    }

    /** Una cella vuota: si tiene solo se il suo stile si vede. */
    fun blank(row: Int, column: Int, style: Int) {
        if (styleOf(style).hasVisibleBox) add(row, column, CellKind.EMPTY, 0.0, style)
    }

    /** L'altezza di una riga; 0 per nasconderla. */
    fun rowHeight(row: Int, height: Double) {
        sizedRows += row
        rowHeights += if (height <= 0) 0 else pixels(height)
    }

    /** La larghezza delle colonne da [first] a [last]; 0 per nasconderle. Se due gruppi si toccano vale il primo. */
    fun columnWidth(first: Int, last: Int, width: Double) {
        if (first >= 1 && last >= first) columnSizes += ColumnSize(first, minOf(last, Sheet.MAX_COLUMNS), width)
    }

    /** Allarga il foglio fin qui anche se non ci sono celle. */
    fun extend(row: Int, column: Int) {
        lastRow = maxOf(lastRow, row)
        lastColumn = maxOf(lastColumn, column)
    }

    fun merge(range: CellRange) {
        if (merges.size >= MAX_MERGES || range.firstRow == range.lastRow && range.firstColumn == range.lastColumn) return
        merges += range
        extend(range.lastRow, range.lastColumn)
    }

    /** Toglie le celle e le altezze delle righe; restano le colonne e le misure solite. Il foglio dato da [build] prima non vale più. */
    fun clearCells() {
        cellCount = 0
        texts.clear()
        pending.clear()
        pieceRows.clear()
        pieceStarts.clear()
        sizedRows.clear()
        rowHeights.clear()
        row = 0
        column = 0
        ordered = true
        lastRow = 0
        lastColumn = 0
        hasFormulas = false
    }

    private fun styleOf(style: Int) = styles.getOrElse(style) { CellStyle.DEFAULT }

    private fun addText(row: Int, column: Int, kind: CellKind, text: String, style: Int) {
        texts += text
        add(row, column, kind, (texts.size - 1).toDouble(), style)
    }

    private fun add(row: Int, column: Int, kind: CellKind, value: Double, style: Int) {
        if (row !in 1..Sheet.MAX_ROWS || column !in 1..Sheet.MAX_COLUMNS) return
        if (cellCount == values.size) grow()
        if (row != this.row || column <= this.column) {
            if (row <= this.row) ordered = false
            pieceRows += row
            pieceStarts += cellCount
        }
        this.row = row
        this.column = column
        columns[cellCount] = column.toChar()
        kinds[cellCount] = kind.ordinal.toByte()
        styleIds[cellCount] = (if (style in styles.indices) style else 0).toChar()
        values[cellCount++] = value
        extend(row, column)
    }

    private fun grow() {
        val size = cellCount + (cellCount shr 1)
        columns = columns.copyOf(size)
        kinds = kinds.copyOf(size)
        styleIds = styleIds.copyOf(size)
        values = values.copyOf(size)
    }

    fun build(): Sheet {
        if (!ordered) sort()
        pieceStarts += cellCount
        val (rows, heights) = sizes()
        return Sheet(
            styles.ifEmpty { listOf(CellStyle.DEFAULT) }, pieceRows.toArray(), pieceStarts.toArray(), columns, kinds, styleIds, values, texts, lastRow, lastColumn, hasFormulas,
            defaultRowHeight, defaultColumnWidth, rows, heights, columnSizes, merges, tables, conditions, links, notes, truncated, rowShift, repeatsHeader,
        )
    }

    // riga, colonna e indice in un numero solo: si ordina senza creare oggetti, e di due celle uguali resta dopo l'ultima data
    private fun sort() {
        val keys = LongArray(cellCount)
        val pieces = pieceRows.toArray()
        val starts = pieceStarts.toArray()
        for (p in pieces.indices) for (i in starts[p] until if (p + 1 < starts.size) starts[p + 1] else cellCount) {
            keys[i] = pieces[p].toLong() shl 42 or (columns[i].code.toLong() shl 27) or i.toLong()
        }
        keys.sort()
        val (oldColumns, oldKinds) = columns.copyOf() to kinds.copyOf()
        val (oldStyles, oldValues) = styleIds.copyOf() to values.copyOf()
        pieceRows.clear()
        pieceStarts.clear()
        var n = 0
        for (k in keys.indices) {
            if (k + 1 < keys.size && keys[k] shr 27 == keys[k + 1] shr 27) continue
            val row = (keys[k] shr 42).toInt()
            val from = (keys[k] and 0x7FFFFFF).toInt()
            if (pieceRows.size == 0 || pieceRows.last() != row) {
                pieceRows += row
                pieceStarts += n
            }
            columns[n] = oldColumns[from]
            kinds[n] = oldKinds[from]
            styleIds[n] = oldStyles[from]
            values[n++] = oldValues[from]
        }
        cellCount = n
    }

    // solo le righe che non sono come le altre: molti file scrivono l'altezza solita su ognuna
    private fun sizes(): Pair<IntArray, IntArray> {
        val rows = sizedRows.toArray()
        val heights = rowHeights.toArray()
        val keys = LongArray(rows.size) { rows[it].toLong() shl 32 or it.toLong() }
        keys.sort()
        val usual = pixels(defaultRowHeight)
        val (outRows, outHeights) = Ints() to Ints()
        for (k in keys.indices) {
            val row = (keys[k] shr 32).toInt()
            val height = heights[keys[k].toInt()]
            if (row < 1 || k + 1 < keys.size && (keys[k + 1] shr 32).toInt() == row || height == usual) continue
            outRows += row
            outHeights += height
        }
        return outRows.toArray() to outHeights.toArray()
    }

    /** Una lista di interi senza oggetti. */
    private class Ints {
        private var items = IntArray(64)
        var size = 0
            private set

        operator fun plusAssign(n: Int) {
            if (size == items.size) items = items.copyOf(size * 2)
            items[size++] = n
        }

        fun last() = items[size - 1]

        fun clear() {
            size = 0
        }

        fun toArray() = items.copyOf(size)
    }

    companion object {
        private const val MAX_MERGES = 20_000

        // sotto i 2 pixel una riga o una colonna non si distingue più da una nascosta
        internal fun pixels(size: Double) = maxOf(2, Math.rint(size).toInt())
    }
}
