package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Una regola RRULE di iCalendar: sa spiegarsi a parole e dire le date che vengono. */
internal class Recurrence private constructor(private val fields: Map<String, String>) {
    /** «2MO» è il secondo lunedì, «-1FR» l'ultimo venerdì, «TU» ogni martedì. */
    private class Weekday(val nth: Int, val day: DayOfWeek)

    enum class Every { DAILY, WEEKLY, MONTHLY, YEARLY }

    private val frequency = fields["FREQ"].orEmpty().uppercase()
    private val every = Every.entries.firstOrNull { it.name == frequency }
    private val interval = (fields["INTERVAL"]?.toLongOrNull() ?: 1).coerceIn(1, 1000)
    val count = fields["COUNT"]?.toIntOrNull()?.takeIf { it > 0 }
    val until: String? = fields["UNTIL"]
    private val months = numbers("BYMONTH", 1..12)
    private val monthDays = numbers("BYMONTHDAY", -31..31)
    private val yearDays = numbers("BYYEARDAY", -366..366)
    private val positions = numbers("BYSETPOS", -366..366)
    private val weekStart = DAYS[fields["WKST"]?.uppercase()] ?: DayOfWeek.MONDAY
    private val weekdays = fields["BYDAY"].orEmpty().split(',').take(100).mapNotNull { s ->
        val day = DAYS[s.trim().takeLast(2).uppercase()] ?: return@mapNotNull null
        val nth = s.trim().dropLast(2)
        Weekday(if (nth.isEmpty()) 0 else nth.toIntOrNull()?.takeIf { it in -53..53 } ?: return@mapNotNull null, day)
    }

    /** Le regole con ore, minuti o numeri di settimana si dicono a parole ma non si calcolano. */
    private val computable = every != null && listOf("BYHOUR", "BYMINUTE", "BYSECOND", "BYWEEKNO").none { it in fields }

    private fun numbers(name: String, range: IntRange) = fields[name].orEmpty().split(',').take(400).mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n in range && n != 0 } }

    /** Le date da [from] in poi (al più [limit]) di una serie cominciata a [start] e finita a [end]; [budget] limita i calcoli di tutto il file. */
    fun dates(start: LocalDateTime, end: LocalDateTime?, from: LocalDateTime, limit: Int, budget: Budget, skip: (LocalDateTime) -> Boolean = { false }): List<LocalDateTime> {
        val out = ArrayList<LocalDateTime>()
        if (!computable) return out
        // senza un numero di volte da contare si salta subito vicino alla data che interessa
        var step = if (count != null) 0 else maxOf(0, periods(start.toLocalDate(), from.toLocalDate()) / interval - 1)
        var seen = 0
        while (out.size < limit && budget.take()) {
            val days = period(start.toLocalDate(), step++ * interval) ?: break
            for (d in days) {
                val t = d.atTime(start.toLocalTime())
                if (t < start) continue
                if (end != null && t > end || count != null && ++seen > count) return out
                if (t >= from && !skip(t)) out += t
                if (out.size == limit) return out
            }
        }
        return out
    }

    private fun periods(a: LocalDate, b: LocalDate) = when (every!!) {
        Every.DAILY -> ChronoUnit.DAYS.between(a, b)
        Every.WEEKLY -> ChronoUnit.WEEKS.between(a, b)
        Every.MONTHLY -> ChronoUnit.MONTHS.between(a, b)
        Every.YEARLY -> ChronoUnit.YEARS.between(a, b)
    }

    /** I giorni della serie nel periodo che viene [n] periodi dopo quello di [start]; null oltre l'anno 9000. */
    fun period(start: LocalDate, n: Long): List<LocalDate>? {
        if (n > 3_000_000) return null
        val first = when (every ?: return null) {
            Every.DAILY -> start.plusDays(n)
            Every.WEEKLY -> start.with(TemporalAdjusters.previousOrSame(weekStart)).plusWeeks(n)
            Every.MONTHLY -> start.withDayOfMonth(1).plusMonths(n)
            Every.YEARLY -> start.withDayOfYear(1).plusYears(n)
        }
        if (first.year > 9000) return null
        val days = when (every) {
            Every.DAILY -> listOf(first).filter { d -> inMonths(d) && (monthDays.isEmpty() || isMonthDay(d)) && (weekdays.isEmpty() || weekdays.any { it.day == d.dayOfWeek }) }
            Every.WEEKLY -> (if (weekdays.isEmpty()) listOf(start.dayOfWeek) else weekdays.map { it.day }).map { first.with(TemporalAdjusters.nextOrSame(it)) }.filter(::inMonths)
            Every.MONTHLY -> if (inMonths(first)) month(first, start) else emptyList()
            Every.YEARLY -> year(first, start)
        }.distinct().sorted()
        return if (positions.isEmpty()) days else positions.mapNotNull { days.getOrNull(if (it > 0) it - 1 else days.size + it) }.distinct().sorted()
    }

    private fun inMonths(d: LocalDate) = months.isEmpty() || d.monthValue in months

    private fun isMonthDay(d: LocalDate) = monthDays.any { it == d.dayOfMonth || it < 0 && d.lengthOfMonth() + it + 1 == d.dayOfMonth }

    private fun month(first: LocalDate, start: LocalDate): List<LocalDate> {
        val all = (0L until first.lengthOfMonth()).map(first::plusDays)
        return when {
            weekdays.isNotEmpty() -> weekdaysIn(all).filter { monthDays.isEmpty() || isMonthDay(it) }
            monthDays.isNotEmpty() -> all.filter(::isMonthDay)
            else -> all.filter { it.dayOfMonth == start.dayOfMonth }
        }
    }

    private fun year(first: LocalDate, start: LocalDate): List<LocalDate> = when {
        yearDays.isNotEmpty() -> yearDays.mapNotNull { n -> (if (n > 0) n else first.lengthOfYear() + n + 1).takeIf { it in 1..first.lengthOfYear() }?.let(first::withDayOfYear) }.filter(::inMonths)
        months.isNotEmpty() -> months.flatMap { month(first.withMonth(it), start) }
        weekdays.isNotEmpty() -> weekdaysIn((0L until first.lengthOfYear()).map(first::plusDays))
        monthDays.isNotEmpty() -> (1..12).flatMap { month(first.withMonth(it), start) }
        else -> month(first.withMonth(start.monthValue), start)
    }

    private fun weekdaysIn(days: List<LocalDate>) = weekdays.flatMap { w ->
        val same = days.filter { it.dayOfWeek == w.day }
        if (w.nth == 0) same else listOfNotNull(same.getOrNull(if (w.nth > 0) w.nth - 1 else same.size + w.nth))
    }

    /** «ogni settimana di lunedì e giovedì fino al 3 marzo 2027». */
    fun words(start: LocalDate, end: LocalDate?): String {
        val unit = UNITS[frequency] ?: return tr(R.string.card_repeat_unknown)
        val base = if (interval.toInt() == 1) tr(unit.first) else trCount(unit.second, interval.toInt(), interval.toInt())
        val plainDays = weekdays.filter { it.nth == 0 }.map { it.day }.distinct().sorted()
        val working = plainDays.size == 5 && plainDays.last() == DayOfWeek.FRIDAY
        val where = when (every) {
            Every.DAILY -> if (working) tr(R.string.card_working_days) else if (plainDays.isEmpty()) "" else tr(R.string.card_on_days, names(plainDays))
            Every.WEEKLY -> if (working) tr(R.string.card_working_days) else tr(R.string.card_on_days, names(plainDays.ifEmpty { listOf(start.dayOfWeek) }))
            Every.MONTHLY -> inMonth(start)
            Every.YEARLY -> when {
                yearDays.isNotEmpty() -> tr(R.string.card_day_of_year, Formats.list(yearDays.map { "$it" }))
                weekdays.isEmpty() && monthDays.size <= 1 && (monthDays.firstOrNull() ?: 1) > 0 && months.size <= 1 ->
                    (monthDays.firstOrNull() ?: start.dayOfMonth).let { tr(if (elided(it)) R.string.card_on_date_elided else R.string.card_on_date, Cards.day(it, months.firstOrNull() ?: start.monthValue)) }
                months.isEmpty() && weekdays.isNotEmpty() -> tr(R.string.card_of_the_year, inMonth(start))
                else -> inMonth(start).let { if (months.isEmpty()) tr(R.string.card_of_each_month, it) else it }
            }
            null -> ""
        }
        val inMonths = if (months.isEmpty() || every == Every.YEARLY && weekdays.isEmpty() && monthDays.size <= 1 && (monthDays.firstOrNull() ?: 1) > 0 && months.size == 1) null else Formats.list(months.sorted().map { Formats.monthName(it) })
        val stop = when {
            end != null -> tr(if (elided(end.dayOfMonth)) R.string.card_until_elided else R.string.card_until, Formats.writtenDate(end))
            count != null -> trCount(R.plurals.card_times, count, Formats.number(count.toLong()))
            else -> ""
        }
        // «ogni anno la seconda domenica di maggio»: altrove il mese viene prima
        val days = if (inMonths == null) listOf(where) else if (every == Every.YEARLY) listOf(tr(R.string.card_day_in_months, where, inMonths)) else listOf(where, tr(R.string.card_in_months, inMonths))
        return Formats.join((listOf(base) + days + stop).filter { it.isNotEmpty() })
    }

    private fun inMonth(start: LocalDate): String {
        // «il primo giorno feriale» si scrive come BYDAY con tutti i giorni e BYSETPOS
        val position = positions.singleOrNull()
        if (position != null && weekdays.isNotEmpty() && weekdays.all { it.nth == 0 }) {
            val days = weekdays.map { it.day }.distinct().sorted()
            val what = if (days.size == 7) tr(R.string.card_day) else if (days.size == 5 && days.last() == DayOfWeek.FRIDAY) tr(R.string.card_working_day) else if (days.size == 1) return nth(position, days[0]) else tr(R.string.card_day_among, names(days))
            return nth(position, what, false)
        }
        if (weekdays.isNotEmpty()) return Formats.list(weekdays.map { if (it.nth == 0) tr(R.string.card_each_weekday, Formats.dayName(it.day.value)) else nth(it.nth, it.day) })
        val days = monthDays.ifEmpty { listOf(start.dayOfMonth) }
        return Formats.list(days.map { if (it == -1) tr(R.string.card_last_day) else if (it < 0) trCount(R.plurals.card_days_from_end, -it, -it) else if (days.size == 1) tr(R.string.card_on_day, "$it") else "$it" }).let { if (days.size > 1 && days.all { d -> d > 0 }) tr(R.string.card_on_month_days, it) else it }
    }

    // «il primo lunedì» ma «la prima domenica»: quali giorni sono femminili lo dice ogni lingua
    private fun nth(n: Int, day: DayOfWeek): String = nth(n, Formats.dayName(day.value), "${day.value}" in tr(R.string.card_feminine_weekdays))

    /** «il secondo lunedì», «l'ultimo giorno feriale», «il terzo ultimo venerdì». */
    private fun nth(n: Int, what: String, feminine: Boolean): String {
        val known = (if (n > 0) NTH else NTH_FROM_END).getOrNull(Math.abs(n) - 1)
        if (known != null) return tr(if (feminine) known.second else known.first, what)
        val other = if (n > 0) (if (feminine) R.string.card_nth_other_feminine else R.string.card_nth_other) else if (feminine) R.string.card_nth_from_end_feminine else R.string.card_nth_from_end
        return tr(other, what, Math.abs(n))
    }

    // l'8 e l'11: solo in italiano la frase cambia
    private fun elided(day: Int) = day == 8 || day == 11

    private fun names(days: List<DayOfWeek>) = Formats.list(days.map { Formats.dayName(it.value) })

    /** Quanti periodi si possono ancora guardare: una regola che non capita mai (il 30 febbraio) non deve girare per sempre. */
    class Budget(private var left: Int) {
        fun take() = left-- > 0
    }

    companion object {
        private val DAYS = mapOf("MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY, "TH" to DayOfWeek.THURSDAY, "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY, "SU" to DayOfWeek.SUNDAY)
        // «ogni settimana» a parte: giapponese, cinese e coreano hanno una sola forma plurale, col numero
        private val UNITS = mapOf("SECONDLY" to (R.string.card_every_second_one to R.plurals.card_every_second),
            "MINUTELY" to (R.string.card_every_minute_one to R.plurals.card_every_minute),
            "HOURLY" to (R.string.card_every_hour_one to R.plurals.card_every_hour),
            "DAILY" to (R.string.card_every_day_one to R.plurals.card_every_day),
            "WEEKLY" to (R.string.card_every_week_one to R.plurals.card_every_week),
            "MONTHLY" to (R.string.card_every_month_one to R.plurals.card_every_month),
            "YEARLY" to (R.string.card_every_year_one to R.plurals.card_every_year))

        // maschile e femminile, dal primo al quinto e dall'ultimo al quinto ultimo
        private val NTH = listOf(R.string.card_nth_1 to R.string.card_nth_1_feminine, R.string.card_nth_2 to R.string.card_nth_2_feminine, R.string.card_nth_3 to R.string.card_nth_3_feminine, R.string.card_nth_4 to R.string.card_nth_4_feminine, R.string.card_nth_5 to R.string.card_nth_5_feminine)
        private val NTH_FROM_END = listOf(R.string.card_nth_last to R.string.card_nth_last_feminine, R.string.card_nth_from_end_2 to R.string.card_nth_from_end_2_feminine, R.string.card_nth_from_end_3 to R.string.card_nth_from_end_3_feminine, R.string.card_nth_from_end_4 to R.string.card_nth_from_end_4_feminine, R.string.card_nth_from_end_5 to R.string.card_nth_from_end_5_feminine)

        fun parse(rule: String): Recurrence? = Recurrence(rule.split(';').take(30).associate { it.substringBefore('=').trim().uppercase() to it.substringAfter('=', "").trim() }).takeIf { it.frequency.isNotEmpty() }
    }
}
