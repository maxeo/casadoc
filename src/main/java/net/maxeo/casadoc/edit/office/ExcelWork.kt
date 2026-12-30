package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.excel.ExcelColors
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.excel.ExcelStyles
import net.maxeo.casadoc.view.excel.escape
import net.maxeo.casadoc.view.excel.unescape
import net.maxeo.casadoc.view.excel.worksheets
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.formula.FormulaText
import net.maxeo.casadoc.view.sheet.formula.Values
import java.io.File
import java.util.BitSet

/** La correzione di un xlsx: una cella si chiama col numero del foglio che si vede e il suo nome, `0!B7`. */
class ExcelWork(base: File) : OfficeWork(base) {
    private val main = entry(pack.related("", "officeDocument")!!)
    private val book = pack.xml(main)!!
    private val date1904 = book.child("workbookPr")?.bool("date1904") == true

    /** Tutti i fogli di celle, anche quelli nascosti: pure le loro formule possono dipendere da quello che si cambia. */
    private val sheets = worksheets(pack, main, book).filter { it.part != null }
    private val visible = sheets.filter { !it.hidden }
    private val stylesPart = pack.related(main, "styles")?.let(::entry)

    // un foglio si scorre una volta per contenuto: quello che si modifica e com'era prima
    private val scanned = LinkedHashMap<ByteArray, SheetXml>()

    init {
        if (sheets.sumOf { pack.size(it.part!!) } > MAX_SHEETS) throw NotEditable(UiText(R.string.officeedit_too_large))
    }

    // un foglio per foglio, anche enorme: chi modifica chiama le celle col numero del foglio
    override fun page(file: File): PageSource = ExcelReader.open(file, file.name, split = false)

    private fun scan(bytes: ByteArray): SheetXml = scanned.entries.firstOrNull { it.key === bytes }?.value ?: SheetXml(bytes).also {
        while (scanned.size > 1) scanned.remove(scanned.keys.first())
        scanned[bytes] = it
    }

    private inner class Place(id: String) {
        val index: Int = id.substringBefore('!').toInt()
        val part: String = entry(visible[index].part!!)
        val sheet: SheetXml = scan(this@ExcelWork.part(part))
        private val key: Long = CellName.parse(id.substringAfter('!')).also { require(it >= 0) }

        // di celle unite conta la prima
        val merge: CellRange? = sheet.merges.firstOrNull { it.contains(CellName.row(key), CellName.column(key)) }
        val row: Int = merge?.firstRow ?: CellName.row(key)
        val column: Int = merge?.firstColumn ?: CellName.column(key)
        val name: String = CellName.ofColumn(column) + row
        val id: String = "$index!$name"
        val cell: RawCell? = sheet.cell(row, column)
        val style: Int = sheet.style(row, column)
        val formula: RawFormula? = sheet.formulas.firstOrNull { it.row == row && it.column == column }
        val input: CellInput = CellInput(code(style), date1904)
        val rich: Pair<XmlTree, RunText>? = cell?.let(::richOf)
        val entry: CellEntry = rich?.let { CellEntry(CellType.TEXT, text = it.second.text) } ?: value()

        private fun value(): CellEntry {
            val v = (cell ?: return CellEntry(CellType.EMPTY)).let { sheet.inside(it, "v") }?.let(XmlText::decode)
            return when (XmlText.attribute(sheet.tag(cell), "t")) {
                "s" -> CellEntry(CellType.TEXT, text = v?.trim()?.toIntOrNull()?.let(::shared).orEmpty())
                "inlineStr" -> CellEntry(CellType.TEXT, text = sheet.inside(cell, "is")?.let { plain("<is>$it</is>", sheet.prefix) }.orEmpty())
                "str" -> CellEntry(CellType.TEXT, text = unescape(v.orEmpty()))
                "e" -> CellEntry(CellType.TEXT, text = v.orEmpty())
                "b" -> CellEntry(CellType.BOOLEAN, if (v == "1" || v == "true") 1.0 else 0.0)
                else -> v?.toDoubleOrNull()?.let { CellEntry(CellType.NUMBER, it) } ?: if (v == null) CellEntry(CellType.EMPTY) else CellEntry(CellType.TEXT, text = v)
            }
        }

        // una cella con più stili: l'elemento che la contiene e il suo testo a tratti
        private fun richOf(c: RawCell): Pair<XmlTree, RunText>? {
            val raw = when (XmlText.attribute(sheet.tag(c), "t")) {
                "s" -> sheet.inside(c, "v")?.trim()?.toIntOrNull()?.let { strings?.item(it) }?.takeIf { strings!!.prefix == sheet.prefix }
                "inlineStr" -> sheet.inside(c, "is")?.let { "<${sheet.prefix}is>$it</${sheet.prefix}is>" }
                else -> null
            } ?: return null
            if ("<${sheet.prefix}r>" !in raw || "_x" in raw) return null
            val tree = XmlTree(raw.toByteArray())
            return tree to RunText(tree, tree.all[0], sheet.prefix, word = false)
        }
    }

    private fun plain(item: String, prefix: String): String {
        val tree = XmlTree(item.toByteArray())
        return unescape(tree.all.filter { it.name == "${prefix}t" && it.ancestors.none { a -> a.name == "${prefix}rPh" } }.joinToString("") { tree.text(it) })
    }

    private fun shared(n: Int): String = strings?.item(n)?.let { plain(it, strings!!.prefix) }.orEmpty()

    /** I testi in comune fra le celle: si leggono e basta, perché cambiarne uno cambierebbe tutte le celle che lo usano. */
    private class Strings(private val bytes: ByteArray) {
        private val places = ArrayList<IntRange>()
        val prefix: String

        init {
            XmlText.checkEncoding(bytes)
            val c = XmlCursor(bytes)
            prefix = if (c.next()) c.name.removeSuffix("sst") else ""
            val item = (prefix + "si").toByteArray()
            while (c.next()) if (c.kind != XmlCursor.Kind.CLOSE && c.isNamed(item)) {
                val from = c.start
                c.skip()
                places += from until c.end
            }
        }

        fun item(n: Int): String? = places.getOrNull(n)?.let { String(bytes, it.first, it.last + 1 - it.first, Charsets.UTF_8) }
    }

    private val strings by lazy(LazyThreadSafetyMode.NONE) { pack.related(main, "sharedStrings")?.let { Strings(read(entry(it))) } }

    // ---------------------------------------------------------------- stili

    private var stylesRead: Triple<ByteArray, XmlNode, List<CellStyle>>? = null

    private fun styles(): Triple<ByteArray, XmlNode, List<CellStyle>>? {
        val bytes = part(stylesPart ?: return null)
        return stylesRead?.takeIf { it.first === bytes } ?: Xml.parse(bytes.inputStream()).let { Triple(bytes, it, ExcelStyles(it, ExcelColors(null)).cells) }.also { stylesRead = it }
    }

    private fun code(style: Int) = styles()?.third?.getOrNull(style)?.numberFormat ?: CellStyle.GENERAL

    private fun isLocked(style: Int) = styles()?.second?.child("cellXfs")?.children("xf")?.getOrNull(style)?.child("protection")?.bool("locked") != false

    /** Uno stile uguale a [style] ma col formato predefinito [format]: quello che c'è già, o uno nuovo in fondo coi cambi che servono. */
    private fun withFormat(style: Int, format: Int): Pair<Int, List<Splice>> {
        val name = stylesPart ?: return style to emptyList()
        val tree = XmlTree(part(name))
        val prefix = tree.all[0].name.removeSuffix("styleSheet")
        val all = tree.all[0].child("${prefix}cellXfs") ?: return style to emptyList()
        val own = all.children.getOrNull(style) ?: return style to emptyList()
        fun made(e: XmlSpan) = XmlText.with(XmlText.with(tree.openTag(e), "numFmtId", "$format"), "applyNumberFormat", "1") + tree.raw(e.inner, e.end)
        val new = made(own)
        val same = all.children.indexOfFirst { tree.raw(it) == new }
        if (same >= 0) return same to emptyList()
        val tag = tree.openTag(all)
        val count = Splice(name, all.start, tag, XmlText.with(tag, "count", "${all.children.size + 1}"))
        return all.children.size to listOf(count, Splice(name, all.innerEnd, "", new))
    }

    // ---------------------------------------------------------------- celle

    override fun choose(id: String): Choice {
        val p = Place(id)
        val problem = problem(p)
        val text = when {
            p.formula != null -> formula(p)
            p.entry.type == CellType.NUMBER -> p.input.shown(p.entry.number)
            p.entry.type == CellType.BOOLEAN -> Values.logical(p.entry.number != 0.0)
            else -> p.entry.text
        }
        return Choice(p.id, text, problem, p.name, meaning = { typed -> UiText(if (typed == text && p.entry.type == CellType.TEXT) CellType.TEXT.label else p.input.parse(typed, p.entry).type.label) })
    }

    override fun beside(id: String, down: Boolean): String? {
        val p = Place(id)
        val (row, column) = if (down) (p.merge?.lastRow ?: p.row) + 1 to p.column else p.row to (p.merge?.lastColumn ?: p.column) + 1
        return if (row > Sheet.MAX_ROWS || column > Sheet.MAX_COLUMNS) null else "${p.index}!${CellName.ofColumn(column)}$row"
    }

    private fun formula(p: Place): String {
        val f = p.formula!!
        return if (f.area != null && f.text.isEmpty()) "=" else "=" + textOf(p.sheet, f)
    }

    // le formule di un gruppo sono scritte solo nella prima
    private fun textOf(sheet: SheetXml, f: RawFormula): String {
        if (f.shared == null || f.text.isNotEmpty()) return f.text
        val first = masters(sheet)[f.shared] ?: return ""
        return FormulaText.shift(first.text, f.row - first.row, f.column - first.column)
    }

    private var mastersOf: Pair<SheetXml, Map<String?, RawFormula>>? = null

    private fun masters(sheet: SheetXml): Map<String?, RawFormula> = mastersOf?.takeIf { it.first === sheet }?.second
        ?: sheet.formulas.filter { it.shared != null && it.text.isNotEmpty() }.associateBy { it.shared }.also { mastersOf = sheet to it }

    private fun problem(p: Place): UiText? {
        if (p.formula != null || p.sheet.formulas.any { it.area?.contains(p.row, p.column) == true }) return UiText(R.string.officeedit_formula)
        if (p.sheet.protected && isLocked(p.style)) return UiText(R.string.officeedit_sheet_protected)
        val tag = p.cell?.let(p.sheet::tag)
        if (tag != null && (XmlText.attribute(tag, "vm") != null || XmlText.attribute(tag, "cm") != null)) return UiText(R.string.officeedit_special_cell)
        for (r in pack.relationships(p.part)) if (!r.external) when (r.type) {
            // il nome di una colonna sta anche nella tabella: cambiarlo solo qui rovinerebbe il file
            "table" -> pack.xml(r.target)?.let { t ->
                val area = CellRange.parse(t["ref"])
                val header = t["headerRowCount"]?.toIntOrNull() ?: 1
                if (area != null && header > 0 && p.row == area.firstRow && area.contains(p.row, p.column)) return UiText(R.string.officeedit_table_header)
            }
            "pivotTable" -> if (CellRange.parse(pack.xml(r.target)?.child("location")?.get("ref"))?.contains(p.row, p.column) == true) return UiText(R.string.officeedit_pivot)
        }
        return null
    }

    override fun splices(id: String, text: String): List<Splice> {
        val p = Place(id)
        problem(p)?.let { throw NotEditable(it) }
        if (text == choose(id).text) return emptyList()
        val new = p.input.parse(text.replace("\r\n", "\n").replace('\r', '\n'), p.entry)
        if (new.type == CellType.FORMULA) throw NotEditable(UiText(R.string.officeedit_no_formulas))
        if (new.text.length > MAX_TEXT) throw NotEditable(UiText(R.string.officeedit_cell_too_long))
        val x = p.sheet.prefix
        val value = when (new.type) {
            CellType.EMPTY -> null
            CellType.TEXT -> CellValue("inlineStr", "<${x}is>${p.rich?.let { rewritten(it, new.text, x) } ?: "<${x}t xml:space=\"preserve\">${XmlText.encode(escape(new.text))}</${x}t>"}</${x}is>")
            CellType.BOOLEAN -> CellValue("b", "<${x}v>${new.number.toInt()}</${x}v>")
            else -> CellValue(null, "<${x}v>${CellInput.written(new.number)}</${x}v>")
        }
        // una data in una cella che non ne ha il formato si vedrebbe come un numero qualunque
        val fits = new.type.format == 0 || (if (new.type == CellType.PERCENT) p.input.isPercent else p.input.isDate)
        val (style, added) = if (fits) p.style to emptyList() else withFormat(p.style, new.type.format)
        return p.sheet.write(p.part, p.row, p.column, value, style) + added
    }

    private fun rewritten(rich: Pair<XmlTree, RunText>, text: String, prefix: String): String {
        val tree = XmlTree(Step.patch(rich.first.bytes, rich.second.rewrite("", text).sortedBy { it.at }))
        return tree.all[0].children.filter { it.name == "${prefix}r" || it.name == "${prefix}t" }.joinToString("") { tree.raw(it) }
    }

    // ---------------------------------------------------------------- formule che dipendono dalle celle cambiate

    private class Dependent(val row: Int, val column: Int, val reads: List<Pair<Int, CellRange>>?)

    // le formule non si modificano, quindi basta leggerle una volta
    private val dependents: List<List<Dependent>> by lazy(LazyThreadSafetyMode.NONE) {
        sheets.mapIndexed { index, s ->
            val sheet = SheetXml(read(entry(s.part!!)))
            sheet.formulas.flatMap { f ->
                val reads = textOf(sheet, f).takeIf { it.isNotEmpty() }?.let(FormulaText::references)?.map { (name, cells) ->
                    (if (name == null) index else sheets.indexOfFirst { it.name.equals(name, true) }) to cells
                }?.takeIf { all -> all.none { it.first < 0 } }
                val area = f.area
                if (area == null || (area.lastRow - area.firstRow + 1L) * (area.lastColumn - area.firstColumn + 1) > MAX_AREA) listOf(Dependent(f.row, f.column, reads))
                else (area.firstRow..area.lastRow).flatMap { r -> (area.firstColumn..area.lastColumn).map { Dependent(r, it, reads) } }
            }
        }
    }

    /** Le celle coi risultati da rifare, foglio per foglio, dopo aver cambiato quelle dei cambi fatti; [Dependent.reads] nullo vuol dire «tutto». */
    private fun stale(): List<List<Dependent>> {
        // le celle cambiate: per foglio e colonna, le righe
        val dirty = sheets.map { HashMap<Int, BitSet>() }
        fun mark(sheet: Int, row: Int, column: Int) = dirty[sheet].getOrPut(column) { BitSet() }.set(row)
        for (s in steps.take(position)) {
            val key = CellName.parse(s.place.substringAfter('!'))
            mark(sheets.indexOf(visible[s.place.substringBefore('!').toInt()]), CellName.row(key), CellName.column(key))
        }
        fun touched(sheet: Int, r: CellRange) = dirty[sheet].any { (column, rows) -> column in r.firstColumn..r.lastColumn && rows.nextSetBit(r.firstRow).let { it >= 0 && it <= r.lastRow } }
        val found = sheets.map { ArrayList<Dependent>() }
        var left = dependents.map { it }
        var passes = 0
        do {
            var more = false
            left = left.mapIndexed { index, all ->
                all.filter { d ->
                    // catene lunghissime scritte al contrario: si rifà tutto
                    val hit = d.reads == null || passes > MAX_PASSES || d.reads.any { touched(it.first, it.second) }
                    if (hit) {
                        found[index] += d
                        mark(index, d.row, d.column)
                        more = true
                    }
                    !hit
                }
            }
            passes++
        } while (more)
        return found
    }

    /** Quante formule hanno perso il risultato salvato coi cambi fatti fin qui. */
    var staleCount = 0
        private set

    override fun finished(changed: Map<String, ByteArray>): Map<String, ByteArray> {
        staleCount = 0
        if (position == 0) return changed
        val stale = stale()
        staleCount = stale.sumOf { it.size }
        if (staleCount == 0) return changed
        val out = HashMap(changed)
        for ((i, cells) in stale.withIndex()) if (cells.isNotEmpty()) {
            val part = entry(sheets[i].part!!)
            val bytes = out[part] ?: read(part)
            out[part] = Step.patch(bytes, (if (part in parts) scan(bytes) else SheetXml(bytes)).forget(part, cells.map { it.row to it.column }))
        }
        out[main] = recalculated(out[main] ?: read(main))
        return out
    }

    // chi apre il file rifà tutti i conti
    private fun recalculated(bytes: ByteArray): ByteArray {
        val tree = XmlTree(bytes)
        val root = tree.all[0]
        val x = root.name.removeSuffix("workbook")
        val calc = root.child("${x}calcPr")
        if (calc != null) return tree.openTag(calc).let { Step.patch(bytes, listOf(Splice(main, calc.start, it, XmlText.with(it, "fullCalcOnLoad", "1")))) }
        val before = root.children.last { it.name.removePrefix(x) in BEFORE_CALC }
        return Step.patch(bytes, listOf(Splice(main, before.end, "", "<${x}calcPr fullCalcOnLoad=\"1\"/>")))
    }

    private companion object {
        const val MAX_SHEETS = 80L shl 20
        const val MAX_TEXT = 32_767
        const val MAX_AREA = 100_000
        const val MAX_PASSES = 60

        // l'ordine degli elementi della cartella è fisso
        val BEFORE_CALC = setOf("fileVersion", "fileSharing", "workbookPr", "workbookProtection", "bookViews", "sheets", "functionGroups", "externalReferences", "definedNames")
    }
}
