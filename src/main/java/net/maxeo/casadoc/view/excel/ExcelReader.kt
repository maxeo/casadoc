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
    /** [split] divide in pezzi i fogli troppo grandi; chi modifica il file vuole invece un foglio per foglio. */
    fun open(file: File, name: String, split: Boolean = true): PageSource = open(file.content(), name, split)

    fun open(file: Content, name: String, split: Boolean = true): PageSource = workbook(file, split = split).let { book ->
        try {
            SheetPage(book)
        } catch (e: Throwable) {
            book.close()
            throw e
        }
    }

    internal fun workbook(file: File, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS), split: Boolean = false): Workbook = workbook(file.content(), maxCells, split)

    internal fun workbook(file: Content, maxCells: Int = MemoryBudget.cells(Sheet.MAX_CELLS), split: Boolean = false): Workbook {
        val pack = OfficePackage.open(file)
        return try {
            ExcelPackage(file, pack, maxCells, split).workbook()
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
internal class ExcelPackage(
    private val file: Content,
    val pack: OfficePackage,
    private val maxCells: Int,
    private val split: Boolean,
    known: Lazy<List<String>?>? = null,
) {
    private val main = pack.related("", "officeDocument") ?: "xl/workbook.xml"
    var date1904 = false
    val styles by lazy(LazyThreadSafetyMode.NONE) { ExcelStyles(related("styles"), ExcelColors(related("theme"))) }
    // tutti in memoria finché non sono troppi: oltre, ogni foglio si prende i suoi
    val stringsPart by lazy(LazyThreadSafetyMode.NONE) { pack.related(main, "sharedStrings") }
    private val allTexts = known ?: lazy(LazyThreadSafetyMode.NONE) {
        val input = stringsPart?.let(pack::open) ?: return@lazy emptyList<String>()
        input.use(::allStrings)
    }
    val strings: List<String>? get() = allTexts.value

    /** Quello che diventa un foglio della cartella: tutto il foglio [part], o il suo pezzo [piece] secondo il taglio [cut]. */
    class Entry(val part: String, val cut: Cut? = null, val piece: Int = 0)

    // senza OfficePackage.xml, che terrebbe in memoria l'albero degli stili anche dopo averlo letto
    private fun related(type: String): XmlNode? = pack.related(main, type)?.let(::tree)

    private fun tree(part: String): XmlNode? = pack.open(part)?.use(Xml::parse)

    fun workbook(): Workbook {
        val root = tree(main)?.takeIf { it.name == "workbook" } ?: throw UnreadableException(tr(R.string.office_not_workbook))
        val sheets = worksheets(pack, main, root)
        if (sheets.isEmpty()) throw UnreadableException(tr(R.string.office_no_sheets))
        val names = ArrayList<String>()
        val entries = ArrayList<Entry>()
        val warnings = ArrayList<String>()
        for (s in sheets) {
            if (s.hidden) continue
            if (s.part == null) {
                warnings += tr(R.string.office_not_a_worksheet, s.name)
                continue
            }
            val cut = tooLong(s.part)
            if (cut != null && split && cut.pieces.size > 1) {
                cut.pieces.forEachIndexed { n, p ->
                    names += "${s.name} · ${tr(R.string.office_rows, Formats.number(p.first.toLong()), Formats.number(p.last.toLong()))}"
                    entries += Entry(s.part, cut, n)
                }
                warnings += tr(R.string.office_sheet_split, s.name, cut.pieces.size)
                continue
            }
            names += s.name
            entries += Entry(s.part)
            if (cut != null) warnings += tr(R.string.office_sheet_too_large, s.name, Formats.number(maxCells.toLong()))
        }
        val hidden = sheets.count { it.hidden }
        if (names.isEmpty()) throw UnreadableException(tr(R.string.office_only_hidden_or_unsupported))
        if (hidden > 0) warnings += trCount(R.plurals.office_hidden_sheets, hidden, hidden)
        if (entries.map { it.part }.distinct().any(::hasPictures)) warnings += tr(R.string.office_pictures_not_shown)
        date1904 = root.child("workbookPr")?.bool("date1904") == true
        // i testi sono già letti quando si cerca: il primo foglio si apre subito
        val finder = if (entries.none { it.cut != null }) null else ExcelSearch(names, entries, date1904, { searching -> ExcelPackage(file, searching, maxCells, split, allTexts) }, file)
        return Workbook(names, date1904, warnings, pack, finder) { read(entries[it]) }
    }

    private fun hasPictures(part: String) = pack.relationships(part).any { drawing -> drawing.type == "drawing" && pack.relationships(drawing.target).any { it.type in PICTURES } }

    // l'avviso si dà all'apertura, quando i fogli non sono ancora letti: di quelli che potrebbero passare il limite si contano le celle
    private fun tooLong(part: String): Cut? = if (pack.size(part) / MIN_CELL_BYTES <= maxCells) null else pack.open(part)!!.use { cut(it, maxCells) }.takeIf { it.cells > maxCells }

    fun read(entry: Entry): Sheet {
        val part = entry.part
        val relations = pack.relationships(part).associateBy { it.id }
        val builder = SheetBuilder(styles.cells)
        val tables = tables(part)
        val cut = entry.cut
        val header = cut != null && entry.piece > 0 && repeatsHeader(cut, tables)
        val window = cut?.let { window(it, entry.piece, header) }
        if (window != null) {
            builder.rowShift = window.shift
            builder.repeatsHeader = header
        }
        val input = { if (cut == null) pack.open(part)!! else PartsStream(pack.open(part)!!, cut.ranges(entry.piece, header)) }
        // un pezzo ha le sue celle, contate: il limite serve solo a una riga senza fine
        val limit = if (cut == null) maxCells else maxOf(maxCells, Sheet.MAX_COLUMNS)
        val texts = strings
        val before = cut?.pieces?.get(entry.piece)?.before ?: 0
        try {
            ExcelSheetHandler(builder, texts, styles, date1904, limit, window, before, if (header) 1 else 0, { relations[it] }).read(input())
        } catch (e: UnreadableException) {
            // di un file tagliato a metà resta quello che c'è
            if (cut == null || cut.tail >= 0 || builder.cellCount == 0) throw e
            builder.truncated = true
        }
        if (texts == null) resolveStrings(builder)
        for (table in tables) readTable(table, builder, window)
        for (r in relations.values) if (!r.external) readExtra(r, builder, window)
        return builder.build()
    }

    fun tables(part: String): List<XmlNode> =
        pack.relationships(part).filter { it.type == "table" && !it.external }.take(MAX_TABLES).mapNotNull { tree(it.target) }

    /** La prima riga torna in testa agli altri pezzi se è un'intestazione: bloccata in alto, o di una tabella. */
    fun repeatsHeader(cut: Cut, tables: List<XmlNode>) = cut.firstRow == 1 && (cut.frozen || tables.any(::headerOnTop))

    private fun headerOnTop(table: XmlNode) = (table["headerRowCount"]?.toIntOrNull() ?: 1) > 0 && CellRange.parse(table["ref"])?.firstRow == 1

    /** Con tantissimi testi condivisi si leggono solo quelli che il foglio ha richiamato, dopo averlo letto. */
    private fun resolveStrings(builder: SheetBuilder) {
        val used = builder.sharedUsed()
        if (used.isEmpty) return
        val found = HashMap<Int, String>(used.cardinality() * 4 / 3 + 1)
        pack.open(stringsPart!!)!!.use { readStrings(it, used.length(), used::get) { n, text -> found[n] = text } }
        builder.resolveShared(found::get)
    }

    private fun readExtra(r: Relationship, builder: SheetBuilder, window: Window?) {
        when (r.type) {
            "comments" -> tree(r.target)?.child("commentList")?.children("comment")?.forEach { c ->
                val key = window.key(CellName.parse(c["ref"]))
                val text = c.child("text")?.descendants()?.filter { it.name == "t" }?.joinToString("") { it.text }.orEmpty().trim()
                // delle conversazioni qui c'è solo un «aggiorna Excel»: vale il testo vero, letto prima o dopo
                if (key >= 0 && text.isNotEmpty()) builder.notes.putIfAbsent(key, text)
            }
            "threadedComment" -> tree(r.target)?.children("threadedComment")?.groupBy { window.key(CellName.parse(it["ref"])) }?.forEach { (key, all) ->
                if (key >= 0) builder.notes[key] = all.mapNotNull { it.child("text")?.text }.joinToString("\n")
            }
        }
    }

    private fun readTable(table: XmlNode, builder: SheetBuilder, window: Window?) {
        val whole = CellRange.parse(table["ref"]) ?: return
        val range = if (window == null) whole else window.clip(whole) ?: return
        val look = table.child("tableStyleInfo")
        builder.tables += Table(
            range, styles.table(look?.get("name")),
            // di una tabella tagliata l'intestazione sta solo nel pezzo dove comincia, i totali in quello dove finisce
            headerRow = (table["headerRowCount"]?.toIntOrNull() ?: 1) > 0 && (window == null || window.local(whole.firstRow) > 0),
            totalsRow = (table["totalsRowCount"]?.toIntOrNull() ?: 0) > 0 && (window == null || window.local(whole.lastRow) > 0),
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

/** Oltre, i testi non si tengono tutti insieme in memoria. */
internal const val MANY_STRINGS = 200_000

/** Tutti i testi del file; null se sono più di [MANY_STRINGS]. */
private fun allStrings(input: InputStream): List<String>? {
    val out = ArrayList<String>()
    return if (readStrings(input, MANY_STRINGS, { true }) { _, text -> out += text }) out else null
}

/** I testi del file, che le celle richiamano per numero: dà a [found] quelli che [wanted] chiede, fino al numero [end]; falso se ce ne sono altri. */
internal fun readStrings(input: InputStream, end: Int, wanted: (Int) -> Boolean, found: (Int, String) -> Unit): Boolean {
    val text = StringBuilder()
    var number = 0
    var more = false
    try {
        Xml.read(input, object : DefaultHandler() {
            private var inside = false

            // la pronuncia dei testi giapponesi non fa parte del testo
            private var phonetic = false
            private var keep = false

            override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
                when (localName) {
                    "si" -> {
                        if (number >= end) throw Full
                        text.setLength(0)
                        keep = wanted(number)
                    }
                    "rPh" -> phonetic = true
                    "t" -> inside = keep && !phonetic
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inside) text.append(ch, start, length)
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                when (localName) {
                    "si" -> {
                        if (keep) found(number, unescape(text.toString()))
                        number++
                    }
                    "rPh" -> phonetic = false
                    "t" -> inside = false
                }
            }
        })
    } catch (_: Full) {
        more = true
    }
    return !more
}

/** Ferma la lettura dei testi quando quelli che servono sono finiti. */
private object Full : RuntimeException(null, null, false, false) {
    private fun readResolve(): Any = Full
}

private val ESCAPED = Regex("_x([0-9A-Fa-f]{4})_")

/** I caratteri che l'XML non può contenere Excel li scrive così: `_x000D_`. */
internal fun unescape(text: String): String = if ("_x" !in text) text else ESCAPED.replace(text) { it.groupValues[1].toInt(16).toChar().toString() }

private val TO_ESCAPE = Regex("_(?=x[0-9A-Fa-f]{4}_)|[\u0000-\u0008\u000B-\u001F]")

/** Il contrario di [unescape]. */
internal fun escape(text: String): String = TO_ESCAPE.replace(text) { "_x%04X_".format(java.util.Locale.ROOT, it.value[0].code) }
