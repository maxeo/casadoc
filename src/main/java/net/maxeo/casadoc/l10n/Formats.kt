package net.maxeo.casadoc.l10n

import net.maxeo.casadoc.R
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Date, numeri e dimensioni da mostrare, come si scrivono nella lingua dell'app. */
object Formats {
    val locale: Locale get() = Texts.current.locale

    /** «18 dicembre 2026». */
    fun longDate(d: LocalDate): String = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))

    /** «18 dic 2026». */
    fun shortDate(d: LocalDate): String = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

    /** «18/12/2026», come si scrive in un modulo. */
    fun numericDate(d: LocalDate): String {
        val short = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, IsoChronology.INSTANCE, locale)
        return d.format(DateTimeFormatter.ofPattern(short.replace(Regex("y+"), "yyyy").replace(Regex("M+"), "MM").replace(Regex("d+"), "dd"), locale))
    }

    /** «10:30». */
    fun time(t: LocalTime): String = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

    /** «18 dicembre 2026, 10:30». */
    fun longMoment(t: LocalDateTime) = moment(longDate(t.toLocalDate()), t)

    /** «18 dic 2026, 10:30». */
    fun shortMoment(t: LocalDateTime) = moment(shortDate(t.toLocalDate()), t)

    /** [day] già scritto, con l'ora di [t]: fra i due c'è la virgola, ma non in ogni lingua. */
    fun moment(day: String, t: LocalDateTime): String = tr(R.string.common_moment, day, time(t.toLocalTime()))

    /** Un giorno di quest'anno: «18 dic». */
    fun dayAndMonth(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern(tr(R.string.common_day_month_pattern), locale))

    /** «12.345». */
    fun number(n: Long): String = String.format(locale, "%,d", n)

    /** «1.234,5»: sempre con [decimals] decimali. */
    fun number(n: Double, decimals: Int): String = String.format(locale, "%,.${decimals}f", n)

    /** «1.234,50 €», col simbolo dove lo mette la lingua. */
    fun euro(n: Double): String = NumberFormat.getCurrencyInstance(locale).apply { currency = java.util.Currency.getInstance("EUR") }.format(n)

    /** «512 byte», «12 kB», «1,4 MB». */
    fun size(bytes: Long): String = when {
        bytes < 1000 -> bytes(bytes)
        bytes < 1_000_000 -> tr(R.string.common_size_kb, number(bytes / 1e3, 0))
        bytes < 1_000_000_000 -> tr(R.string.common_size_mb, number(bytes / 1e6, 1))
        else -> tr(R.string.common_size_gb, number(bytes / 1e9, 2))
    }

    /** «12.345 byte». */
    fun bytes(n: Long): String = trCount(R.plurals.common_bytes, quantity(n), number(n))

    /** Una misura in byte coi decimali anche sotto i 10 kB: «1,4 kB». */
    fun fineSize(bytes: Long): String = if (bytes in 1000 until 10_000) tr(R.string.common_size_kb, number(bytes / 1e3, 1)) else size(bytes)

    /** «martedì 1° marzo 2026»: come [writtenDate], col giorno della settimana. */
    fun fullDate(d: LocalDate): String = written(d, pattern(FormatStyle.FULL))

    /** «1° marzo 2026»: il primo del mese come lo scrive ogni lingua. */
    fun writtenDate(d: LocalDate): String = written(d, pattern(FormatStyle.LONG))

    /** «1° marzo 2026, 10:30». */
    fun writtenMoment(t: LocalDateTime) = moment(writtenDate(t.toLocalDate()), t)

    /** «1° marzo», senza l'anno. */
    fun writtenDay(day: Int, month: Int): String = written(LocalDate.of(2024, month, day), tr(R.string.common_full_day_month_pattern))

    private fun written(d: LocalDate, pattern: String): String {
        // solo la «d» del giorno: non quelle fra apici, come in «d 'de' MMMM»
        val own = if (d.dayOfMonth == 1) pattern.replace(DAY, "'${tr(R.string.common_first_of_month)}'") else pattern
        return d.format(DateTimeFormatter.ofPattern(own, locale))
    }

    private fun pattern(date: FormatStyle) = DateTimeFormatterBuilder.getLocalizedDateTimePattern(date, null, IsoChronology.INSTANCE, locale)

    /** Da «lunedì» (1) a «domenica» (7). */
    fun dayName(day: Int, style: TextStyle = TextStyle.FULL): String = DayOfWeek.of(day).getDisplayName(style, locale)

    /** Da «gennaio» (1) a «dicembre» (12). */
    fun monthName(month: Int, style: TextStyle = TextStyle.FULL_STANDALONE): String = Month.of(month).getDisplayName(style, locale)

    /** «1.234,50», coi decimali che il numero ha. */
    fun number(n: BigDecimal): String = String.format(locale, "%,.${maxOf(n.scale(), 0)}f", n)

    /** «1.234,5», coi soli decimali che servono. */
    fun decimal(n: Double): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 10 }.format(n)

    /** Una misura, con più decimali se è piccola; le migliaia si separano da 10.000 in su. */
    fun measure(n: Double): String = measure(n, if (n >= 1000) 0 else if (n >= 10 || n == 0.0) 1 else 2)

    fun measure(n: Double, decimals: Int): String = when {
        n.isNaN() || n.isInfinite() -> "?"
        else -> String.format(locale, if (Math.abs(n) < 9999.5) "%.${decimals}f" else "%,.${decimals}f", n)
            .let { if (it.any { c -> c in '1'..'9' }) it else it.removePrefix("-") }
    }

    /** Una misura con la sua unità, o con quella mille volte più grande. */
    fun scaled(n: Double, unit: String, thousand: String) = if (n < 1000) "${measure(n)} $unit" else "${measure(n / 1000)} $thousand"

    /** «1 h 05 min», «12 min», «40 s», «2 giorni e 3 h». */
    fun duration(seconds: Long): String = when {
        seconds >= 86_400 -> trCount(R.plurals.common_days, quantity(seconds / 86_400), number(seconds / 86_400))
            .let { days -> (seconds % 86_400).let { if (it >= 60) list(listOf(days, duration(it))) else days } }
        seconds >= 3600 -> hours(seconds / 3600).let { h -> (seconds % 3600 / 60).let { if (it > 0) join(listOf(h, minutes("%02d".format(Locale.ROOT, it)))) else h } }
        seconds >= 60 -> minutes(seconds / 60)
        else -> seconds(seconds)
    }

    /** Una durata prevista, al minuto: «2 g 3 h 5 min». */
    fun shortDuration(seconds: Long): String {
        val minutes = (seconds + 30) / 60
        return when {
            seconds < 60 -> seconds(seconds)
            minutes < 60 -> minutes(minutes)
            minutes < 24 * 60 -> join(listOf(hours(minutes / 60), minutes(minutes % 60)))
            else -> join(listOf(tr(R.string.common_days_short, "${minutes / 1440}"), hours(minutes / 60 % 24), minutes(minutes % 60)))
        }
    }

    private fun hours(n: Any) = tr(R.string.common_hours_short, "$n")
    private fun minutes(n: Any) = tr(R.string.common_minutes_short, "$n")
    private fun seconds(n: Any) = tr(R.string.common_seconds_short, "$n")

    /** Pezzi di frase, o frasi, uno dopo l'altro: con lo spazio in mezzo, dove la lingua lo usa. */
    fun join(parts: List<String>): String = parts.reduceOrNull { a, b -> tr(R.string.common_join, a, b) }.orEmpty()

    /** «a, b, c», con la virgola della lingua. */
    fun commas(items: List<String>): String = items.reduceOrNull { a, b -> tr(R.string.common_list_next, a, b) }.orEmpty()

    /** «a, b e c». */
    fun list(items: List<String>): String =
        if (items.size < 2) items.joinToString("") else tr(R.string.common_list_last, commas(items.dropLast(1)), items.last())

    /** I segni dei numeri, tenuti da parte: i fogli di calcolo li chiedono per ogni cella. */
    val symbols: DecimalFormatSymbols
        get() {
            val l = locale
            return known?.takeIf { it.first == l }?.second ?: DecimalFormatSymbols.getInstance(l).also { known = l to it }
        }

    @Volatile private var known: Pair<Locale, DecimalFormatSymbols>? = null

    private val DAY = Regex("(?<![\\w'])d(?!\\w)")

    /** La quantità che sceglie la forma plurale di un numero più grande di un Int. */
    fun quantity(n: Long): Int = if (n in 0..Int.MAX_VALUE) n.toInt() else Int.MAX_VALUE
}

/** Un'etichetta dentro una frase: minuscola, tranne in tedesco dove i nomi restano maiuscoli. */
fun String.inSentence(): String = if (Formats.locale.language == "de") this else replaceFirstChar { it.lowercase(Formats.locale) }
