package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.view.sheet.CsvFormat
import net.maxeo.casadoc.view.sheet.CsvTokenizer
import java.io.File

/**
 * Legge un file di righe una riga alla volta, anche se è enorme. Lo scorre due volte: la prima solo per capire, colonna per colonna, se la
 * virgola fa i decimali o le migliaia. Diventa numero solo quello che lo è senza dubbi; il resto resta com'è scritto.
 */
internal class CsvTables(private val file: File, private val extension: String, private val progress: Progress, private val notes: Notes) {
    private val marks = HashMap<Int, Mark>()
    private var byFile = Mark()

    /** Le prove viste finora su qual è il segno dei decimali. */
    private class Mark {
        var comma = false
        var point = false

        /** Il segno dei decimali; null se non si sa, o se il file si contraddice. */
        val sign: Char? get() = if (comma == point) null else if (comma) ',' else '.'
    }

    fun read(sink: TableSink) {
        if (file.length() == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        file.content().input().use { input ->
            val format = CsvFormat.detect(input, extension)
            scan(input, format, 0) { cells -> cells.forEachIndexed(::learn) }
            // dove la virgola separa le celle, i decimali hanno il punto
            if (format.separator == ','.code && byFile.sign == null && !byFile.comma) byFile.point = true
            sink.table(file.nameWithoutExtension)
            scan(input, format, file.length()) { cells -> sink.row(cells.mapIndexed(::value)) }
        }
    }

    private fun scan(input: ContentInput, format: CsvFormat, before: Long, row: (List<String>) -> Unit) {
        val tokens = CsvTokenizer(input, format, longest = LONGEST)
        val cells = ArrayList<String>()
        var rows = 0
        while (tokens.next()) {
            if (tokens.length >= LONGEST) notes.add(UiText(R.string.convert_note_long_text))
            cells += tokens.text()
            if (!tokens.endsRow) continue
            row(cells)
            cells.clear()
            if (rows++ % 200 == 0) progress.step((before + tokens.position) / 2, file.length(), file.name)
        }
        if (cells.isNotEmpty()) row(cells)
    }

    private fun learn(column: Int, text: String) {
        val m = NUMBER.matchEntire(text) ?: return
        val last = text.indexOfLast { it == '.' || it == ',' }
        if (last < 0) return
        val sign = text[last]
        val other = if (sign == '.') ',' else '.'
        val decimal = when {
            other in text -> sign                                          // 1.234,56
            text.count { it == sign } > 1 -> other                         // 1.234.567
            text.length - last - 1 != 3 || m.groupValues[1].length > 3 || m.groupValues[1] == "0" -> sign   // 12,5
            else -> return                                                 // 1.234 può essere tutti e due
        }
        for (mark in listOf(marks.getOrPut(column, ::Mark), byFile)) if (decimal == ',') mark.comma = true else mark.point = true
    }

    private fun value(column: Int, text: String): Value {
        if (text.isEmpty()) return Value.Empty
        if (text == "true" || text == "false") return Value.Bool(text == "true")
        Moments.parse(text)?.let { return it }
        return number(column, text) ?: Value.Text(text)
    }

    private fun number(column: Int, text: String): Value? {
        val m = NUMBER.matchEntire(text) ?: return null
        val integer = m.groupValues[1]
        // 007 e 0123 sono codici, non numeri
        if (integer.length > 1 && integer[0] == '0') return null
        val signed = '.' in text || ',' in text
        val decimal = if (!signed) '.' else (marks[column] ?: Mark()).let { if (it.comma && it.point) return null else it.sign ?: byFile.sign ?: return null }
        val group = if (decimal == '.') ',' else '.'
        val whole = text.substringBefore(decimal)
        if (text.count { it == decimal } > 1 || group in text.substringAfter(decimal, "")) return null
        if (group in whole && !GROUPED.matches(whole.removePrefix("-").replace(group, ','))) return null
        val raw = text.replace(group.toString(), "").replace(decimal, '.')
        if (raw == "-0" || !Numbers.isSure(raw)) return null
        return Value.Number(raw, Numbers.format(raw, group in whole))
    }

    private companion object {
        val NUMBER = Regex("-?(\\d+)(?:[.,]\\d+)*")
        val GROUPED = Regex("\\d{1,3}(,\\d{3})+")

        /** Una cella più lunga di un milione di caratteri si taglia. */
        const val LONGEST = 1 shl 20
    }
}
