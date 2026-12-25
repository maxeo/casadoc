package net.maxeo.casadoc.view.card

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Un pezzo di iCalendar fra BEGIN e END. */
internal class Component(val name: String) {
    val lines = ArrayList<ContentLine>()
    val children = ArrayList<Component>()

    fun first(name: String): ContentLine? = lines.firstOrNull { it.name == name }
    fun all(name: String): List<ContentLine> = lines.filter { it.name == name }
    fun text(name: String): String = first(name)?.value?.trim().orEmpty()
}

/**
 * Un momento di iCalendar. [local] è l'ora scritta nel file, [zone] il suo fuso: null se vale l'ora di dove ci si trova.
 * [allDay]: conta solo la data.
 */
internal class Moment(val local: LocalDateTime, val zone: CalendarZone?, val allDay: Boolean) {
    /** L'ora in [home], il fuso di chi guarda. */
    fun at(home: ZoneId): LocalDateTime = if (zone == null || allDay) local else LocalDateTime.ofInstant(instant(home), home)

    fun instant(home: ZoneId): Instant = local.toInstant(zone?.offset(local) ?: home.rules.getOffset(local))

    fun with(local: LocalDateTime) = Moment(local, zone, allDay)
}

/** Un fuso orario: quello del sistema se il nome si conosce, altrimenti quello descritto nel file (VTIMEZONE). */
internal class CalendarZone(val name: String, private val rules: (LocalDateTime) -> ZoneOffset) {
    fun offset(local: LocalDateTime) = rules(local)
}

internal class CalendarZones(calendars: List<Component>) {
    private val described = calendars.flatMap { it.children }.filter { it.name == "VTIMEZONE" }.associateBy { it.text("TZID") }
    private val known = HashMap<String, CalendarZone?>()

    fun find(id: String): CalendarZone? = known.getOrPut(id) {
        // il nome vero, anche in coda a un prefisso («/freeassociation.sourceforge.net/Europe/Rome»)
        val parts = id.trim().trim('/').split('/')
        val system = (0 until parts.size).firstNotNullOfOrNull { zone(parts.drop(it).joinToString("/")) }
        val name = parts.last().replace('_', ' ')
        system?.let { z -> CalendarZone(name) { z.rules.getOffset(it) } }
            ?: described[id]?.let(::Described)?.takeIf { it.usable }?.let { d -> CalendarZone(id, d::offset) }
            ?: WINDOWS[id]?.let(::zone)?.let { z -> CalendarZone(id) { z.rules.getOffset(it) } }
    }

    private fun zone(name: String): ZoneId? = try {
        name.takeIf { '/' in it || it == "UTC" || it == "GMT" }?.let(ZoneId::of)
    } catch (e: DateTimeException) {
        null
    }

    /** Il momento scritto in [line] (DTSTART, DTEND, DUE…); null se è scritto male. */
    fun moment(line: ContentLine?): Moment? = line?.let { moment(it.raw, it.parameter("TZID")) }

    fun moment(s: String, id: String?): Moment? = try {
        STAMP.matchEntire(s.trim())?.groupValues?.let { (_, date, time, utc) ->
            val day = LocalDate.of(date.take(4).toInt(), date.substring(4, 6).toInt(), date.substring(6).toInt())
            val local = if (time.isEmpty()) day.atStartOfDay() else day.atTime(LocalTime.of(time.take(2).toInt(), time.substring(2, 4).toInt(), minOf(59, time.drop(4).ifEmpty { "0" }.toInt())))
            Moment(local, if (utc.isNotEmpty()) UTC else id?.let(::find), time.isEmpty()).takeIf { day.year in 1..9000 }
        }
    } catch (e: DateTimeException) {
        null
    }

    /** Le regole di un VTIMEZONE: da quando vale ogni ora, solare e legale. */
    private inner class Described(zone: Component) {
        private inner class Observance(c: Component) {
            val start = c.first("DTSTART")?.let { moment(it.raw, null) }?.local
            val from = offset(c.text("TZOFFSETFROM"))
            val to = offset(c.text("TZOFFSETTO"))
            private val rule = c.first("RRULE")?.let { Recurrence.parse(it.raw) }
            private val until = rule?.until?.let { moment(it, null) }?.let { if (it.zone != null && from != null) it.local.plusSeconds(from.totalSeconds.toLong()) else it.local }
            private val extra = c.all("RDATE").flatMap { it.raw.split(',') }.take(500).mapNotNull { moment(it, null)?.local }
            private val years = HashMap<Int, List<LocalDateTime>>()

            /** L'ultima volta che è cominciata, prima di [t]. */
            fun lastBefore(t: LocalDateTime): LocalDateTime? {
                val first = start ?: return null
                val repeated = if (rule == null) emptyList() else (t.year downTo t.year - 1).flatMap { y ->
                    years.getOrPut(y) { if (y < first.year) emptyList() else rule.period(first.toLocalDate(), (y - first.year).toLong()).orEmpty().map { it.atTime(first.toLocalTime()) } }
                }
                return (repeated.filter { it >= first && (until == null || it <= until) } + extra + first).filter { it <= t }.maxOrNull()
            }
        }

        private val observances = zone.children.filter { it.name == "STANDARD" || it.name == "DAYLIGHT" }.take(200).map { Observance(it) }.filter { it.to != null && it.start != null }

        val usable get() = observances.isNotEmpty()

        fun offset(local: LocalDateTime): ZoneOffset {
            val current = observances.mapNotNull { o -> o.lastBefore(local)?.let { it to o } }.maxByOrNull { it.first }?.second
            return current?.to ?: observances.minBy { it.start!! }.let { it.from ?: it.to!! }
        }

        private fun offset(s: String): ZoneOffset? = OFFSET.matchEntire(s)?.groupValues?.let { (_, sign, h, m) ->
            val seconds = h.toInt() * 3600 + m.toInt() * 60
            if (seconds > 18 * 3600) null else ZoneOffset.ofTotalSeconds(if (sign == "-") -seconds else seconds)
        }
    }

    companion object {
        val UTC = CalendarZone("UTC") { ZoneOffset.UTC }
        private val STAMP = Regex("""(\d{8})(?:T(\d{4}(?:\d{2})?)(Z?))?""")
        private val OFFSET = Regex("""([+-])(\d{2}):?(\d{2})(?:\d{2})?""")

        // i nomi di Outlook più comuni, per quando manca anche la descrizione del fuso
        private val WINDOWS = mapOf("W. Europe Standard Time" to "Europe/Rome", "Central Europe Standard Time" to "Europe/Budapest", "Central European Standard Time" to "Europe/Warsaw", "Romance Standard Time" to "Europe/Paris",
            "GMT Standard Time" to "Europe/London", "Greenwich Standard Time" to "Atlantic/Reykjavik", "GTB Standard Time" to "Europe/Athens", "FLE Standard Time" to "Europe/Helsinki", "Russian Standard Time" to "Europe/Moscow",
            "Eastern Standard Time" to "America/New_York", "Central Standard Time" to "America/Chicago", "Mountain Standard Time" to "America/Denver", "Pacific Standard Time" to "America/Los_Angeles",
            "India Standard Time" to "Asia/Kolkata", "China Standard Time" to "Asia/Shanghai", "Tokyo Standard Time" to "Asia/Tokyo")
    }
}
