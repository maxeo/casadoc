package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.Sheet
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Scrive una cartella di Excel una riga alla volta: i testi stanno nelle loro celle e non in un elenco comune, che andrebbe tenuto in memoria.
 * Un testo resta testo anche se comincia con `=`.
 */
internal class XlsxSink(file: File, private val notes: Notes) : TableSink {
    private val zip = ZipOutputStream(file.outputStream().buffered())
    private val out = zip.bufferedWriter()
    private val names = ArrayList<String>()
    private val formats = LinkedHashMap<String, Int>()

    // le prime righe aspettano: la larghezza delle colonne va scritta prima di loro
    private val waiting = ArrayList<List<Value>>()
    private var title = ""
    private var started = false
    private var row = 0

    override fun table(name: String) {
        end()
        title = name
        begin(name)
    }

    private fun begin(name: String) {
        names += free(name)
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet${names.size}.xml"))
        out.write("$HEADER<worksheet xmlns=\"$MAIN\">")
        started = false
        row = 0
    }

    /** I nomi dei fogli hanno regole loro: 31 caratteri, qualche segno vietato, maiuscole che non contano. */
    private fun free(name: String): String {
        val base = name.map { if (it in "[]:*?/\\" || it.isISOControl()) '_' else it }.joinToString("").trim('\'', ' ').ifEmpty { "Sheet" }
        return generateSequence(1) { it + 1 }.map { n -> if (n == 1) base.take(MAX_NAME) else " ($n)".let { base.take(MAX_NAME - it.length) + it } }
            .first { new -> names.none { it.equals(new, true) } && !new.equals("history", true) }
    }

    override fun row(cells: List<Value>) {
        if (!started) {
            waiting += cells
            if (waiting.size == SAMPLE) start()
            return
        }
        write(cells)
    }

    private fun start() {
        val widths = IntArray(minOf(Sheet.MAX_COLUMNS, waiting.maxOfOrNull { it.size } ?: 0))
        for (cells in waiting) for (i in 0 until minOf(cells.size, widths.size)) widths[i] = maxOf(widths[i], size(cells[i]))
        if (widths.isNotEmpty()) {
            out.write("<cols>")
            widths.forEachIndexed { i, w -> out.write("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${w.coerceIn(8, 60) + 2}\" customWidth=\"1\"/>") }
            out.write("</cols>")
        }
        out.write("<sheetData>")
        started = true
        waiting.forEach(::write)
        waiting.clear()
    }

    private fun size(v: Value) = when (v) {
        Value.Empty -> 0
        is Value.Text -> v.text.substringBefore('\n').length
        is Value.Number -> v.written?.length ?: (v.raw.length + 1)
        is Value.Bool -> 6
        is Value.Moment -> v.iso.length
    }

    private fun write(cells: List<Value>) {
        if (row == Sheet.MAX_ROWS) {
            notes.add(UiText(R.string.convert_note_more_sheets))
            finish()
            begin(title)
            started = true
            out.write("<sheetData>")
        }
        row++
        if (cells.size > Sheet.MAX_COLUMNS) notes.add(UiText(R.string.convert_note_columns_cut))
        if (cells.all { it == Value.Empty }) return
        out.write("<row r=\"$row\">")
        for (i in 0 until minOf(cells.size, Sheet.MAX_COLUMNS)) {
            val at = CellName.ofColumn(i + 1) + row
            when (val v = cells[i]) {
                Value.Empty -> {}
                is Value.Text -> text(at, v.text)
                is Value.Number -> out.write("<c r=\"$at\"${style(v.format)}><v>${v.raw}</v></c>")
                is Value.Bool -> out.write("<c r=\"$at\" t=\"b\"><v>${if (v.value) 1 else 0}</v></c>")
                is Value.Moment -> out.write("<c r=\"$at\"${style(v.format)}><v>${Numbers.raw(v.serial)}</v></c>")
            }
        }
        out.write("</row>")
    }

    private fun text(at: String, text: String) {
        if (text.length > MAX_TEXT) notes.add(UiText(R.string.convert_note_long_text))
        // con l'apostrofo di Excel resta testo anche se poi la cella si modifica
        val quote = if (text.isNotEmpty() && text[0] in "=+-@") " s=\"1\"" else ""
        out.write("<c r=\"$at\"$quote t=\"inlineStr\"><is><t xml:space=\"preserve\">")
        out.write(escape(text.take(MAX_TEXT)))
        out.write("</t></is></c>")
    }

    private fun style(format: String?) = if (format == null) "" else " s=\"${formats.getOrPut(format) { FIRST_STYLE + formats.size }}\""

    private fun end() {
        if (names.isEmpty()) return
        if (!started) start()
        finish()
    }

    private fun finish() {
        out.write("</sheetData></worksheet>")
        out.flush()
        zip.closeEntry()
    }

    override fun close() {
        out.use {
            end()
            val sheets = names.indices.map { it + 1 }
            part("xl/workbook.xml", "<workbook xmlns=\"$MAIN\" xmlns:r=\"$RELATIONS\"><sheets>" +
                sheets.joinToString("") { "<sheet name=\"${escape(names[it - 1])}\" sheetId=\"$it\" r:id=\"rId$it\"/>" } + "</sheets></workbook>")
            part("xl/_rels/workbook.xml.rels", relations(sheets.map { "worksheet" to "worksheets/sheet$it.xml" } + ("styles" to "styles.xml")))
            part("xl/styles.xml", styles())
            part("_rels/.rels", relations(listOf("officeDocument" to "xl/workbook.xml")))
            part("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"$KIND.sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"$KIND.styles+xml\"/>" +
                sheets.joinToString("") { "<Override PartName=\"/xl/worksheets/sheet$it.xml\" ContentType=\"$KIND.worksheet+xml\"/>" } + "</Types>")
        }
    }

    private fun part(name: String, xml: String) {
        zip.putNextEntry(ZipEntry(name))
        out.write(HEADER + xml)
        out.flush()
        zip.closeEntry()
    }

    private fun relations(all: List<Pair<String, String>>) = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        all.mapIndexed { i, (type, target) -> "<Relationship Id=\"rId${i + 1}\" Type=\"$RELATIONS/$type\" Target=\"$target\"/>" }.joinToString("") + "</Relationships>"

    private fun styles(): String {
        val xf = "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\""
        val codes = formats.keys.withIndex().filter { it.value.length <= MAX_CODE }
        return "<styleSheet xmlns=\"$MAIN\">" +
            (if (codes.isEmpty()) "" else "<numFmts count=\"${codes.size}\">" + codes.joinToString("") { (i, code) -> "<numFmt numFmtId=\"${FIRST_FORMAT + i}\" formatCode=\"${escape(code)}\"/>" } + "</numFmts>") +
            "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\">$xf/></cellStyleXfs>" +
            "<cellXfs count=\"${FIRST_STYLE + formats.size}\">$xf xfId=\"0\"/>$xf xfId=\"0\" quotePrefix=\"1\"/>" +
            formats.keys.withIndex().joinToString("") { (i, code) -> "<xf numFmtId=\"${if (code.length <= MAX_CODE) FIRST_FORMAT + i else 0}\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" } +
            "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
    }

    companion object {
        private const val HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val KIND = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        private const val SAMPLE = 200
        private const val MAX_NAME = 31
        private const val MAX_TEXT = 32_767
        private const val MAX_CODE = 255
        private const val FIRST_FORMAT = 164
        private const val FIRST_STYLE = 2
        private val ESCAPED = Regex("_(?=x[0-9A-Fa-f]{4}_)")

        /** Un testo per l'XML di Excel, che i caratteri proibiti li scrive `_x0001_`. */
        fun escape(text: String): String {
            if (text.none { it < ' ' || it in "&<>\"_" || it >= '\uD800' }) return text
            val s = ESCAPED.replace(text, "_x005F_")
            return buildString(s.length + 16) {
                s.forEachIndexed { i, c ->
                    when {
                        c == '&' -> append("&amp;")
                        c == '<' -> append("&lt;")
                        c == '>' -> append("&gt;")
                        c == '"' -> append("&quot;")
                        c == '\n' || c == '\t' -> append(c)
                        c < ' ' -> append("_x%04X_".format(java.util.Locale.ROOT, c.code))
                        c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() != true || c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() != true || c >= '\uFFFE' -> append('\uFFFD')
                        else -> append(c)
                    }
                }
            }
        }
    }
}
