package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.sheet.format.FormatParser
import net.maxeo.casadoc.view.sheet.format.FormatSection
import net.maxeo.casadoc.view.sheet.format.TokenKind
import java.io.Closeable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Il valore di una cella, uguale da qualunque file venga. */
internal sealed interface Value {
    data object Empty : Value

    data class Text(val text: String) : Value

    /**
     * Un numero scritto come in JSON; [format] è il codice di Excel con cui si vedeva, null se non ne aveva. [written] c'è quando conta il testo
     * che si vedeva: un codice postale con gli zeri davanti, una durata.
     */
    data class Number(val raw: String, val format: String? = null, val written: String? = null) : Value

    data class Bool(val value: Boolean) : Value

    /** Una data, un'ora o tutte e due: [serial] sono i giorni come li conta Excel, [iso] il testo che capiscono tutti. */
    data class Moment(val serial: Double, val iso: String, val format: String?) : Value
}

/** Dove vanno le tabelle lette: prima [table], poi le sue righe. Chiudere finisce il file. */
internal interface TableSink : Closeable {
    fun table(name: String)

    fun row(cells: List<Value>)
}

/** Quello che si è dovuto cambiare o lasciare fuori, detto una volta sola per tipo. */
internal class Notes {
    private val texts = LinkedHashSet<UiText>()

    fun add(text: UiText) {
        texts += text
    }

    val all: List<UiText> get() = texts.toList()
}

internal object Moments {
    private const val DAY = 86_400_000L
    private val START = LocalDate.of(1899, 12, 30)
    private val START_1904 = LocalDate.of(1904, 1, 1)
    private val ISO = Regex("""(\d{4})-(\d\d)-(\d\d)(?:[T ](\d\d):(\d\d)(?::(\d\d)(?:\.(\d{1,3}))?)?)?""")

    // prima di marzo 1900 il conto di Excel ha un giorno in più, mai esistito: quelle date restano testo
    private const val FIRST_SURE = 61.0

    /** La data scritta in [text] come vuole lo standard; null se non lo è, o se Excel non la saprebbe contare. */
    fun parse(text: String): Value.Moment? {
        if (text.length < 10 || text[4] != '-') return null
        val m = ISO.matchEntire(text) ?: return null
        val n = m.groupValues
        val moment = try {
            LocalDateTime.of(n[1].toInt(), n[2].toInt(), n[3].toInt(), n[4].ifEmpty { "0" }.toInt(), n[5].ifEmpty { "0" }.toInt(), n[6].ifEmpty { "0" }.toInt(), n[7].padEnd(3, '0').toInt() * 1_000_000)
        } catch (_: java.time.DateTimeException) {
            return null
        }
        val serial = ChronoUnit.DAYS.between(START, moment.toLocalDate()) + moment.toLocalTime().toNanoOfDay() / 1e6 / DAY
        if (serial < FIRST_SURE) return null
        return Value.Moment(serial, text, when {
            n[4].isEmpty() -> "yyyy-mm-dd"
            n[6].isEmpty() -> "yyyy-mm-dd hh:mm"
            n[7].isEmpty() -> "yyyy-mm-dd hh:mm:ss"
            else -> "yyyy-mm-dd hh:mm:ss.000"
        })
    }

    /** I giorni [serial] di un foglio come data; null se non sono una data vera. [timeOnly] se il formato mostra solo l'ora. */
    fun of(serial: Double, date1904: Boolean, format: String, timeOnly: Boolean): Value.Moment? {
        if (!(serial >= 0 && serial < 2_958_466)) return null
        var millis = Math.round((serial - Math.floor(serial)) * DAY)
        var days = Math.floor(serial).toLong()
        if (millis == DAY) {
            millis = 0
            days++
        }
        val time = LocalTime.ofNanoOfDay(millis * 1_000_000)
        val clock = "%02d:%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute, time.second) + if (millis % 1000 == 0L) "" else ".%03d".format(java.util.Locale.ROOT, millis % 1000)
        if (timeOnly && days == 0L) return Value.Moment(serial, clock, format)
        if (!date1904 && days < FIRST_SURE) return null
        val date = (if (date1904) START_1904 else START).plusDays(days)
        val since1900 = if (date1904) serial + ChronoUnit.DAYS.between(START, START_1904) else serial
        return Value.Moment(since1900, if (millis == 0L) date.toString() else "${date}T$clock", format)
    }
}

/** Che genere di valore mostra un codice di formato. */
internal enum class Shape {
    PLAIN, DATE, TIME, WRITTEN;

    companion object {
        /** [WRITTEN] è quello che conta come si vede: codici con gli zeri davanti, prefissi telefonici, durate oltre le 24 ore. */
        fun of(code: String): Shape {
            val first = FormatParser.parse(FormatParser.resolve(code)).first()
            return when (first.kind) {
                FormatSection.Kind.DATE -> when {
                    first.tokens.any { it.kind == TokenKind.ELAPSED } -> WRITTEN
                    first.tokens.any { it.kind == TokenKind.DATE && it.text[0] in "yd" } -> DATE
                    else -> if (first.tokens.any { it.kind == TokenKind.DATE && it.text[0] in "hs" }) TIME else DATE
                }
                FormatSection.Kind.PLAIN -> {
                    val zeros = first.tokens.take(first.digits.point).count { it.kind == TokenKind.DIGIT && it.text == "0" }
                    if (zeros > 1 && first.tokens.none { it.kind == TokenKind.PERCENT }) WRITTEN else PLAIN
                }
                else -> PLAIN
            }
        }
    }
}

internal object Numbers {
    /** Oltre le quindici cifre un foglio di calcolo, e chi legge i numeri come fa JavaScript, le cambia: quei numeri restano testo. */
    private const val SURE_DIGITS = 15
    val JSON = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

    fun isSure(raw: String): Boolean {
        val digits = raw.substringBefore('e').substringBefore('E').filter { it in '0'..'9' }.trimStart('0')
        if (digits.length > SURE_DIGITS) return false
        // 1e999 non è un numero per nessuno
        return raw.toDoubleOrNull()?.isFinite() == true
    }

    /** Un numero di un foglio, con tutte le cifre che ha e senza esponente quando si può. */
    fun raw(value: Double): String {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) return value.toLong().toString()
        val size = Math.abs(value)
        return if (size in 1e-7..1e21) BigDecimal(value.toString()).stripTrailingZeros().toPlainString() else value.toString()
    }

    /** Il codice di formato che fa vedere [raw] com'era, zeri in fondo e migliaia compresi. */
    fun format(raw: String, grouped: Boolean): String? {
        val decimals = raw.substringAfter('.', "").length
        val integer = if (grouped) "#,##0" else "0"
        return if (decimals > 0) integer + "." + "0".repeat(decimals) else if (grouped) integer else null
    }
}
