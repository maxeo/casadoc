package net.maxeo.casadoc.view.sheet

/** Un intervallo di celle: righe e colonne si contano da 1, estremi compresi. */
data class CellRange(val firstRow: Int, val firstColumn: Int, val lastRow: Int, val lastColumn: Int) {
    fun contains(row: Int, column: Int) = row in firstRow..lastRow && column in firstColumn..lastColumn

    companion object {
        /** `A1:C3`, o una cella sola; null se non è un intervallo. */
        fun parse(reference: String?): CellRange? {
            val parts = reference?.trim()?.split(':') ?: return null
            val a = CellName.parse(parts[0])
            val b = if (parts.size == 1) a else CellName.parse(parts[1])
            if (parts.size > 2 || a < 0 || b < 0) return null
            val (r1, c1) = CellName.row(a) to CellName.column(a)
            val (r2, c2) = CellName.row(b) to CellName.column(b)
            return CellRange(minOf(r1, r2), minOf(c1, c2), maxOf(r1, r2), maxOf(c1, c2))
        }
    }
}

/** I nomi delle celle (`B7`, `$B$7`) e la chiave, un numero solo, con cui si tengono riga e colonna. */
object CellName {
    fun key(row: Int, column: Int): Long = row.toLong() shl 16 or column.toLong()

    fun row(key: Long) = (key shr 16).toInt()

    fun column(key: Long) = (key and 0xFFFF).toInt()

    /** La chiave della cella chiamata [name]; -1 se il nome non è giusto. */
    fun parse(name: String?): Long {
        if (name == null) return -1
        var i = 0
        var row = 0
        var column = 0
        while (i < name.length && name[i] == '$') i++
        while (i < name.length && (name[i] in 'A'..'Z' || name[i] in 'a'..'z')) {
            column = column * 26 + (name[i++].uppercaseChar() - 'A' + 1)
            if (column > Sheet.MAX_COLUMNS) return -1
        }
        while (i < name.length && name[i] == '$') i++
        while (i < name.length && name[i] in '0'..'9') {
            row = row * 10 + (name[i++] - '0')
            if (row > Sheet.MAX_ROWS) return -1
        }
        return if (column > 0 && row > 0 && i == name.length) key(row, column) else -1
    }

    private val TYPED = Regex("([A-Z]{0,3})([1-9][0-9]{0,8})")

    /**
     * La chiave della cella scritta da una persona: «b 120», «$B$120», un intervallo (vale la sua prima cella) o il numero di una riga
     * da solo, che ha colonna 0. Null se non è niente di questo. La riga può superare [Sheet.MAX_ROWS]: vedi [Sheet.rowNumber].
     */
    fun typed(text: String): Long? {
        val cells = text.filterNot { it == '$' || it.isWhitespace() }.uppercase().split(':').map { part ->
            val (letters, row) = TYPED.matchEntire(part)?.destructured ?: return null
            row.toInt() to letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
        }
        if (cells.size > 2 || cells.any { it.second > Sheet.MAX_COLUMNS } || cells.any { it.second == 0 } && cells.any { it.second > 0 }) return null
        return key(cells.minOf { it.first }, cells.minOf { it.second })
    }

    /** 1 = `A`, 27 = `AA`. */
    fun ofColumn(column: Int): String {
        var n = column
        var name = ""
        while (n > 0) {
            n--
            name = 'A' + n % 26 + name
            n /= 26
        }
        return name
    }
}
