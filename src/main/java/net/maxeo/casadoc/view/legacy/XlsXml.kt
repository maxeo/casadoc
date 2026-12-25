package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.odf.OdsContent
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream

/** «Foglio di calcolo XML 2003», il formato che molti gestionali scrivono e chiamano xls. Legge il foglio [wanted], o il primo se è negativo, e conta le celle di tutti. */
internal class XlsXml(private val wanted: Int, private val maxCells: Int) : DefaultHandler() {
    val names = ArrayList<String>()
    val counts = ArrayList<Int>()

    /** I numeri dei fogli nascosti: lo si scopre dopo averli letti. */
    val hidden = HashSet<Int>()
    var sheet: Sheet? = null
        private set

    /** Uno stile mentre lo si legge: le proprietà stanno negli attributi di più elementi. */
    private class Look(val parent: Look?) {
        val values = HashMap<String, String>()

        operator fun get(name: String): String? = values[name] ?: parent?.get(name)
    }

    private val looks = HashMap<String, Look>()
    private var look: Look? = null
    private val styles = arrayListOf(CellStyle.DEFAULT)
    private val indexes = HashMap<String, Int>()

    private var builder: SheetBuilder? = null
    private var row = 0
    private var column = 0
    private var from = 0
    private var nextColumn = 1
    private var style = 0
    private var type: String? = null
    private var inNote = false
    private var inData = false
    private val text = StringBuilder()

    fun read(input: InputStream) = input.use { Xml.read(it, this) }

    private fun Attributes.of(name: String): String? = getValue(SPREADSHEET, name)

    private fun Attributes.number(name: String): Int? = of(name)?.toDoubleOrNull()?.toInt()

    override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
        when (localName) {
            "Style" -> look = Look(looks[a.of("Parent")] ?: looks["Default"]).also { looks[a.of("ID").orEmpty()] = it }
            "Font", "Interior", "NumberFormat", "Alignment" -> look?.let { l -> for (i in 0 until a.length) l.values["$localName.${a.getLocalName(i)}"] = a.getValue(i) }
            "Border" -> look?.let { l ->
                val width = a.number("Weight")?.coerceIn(1, 3) ?: 1
                if (a.of("LineStyle").let { it != null && it != "None" }) l.values["Border.${a.of("Position")}"] = "${width}px solid ${color(a.of("Color")) ?: "#000000"}"
            }
            "Worksheet" -> {
                names += a.of("Name") ?: tr(R.string.office_sheet)
                counts += 0
                row = 0
                nextColumn = 1
                if (names.size - 1 == maxOf(wanted, 0)) builder = SheetBuilder(styles)
            }
            "Table" -> builder?.let { b ->
                a.of("DefaultColumnWidth")?.toDoubleOrNull()?.let { b.defaultColumnWidth = it.coerceIn(0.0, 2000.0) * POINT }
                a.of("DefaultRowHeight")?.toDoubleOrNull()?.let { b.defaultRowHeight = it.coerceIn(0.0, 2000.0) * POINT }
            }
            "Column" -> builder?.let { b ->
                val first = a.number("Index") ?: nextColumn
                val last = first + (a.number("Span") ?: 0).coerceIn(0, Sheet.MAX_COLUMNS)
                val width = if (a.of("Hidden") == "1") 0.0 else a.of("Width")?.toDoubleOrNull()?.times(POINT)
                if (width != null) b.columnWidth(first, last, width)
                nextColumn = last + 1
            }
            "Row" -> {
                row = a.number("Index") ?: (row + 1)
                column = 0
                if (a.of("Hidden") == "1") builder?.rowHeight(row, 0.0) else a.of("Height")?.toDoubleOrNull()?.let { builder?.rowHeight(row, it.coerceIn(0.0, 2000.0) * POINT) }
            }
            "Cell" -> startCell(a)
            "Comment" -> inNote = true
            "Visible" -> {
                inData = true
                text.setLength(0)
            }
            "Data" -> {
                if (!inNote) type = a.of("Type")
                inData = true
                text.setLength(0)
            }
        }
    }

    private fun startCell(a: Attributes) {
        column = a.number("Index") ?: (column + 1)
        from = column
        type = null
        val b = builder ?: return
        style = a.of("StyleID")?.let { id -> indexes.getOrPut(id) { if (styles.size >= 65_000) 0 else styles.size.also { styles += style(looks[id]) } } } ?: 0
        val across = (a.number("MergeAcross") ?: 0).coerceIn(0, Sheet.MAX_COLUMNS)
        val down = (a.number("MergeDown") ?: 0).coerceIn(0, Sheet.MAX_ROWS)
        if (row in 1..Sheet.MAX_ROWS && column in 1..Sheet.MAX_COLUMNS) {
            a.of("HRef")?.let { b.links[CellName.key(row, column)] = it }
            b.merge(CellRange(row, column, minOf(row + down, Sheet.MAX_ROWS), minOf(column + across, Sheet.MAX_COLUMNS)))
            b.blank(row, column, style)
        }
        column += across
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (inData) text.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        when (localName) {
            "Style" -> look = null
            "Data" -> {
                inData = false
                if (inNote) builder?.notes?.put(CellName.key(row.coerceAtLeast(1), from.coerceAtLeast(1)), text.toString().trim())
                else if (counts.isNotEmpty() && counts[counts.size - 1]++ < maxCells) builder?.let(::value)
            }
            "Comment" -> inNote = false
            "Visible" -> {
                inData = false
                if (text.trim() in HIDDEN) hidden += names.size - 1
            }
            "Worksheet" -> {
                builder?.let { b ->
                    b.truncated = counts.last() > maxCells
                    sheet = b.build()
                }
                builder = null
            }
        }
    }

    private fun value(b: SheetBuilder) {
        val at = from
        val s = text.toString()
        val number = when (type) {
            "Number" -> s.trim().toDoubleOrNull()
            "DateTime" -> OdsContent.date(s.trim())
            else -> null
        }?.takeIf { it.isFinite() }
        when {
            number != null -> b.number(row, at, number, style)
            type == "Boolean" -> b.boolean(row, at, s.trim() == "1", style)
            type == "Error" -> b.error(row, at, s, style)
            else -> b.text(row, at, s, style)
        }
    }

    private fun color(value: String?) = value?.takeIf(COLOR::matches)

    private fun style(l: Look?): CellStyle = if (l == null) CellStyle.DEFAULT else CellStyle(
        numberFormat = l["NumberFormat.Format"]?.let { format(it) } ?: CellStyle.GENERAL,
        bold = l["Font.Bold"] == "1", italic = l["Font.Italic"] == "1", strike = l["Font.StrikeThrough"] == "1",
        underline = (l["Font.Underline"] ?: "None") != "None",
        fontSize = l["Font.Size"]?.toDoubleOrNull()?.takeIf { it in 1.0..409.0 && it != 11.0 },
        fontColor = color(l["Font.Color"]),
        fillColor = if ((l["Interior.Pattern"] ?: "None") == "None") null else color(l["Interior.Color"]),
        horizontalAlign = l["Alignment.Horizontal"]?.lowercase()?.takeIf { it in ALIGNS },
        verticalAlign = when (l["Alignment.Vertical"]) {
            "Top" -> "top"
            "Center" -> "middle"
            else -> "bottom"
        },
        wrap = l["Alignment.WrapText"] == "1", indent = l["Alignment.Indent"]?.toIntOrNull()?.coerceIn(0, 50) ?: 0,
        borderLeft = l["Border.Left"], borderRight = l["Border.Right"], borderTop = l["Border.Top"], borderBottom = l["Border.Bottom"],
    )

    private companion object {
        const val SPREADSHEET = "urn:schemas-microsoft-com:office:spreadsheet"
        const val POINT = 96.0 / 72
        val COLOR = Regex("#[0-9a-fA-F]{6}")
        val HIDDEN = setOf("SheetHidden", "SheetVeryHidden")
        val ALIGNS = setOf("left", "center", "right", "justify")

        /** I formati che hanno un nome al posto del codice. */
        val FORMATS = mapOf(
            "General Number" to "General", "Medium Date" to "d-mmm-yy",
            "Long Time" to "h:mm:ss", "Medium Time" to "h:mm AM/PM", "Short Time" to "h:mm", "Currency" to "#,##0.00 \"€\"", "Euro Currency" to "#,##0.00 \"€\"", "Fixed" to "0.00",
            "Standard" to "#,##0.00", "Percent" to "0.00%", "Scientific" to "0.00E+00",
        )

        /** Il codice di un formato; date e parole sono nella lingua dell'app. */
        fun format(name: String): String = when (name) {
            "General Date" -> NumberFormat.shortMoment
            "Long Date" -> NumberFormat.longDate
            "Short Date" -> NumberFormat.shortDate
            "Yes/No" -> either(tr(R.string.office_yes), tr(R.string.office_no))
            "True/False" -> either(tr(R.string.common_true), tr(R.string.common_false))
            "On/Off" -> either(tr(R.string.office_on), tr(R.string.office_off))
            else -> FORMATS[name] ?: name
        }

        private fun either(yes: String, no: String) = "\"$yes\";\"$yes\";\"$no\""
    }
}
