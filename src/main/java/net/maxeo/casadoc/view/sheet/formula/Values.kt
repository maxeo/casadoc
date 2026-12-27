package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.format.NumberFormat

/** Un errore di calcolo, che è anche un valore: una cella può contenerlo e un'altra leggerlo. I nostri si chiamano come li scrive Excel nella lingua dell'app. */
data class FormulaError(val code: String) {
    companion object {
        val DIV0 get() = FormulaError(tr(R.string.office_error_division))
        val VALUE get() = FormulaError(tr(R.string.office_error_value))
        val REF get() = FormulaError(tr(R.string.office_error_reference))
        val NUM get() = FormulaError(tr(R.string.office_error_number))
    }
}

/** Porta un errore fuori dal calcolo, fino alla cella o al SE.ERRORE che lo raccoglie. */
internal class FormulaException(val error: FormulaError) : RuntimeException(error.code, null, false, false)

/**
 * Una formula che qui non si sa calcolare: una funzione, un nome o un foglio che non si conoscono. Non è un errore del file, e SE.ERRORE non la
 * raccoglie: neanche chi la usa ha un risultato.
 */
internal object Unsupported : RuntimeException(null, null, false, false) {
    private fun readResolve(): Any = Unsupported
}

/** Un intervallo di celle del foglio [sheet], come argomento di una funzione. */
internal class SheetRange(val sheet: Int, val cells: CellRange)

/** I valori di una formula sono numeri (Double), testi, logici (Boolean), [FormulaError], [SheetRange] o null per il vuoto. */
internal object Values {
    private val NUMBER = Regex("""\s*[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?\s*""")

    fun parse(text: String): Double? = if (NUMBER.matches(text)) text.trim().toDoubleOrNull() else null

    fun number(value: Any?): Double = when (value) {
        null -> 0.0
        is Double -> value
        is Boolean -> if (value) 1.0 else 0.0
        is String -> parse(value) ?: parse(value.replace(',', '.')) ?: throw FormulaException(FormulaError.VALUE)
        else -> fail(value)
    }

    fun text(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is Double -> NumberFormat.format(value, CellStyle.GENERAL).text
        is Boolean -> logical(value)
        else -> fail(value)
    }

    /** Testi uno dopo l'altro; più lunghi di così Excel non li fa, e a raddoppiarli di cella in cella finirebbe la memoria. */
    fun join(parts: List<Any?>): String {
        val texts = parts.map(::text)
        if (texts.sumOf { it.length.toLong() } > MAX_TEXT) throw FormulaException(FormulaError.VALUE)
        return texts.joinToString("")
    }

    private const val MAX_TEXT = 100_000

    fun bool(value: Any?): Boolean = when {
        value == null -> false
        value is Boolean -> value
        value is Double -> value != 0.0
        value is String && (value.equals("VERO", true) || value.equals("TRUE", true)) -> true
        value is String && (value.equals("FALSO", true) || value.equals("FALSE", true)) -> false
        // una formula può rileggere quello che [logical] ha scritto
        value is String && value.equals(logical(true), true) -> true
        value is String && value.equals(logical(false), true) -> false
        else -> fail(value)
    }

    fun logical(value: Boolean) = tr(if (value) R.string.common_true else R.string.common_false)

    /** Come Excel: numeri prima dei testi, testi prima dei logici, maiuscole uguali alle minuscole; il vuoto vale 0 o testo vuoto. */
    fun compare(left: Any?, right: Any?): Int {
        val a = left ?: emptyLike(right)
        val b = right ?: emptyLike(left)
        return when {
            rank(a) != rank(b) -> rank(a).compareTo(rank(b))
            a is Double -> a.compareTo(b as Double)
            a is String -> a.compareTo(b as String, ignoreCase = true)
            else -> (a as Boolean).compareTo(b as Boolean)
        }
    }

    private fun emptyLike(other: Any?): Any = when (other) {
        is String -> ""
        is Boolean -> false
        else -> 0.0
    }

    private fun rank(value: Any) = when (value) {
        is Double -> 0
        is String -> 1
        is Boolean -> 2
        else -> fail(value)
    }

    fun fail(value: Any?): Nothing = throw FormulaException(value as? FormulaError ?: FormulaError.VALUE)
}
