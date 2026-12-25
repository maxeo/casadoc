package net.maxeo.casadoc.view.sheet.format

import net.maxeo.casadoc.l10n.Formats
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Scrive un numero senza segno: cifre, migliaia, percentuali, notazione scientifica. */
internal object NumberRenderer {
    // Excel tiene 15 cifre: arrotondare da lì, e non dal double, fa di 1,005 un 1,01
    private val PRECISION = MathContext(15, RoundingMode.HALF_UP)
    private const val EXACT = 1e15

    fun render(s: FormatSection, value: Double): String = when (s.kind) {
        FormatSection.Kind.GENERAL -> buildString {
            val n = general(if (s.shift == 0) value else decimal(value, s.shift).toDouble())
            for (t in s.tokens) when (t.kind) {
                TokenKind.GENERAL -> append(n)
                TokenKind.LITERAL, TokenKind.PERCENT -> append(t.text)
                else -> {}
            }
        }
        FormatSection.Kind.FRACTION -> s.fraction!!.render(if (s.shift == 0) value else decimal(value, s.shift).toDouble())
        FormatSection.Kind.SCIENTIFIC -> scientific(s, decimal(value, s.shift))
        else -> StringBuilder().also {
            if (s.shift == 0 && value < EXACT && value == Math.floor(value)) plain(it, s.digits, s.grouping, value.toLong().toString(), "")
            else plain(it, s.digits, s.grouping, decimal(value, s.shift))
        }.toString()
    }

    /** Il formato «Generale»: al più dieci cifre, con l'esponente per i numeri molto grandi o molto piccoli. */
    fun general(value: Double): String {
        if (value == 0.0) return "0"
        if (value < 1e11 && value == Math.floor(value)) return value.toLong().toString()
        val d = decimal(value, 0)
        if (value >= 1e11 || value < 1e-9) {
            val r = d.round(MathContext(6, RoundingMode.HALF_UP))
            val exponent = magnitude(r)
            return written(r.movePointLeft(exponent)) + "E" + (if (exponent < 0) "-" else "+") + Math.abs(exponent).toString().padStart(2, '0')
        }
        return written(d.setScale(if (value < 1) 9 else maxOf(0, 9 - magnitude(d)), RoundingMode.HALF_UP))
    }

    private fun written(d: BigDecimal) = d.stripTrailingZeros().toPlainString().replace('.', Formats.symbols.decimalSeparator)

    private fun decimal(value: Double, shift: Int): BigDecimal = BigDecimal(value).round(PRECISION).scaleByPowerOfTen(shift)

    /** L'esponente della prima cifra. */
    private fun magnitude(d: BigDecimal) = d.precision() - d.scale() - 1

    private fun plain(out: StringBuilder, digits: Digits, grouping: Boolean, value: BigDecimal) {
        val text = value.setScale(digits.decimals, RoundingMode.HALF_UP).toPlainString()
        plain(out, digits, grouping, text.substringBefore('.'), text.substringAfter('.', "").trimEnd('0'))
    }

    /** Mette le cifre nei segnaposto; [decimals] è senza gli zeri finali. */
    private fun plain(out: StringBuilder, digits: Digits, grouping: Boolean, whole: String, decimals: String) {
        val integer = if (whole == "0") "" else whole
        val separator = if (grouping) Formats.symbols.groupingSeparator else '.'
        var started = false
        // place: quante cifre intere vengono ancora dopo questa
        fun digit(c: Char, place: Int) {
            out.append(c)
            if (c != ' ') started = true
            if (grouping && started && place > 0 && place % 3 == 0) out.append(separator)
        }
        var left = digits.integers
        var decimal = 0
        digits.tokens.forEachIndexed { i, t ->
            when (t.kind) {
                TokenKind.DIGIT -> if (i < digits.point) {
                    // il primo segnaposto prende anche le cifre che non hanno il loro
                    if (left == digits.integers) for (p in integer.length - 1 downTo left) digit(integer[integer.length - 1 - p], p)
                    left--
                    if (left < integer.length) digit(integer[integer.length - 1 - left], left) else filler(t)?.let { digit(it, left) }
                } else {
                    if (decimal < decimals.length) out.append(decimals[decimal]) else filler(t)?.let(out::append)
                    decimal++
                }
                TokenKind.DECIMAL -> if (i == digits.point) {
                    if (digits.integers == 0) out.append(integer)
                    out.append(Formats.symbols.decimalSeparator)
                }
                TokenKind.LITERAL, TokenKind.PERCENT, TokenKind.SLASH -> out.append(t.text)
                else -> {}
            }
        }
    }

    private fun filler(t: Token): Char? = when (t.text) {
        "0" -> '0'
        "?" -> ' '
        else -> null
    }

    private fun scientific(s: FormatSection, value: BigDecimal): String {
        val places = maxOf(s.digits.integers, 1)
        // con un # davanti l'esponente va a passi: ##0.0E+0 dà migliaia, milioni…
        val stepped = s.digits.tokens.take(s.digits.point).any { it.text == "#" && it.kind == TokenKind.DIGIT }
        val step = if (stepped) places else 1
        var exponent = 0
        if (value.signum() != 0) {
            exponent = if (stepped) Math.floorDiv(magnitude(value), step) * step else magnitude(value) - (places - 1)
            val rounded = value.movePointLeft(exponent).setScale(s.digits.decimals, RoundingMode.HALF_UP)
            if (magnitude(rounded) >= places) exponent += step
        }
        val out = StringBuilder()
        plain(out, s.digits, false, value.movePointLeft(exponent))
        val tail = s.tokens.drop(s.exponent + 1)
        out.append('E').append(if (exponent < 0) "-" else if (s.tokens[s.exponent].text == "E+") "+" else "")
        out.append(Math.abs(exponent).toString().padStart(tail.count { it.kind == TokenKind.DIGIT }, '0'))
        for (t in tail) if (t.kind == TokenKind.LITERAL || t.kind == TokenKind.PERCENT) out.append(t.text)
        return out.toString()
    }
}
