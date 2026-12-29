package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.MemoryBudget
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Relationship
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.Table
import net.maxeo.casadoc.view.sheet.Workbook
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream

/** Fogli Excel (xlsx). */
object ExcelReader {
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
        val pack = OfficePackage.open(file)
        return try {
            ExcelPackage(pack, maxCells).workbook()
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }
}

/** Un foglio della cartella; [part] è null se non è un foglio di celle. */
internal class Worksheet(val name: String, val part: String?, val hidden: Boolean)

/** I fogli nell'ordine della cartella [root], che è la parte [main]. */
internal fun worksheets(pack: OfficePackage, main: String, root: XmlNode): List<Worksheet> = root.child("sheets")?.children("sheet").orEmpty().map { s ->
    val part = pack.relationship(main, s["r:id"])
    Worksheet(s["name"] ?: tr(R.string.office_sheet), part?.target?.takeIf { part.type == "worksheet" && pack.has(it) }, (s["state"] ?: "visible") != "visible")
}

/** Il pacchetto di un xlsx: all'apertura si leggono solo elenco dei fogli e stili, il resto quando si guarda un foglio. */
private class ExcelPackage(private val pack: OfficePackage, private val maxCells: Int) {
    private val main = pack.related("", "officeDocument") ?: "xl/workbook.xml"
    private var date1904 = false
    private val styles by lazy(LazyThreadSafetyMode.NONE) { ExcelStyles(related("styles"), ExcelColors(related("theme"))) }
    private val strings by lazy(LazyThreadSafetyMode.NONE) { pack.related(main, "sharedStrings")?.let(pack::open)?.use(::readStrings).orEmpty() }

    // senza OfficePackage.xml, che terrebbe in memoria l'albero degli stili anche dopo averlo letto
    private fun related(type: String): XmlNode? = pack.related(main, type)?.let(::tree)

    private fun tree(part: String): XmlNode? = pack.open(part)?.use(Xml::parse)

    fun workbook(): Workbook {
        val root = tree(main)?.takeIf { it.name == "workbook" } ?: throw UnreadableException(tr(R.string.office_not_workbook))
        val sheets = worksheets(pack, main, root)
        if (sheets.isEmpty()) throw UnreadableException(tr(R.string.office_no_sheets))
        val names = ArrayList<String>()
        val parts = ArrayList<String>()
        val warnings = ArrayList<String>()
        for (s in sheets) {
            if (s.hidden) continue
            if (s.part == null) {
                warnings += tr(R.string.office_not_a_worksheet, s.name)
                continue
            }
            names += s.name
            parts += s.part
            if (isTooLong(s.part)) warnings += tr(R.string.office_sheet_too_large, s.name, Formats.number(maxCells.toLong()))
        }
        val hidden = sheets.count { it.hidden }
        if (names.isEmpty()) throw UnreadableException(tr(R.string.office_only_hidden_or_unsupported))
        if (hidden > 0) warnings += trCount(R.plurals.office_hidden_sheets, hidden, hidden)
        if (parts.any(::hasPictures)) warnings += tr(R.string.office_pictures_not_shown)
        date1904 = root.child("workbookPr")?.bool("date1904") == true
        return Workbook(names, date1904, warnings, pack) { read(parts[it]) }
    }

    private fun hasPictures(part: String) = pack.relationships(part).any { drawing -> drawing.type == "drawing" && pack.relationships(drawing.target).any { it.type in PICTURES } }

    // l'avviso si dà all'apertura, quando i fogli non sono ancora letti: di quelli che potrebbero passare il limite si contano le celle
    private fun isTooLong(part: String): Boolean = pack.size(part) / MIN_CELL_BYTES > maxCells && pack.open(part)!!.use { countCells(it, maxCells) } > maxCells

    private fun read(part: String): Sheet {
        val relations = pack.relationships(part).associateBy { it.id }
        val builder = SheetBuilder(styles.cells)
        ExcelSheetHandler(builder, strings, styles, date1904, maxCells) { relations[it] }.read(pack.open(part)!!)
        for (r in relations.values) if (!r.external) readExtra(r, builder)
        return builder.build()
    }

    private fun readExtra(r: Relationship, builder: SheetBuilder) {
        when (r.type) {
            "table" -> if (builder.tables.size < MAX_TABLES) tree(r.target)?.let { readTable(it, builder) }
            "comments" -> tree(r.target)?.child("commentList")?.children("comment")?.forEach { c ->
                val key = CellName.parse(c["ref"])
                val text = c.child("text")?.descendants()?.filter { it.name == "t" }?.joinToString("") { it.text }.orEmpty().trim()
                // delle conversazioni qui c'è solo un «aggiorna Excel»: vale il testo vero, letto prima o dopo
                if (key >= 0 && text.isNotEmpty()) builder.notes.putIfAbsent(key, text)
            }
            "threadedComment" -> tree(r.target)?.children("threadedComment")?.groupBy { CellName.parse(it["ref"]) }?.forEach { (key, all) ->
                if (key >= 0) builder.notes[key] = all.mapNotNull { it.child("text")?.text }.joinToString("\n")
            }
        }
    }

    private fun readTable(table: XmlNode, builder: SheetBuilder) {
        val range = CellRange.parse(table["ref"]) ?: return
        val look = table.child("tableStyleInfo")
        builder.tables += Table(
            range, styles.table(look?.get("name")),
            headerRow = (table["headerRowCount"]?.toIntOrNull() ?: 1) > 0,
            totalsRow = (table["totalsRowCount"]?.toIntOrNull() ?: 0) > 0,
            rowStripes = look?.bool("showRowStripes") == true,
            columnStripes = look?.bool("showColumnStripes") == true,
            firstColumn = look?.bool("showFirstColumn") == true,
            lastColumn = look?.bool("showLastColumn") == true,
        )
        builder.extend(range.lastRow, range.lastColumn)
    }

    private companion object {
        const val MAX_TABLES = 200

        /** Una cella con qualcosa dentro non può essere più corta: `<c r="A1"/>`. */
        const val MIN_CELL_BYTES = 11
        val PICTURES = setOf("image", "chart", "chartEx", "diagramData")
    }
}

/** I testi del file, che le celle richiamano per numero. */
private fun readStrings(input: InputStream): List<String> {
    val out = ArrayList<String>()
    val text = StringBuilder()
    Xml.read(input, object : DefaultHandler() {
        private var inside = false

        // la pronuncia dei testi giapponesi non fa parte del testo
        private var phonetic = false

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            when (localName) {
                "si" -> text.setLength(0)
                "rPh" -> phonetic = true
                "t" -> inside = !phonetic
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inside) text.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (localName) {
                "si" -> out += unescape(text.toString())
                "rPh" -> phonetic = false
                "t" -> inside = false
            }
        }
    })
    return out
}

private val ESCAPED = Regex("_x([0-9A-Fa-f]{4})_")

/** I caratteri che l'XML non può contenere Excel li scrive così: `_x000D_`. */
internal fun unescape(text: String): String = if ("_x" !in text) text else ESCAPED.replace(text) { it.groupValues[1].toInt(16).toChar().toString() }

private val TO_ESCAPE = Regex("_(?=x[0-9A-Fa-f]{4}_)|[\u0000-\u0008\u000B-\u001F]")

/** Il contrario di [unescape]. */
internal fun escape(text: String): String = TO_ESCAPE.replace(text) { "_x%04X_".format(java.util.Locale.ROOT, it.value[0].code) }

/** Quante celle ci sono in un foglio, contando gli elementi `c` senza leggere l'XML; si ferma appena passa [limit]. */
internal fun countCells(input: InputStream, limit: Int): Int {
    val buffer = ByteArray(64 * 1024)
    var count = 0
    var opening = false
    var before = 0
    var last = 0
    while (count <= limit) {
        val n = input.read(buffer)
        if (n < 0) break
        for (i in 0 until n) {
            val b = buffer[i].toInt()
            when (b) {
                '<'.code -> opening = true
                '/'.code, '>'.code, ' '.code, '\n'.code, '\r'.code, '\t'.code -> {
                    if (opening && last == 'c'.code && (before == '<'.code || before == ':'.code)) count++
                    opening = false
                }
            }
            before = last
            last = b
        }
    }
    return count
}
