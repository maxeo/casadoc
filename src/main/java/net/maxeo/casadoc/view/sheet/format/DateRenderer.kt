package net.maxeo.casadoc.view.sheet.format

import net.maxeo.casadoc.l10n.Formats
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Quello che di un formato di data si capisce una volta sola: quali `m` sono minuti e quante cifre hanno i decimi di secondo. */
internal class DateFields(tokens: List<Token>) {
    val minutes = BooleanArray(tokens.size)
    val twelveHours = tokens.any { it.kind == TokenKind.AM_PM }

    /** Il posto del separatore dei decimi, dopo i secondi; -1 se non ci sono. */
    val point = tokens.indices.firstOrNull { i ->
        tokens[i].kind == TokenKind.DECIMAL && i > 0 && isField(tokens[i - 1]) && tokens[i - 1].text[0] == 's' && tokens.getOrNull(i + 1)?.kind == TokenKind.DIGIT
    } ?: -1
    val decimals = if (point < 0) 0 else tokens.drop(point + 1).takeWhile { it.kind == TokenKind.DIGIT }.size

    init {
        // m sono i minuti dopo le ore o prima dei secondi, se no i mesi
        val fields = tokens.indices.filter { isField(tokens[it]) }
        fields.forEachIndexed { n, i ->
            val t = tokens[i].text
            if (t[0] == 'm' && t.length <= 2) minutes[i] = n > 0 && tokens[fields[n - 1]].text[0] == 'h' || n + 1 < fields.size && tokens[fields[n + 1]].text[0] == 's'
        }
    }

    private fun isField(t: Token) = t.kind == TokenKind.DATE || t.kind == TokenKind.ELAPSED
}

/** Nomi e formati di date nella lingua dell'app. Si tengono finché la lingua non cambia: servono per ogni cella. */
internal class DateWords private constructor(private val locale: Locale) {
    val months = Month.values().map { it.getDisplayName(TextStyle.FULL, locale) }
    val shortMonths = Month.values().map { it.getDisplayName(TextStyle.SHORT_STANDALONE, locale).removeSuffix(".") }

    /** Dalla domenica al sabato, come li conta Excel. */
    val days = WEEK.map { it.getDisplayName(TextStyle.FULL, locale) }
    val shortDays = WEEK.map { it.getDisplayName(TextStyle.SHORT_STANDALONE, locale).removeSuffix(".") }

    /** I codici di formato della data breve («dd/mm/yyyy»), di quella estesa («dddd d mmmm yyyy») e dell'ora del sistema. */
    val shortDate = code(pattern(FormatStyle.SHORT, null), padded = true)
    val longDate = code(pattern(FormatStyle.FULL, null), padded = false)
    val time = if ('a' in pattern(null, FormatStyle.MEDIUM)) "h:mm:ss AM/PM" else "hh:mm:ss"

    private fun pattern(date: FormatStyle?, time: FormatStyle?) = DateTimeFormatterBuilder.getLocalizedDateTimePattern(date, time, IsoChronology.INSTANCE, locale)

    /** Da un formato di Java («EEEE, d 'de' MMMM») a uno di Excel («dddd, d "de" mmmm»). */
    private fun code(pattern: String, padded: Boolean) = buildString {
        var quoted = false
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            var end = i + 1
            if (c == '\'') {
                quoted = !quoted
                append('"')
            } else if (quoted || !c.isLetter()) append(c)
            else {
                while (end < pattern.length && pattern[end] == c) end++
                append(when (c) {
                    'y', 'u' -> "yyyy"
                    'M', 'L' -> if (end - i <= 2) "mm" else "mmmm"
                    'd' -> if (padded) "dd" else "d"
                    'E', 'c' -> "dddd"
                    else -> ""
                })
            }
            i = end
        }
    }

    companion object {
        private val WEEK = (0L..6).map(DayOfWeek.SUNDAY::plus)

        @Volatile private var known: DateWords? = null

        val current: DateWords
            get() {
                val locale = Formats.locale
                return known?.takeIf { it.locale == locale } ?: DateWords(locale).also { known = it }
            }
    }
}

/** Scrive un numero come data e ora: i giorni dal 1900, col 29 febbraio 1900 che non c'è mai stato ma Excel sì, o dal 1904. */
internal object DateRenderer {
    private const val MAX_DAY = 2958466.0
    private const val MAX_DECIMALS = 6
    private const val DAY = 86400L

    fun render(s: FormatSection, serial: Double, date1904: Boolean): String {
        if (serial < 0 || serial >= MAX_DAY) return "#####"
        val f = s.date!!
        val decimals = minOf(f.decimals, MAX_DECIMALS)
        var unit = 1L
        repeat(decimals) { unit *= 10 }
        var days = Math.floor(serial).toLong()
        var units = Math.round((serial - days) * DAY * unit)
        if (units >= DAY * unit) {
            units -= DAY * unit
            days++
        }
        val time = units / unit
        val split = (units % unit).toString().padStart(decimals, '0')
        val hour = (time / 3600).toInt()

        val year: Int
        val month: Int
        val day: Int
        val weekday: Int
        if (!date1904 && (days == 0L || days == 60L)) {
            year = 1900
            month = if (days == 0L) 1 else 2
            day = if (days == 0L) 0 else 29
            weekday = Math.floorMod(days - 1, 7)
        } else {
            val d = LocalDate.of(if (date1904) 1904 else 1899, if (date1904) 1 else 12, if (date1904) 1 else if (days < 60) 31 else 30).plusDays(days)
            year = d.year
            month = d.monthValue
            day = d.dayOfMonth
            weekday = if (date1904) d.dayOfWeek.value % 7 else Math.floorMod(days - 1, 7)
        }

        return buildString {
            s.tokens.forEachIndexed { i, t ->
                val n = t.text.length
                when (t.kind) {
                    TokenKind.DATE -> when (t.text[0]) {
                        'y' -> if (n <= 2) number(year % 100, 2) else number(year, 4)
                        'm' -> when {
                            f.minutes[i] -> number((time / 60 % 60).toInt(), n)
                            n <= 2 -> number(month, n)
                            n == 3 -> append(DateWords.current.shortMonths[month - 1])
                            n == 5 -> append(DateWords.current.months[month - 1][0].uppercaseChar())
                            else -> append(DateWords.current.months[month - 1])
                        }
                        'd' -> when {
                            n <= 2 -> number(day, n)
                            n == 3 -> append(DateWords.current.shortDays[weekday])
                            else -> append(DateWords.current.days[weekday])
                        }
                        'h' -> number(if (f.twelveHours) (hour + 11) % 12 + 1 else hour, n)
                        else -> number((time % 60).toInt(), n)
                    }
                    TokenKind.ELAPSED -> {
                        val total = days * DAY + time
                        append((when (t.text[0]) { 'h' -> total / 3600; 'm' -> total / 60; else -> total }).toString().padStart(n, '0'))
                    }
                    TokenKind.AM_PM -> append(if (hour >= 12) "P" else "A").append(if (t.text == "A/P") "" else "M")
                    TokenKind.DECIMAL -> append(if (i == f.point) Formats.symbols.decimalSeparator else '.')
                    TokenKind.DIGIT -> if (f.point >= 0 && i in f.point + 1..f.point + f.decimals) append(split.getOrElse(i - f.point - 1) { '0' }) else append(t.text)
                    TokenKind.LITERAL, TokenKind.PERCENT -> append(t.text)
                    else -> {}
                }
            }
        }
    }

    private fun StringBuilder.number(n: Int, width: Int) {
        val s = n.toString()
        if (width >= 2) for (k in s.length until minOf(width, 4)) append('0')
        append(s)
    }
}
