package net.maxeo.casadoc.convert

import android.content.Context
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.BookTables
import net.maxeo.casadoc.convert.data.CsvSink
import net.maxeo.casadoc.convert.data.CsvTables
import net.maxeo.casadoc.convert.data.JsonSink
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.convert.data.TableSink
import net.maxeo.casadoc.convert.data.Trees
import net.maxeo.casadoc.convert.data.Value
import net.maxeo.casadoc.convert.data.XlsxSink
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.legacy.XlsReader
import net.maxeo.casadoc.view.odf.OdsReader
import net.maxeo.casadoc.view.sheet.Workbook
import java.io.File

/** Tabelle: csv e parenti, json, xml e fogli di calcolo, in CSV, JSON e XLSX. */
object DataConverter : Converter {
    private val ROWS = setOf("csv", "tsv", "tab", "psv", "ssv")
    private val TREES = setOf("json", "json5", "jsonc", "jsonl", "ndjson", "geojson", "xml")
    private val BOOKS = setOf("xlsx", "xlsm", "xltx", "xltm", "ods", "ots", "fods", "xls", "xlt")

    override fun targets(context: Context, extension: String): List<Target> =
        if (extension !in ROWS && extension !in TREES && extension !in BOOKS) emptyList()
        else listOf(Target.CSV, Target.JSON, Target.XLSX).filter { it.extension != extension }

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> =
        convert(source, target, folder, progress)

    /** Come [convert], senza niente di Android. */
    internal fun convert(source: File, target: Target, folder: File, progress: Progress): List<UiText> = reading { write(source, target, folder, progress) }

    private fun write(source: File, target: Target, folder: File, progress: Progress): List<UiText> {
        val notes = Notes()
        val extension = source.extension.lowercase()
        val file = File(folder, "${source.nameWithoutExtension}.${target.extension}")
        if (extension in TREES && target == Target.JSON) {
            Trees(source, extension, progress).writeJson(file)
            return emptyList()
        }
        val book = if (extension in BOOKS) book(source, extension) else null
        book.use {
            val sink = Counter(when (target) {
                Target.CSV -> CsvSink(folder)
                Target.JSON -> JsonSink(file, book != null && book.names.size > 1)
                else -> XlsxSink(file, notes)
            })
            sink.use {
                when {
                    book != null -> BookTables(book, progress, notes).read(sink)
                    extension in ROWS -> CsvTables(source, extension, progress, notes).read(sink)
                    else -> Trees(source, extension, progress).read(sink)
                }
            }
            if (sink.empty) throw UnreadableException(tr(R.string.convert_no_data))
        }
        return notes.all
    }

    private fun book(source: File, extension: String): Workbook = when (extension) {
        "xls", "xlt" -> XlsReader.workbook(source, source.name)
        "ods", "ots", "fods" -> OdsReader.workbook(source)
        else -> ExcelReader.workbook(source)
    }

    /** Sa se è passato almeno un valore: di un file vuoto non si fa un altro file vuoto. */
    private class Counter(private val to: TableSink) : TableSink by to {
        var empty = true
            private set

        override fun row(cells: List<Value>) {
            if (empty && cells.any { it != Value.Empty }) empty = false
            to.row(cells)
        }
    }
}
