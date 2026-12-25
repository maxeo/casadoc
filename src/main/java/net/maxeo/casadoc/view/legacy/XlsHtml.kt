package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.ColumnWidths
import net.maxeo.casadoc.view.sheet.PlainCells
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder
import java.io.Reader

/** Le tabelle di una pagina web dentro un foglio, una sotto l'altra, col testo com'è scritto. Si legge man mano, senza fidarsi che i tag siano chiusi. */
internal class XlsHtml(private val input: Reader, private val maxCells: Int) {
    private val styles = arrayListOf(CellStyle.DEFAULT)
    private val indexes = HashMap<String, Int>()
    private val sheet = SheetBuilder(styles)
    private val widths = ColumnWidths()

    private var row = 0
    private var column = 0
    private var cells = 0

    /** Fino a che riga ogni colonna è occupata da una cella unita di sopra. */
    private val busy = IntArray(Sheet.MAX_COLUMNS + 2)
    private var depth = 0

    private class Open(val rows: Int, val columns: Int, var bold: Boolean, val align: String?, val fill: String?) {
        var link: String? = null
    }

    private var open: Open? = null
    private val text = StringBuilder()

    fun read(): Sheet {
        while (cells <= maxCells) {
            val c = input.read()
            if (c < 0) break
            when (c.toChar()) {
                '<' -> tag()
                '&' -> entity()
                ' ', '\n', '\r', '\t' -> if (text.isNotEmpty() && !text.last().isWhitespace()) add(' ')
                else -> add(c.toChar())
            }
        }
        if (depth == 0) flushOutside() else endCell()
        sheet.truncated = cells > maxCells
        widths.apply(sheet)
        return sheet.build()
    }

    private fun add(c: Char) {
        if (text.length < PlainCells.MAX_TEXT) text.append(c)
    }

    private fun tag() {
        var c = input.read()
        if (c == '!'.code) return declaration()
        val closing = c == '/'.code
        if (closing) c = input.read()
        // «a < b»: non è un tag
        if (c < 0 || !c.toChar().isLetter() && c != '?'.code) {
            add('<')
            if (c >= 0) add(c.toChar())
            return
        }
        val content = StringBuilder()
        var quote = 0
        while (c >= 0 && (c != '>'.code || quote != 0)) {
            if (quote == c) quote = 0 else if (quote == 0 && (c == '"'.code || c == '\''.code) && content.lastOrNull { !it.isWhitespace() } == '=') quote = c
            if (content.length < MAX_TAG) content.append(c.toChar()) else quote = 0
            c = input.read()
        }
        val tag = content.toString()
        val name = tag.takeWhile { it.isLetterOrDigit() || it == ':' }.lowercase()
        if (closing) end(name) else start(name, tag)
    }

    private fun declaration() {
        val a = input.read()
        val b = if (a == '-'.code) input.read() else a
        // un commento: Excel ci mette cose sue, con dentro altri tag
        if (a == '-'.code && b == '-'.code) skipPast("-->") else if (b != '>'.code) skipPast(">")
    }

    private fun skipPast(end: String) {
        val last = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return
            last.append(c.toChar())
            if (last.length > end.length) last.deleteCharAt(0)
            if (last.toString().equals(end, true)) return
        }
    }

    private fun start(name: String, tag: String) {
        when (name) {
            "style", "script", "title", "xml" -> if (!tag.endsWith("/")) skipPast("</$name>")
            "table" -> {
                if (depth++ == 0) {
                    flushOutside()
                    if (row > 0) row++
                } else space()
            }
            // una tabella dentro una cella diventa testo della cella
            "tr" -> if (depth > 1) space() else {
                endCell()
                row++
                column = 0
            }
            "td", "th" -> if (depth > 1) space() else startCell(name, tag)
            "br", "p", "div", "li" -> if (text.isNotBlank()) {
                while (text.last() == ' ') text.setLength(text.length - 1)
                add('\n')
            }
            "b", "strong" -> if (text.isBlank()) open?.bold = true
            "a" -> open?.let { if (it.link == null) it.link = attribute(tag, "href") }
        }
    }

    private fun end(name: String) {
        when (name) {
            "table" -> if (depth > 0 && --depth == 0) {
                endCell()
                row = maxOf(row, busy.max())
                text.setLength(0)
            }
            "td", "th", "tr" -> if (depth > 1) space() else endCell()
            "p", "div", "h1", "h2", "h3", "h4" -> if (depth == 0) flushOutside()
        }
    }

    private fun space() {
        if (text.isNotEmpty() && !text.last().isWhitespace()) add(' ')
    }

    private fun startCell(name: String, tag: String) {
        endCell()
        text.setLength(0)
        if (row == 0) row = 1
        do column++ while (column <= Sheet.MAX_COLUMNS && busy[column] >= row)
        val css = attribute(tag, "style").orEmpty()
        val align = (attribute(tag, "align") ?: ALIGN.find(css)?.groupValues?.get(1))?.lowercase()?.takeIf { it in ALIGNS }
        val fill = (attribute(tag, "bgcolor") ?: FILL.find(css)?.groupValues?.get(1))?.takeIf(COLOR::matches)
        open = Open(span(tag, "rowspan"), span(tag, "colspan"), name == "th" || BOLD.containsMatchIn(css), align, fill)
    }

    private fun span(tag: String, name: String) = attribute(tag, name)?.trim()?.toIntOrNull()?.coerceIn(1, 1000) ?: 1

    private fun endCell() {
        val cell = open ?: return
        open = null
        val value = text.trim().toString()
        text.setLength(0)
        if (column > Sheet.MAX_COLUMNS || row > Sheet.MAX_ROWS) return
        cells++
        val lines = value.count { it == '\n' } + 1
        val align = cell.align ?: if (PlainCells.isNumber(value)) "right" else null
        val style = indexes.getOrPut("${cell.bold} $align ${cell.fill} ${lines > 1}") {
            if (styles.size >= MAX_STYLES) 0 else styles.size.also { styles += CellStyle(bold = cell.bold, horizontalAlign = align, fillColor = cell.fill, wrap = lines > 1) }
        }
        sheet.text(row, column, value, style)
        if (lines > 1 && cell.rows == 1) sheet.rowHeight(row, minOf(lines, 8) * 18.0 + 3)
        cell.link?.let { if (value.isNotEmpty()) sheet.links[CellName.key(row, column)] = it }
        if (cell.columns == 1) widths.add(column, value)
        val lastColumn = minOf(column + cell.columns - 1, Sheet.MAX_COLUMNS)
        val lastRow = minOf(row + cell.rows - 1, Sheet.MAX_ROWS)
        sheet.merge(CellRange(row, column, lastRow, lastColumn))
        if (cell.rows > 1) for (c in column..lastColumn) busy[c] = lastRow
        column = lastColumn
    }

    /** Il testo fuori dalle tabelle, di solito il titolo: una riga per ogni capoverso. */
    private fun flushOutside() {
        for (line in text.split('\n')) if (line.isNotBlank() && row < Sheet.MAX_ROWS) {
            sheet.text(++row, 1, line.trim())
            // il testo non esce dalla sua cella: un titolo ha bisogno di posto
            sheet.merge(CellRange(row, 1, row, TITLE_COLUMNS))
            cells++
        }
        text.setLength(0)
    }

    private fun entity() {
        val name = StringBuilder()
        var c = input.read()
        while (c >= 0 && name.length < 10 && (c.toChar().isLetterOrDigit() || c == '#'.code && name.isEmpty())) {
            name.append(c.toChar())
            c = input.read()
        }
        val code = when {
            name.startsWith("#x", true) -> name.substring(2).toIntOrNull(16)
            name.startsWith("#") -> name.substring(1).toIntOrNull()
            else -> ENTITIES[name.toString()]?.code ?: LATIN.indexOf(name.toString()).let { if (it < 0) null else 160 + it }
        }
        if (code != null && code in 9..0x10FFFF) {
            // lo spazio fisso qui serve solo a riempire le celle vuote
            if (code == 160) space() else String(Character.toChars(code)).forEach(::add)
            if (c == ';'.code) return
        } else {
            add('&')
            name.forEach(::add)
        }
        if (c == '<'.code) tag() else if (c == '&'.code) add('&') else if (c >= 0) add(c.toChar())
    }

    private fun attribute(tag: String, name: String): String? {
        val m = ATTRIBUTES.getValue(name).find(tag) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.replace("&amp;", "&")
    }

    private companion object {
        const val MAX_TAG = 4000
        const val TITLE_COLUMNS = 6
        const val MAX_STYLES = 1000
        val ATTRIBUTES = listOf("style", "align", "bgcolor", "rowspan", "colspan", "href").associateWith { Regex("\\s$it\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))", RegexOption.IGNORE_CASE) }
        val ALIGNS = setOf("left", "center", "right", "justify")
        val ALIGN = Regex("text-align\\s*:\\s*(\\w+)", RegexOption.IGNORE_CASE)
        val FILL = Regex("background(?:-color)?\\s*:\\s*(#[0-9a-f]{6})", RegexOption.IGNORE_CASE)
        val BOLD = Regex("font-weight\\s*:\\s*(bold|[6-9]00)", RegexOption.IGNORE_CASE)
        val COLOR = Regex("#[0-9a-fA-F]{6}")
        val ENTITIES = mapOf("amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'', "euro" to '€', "ndash" to '–', "mdash" to '—', "lsquo" to '‘', "rsquo" to '’', "ldquo" to '“', "rdquo" to '”', "hellip" to '…', "bull" to '•')

        /** I nomi dei caratteri da 160 a 255, in fila. */
        val LATIN = ("nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest " +
            "Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig " +
            "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml").split(' ')
    }
}
