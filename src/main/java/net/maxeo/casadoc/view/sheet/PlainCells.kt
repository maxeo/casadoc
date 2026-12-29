package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.content.MemoryBudget

/** Quello che serve ai fogli senza un aspetto loro (csv, tabelle di un database, HTML): riconoscere i numeri, larghezze, testi uguali tenuti una volta sola. */
internal object PlainCells {
    /** Una cella più lunga si taglia, come in Excel. */
    const val MAX_TEXT = 32_767

    /** Quante celle stanno in un pezzo di un file grande: metà di un foglio, perché cambiando pezzo ce ne sono due in memoria. */
    val pieceCells get() = MemoryBudget.cells(Sheet.MAX_CELLS / 2)

    private const val CURRENCY = "€$£"

    /**
     * Se il testo è un numero, all'italiana (1.234,56) o all'inglese (1,234.56), anche con segno, valuta o percento. Un codice che
     * comincia per zero o che ha troppe cifre non lo è.
     */
    fun isNumber(text: String): Boolean {
        var from = 0
        var to = text.length
        while (from < to && (text[from] in CURRENCY || text[from] == '-' || text[from] == '+' || text[from].isWhitespace())) from++
        while (to > from && (text[to - 1] in CURRENCY || text[to - 1] == '%' || text[to - 1].isWhitespace())) to--
        if (from == to || text[from] !in '0'..'9' || to - from > 40) return false
        if (text[from] == '0' && from + 1 < to && text[from + 1] in '0'..'9') return false

        var separators = 0
        var group = ' '
        var digits = 0
        var last = ' '
        var i = from
        while (i < to) {
            val c = text[i]
            when {
                c in '0'..'9' -> digits++
                c == '.' || c == ',' -> {
                    // solo l'ultimo separatore può essere diverso dagli altri; in mezzo ci stanno gruppi di tre cifre
                    if (digits == 0 || separators > 0 && (digits != 3 || last != group) || separators == 0 && digits > 3 && text.indexOf(c, i + 1) in 0 until to) return false
                    if (separators == 0) group = c
                    last = c
                    separators++
                    digits = 0
                }
                (c == 'e' || c == 'E') && separators < 2 && digits > 0 -> return isExponent(text, i + 1, to)
                else -> return false
            }
            i++
        }
        return when (separators) {
            0 -> digits <= 15
            1 -> digits > 0
            else -> if (last == group) digits == 3 else digits > 0
        }
    }

    private fun isExponent(text: String, start: Int, to: Int): Boolean {
        val from = if (start < to && (text[start] == '+' || text[start] == '-')) start + 1 else start
        return to - from in 1..3 && (from until to).all { text[it] in '0'..'9' }
    }
}

/** Le larghezze delle colonne prese dal testo più lungo. */
internal class ColumnWidths {
    private var longest = IntArray(32)
    private var last = 0

    fun add(column: Int, text: String) {
        if (column > Sheet.MAX_COLUMNS) return
        if (column >= longest.size) longest = longest.copyOf(maxOf(column + 1, longest.size * 2))
        last = maxOf(last, column)
        val line = text.indexOf('\n').let { if (it < 0) text.length else maxOf(it, text.length - it) }
        if (line > longest[column]) longest[column] = line
    }

    fun apply(sheet: SheetBuilder) {
        for (c in 1..last) sheet.columnWidth(c, c, (longest[c] * CHARACTER + 14).coerceIn(48.0, 340.0))
    }

    private companion object {
        const val CHARACTER = 7.2
    }
}

/** I testi si ripetono spesso (province, categorie, sì e no): quelli visti da poco non si tengono due volte. */
internal class TextPool {
    private val recent = arrayOfNulls<String>(4096)

    fun of(text: String): String {
        if (text.length > 40) return text
        val slot = text.hashCode().let { it xor (it ushr 12) } and 4095
        return recent[slot].takeIf { it == text } ?: text.also { recent[slot] = it }
    }
}
