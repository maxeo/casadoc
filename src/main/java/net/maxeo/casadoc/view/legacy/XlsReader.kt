package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.MemoryBudget
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.sheet.CsvSheet
import net.maxeo.casadoc.view.sheet.CsvTokenizer
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.Workbook
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset

/**
 * I vecchi fogli di Excel (xls). Quelli scaricati da banche e gestionali spesso sono un'altra cosa col nome sbagliato, che Excel apre
 * lo stesso: qui si riconosce dai primi byte.
 */
object XlsReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = workbook(file, name).let { book ->
        try {
            SheetPage(book)
        } catch (e: Throwable) {
            book.close()
            throw e
        }
    }

    internal fun workbook(file: File, name: String = file.name, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS)): Workbook = workbook(file.content(), name, maxCells)

    internal fun workbook(file: Content, name: String = file.name, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS)): Workbook {
        val head = file.head(HEAD)
        if (head.isEmpty()) throw UnreadableException(tr(R.string.common_file_empty))
        if (CompoundFile.isCompound(head)) return compound(file, maxCells)
        if (head.size > 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return ExcelReader.workbook(file, maxCells)
        // un flusso BIFF senza contenitore, come lo scrivono alcuni programmi
        if (head.size > 8 && head.u16(0) == XlsRecords.BOF && head.u16(2) in 4..16) return biff(null, maxCells, file.size) { file.stream().buffered() }
        if (head.size > 8 && head[0] == 9.toByte() && head[1] in 0..4 && head[3] == 0.toByte()) throw UnreadableException(tr(R.string.office_excel_too_old))

        val charset = charsetOf(head)
        val text = String(head, charset).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        return when {
            text.startsWith("<") && "urn:schemas-microsoft-com:office:spreadsheet" in text && !text.contains("<html", true) -> xml(file, maxCells)
            text.startsWith("<") -> html(file, charset, name, maxCells)
            head.any { it == 0.toByte() } && charset != Charsets.UTF_16LE && charset != Charsets.UTF_16BE -> throw UnreadableException(tr(R.string.common_wrong_type))
            else -> CsvSheet.workbook(file, name)
        }
    }

    private fun compound(file: Content, maxCells: Int): Workbook {
        val container = CompoundFile.open(file)
        try {
            if (container.exists("EncryptedPackage")) throw UnreadableException(tr(R.string.common_password_protected))
            val stream = listOf("Workbook", "Book").firstOrNull(container::exists) ?: throw UnreadableException(tr(R.string.office_not_a_sheet))
            return biff(container, maxCells, container.size(stream)) { container.stream(stream).buffered(64 * 1024) }
        } catch (e: Throwable) {
            container.close()
            throw e
        }
    }

    private fun biff(container: Closeable?, maxCells: Int, size: Long, stream: () -> InputStream): Workbook {
        val book = try {
            XlsWorkbook(stream)
        } catch (_: IndexOutOfBoundsException) {
            throw XlsRecords.damaged()
        }
        val warnings = ArrayList<String>()
        // le macro (1 e 6) non sono fogli da guardare
        val visible = book.sheets.filter { !it.hidden && it.type != 1 && it.type != 6 }
        for (s in visible) if (s.type != 0) warnings += tr(R.string.office_not_a_worksheet, s.name)
        val shown = visible.filter { it.type == 0 }
        if (shown.isEmpty()) throw UnreadableException(tr(R.string.office_only_hidden_or_unsupported))
        // i fogli stanno uno dopo l'altro: letto tutto il file, quelli che restano ripetono gli stessi record
        var left = size
        val surveys = shown.map { s -> if (left <= 0) XlsSurvey(0, false) else XlsSheet.survey(book, s.start).also { left -= it.bytes } }
        shown.zip(surveys).forEach { (s, found) -> if (found.cells > maxCells) warnings += tooLong(s.name, maxCells) }
        warnings += hidden(book.sheets.count { it.hidden && it.type == 0 })
        if (surveys.any { it.pictures }) warnings += tr(R.string.office_pictures_not_shown)
        return Workbook(shown.map { it.name }, book.date1904, warnings, container) { XlsSheet(book, maxCells).read(shown[it].start) }
    }

    private fun html(file: Content, charset: Charset, name: String, maxCells: Int): Workbook {
        val read = { file.stream().buffered().reader(charset).buffered().use { XlsHtml(it, maxCells).read() } }
        var first: Sheet? = read()
        if (first!!.cellCount == 0) throw UnreadableException(tr(R.string.office_page_without_tables))
        val warnings = if (first.truncated) listOf(tr(R.string.office_table_too_large, Formats.number(maxCells.toLong()))) else emptyList()
        return Workbook(listOf(name.substringBeforeLast('.').ifEmpty { name }), warnings = warnings) { first?.also { first = null } ?: read() }
    }

    private fun xml(file: Content, maxCells: Int): Workbook {
        fun read(wanted: Int) = XlsXml(wanted, maxCells).apply { read(file.stream().buffered()) }
        // i fogli sono tutti in un file solo: mentre li si conta si legge già il primo
        val all = read(-1)
        val shown = all.names.indices - all.hidden
        if (shown.isEmpty()) throw UnreadableException(tr(R.string.office_no_sheets_to_show))
        var first = all.sheet.takeIf { shown[0] == 0 }
        val warnings = shown.filter { all.counts[it] > maxCells }.map { tooLong(all.names[it], maxCells) } + hidden(all.hidden.size)
        return Workbook(shown.map { all.names[it] }, warnings = warnings) { i -> first?.takeIf { i == 0 }?.also { first = null } ?: read(shown[i]).sheet ?: throw XlsRecords.damaged() }
    }

    private fun hidden(count: Int) = if (count == 0) emptyList() else listOf(trCount(R.plurals.office_hidden_sheets, count, count))

    private fun tooLong(sheet: String, maxCells: Int) = tr(R.string.office_sheet_too_large, sheet, Formats.number(maxCells.toLong()))

    private fun charsetOf(head: ByteArray): Charset {
        if (head.size > 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) return Charsets.UTF_16LE
        if (head.size > 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        // quello dichiarato spesso è sbagliato: se è UTF-8 si vede, tranne quando l'inizio è tutto in inglese
        val ascii = head.none { it < 0 }
        if (!ascii && CsvTokenizer.isUtf8(head, head.size, true)) return Charsets.UTF_8
        val declared = CHARSET.find(String(head, Charsets.ISO_8859_1))?.groupValues?.get(1)?.let { runCatching { charset(it) }.getOrNull() }
        return declared?.takeIf { ascii || it != Charsets.UTF_8 } ?: CsvTokenizer.WINDOWS
    }

    private const val HEAD = 64 * 1024
    private val CHARSET = Regex("(?:charset|encoding)\\s*=\\s*[\"']?([\\w-]+)", RegexOption.IGNORE_CASE)
}
