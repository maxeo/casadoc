package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange

/** Una cella come sta nel file: il segno `c` va da [start] a [inner], e tutta finisce a [end]. */
class RawCell(val row: Int, val column: Int, val start: Int, val inner: Int, val innerEnd: Int, val end: Int)

/** Una formula: [shared] è il gruppo di cui fa parte, [area] le celle che riempie da sola se è di matrice. */
class RawFormula(val row: Int, val column: Int, val text: String, val shared: String?, val area: CellRange?)

/** Il valore da mettere in una cella: il tipo (`t`) e quello che ci va dentro. */
class CellValue(val type: String?, val xml: String)

/** Un foglio scorso una volta sola: dove cominciano le righe, le formule e quello che impedisce di scrivere. */
class SheetXml(val bytes: ByteArray) {
    private val rows = ArrayList<RawRow>()
    private var data: RawCell? = null
    private var dimension: Pair<Int, Int>? = null
    private val columns = ArrayList<Triple<Int, Int, Int>>()
    val prefix: String
    val merges = ArrayList<CellRange>()
    val formulas = ArrayList<RawFormula>()
    var protected = false
        private set

    private class RawRow(val number: Int, val start: Int, val inner: Int, var innerEnd: Int = inner, var end: Int = inner)

    init {
        XmlText.checkEncoding(bytes)
        val c = XmlCursor(bytes)
        if (!c.next()) unusual()
        prefix = c.name.removeSuffix("worksheet")
        fun name(s: String) = (prefix + s).toByteArray()
        val (cell, row, sheetData) = Triple(name("c"), name("row"), name("sheetData"))
        val others = listOf("mergeCell", "sheetProtection", "dimension", "col", "extLst").associateBy(::name)
        var number = 0
        var column = 0
        while (c.next()) {
            if (c.kind == XmlCursor.Kind.CLOSE) {
                if (c.isNamed(row)) rows.last().apply {
                    innerEnd = c.start
                    end = c.end
                } else if (c.isNamed(sheetData)) data = data!!.let { RawCell(0, 0, it.start, it.inner, c.start, c.end) }
                continue
            }
            if (c.isNamed(cell)) {
                val key = CellName.parse(c.attribute("r"))
                column = if (key >= 0) CellName.column(key) else column + 1
                if (c.kind == XmlCursor.Kind.OPEN) inside(c, number, column)
            } else if (c.isNamed(row)) {
                number = c.attribute("r")?.toIntOrNull() ?: (number + 1)
                column = 0
                rows += RawRow(number, c.start, c.end)
            } else if (c.isNamed(sheetData)) data = RawCell(0, 0, c.start, c.end, c.end, c.end)
            else when (others.entries.firstOrNull { c.isNamed(it.key) }?.value) {
                "mergeCell" -> CellRange.parse(c.attribute("ref"))?.let(merges::add)
                "sheetProtection" -> protected = c.attribute("sheet") in TRUE
                "dimension" -> dimension = c.start to c.end
                "col" -> c.attribute("style")?.toIntOrNull()?.let { columns += Triple(c.attribute("min")!!.toInt(), c.attribute("max")!!.toInt(), it) }
                "extLst" -> c.skip()
            }
        }
        // righe in disordine: non si saprebbe dove metterne una nuova
        if (data == null || rows.zipWithNext().any { (a, b) -> a.number >= b.number }) unusual()
    }

    // di una cella qui interessa solo la formula
    private fun inside(c: XmlCursor, row: Int, column: Int) {
        val formula = (prefix + "f").toByteArray()
        var depth = 1
        while (depth > 0) {
            if (!c.next()) unusual()
            if (c.kind == XmlCursor.Kind.CLOSE) {
                depth--
                continue
            }
            if (c.isNamed(formula)) {
                val kind = c.attribute("t")
                val area = if (kind == "array" || kind == "dataTable") CellRange.parse(c.attribute("ref")) ?: CellRange(row, column, row, column) else null
                val shared = if (kind == "shared") c.attribute("si") else null
                val from = c.end
                val to = c.skip()
                formulas += RawFormula(row, column, if (to > from) XmlText.decode(raw(from, to)) else "", shared, area)
            } else if (c.kind == XmlCursor.Kind.OPEN) depth++
        }
    }

    fun raw(from: Int, to: Int) = String(bytes, from, to - from, Charsets.UTF_8)

    fun tag(cell: RawCell) = raw(cell.start, cell.inner)

    /** Il pezzo [name] di una cella, contenuto e basta; null se non c'è. */
    fun inside(cell: RawCell, name: String): String? = span(cell, name)?.let { (_, inner, innerEnd) -> raw(inner, innerEnd) }

    private fun span(cell: RawCell, name: String): List<Int>? {
        val c = XmlCursor(bytes, cell.inner)
        val wanted = (prefix + name).toByteArray()
        while (c.at < cell.innerEnd && c.next() && c.start < cell.innerEnd) {
            val (start, inner) = c.start to c.end
            val found = c.isNamed(wanted)
            val innerEnd = c.skip()
            if (found) return listOf(start, inner, innerEnd, c.end)
        }
        return null
    }

    private fun row(number: Int) = rows.binarySearchBy(number) { it.number }

    /** Le celle di una riga, in ordine. */
    private fun cells(row: RawRow): Sequence<RawCell> = sequence {
        val c = XmlCursor(bytes, row.inner)
        val name = (prefix + "c").toByteArray()
        var column = 0
        while (c.at < row.innerEnd && c.next() && c.start < row.innerEnd) {
            val (start, inner) = c.start to c.end
            val named = c.isNamed(name)
            val key = if (named) CellName.parse(c.attribute("r")) else -1
            val innerEnd = c.skip()
            if (!named) continue
            column = if (key >= 0) CellName.column(key) else column + 1
            yield(RawCell(row.number, column, start, inner, innerEnd, c.end))
        }
    }

    fun cell(row: Int, column: Int): RawCell? = row(row).let { if (it < 0) null else cells(rows[it]).firstOrNull { c -> c.column == column } }

    /** Lo stile di una cella, anche se non c'è: quello della riga o della colonna. */
    fun style(row: Int, column: Int): Int {
        cell(row, column)?.let { return XmlText.attribute(tag(it), "s")?.toIntOrNull() ?: 0 }
        val r = row(row)
        val own = if (r < 0) null else raw(rows[r].start, rows[r].inner).takeIf { XmlText.attribute(it, "customFormat") in TRUE }?.let { XmlText.attribute(it, "s")?.toIntOrNull() }
        return own ?: columns.firstOrNull { column in it.first..it.second }?.third ?: 0
    }

    /** I cambi per mettere [value] in una cella, o per svuotarla se è null; [style] è lo stile che avrà. */
    fun write(part: String, row: Int, column: Int, value: CellValue?, style: Int): List<Splice> {
        val old = cell(row, column)
        if (old != null) {
            val rest = span(old, "extLst")?.let { raw(it[0], it[3]) }.orEmpty()
            var tag = XmlText.with(RunText.opened(tag(old)), "t", value?.type)
            if (style != style(row, column)) tag = XmlText.with(tag, "s", "$style")
            val inner = value?.xml.orEmpty() + rest
            return listOf(Splice(part, old.start, raw(old.start, old.end), if (inner.isEmpty()) tag.dropLast(1) + "/>" else "$tag$inner</${prefix}c>"))
        }
        if (value == null) return emptyList()
        val made = "<${prefix}c r=\"${CellName.ofColumn(column)}$row\"${if (style != 0) " s=\"$style\"" else ""}${value.type?.let { " t=\"$it\"" }.orEmpty()}>${value.xml}</${prefix}c>"
        val out = ArrayList<Splice>()
        val at = row(row)
        if (at >= 0) {
            val r = rows[at]
            var tag = raw(r.start, r.inner)
            // l'intervallo di colonne scritto sulla riga è un aiuto facoltativo: se non è più vero si toglie
            val spans = XmlText.attribute(tag, "spans")
            if (spans != null && !spans.split(' ').any { s -> s.split(':').mapNotNull { it.toIntOrNull() }.let { it.size == 2 && column in it[0]..it[1] } }) tag = XmlText.with(tag, "spans", null)
            if (tag.endsWith("/>")) out += Splice(part, r.start, raw(r.start, r.end), RunText.opened(tag) + made + "</${prefix}row>")
            else {
                if (tag.toByteArray().size != r.inner - r.start) out += Splice(part, r.start, raw(r.start, r.inner), tag)
                out += Splice(part, cells(r).firstOrNull { it.column > column }?.start ?: r.innerEnd, "", made)
            }
        } else {
            val whole = "<${prefix}row r=\"$row\">$made</${prefix}row>"
            val d = data!!
            val next = rows.getOrNull(-at - 1)
            out += if (d.end == d.inner) Splice(part, d.start, raw(d.start, d.end), RunText.opened(raw(d.start, d.end)) + whole + "</${prefix}sheetData>")
            else Splice(part, next?.start ?: d.innerEnd, "", whole)
        }
        dimension?.let { (from, to) ->
            val tag = raw(from, to)
            val area = CellRange.parse(XmlText.attribute(tag, "ref"))
            if (area != null && !area.contains(row, column)) {
                val (r1, c1) = minOf(area.firstRow, row) to minOf(area.firstColumn, column)
                val (r2, c2) = maxOf(area.lastRow, row) to maxOf(area.lastColumn, column)
                out += Splice(part, from, tag, XmlText.with(tag, "ref", "${CellName.ofColumn(c1)}$r1:${CellName.ofColumn(c2)}$r2"))
            }
        }
        return out
    }

    /** I cambi per togliere i risultati salvati delle formule nelle celle [stale]. */
    fun forget(part: String, stale: Collection<Pair<Int, Int>>): List<Splice> {
        val out = ArrayList<Splice>()
        for ((number, columns) in stale.groupBy({ it.first }, { it.second })) {
            val r = row(number)
            if (r < 0) continue
            val wanted = columns.toSet()
            for (c in cells(rows[r])) if (c.column in wanted) {
                val v = span(c, "v") ?: continue
                val tag = tag(c)
                if (XmlText.attribute(tag, "t") != null) out += Splice(part, c.start, tag, XmlText.with(tag, "t", null))
                out += Splice(part, v[0], raw(v[0], v[3]), "")
            }
        }
        return out.sortedBy { it.at }
    }

    private fun unusual(): Nothing = throw NotEditable(UiText(R.string.officeedit_unusual))

    private companion object {
        val TRUE = setOf("1", "true")
    }
}
