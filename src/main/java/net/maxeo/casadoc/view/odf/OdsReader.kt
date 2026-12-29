package net.maxeo.casadoc.view.odf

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
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.Workbook
import java.io.File
import java.io.InputStream

/** Fogli OpenDocument: ods, ots e fods, che è lo stesso XML senza lo zip. */
object OdsReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = workbook(file).let { book ->
        try {
            SheetPage(book)
        } catch (e: Throwable) {
            book.close()
            throw e
        }
    }

    internal fun workbook(file: File, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS)): Workbook = workbook(file.content(), maxCells)

    internal fun workbook(file: Content, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS)): Workbook {
        val start = file.head(200)
        if (String(start, Charsets.ISO_8859_1).trimStart('\u00ef', '\u00bb', '\u00bf', ' ', '\r', '\n', '\t').startsWith("<")) return workbook(null, maxCells, null) { file.stream().buffered() }
        val pack = OfficePackage.open(file)
        try {
            val encrypted = pack.has("encrypted-package") || pack.xml("META-INF/manifest.xml")?.descendants()?.any { it.name == "encryption-data" } == true
            if (encrypted) throw UnreadableException(tr(R.string.common_password_protected))
            if (!pack.has("content.xml")) throw UnreadableException(tr(R.string.common_wrong_type))
            return workbook(pack, maxCells, pack.open("styles.xml")) { pack.open("content.xml")!! }
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }

    private fun workbook(pack: OfficePackage?, maxCells: Int, common: InputStream?, content: () -> InputStream): Workbook {
        val styles = OdsStyles()
        common?.let(styles::read)
        styles.read(content())
        // i fogli sono tutti in un file solo: mentre li si conta si legge già il primo
        val all = OdsContent(styles, -1, maxCells, false).apply { read(content()) }
        if (all.tables.isEmpty()) throw UnreadableException(tr(R.string.office_no_sheets))
        val shown = all.tables.indices.filter { !all.tables[it].hidden }
        if (shown.isEmpty()) throw UnreadableException(tr(R.string.office_only_hidden))
        val warnings = ArrayList<String>()
        for (i in shown) if (all.tables[i].cells > maxCells) warnings += tr(R.string.office_sheet_too_large, all.tables[i].name, Formats.number(maxCells.toLong()))
        val hidden = all.tables.size - shown.size
        if (hidden > 0) warnings += trCount(R.plurals.office_hidden_sheets, hidden, hidden)
        if (all.pictures) warnings += tr(R.string.office_pictures_not_shown)
        var first = all.sheet
        return Workbook(shown.map { all.tables[it].name }, warnings = warnings, file = pack) { i ->
            first?.takeIf { i == 0 }?.also { first = null }
                ?: OdsContent(styles, shown[i], maxCells, true).apply { read(content()) }.sheet
                ?: throw UnreadableException(tr(R.string.office_sheet_damaged))
        }
    }
}
