package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.ooxml.Relationship
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.sheet.AverageRule
import net.maxeo.casadoc.view.sheet.BarRule
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CompareRule
import net.maxeo.casadoc.view.sheet.Condition
import net.maxeo.casadoc.view.sheet.FormulaRule
import net.maxeo.casadoc.view.sheet.RepeatRule
import net.maxeo.casadoc.view.sheet.Rule
import net.maxeo.casadoc.view.sheet.ScalePoint
import net.maxeo.casadoc.view.sheet.ScaleRule
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.StylePart
import net.maxeo.casadoc.view.sheet.TextRule
import net.maxeo.casadoc.view.sheet.TopRule
import net.maxeo.casadoc.view.sheet.formula.FormulaText
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Legge un foglio man mano: del file resta in memoria solo quello che finisce in [sheet]. */
internal class ExcelSheetHandler(
    private val sheet: SheetBuilder,
    /** I testi condivisi; null se sono troppi: si tiene il loro numero, e li mette poi [SheetBuilder.resolveShared]. */
    private val strings: List<String>?,
    private val styles: ExcelStyles,
    private val date1904: Boolean,
    private val maxCells: Int,
    /** Il pezzo di un foglio diviso, null se è tutto; [before] è la riga che precede la prima del pezzo, dopo le [repeated] d'intestazione. */
    private val window: Window?,
    private val before: Int,
    private val repeated: Int,
    private val relation: (String) -> Relationship?,
    /**
     * Per la ricerca, che legge un foglio diviso tutto in una volta: si chiama fra una riga e l'altra quando [sheet] ha [BATCH] celle,
     * perché le conti e le tolga. Di celle unite, collegamenti e formule senza risultato non le serve niente, come in un pezzo.
     */
    private val batch: (() -> Unit)? = null,
) : DefaultHandler() {
    /** Ferma la lettura quando le celle sono troppe. */
    private object Enough : RuntimeException(null, null, false, false) {
        private fun readResolve(): Any = Enough
    }

    private val rule = RuleHandler()
    private var skipping = 0
    private var read = 0
    private var linked = 0

    private var row = 0
    private var rows = 0
    private var column = 0
    private var style = 0
    private var type: String? = null

    private val value = StringBuilder()
    private val formula = StringBuilder()
    private var hasValue = false
    private var hasFormula = false
    private var formulaType: String? = null
    private var group: String? = null

    /** Le formule scritte una volta per tante celle: la prima cella e il suo testo. */
    private val groups = HashMap<String, Triple<Int, Int, String>>()

    /** Dove va il testo che si sta leggendo. */
    private var target: StringBuilder? = null

    fun read(input: InputStream) {
        try {
            input.use { Xml.read(it, this) }
        } catch (_: Enough) {
            sheet.truncated = true
        }
    }

    override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
        if (skipping > 0) {
            skipping++
            return
        }
        when (localName) {
            "c" -> startCell(a)
            "v" -> {
                hasValue = true
                target = value
            }
            "f" -> {
                hasFormula = true
                target = formula
                formulaType = a.getValue("t")
                group = a.getValue("si")
            }
            "t" -> target = value
            "row" -> startRow(a)
            "col" -> startColumn(a)
            "sheetFormatPr" -> {
                val width = positive(a, "defaultColWidth") ?: positive(a, "baseColWidth")?.let { it + 0.43 }
                if (width != null) sheet.defaultColumnWidth = pixels(width)
                positive(a, "defaultRowHeight")?.let { sheet.defaultRowHeight = it * POINT }
            }
            "mergeCell" -> if (batch == null) CellRange.parse(a.getValue("ref"))?.let { if (window == null) it else window.clip(it) }?.let(sheet::merge)
            "hyperlink" -> if (batch == null) addLink(a)
            // le estensioni ripetono in un altro modo cose già dette, coi nomi di qui; la pronuncia non è testo
            "extLst", "rPh" -> skipping = 1
            else -> rule.start(localName, a)
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        target?.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        if (skipping > 0) {
            skipping--
            return
        }
        target = null
        if (localName == "c") endCell() else rule.end(localName)
    }

    private fun positive(a: Attributes, name: String) = a.getValue(name)?.toDoubleOrNull()?.takeIf { it > 0 && it < 100_000 }

    private fun isTrue(a: Attributes, name: String) = a.getValue(name).let { it == "1" || it == "true" }

    private fun pixels(characters: Double) = Math.rint(characters * CHARACTER + 5)

    private fun startColumn(a: Attributes) {
        val first = a.getValue("min")?.toIntOrNull() ?: return
        val last = a.getValue("max")?.toIntOrNull() ?: return
        val width = a.getValue("width")?.toDoubleOrNull()?.let { pixels(it.coerceIn(0.0, 1000.0)) } ?: sheet.defaultColumnWidth
        sheet.columnWidth(first, last, if (isTrue(a, "hidden")) 0.0 else width)
    }

    private fun startRow(a: Attributes) {
        if (batch != null && sheet.cellCount >= BATCH) batch.invoke()
        // le righe prima del pezzo non sono state lette: chi non ha il numero lo conta da quella che lo precede
        if (rows++ == repeated && window != null) row = before
        row = a.getValue("r")?.toIntOrNull()?.takeIf { it > 0 } ?: (row + 1)
        column = 0
        if (isTrue(a, "hidden")) sheet.rowHeight(at(row), 0.0) else positive(a, "ht")?.let { sheet.rowHeight(at(row), it * POINT) }
    }

    /** La riga com'è nel foglio che si sta facendo; 0 se qui non c'è. */
    private fun at(row: Int) = window?.own(row) ?: row

    private fun startCell(a: Attributes) {
        if (++read > maxCells) throw Enough
        val at = CellName.parse(a.getValue("r"))
        if (at >= 0) {
            row = CellName.row(at)
            column = CellName.column(at)
        } else {
            column++
            if (row == 0) row = 1
        }
        style = a.getValue("s")?.toIntOrNull() ?: 0
        type = a.getValue("t")
        value.setLength(0)
        formula.setLength(0)
        hasValue = false
        hasFormula = false
        formulaType = null
    }

    // quello che non si sa calcolare qui resta vuoto: le formule di matrice, e le condivise di cui manca la prima
    private fun formulaText(): String {
        val text = formula.toString()
        val shared = group?.takeIf { formulaType == "shared" } ?: return if (formulaType == "array" || formulaType == "dataTable") "" else text
        if (text.length > MAX_SHARED) return ""
        if (text.isNotEmpty()) groups[shared] = Triple(row, column, text)
        val (firstRow, firstColumn, first) = groups[shared] ?: return ""
        return FormulaText.shift(first, row - firstRow, column - firstColumn)
    }

    private fun endCell() {
        val text = value.toString()
        val line = at(row)
        if (hasFormula && hasValue && formulaType == "shared" && formula.isNotEmpty()) formulaText()
        when {
            type == "inlineStr" -> sheet.text(line, column, unescape(text), style)
            // certi programmi scrivono la formula con un valore vuoto: il risultato non c'è, e si calcola
            !hasValue || hasFormula && text.isEmpty() && type != "str" -> if (hasFormula) sheet.formula(line, column, if (window == null && batch == null) formulaText() else "", style) else sheet.blank(line, column, style)
            type == "s" -> shared(line, text.trim().toIntOrNull())
            type == "str" -> sheet.text(line, column, unescape(text), style)
            type == "b" -> sheet.boolean(line, column, text == "1" || text.equals("true", true), style)
            type == "e" -> sheet.error(line, column, text, style)
            else -> {
                val number = text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: if (type == "d") serial(text) else null
                if (number != null) sheet.number(line, column, number, style) else sheet.text(line, column, text, style)
            }
        }
    }

    private fun shared(line: Int, number: Int?) {
        when {
            strings != null -> sheet.text(line, column, number?.let(strings::getOrNull).orEmpty(), style)
            number != null && number in 0 until MAX_STRINGS -> sheet.shared(line, column, number, style)
            else -> sheet.blank(line, column, style)
        }
    }

    // una data scritta per esteso; il sistema 1904 la vede 1462 giorni più avanti, come fa con tutti i numeri
    private fun serial(text: String): Double? = try {
        val date = if ('T' in text) LocalDateTime.parse(text.removeSuffix("Z")) else LocalDate.parse(text).atStartOfDay()
        ChronoUnit.MILLIS.between(EPOCH, date) / 86_400_000.0 - if (date1904) 1462 else 0
    } catch (_: DateTimeParseException) {
        null
    }

    private fun addLink(a: Attributes) {
        val range = CellRange.parse(a.getValue("ref"))?.let { if (window == null) it else window.clip(it) } ?: return
        val id = (0 until a.length).firstOrNull { Xml.attributeName(a, it) == "r:id" }?.let(a::getValue) ?: return
        val address = relation(id)?.takeIf { it.external }?.target ?: return
        for (r in range.firstRow..minOf(range.lastRow, range.firstRow + MAX_LINKED)) for (c in range.firstColumn..minOf(range.lastColumn, range.firstColumn + MAX_LINKED)) {
            if (++linked > MAX_LINKS) return
            sheet.links[CellName.key(r, c)] = address
        }
    }

    /** La formattazione condizionale: confronti, formule, testi, primi e ultimi, medie, doppioni, scale di colori e barre. Non le icone e le date («ieri»). */
    private inner class RuleHandler {
        private var ranges = emptyList<CellRange>()

        // si guardano tutti per ogni cella disegnata
        private var room = MAX_RANGES
        private var kind: String? = null
        private var priority = 0
        private var stop = false
        private var operator: String? = null
        private var part: Int? = null

        /** Fa dagli attributi della regola quelle che non hanno altro dentro; delle altre dà null. */
        private var simple: (StylePart) -> Rule? = { null }
        private val operands = ArrayList<String>()
        private val points = ArrayList<Pair<String, String?>>()
        private val pointColors = ArrayList<String>()

        fun start(name: String, a: Attributes) {
            when (name) {
                "conditionalFormatting" -> ranges = a.getValue("sqref").orEmpty().splitToSequence(' ').mapNotNull(CellRange::parse).take(room).toList().also { room -= it.size }
                "cfRule" -> {
                    kind = a.getValue("type")
                    priority = a.getValue("priority")?.toIntOrNull() ?: Int.MAX_VALUE
                    stop = isTrue(a, "stopIfTrue")
                    operator = OPERATORS[a.getValue("operator")]
                    part = a.getValue("dxfId")?.toIntOrNull()
                    simple = simpleRule(a)
                    operands.clear()
                    points.clear()
                    pointColors.clear()
                }
                "formula" -> if (kind != null) {
                    formula.setLength(0)
                    target = formula
                }
                "cfvo" -> points += a.getValue("type").orEmpty() to a.getValue("val")
                "color" -> if (kind != null) pointColors += styles.colors.resolve(a::getValue) ?: "#FFFFFF"
            }
        }

        private fun simpleRule(a: Attributes): (StylePart) -> Rule? {
            val kind = a.getValue("type")
            val text = a.getValue("text").orEmpty()
            val count = a.getValue("rank")?.toIntOrNull() ?: 10
            val (percent, lowest) = isTrue(a, "percent") to isTrue(a, "bottom")
            val (above, equal) = (a.getValue("aboveAverage") == null || isTrue(a, "aboveAverage")) to isTrue(a, "equalAverage")
            // la media con gli scarti («una deviazione sopra») non si sa fare
            val deviation = a.getValue("stdDev") != null
            return { look ->
                when (kind) {
                    "containsText", "notContainsText", "beginsWith", "endsWith" -> if (text.isEmpty()) null else TextRule(kind, text, look)
                    "top10" -> TopRule(count, percent, lowest, look)
                    "aboveAverage" -> if (deviation) null else AverageRule(above, equal, look)
                    "duplicateValues", "uniqueValues" -> RepeatRule(kind == "uniqueValues", look)
                    else -> null
                }
            }
        }

        fun end(name: String) {
            if (name == "formula") operands += formula.toString()
            if (name != "cfRule") return
            val look = part?.let(styles.parts::getOrNull)
            val found = when (kind) {
                "expression" -> look?.let { operands.firstOrNull()?.let { f -> FormulaRule(f, look) } }
                "cellIs" -> look?.let { operator?.let { CompareRule(it, operands.toList(), look) } }
                "colorScale" -> if (points.size in 2..3 && points.size == pointColors.size) ScaleRule(points.mapIndexed { i, (type, value) -> ScalePoint(type, value, pointColors[i]) }) else null
                "dataBar" -> if (points.size == 2 && pointColors.size == 1) BarRule(ScalePoint(points[0].first, points[0].second), ScalePoint(points[1].first, points[1].second), pointColors[0]) else null
                else -> look?.let(simple)
            }
            if (found != null && ranges.isNotEmpty() && sheet.conditions.size < MAX_RULES) {
                if (window == null) sheet.conditions += Condition(ranges, priority, found, stop) else window.condition(ranges, priority, found, stop)?.let(sheet.conditions::add)
            }
            kind = null
        }
    }

    private companion object {
        const val BATCH = 20_000

        /** Quanto è largo in pixel un carattere della misura solita: le larghezze delle colonne sono in caratteri. */
        const val CHARACTER = 7
        const val POINT = 96.0 / 72
        const val MAX_LINKED = 200
        const val MAX_RULES = 2000
        const val MAX_RANGES = 20_000

        /** Le celle con un collegamento, in tutto il foglio. */
        const val MAX_LINKS = 2_000_000

        /** Excel si ferma a 8192 caratteri. */
        const val MAX_SHARED = 32_768

        /** Un numero più grande non è di un testo vero, e farebbe solo occupare memoria. */
        const val MAX_STRINGS = 50_000_000
        val EPOCH: LocalDateTime = LocalDateTime.of(1899, 12, 30, 0, 0)
        val OPERATORS = mapOf(
            "lessThan" to "<", "lessThanOrEqual" to "<=", "equal" to "=", "notEqual" to "<>", "greaterThanOrEqual" to ">=", "greaterThan" to ">",
            "between" to "between", "notBetween" to "notBetween",
        )
    }
}
