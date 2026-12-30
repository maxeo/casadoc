package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.content.ContentInput

/** Com'è scritto un file di righe: dove cominciano, che cosa separa le celle (0 = niente) e, se è in UTF-16, l'ordine dei byte. */
internal class CsvFormat(val start: Long, val separator: Int, val wide: Wide?) {
    enum class Wide { LITTLE, BIG }

    companion object {
        private const val SAMPLE_ROWS = 100
        private const val SAMPLE_BYTES = 128 * 1024

        /** Riconosce il formato dall'inizio del file; [extension] conta quando l'inizio non basta. */
        fun detect(file: ContentInput, extension: String): CsvFormat {
            val head = ByteArray(3)
            file.seek(0)
            val n = maxOf(0, file.read(head))
            fun starts(vararg b: Int) = n >= b.size && b.indices.all { head[it] == b[it].toByte() }
            val (start, wide) = when {
                starts(0xEF, 0xBB, 0xBF) -> 3L to null
                starts(0xFF, 0xFE) -> 2L to Wide.LITTLE
                starts(0xFE, 0xFF) -> 2L to Wide.BIG
                else -> 0L to null
            }
            declared(file, start, wide)?.let { return it }

            val hint = when (extension) {
                "tsv", "tab" -> '\t'
                "psv" -> '|'
                else -> null
            }
            // a parità di righe regolari vale il primo: la virgola per ultima, perché in Italia sta anche nei numeri
            val marks = listOfNotNull(hint, '\t', ';', '|', ',', if (extension == "ssv") ' ' else null)
            val best = marks.map { it to regularity(file, CsvFormat(start, it.code, wide)) }.maxBy { it.second }
            return CsvFormat(start, if (best.second == 0) 0 else best.first.code, wide)
        }

        /** Excel può dire il separatore nella prima riga: `sep=;`. */
        private fun declared(file: ContentInput, start: Long, wide: Wide?): CsvFormat? {
            val line = CsvTokenizer(file, CsvFormat(start, 0, wide))
            if (!line.next()) return null
            val text = line.text()
            return if (text.length == 5 && text.startsWith("sep=", true)) CsvFormat(line.position, text[4].code, wide) else null
        }

        /** Quante righe su dieci hanno lo stesso numero di celle, se sono più d'una. */
        private fun regularity(file: ContentInput, format: CsvFormat): Int {
            val counts = HashMap<Int, Int>()
            val cells = CsvTokenizer(file, format)
            var row = 0
            var rows = 0
            while (rows < SAMPLE_ROWS && cells.position < SAMPLE_BYTES && cells.next()) {
                row++
                if (!cells.endsRow) continue
                if (row > 1 || cells.length > 0) {
                    counts[row] = (counts[row] ?: 0) + 1
                    rows++
                }
                row = 0
            }
            val usual = counts.filterKeys { it > 1 }.values.maxOrNull() ?: return 0
            return maxOf(1, usual * 10 / rows)
        }
    }
}

/**
 * Legge un file di righe una cella alla volta, direttamente dai byte: così si sa a che punto del file sta ogni riga, e per contarle
 * non si creano testi. Virgolette, virgolette raddoppiate e a capo dentro le celle come in Excel.
 * [longest] sono i byte oltre i quali una cella si taglia.
 */
internal class CsvTokenizer(private val file: ContentInput, private val format: CsvFormat, from: Long = format.start, private val longest: Int = MAX_BYTES) {
    private val buffer = ByteArray(64 * 1024)
    private val size = if (format.wide == null) 1 else 2
    private val high = if (format.wide == CsvFormat.Wide.BIG) 0 else 1
    private var bufferStart = from
    private var limit = 0
    private var at = 0

    private var cell = ByteArray(256)

    /** Quanti byte ha la cella letta. */
    var length = 0
        private set

    /** Se la cella letta è l'ultima della sua riga. */
    var endsRow = true
        private set

    /** Dove comincia quello che resta da leggere. */
    val position get() = bufferStart + at

    /** Passa alla prossima cella; falso alla fine del file. */
    fun next(): Boolean {
        val start = position
        length = 0
        var c = read()
        if (c < 0) return !endsRow.also { endsRow = true } // dopo l'ultimo separatore c'è ancora una cella, vuota
        if (c == QUOTE) {
            if (quoted()) c = read() else {
                // virgolette mai chiuse: erano solo un segno, e il resto del file non è tutto una cella
                seek(start)
                length = 0
                c = read()
                add(c)
                c = read()
            }
        }
        while (c >= 0 && c != format.separator && c != LF && c != CR) {
            add(c)
            c = read()
        }
        endsRow = c < 0 || c == LF || c == CR
        if (c == CR && read().let { it >= 0 && it != LF }) at -= size
        // incolonnati con più spazi
        if (c == SPACE) {
            do c = read() while (c == SPACE)
            if (c >= 0) at -= size
        }
        return true
    }

    /** Il testo della cella letta. */
    fun text(): String {
        val n = minOf(length, cell.size)
        if (format.wide != null) return String(cell, 0, n, Charsets.UTF_16LE)
        // ogni cella per conto suo: UTF-8 se lo è davvero, altrimenti Windows-1252. Nei file messi insieme da più parti ci sono tutti e due
        return String(cell, 0, n, if (isUtf8(cell, n, n >= longest)) Charsets.UTF_8 else WINDOWS)
    }

    /** Quante volte [matcher] si trova nella cella letta, com'è mostrata. */
    fun count(matcher: TextMatcher): Int {
        val quick = if (format.wide == null) matcher.countAscii(cell, minOf(length, cell.size, PlainCells.MAX_TEXT)) else -1
        return if (quick >= 0) quick else matcher.offsets(text().take(PlainCells.MAX_TEXT)).size
    }

    private fun quoted(): Boolean {
        val start = position
        while (true) {
            val c = read()
            if (c < 0 || position - start > MAX_QUOTED) return false
            if (c == QUOTE) {
                val after = read()
                if (after != QUOTE) {
                    if (after >= 0) at -= size
                    return true
                }
            }
            add(c)
        }
    }

    private fun add(c: Int) {
        if (length >= longest) return
        if (length + 2 > cell.size) cell = cell.copyOf(cell.size * 2)
        cell[length++] = c.toByte()
        if (size == 2) cell[length++] = (c shr 8).toByte()
    }

    private fun read(): Int {
        if (at + size > limit && !fill()) return -1
        val c = if (size == 1) buffer[at].toInt() and 0xff else (buffer[at + 1 - high].toInt() and 0xff) or (buffer[at + high].toInt() and 0xff shl 8)
        at += size
        return c
    }

    private fun fill(): Boolean {
        bufferStart += at
        at = 0
        limit = 0
        file.seek(bufferStart)
        while (limit < buffer.size) {
            val n = file.read(buffer, limit, buffer.size - limit)
            if (n < 0) break
            limit += n
        }
        return limit >= size
    }

    private fun seek(to: Long) {
        bufferStart = to
        at = 0
        limit = 0
    }

    companion object {
        private const val QUOTE = '"'.code
        private const val LF = '\n'.code
        private const val CR = '\r'.code
        private const val SPACE = ' '.code
        private const val MAX_BYTES = PlainCells.MAX_TEXT * 2
        private const val MAX_QUOTED = 1 shl 20
        val WINDOWS: java.nio.charset.Charset = charset("windows-1252")

        /** Se i primi [length] byte sono UTF-8 giusto; con [cut] l'ultimo carattere può mancare di un pezzo. */
        fun isUtf8(b: ByteArray, length: Int, cut: Boolean): Boolean {
            var i = 0
            while (i < length) {
                val c = b[i++].toInt()
                if (c >= 0) continue
                val more = when (c and 0xff) {
                    in 0xC2..0xDF -> 1
                    in 0xE0..0xEF -> 2
                    in 0xF0..0xF4 -> 3
                    else -> return false
                }
                repeat(more) { if (i < length) { if (b[i++].toInt() and 0xC0 != 0x80) return false } else if (!cut) return false }
            }
            return true
        }
    }
}
