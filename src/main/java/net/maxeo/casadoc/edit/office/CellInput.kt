package net.maxeo.casadoc.edit.office

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.view.sheet.format.FormatParser
import net.maxeo.casadoc.view.sheet.format.FormatSection
import net.maxeo.casadoc.view.sheet.format.TokenKind
import net.maxeo.casadoc.view.sheet.formula.Values
import java.math.BigDecimal
import java.math.MathContext
import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Che cosa c'è, o si scrive, in una cella; [format] è il formato predefinito di Excel da dare a una cella che non ne ha uno adatto. */
enum class CellType(@StringRes val label: Int, val format: Int = 0) {
    EMPTY(R.string.officeedit_kind_empty), TEXT(R.string.officeedit_kind_text), NUMBER(R.string.officeedit_kind_number), PERCENT(R.string.officeedit_kind_percent, 10),
    DATE(R.string.officeedit_kind_date, 14), TIME(R.string.officeedit_kind_time, 20), MOMENT(R.string.officeedit_kind_moment, 22),
    BOOLEAN(R.string.officeedit_kind_boolean), FORMULA(R.string.officeedit_kind_formula),
}

/** Un valore capito: [number] per numeri, date e sì/no, [text] per i testi. */
class CellEntry(val type: CellType, val number: Double = 0.0, val text: String = "")

/** Da quello che si scrive in una cella al suo valore, e ritorno, come si usa nella lingua dell'app. */
class CellInput(code: String, private val date1904: Boolean) {
    private val sections = FormatParser.parse(FormatParser.resolve(code))
    private val isText = sections.singleOrNull()?.kind == FormatSection.Kind.TEXT
    val isDate = sections[0].kind == FormatSection.Kind.DATE
    private val isElapsed = sections[0].tokens.any { it.kind == TokenKind.ELAPSED }
    val isPercent = !isDate && sections[0].shift == 2

    /** Il numero di una cella come lo si corregge. */
    fun shown(value: Double): String {
        if (isPercent) return plain(BigDecimal(value).round(PRECISION).movePointRight(2)) + "%"
        return if (isDate) moment(value) ?: plain(BigDecimal(value).round(PRECISION)) else plain(BigDecimal(value).round(PRECISION))
    }

    private fun plain(n: BigDecimal): String {
        val d = n.stripTrailingZeros()
        return (if (Math.abs(d.precision() - d.scale()) > 21) d.toString() else d.toPlainString()).replace('.', Formats.symbols.decimalSeparator)
    }

    private fun moment(value: Double): String? {
        if (value < 0) return null
        var days = Math.floor(value).toLong()
        var seconds = Math.round((value - days) * DAY)
        if (seconds == DAY) {
            seconds = 0
            days++
        }
        if (isElapsed) return time(days * DAY + seconds)
        if (days == 0L && !date1904) return time(seconds)
        // il 29 febbraio 1900, che per Excel c'è, non si può scrivere
        val date = if (date1904) FIRST_1904.plusDays(days) else if (days == 60L) return null else FIRST_1900.plusDays(if (days < 60) days + 1 else days)
        return Formats.numericDate(date) + if (seconds == 0L) "" else " " + time(seconds)
    }

    private fun time(seconds: Long) = listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).let { if (it[2] == 0L) it.dropLast(1) else it }.joinToString(":") { "$it".padStart(2, '0') }

    /** Come capire [typed] in una cella che prima conteneva [old]. */
    fun parse(typed: String, old: CellEntry): CellEntry {
        if (typed.isEmpty()) return CellEntry(CellType.EMPTY)
        if (isText) return text(typed)
        if (typed.startsWith("'")) return text(typed.drop(1))
        val s = typed.trim()
        if (s.startsWith("=") && s.length > 1) return CellEntry(CellType.FORMULA)
        // un testo che somiglia a un numero (un codice, un telefono) resta un testo
        if (old.type == CellType.TEXT && old.text.isNotEmpty() && value(old.text.trim(), old) != null) return text(typed)
        return value(s, old) ?: text(typed)
    }

    private fun text(s: String) = CellEntry(CellType.TEXT, text = s)

    private fun value(s: String, old: CellEntry): CellEntry? {
        for (b in listOf(true, false)) if (s.equals(Values.logical(b), true) || s.equals(if (b) "TRUE" else "FALSE", true)) return CellEntry(CellType.BOOLEAN, if (b) 1.0 else 0.0)
        return number(s, old.type != CellType.TEXT && old.type != CellType.EMPTY) ?: date(s)
    }

    private fun number(typed: String, wasNumber: Boolean): CellEntry? {
        val percent = typed.endsWith("%")
        val s = typed.removeSuffix("%").trim()
        val symbols = Formats.symbols
        val decimal = symbols.decimalSeparator
        val group = symbols.groupingSeparator.let { if (it.isWhitespace() || it == '\u00A0' || it == '\u202F') "[ \u00A0\u202F]" else Regex.escape("$it") }
        val (sign, whole, rest, power) = Regex("([+-]?)([1-9][0-9]{0,2}(?:$group[0-9]{3})+|[0-9]*)((?:${Regex.escape("$decimal")}[0-9]*)?)((?:[eE][+-]?[0-9]{1,3})?)").matchEntire(s)?.destructured
            // l'altro segno, se non può essere quello delle migliaia, vale come la virgola
            ?: Regex("([+-]?)([0-9]*)([.,][0-9]+)((?:[eE][+-]?[0-9]{1,3})?)").matchEntire(s)?.destructured ?: return null
        val digits = whole.filter { it in '0'..'9' }
        val decimals = rest.drop(1)
        if (digits.isEmpty() && decimals.isEmpty()) return null
        // zeri davanti, un più scritto apposta, più cifre di quante un numero ne tenga: sono codici, e come numeri si rovinerebbero
        if (!wasNumber && (sign == "+" || digits.length > 1 && digits[0] == '0')) return null
        if ((digits + decimals).trimStart('0').trimEnd('0').length > 15) return null
        val n = "$sign${digits.ifEmpty { "0" }}.${decimals.ifEmpty { "0" }}$power".toBigDecimal().let { if (percent || isPercent) it.movePointLeft(2) else it }.toDouble()
        if (n.isInfinite()) return null
        return CellEntry(if (percent || isPercent) CellType.PERCENT else CellType.NUMBER, n)
    }

    private fun date(s: String): CellEntry? {
        TIME.matchEntire(s)?.let { m -> return CellEntry(CellType.TIME, (seconds(m, elapsed = isElapsed) ?: return null) / DAY.toDouble()) }
        val m = DATE.matchEntire(s) ?: return null
        val (a, _, b, c, clock) = m.destructured
        val order = if (a.length == 4) "ymd" else order()
        if (a.length == 4 && c.length > 2 || a.length == 3) return null
        val fields = order.toList().zip(listOf(a, b, c)).toMap()
        val written = fields.getValue('y')
        if (written.length != 2 && written.length != 4) return null
        val year = written.toInt().let { if (written.length == 4) it else if (it < 30) 2000 + it else 1900 + it }
        val date = try {
            LocalDate.of(year, fields.getValue('m').toInt(), fields.getValue('d').toInt())
        } catch (_: DateTimeException) {
            return null
        }
        val days = if (date1904) ChronoUnit.DAYS.between(FIRST_1904, date) else ChronoUnit.DAYS.between(FIRST_1900, date).let { if (it <= 60) it - 1 else it }
        // prima del suo inizio il calendario di Excel non c'è
        if (days < (if (date1904) 0 else 1) || year > 9999) return null
        if (clock.isEmpty()) return CellEntry(CellType.DATE, days.toDouble())
        val seconds = TIME.matchEntire(clock.trim(' ', ','))?.let { seconds(it, elapsed = false) } ?: return null
        return CellEntry(CellType.MOMENT, days + seconds / DAY.toDouble())
    }

    private fun seconds(m: MatchResult, elapsed: Boolean): Long? {
        val (h, min, s, half) = m.destructured
        var hour = h.toLong()
        if (half.isNotEmpty()) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (half[0] in "pP") 12 else 0
        }
        if (min.toInt() > 59 || s.isNotEmpty() && s.toInt() > 59 || !elapsed && hour > 23) return null
        return hour * 3600 + min.toLong() * 60 + (s.toLongOrNull() ?: 0)
    }

    // in che ordine la lingua scrive giorno, mese e anno
    private fun order(): String = Regex("[0-9]+").findAll(Formats.numericDate(LocalDate.of(2033, 11, 22))).joinToString("") { if (it.value == "22") "d" else if (it.value == "11") "m" else "y" }

    companion object {
        private const val DAY = 86400L
        private val PRECISION = MathContext(15)
        private val FIRST_1900 = LocalDate.of(1899, 12, 30)
        private val FIRST_1904 = LocalDate.of(1904, 1, 1)
        private val TIME = Regex("([0-9]{1,5}):([0-9]{2})(?::([0-9]{2}))? ?([aApP][mM])?")
        private val DATE = Regex("([0-9]{1,4})([/.-])([0-9]{1,2})\\2([0-9]{1,4})((?:,? [0-9]{1,2}:.*)?)")

        /** Un numero come lo vuole il file. */
        fun written(n: Double): String = if (n == Math.rint(n) && Math.abs(n) < 1e15) "${n.toLong()}" else "$n"
    }
}
