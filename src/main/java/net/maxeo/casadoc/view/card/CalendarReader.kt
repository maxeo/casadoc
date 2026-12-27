package net.maxeo.casadoc.view.card

import androidx.annotation.PluralsRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Attachment
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Appuntamenti e attività (iCalendar). */
object CalendarReader {
    private const val MAX_COMPONENTS = 20_000
    private const val MAX_LINES = 400
    private const val MAX_DEPTH = 10

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = open(file, name, ZoneId.systemDefault(), LocalDateTime.now())

    internal fun open(file: File, name: String, home: ZoneId, now: LocalDateTime): PageSource = open(file.content(), name, home, now)

    internal fun open(file: Content, name: String, home: ZoneId, now: LocalDateTime): PageSource {
        val lines = ContentLines(file)
        val root = Component("")
        val stack = arrayListOf(root)
        var count = 0
        var skipped = 0
        lines.forEach { line ->
            val at = stack.last()
            when (line.name) {
                "BEGIN" -> if (stack.size > MAX_DEPTH) throw UnreadableException(tr(R.string.common_unreadable_way)) else {
                    val c = Component(line.raw.trim().uppercase())
                    // quello che è di troppo si legge ma non si tiene
                    if (count++ < MAX_COMPONENTS) at.children += c else skipped++
                    stack += c
                }
                "END" -> if (stack.size > 1 && stack.any { it.name == line.raw.trim().uppercase() }) {
                    while (stack.last().name != line.raw.trim().uppercase()) stack.removeAt(stack.size - 1)
                    stack.removeAt(stack.size - 1)
                }
                else -> if (at.lines.size < MAX_LINES) at.lines += line
            }
        }
        val calendars = root.children.filter { it.name == "VCALENDAR" }
        if (calendars.isEmpty()) throw UnreadableException(tr(R.string.card_no_calendar))
        return CalendarPage(calendars, name, home, now, lines, skipped > 0)
    }
}

private class CalendarPage(calendars: List<Component>, name: String, home: ZoneId, now: LocalDateTime, private val lines: ContentLines, cut: Boolean) : PageSource() {
    private val writer = EventWriter(CalendarZones(calendars), home, now, calendars.flatMap { it.children })
    private val page: CardPage

    init {
        val all = calendars.flatMap { it.children }
        val events = all.filter { it.name == "VEVENT" }.map { it to writer.start(it) }.sortedBy { it.second ?: LocalDateTime.MAX }
        val tasks = all.filter { it.name == "VTODO" }.sortedBy { writer.due(it) ?: LocalDateTime.MAX }
        val shown = events.take(MAX_SHOWN)
        val method = calendars[0].text("METHOD").uppercase()
        val title = calendars[0].text("X-WR-CALNAME").ifBlank { if (events.size == 1) events[0].first.text("SUMMARY") else "" }.ifBlank { Cards.title(name) }
        val html = buildString {
            when (method) {
                "REQUEST" -> append(Cards.badge(tr(R.string.card_invitation)))
                "CANCEL" -> append(Cards.badge(tr(R.string.card_cancellation), "bad"))
                "REPLY" -> append(Cards.badge(tr(R.string.card_reply)))
            }
            if (events.size > 1 || calendars[0].text("X-WR-CALNAME").isNotBlank()) append("<p class=\"count\">").append(Html.text(listOf(calendars[0].text("X-WR-CALNAME"), trCount(R.plurals.card_events, events.size, Formats.number(events.size.toLong()))).filter { it.isNotBlank() }.joinToString(" · "))).append("</p>")
            for ((day, some) in shown.groupBy { it.second?.toLocalDate() }) {
                append(Cards.heading(day?.let(Formats::fullDate) ?: tr(R.string.card_no_date)))
                for ((event, _) in some) append(writer.event(event))
            }
            if (tasks.isNotEmpty()) append(Cards.heading(tr(R.string.card_tasks)))
            for (t in tasks.take(MAX_SHOWN)) append(writer.task(t))
            val notes = all.filter { it.name == "VJOURNAL" }
            if (notes.isNotEmpty()) append(Cards.heading(tr(R.string.card_notes)))
            for (n in notes.take(MAX_SHOWN)) append(Cards.card(n.text("SUMMARY").ifBlank { tr(R.string.card_note) }, writer.start(n)?.let { Formats.fullDate(it.toLocalDate()) }.orEmpty(), Cards.long(n.text("DESCRIPTION"))))
            for (busy in all.filter { it.name == "VFREEBUSY" }.take(MAX_SHOWN)) append(writer.busy(busy))
            if (events.isEmpty() && tasks.isEmpty() && notes.isEmpty() && all.none { it.name == "VFREEBUSY" }) append(Cards.card(tr(R.string.card_calendar_empty), tr(R.string.card_calendar_nothing), ""))
        }
        val warnings = if (cut || events.size > MAX_SHOWN || tasks.size > MAX_SHOWN) listOf(tr(R.string.card_calendar_long)) else emptyList()
        page = CardPage(title, html, warnings, writer.attached.map { (name, line) -> Attachment(name, line.length * 3L / 4) })
    }

    override val info get() = page.info

    override fun html(part: Int) = page.html(part)

    override fun extract(index: Int, target: File) {
        target.writeBytes(writer.attached.getOrNull(index)?.second?.let(lines::data) ?: throw UnreadableException(tr(R.string.card_attachment_too_large)))
    }

    private companion object {
        const val MAX_SHOWN = 2000
    }
}

/** Scrive eventi e attività; [home] è il fuso di chi guarda. */
private class EventWriter(private val zones: CalendarZones, private val home: ZoneId, private val now: LocalDateTime, all: List<Component>) {
    /** I file scritti dentro gli eventi, nell'ordine dei loro pulsanti. */
    val attached = ArrayList<Pair<String, ContentLine>>()
    private val budget = Recurrence.Budget(300_000)

    // le date di una serie spostate o cambiate una per una stanno in un evento loro
    private val changed = all.filter { it.first("RECURRENCE-ID") != null }.groupBy({ it.text("UID") }, { zones.moment(it.first("RECURRENCE-ID"))?.at(home) })

    fun start(c: Component) = zones.moment(c.first("DTSTART"))?.at(home)

    fun due(c: Component) = zones.moment(c.first("DUE") ?: c.first("DTSTART"))?.at(home)

    fun event(c: Component): String {
        val from = zones.moment(c.first("DTSTART"))
        val to = end(c, from)
        val status = when (c.text("STATUS").uppercase()) {
            "CANCELLED" -> Cards.badge(tr(R.string.card_event_cancelled), "bad")
            "TENTATIVE" -> Cards.badge(tr(R.string.card_tentative), "doubt")
            else -> ""
        }
        val place = c.text("LOCATION")
        val rows = arrayListOf(
            tr(R.string.card_when) to from?.let { Html.text(period(it, to)) },
            tr(R.string.card_repeats) to from?.let { repeats(c, it) },
            tr(R.string.card_replaces_date) to zones.moment(c.first("RECURRENCE-ID"))?.let { Html.text(written(it)) },
            tr(R.string.card_place) to place.ifBlank { null }?.let { if (it.startsWith("http", true)) Cards.prose(it) else Cards.map(it.replace('\n', ' '), it) },
            tr(R.string.card_position) to position(c),
        )
        return Cards.card(c.text("SUMMARY").ifBlank { tr(R.string.common_untitled) }, "", status + Cards.rows(rows + common(c)) + Cards.long(Cards.plain(c.text("DESCRIPTION"))) + attachments(c))
    }

    fun task(c: Component): String {
        val done = zones.moment(c.first("COMPLETED"))
        val badge = when {
            c.text("STATUS").equals("COMPLETED", true) || done != null -> Cards.badge(tr(R.string.card_task_done), "good")
            c.text("STATUS").equals("CANCELLED", true) -> Cards.badge(tr(R.string.card_task_cancelled), "bad")
            c.text("STATUS").equals("IN-PROCESS", true) -> Cards.badge(tr(R.string.card_task_in_progress), "doubt")
            else -> Cards.badge(tr(R.string.card_to_do))
        }
        val rows = arrayListOf(
            tr(R.string.card_starts) to zones.moment(c.first("DTSTART"))?.let { Html.text(written(it)) },
            tr(R.string.card_due) to zones.moment(c.first("DUE"))?.let { Html.text(written(it)) },
            tr(R.string.card_done_on) to done?.let { Html.text(written(it)) },
            tr(R.string.card_progress) to c.text("PERCENT-COMPLETE").toIntOrNull()?.takeIf { it in 1..100 }?.let { "$it%" },
            tr(R.string.card_priority) to c.text("PRIORITY").toIntOrNull()?.takeIf { it in 1..9 }?.let { tr(if (it < 5) R.string.card_priority_high else if (it == 5) R.string.card_priority_medium else R.string.card_priority_low) },
            tr(R.string.card_repeats) to (zones.moment(c.first("DTSTART")) ?: zones.moment(c.first("DUE")))?.let { repeats(c, it) },
            tr(R.string.card_place) to c.text("LOCATION").ifBlank { null }?.let { Cards.map(it, it) },
        )
        return Cards.card(c.text("SUMMARY").ifBlank { tr(R.string.common_untitled) }, "", badge + Cards.rows(rows + common(c)) + Cards.long(Cards.plain(c.text("DESCRIPTION"))) + attachments(c))
    }

    fun busy(c: Component): String {
        val periods = c.all("FREEBUSY").flatMap { l -> l.raw.split(',').map { it to l.parameter("FBTYPE") } }.take(500).mapNotNull { (p, type) ->
            val from = zones.moment(p.substringBefore('/'), null) ?: return@mapNotNull null
            val to = p.substringAfter('/', "").let { zones.moment(it, null) ?: from.with(from.local.plusSeconds(seconds(it) ?: 0)) }
            "<li>${Html.text(period(from, to))}${if (type.equals("FREE", true)) " (${tr(R.string.card_free)})" else ""}</li>"
        }
        return Cards.card(tr(R.string.card_busy), c.first("ORGANIZER")?.let(::person).orEmpty(), if (periods.isEmpty()) "<p>${tr(R.string.card_busy_none)}</p>" else periods.joinToString("", "<ul>", "</ul>"))
    }

    private fun common(c: Component): List<Pair<String, String?>> {
        val people = c.all("ATTENDEE")
        val guests = people.take(MAX_PEOPLE).joinToString("\n") { x ->
            val answer = ANSWERS[x.parameter("PARTSTAT")?.uppercase()]?.let { tr(it) }
            contact(x) + (if (x.parameter("ROLE").equals("OPT-PARTICIPANT", true)) " (${tr(R.string.card_optional)})" else "") + if (answer == null) "" else " — $answer"
        } + if (people.size > MAX_PEOPLE) "\n" + trCount(R.plurals.card_other_people, people.size - MAX_PEOPLE, people.size - MAX_PEOPLE) else ""
        return listOf(
            tr(R.string.card_organizer) to c.first("ORGANIZER")?.let(::contact),
            tr(R.string.card_attendees) to guests,
            tr(R.string.card_reminders) to c.children.filter { it.name == "VALARM" }.take(20).mapNotNull(::alarm).distinct().joinToString("\n") { Html.text(it) },
            tr(R.string.card_categories) to c.all("CATEGORIES").flatMap { it.pieces(',') }.joinToString(", ") { Html.text(it) },
            tr(R.string.card_link) to c.text("URL").ifBlank { null }?.let { Cards.link(it, it) },
        )
    }

    private fun attachments(c: Component): String = c.all("ATTACH").take(50).joinToString("") { x ->
        val name = x.parameter("FILENAME") ?: x.parameter("X-FILENAME") ?: x.parameter("X-APPLE-FILENAME")
        if (!x.encoded) "<p>${Cards.link(x.value, name ?: x.value)}</p>" else {
            attached += (name ?: tr(R.string.common_attachment)) to x
            Cards.open(attached.size - 1, name ?: tr(R.string.common_attachment))
        }
    }

    private fun person(x: ContentLine) = x.parameter("CN")?.ifBlank { null } ?: x.value.trim().let { if (it.startsWith("mailto:", true)) it.drop(7) else it }

    private fun contact(x: ContentLine): String {
        val address = x.value.trim()
        return if (address.startsWith("mailto:", true)) Cards.link("mailto:" + address.drop(7), person(x)) else Html.text(person(x))
    }

    private fun position(c: Component): String? {
        val (lat, lon) = c.text("GEO").split(';', ',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 && it[0] in -90.0..90.0 && it[1] in -180.0..180.0 } ?: return null
        return Cards.map(lat, lon)
    }

    private fun end(c: Component, from: Moment?): Moment? = zones.moment(c.first("DTEND")) ?: from?.let { f -> c.first("DURATION")?.let { seconds(it.raw) }?.let { f.with(f.local.plusSeconds(it)) } }

    private fun written(m: Moment): String {
        val t = m.at(home)
        return if (m.allDay) Formats.fullDate(t.toLocalDate()) else Cards.moment(t) + abroad(m)
    }

    // «(14:00 a New York)» se l'evento è scritto con l'ora di un altro posto
    private fun abroad(m: Moment) = if (m.zone == null || m.zone === CalendarZones.UTC || m.local == m.at(home)) "" else " (${tr(R.string.card_other_zone, Formats.time(m.local.toLocalTime()), m.zone.name)})"

    private fun period(from: Moment, to: Moment?): String {
        val a = from.at(home)
        val b = to?.at(home)?.takeIf { it > a }
        if (from.allDay) {
            // la fine di un evento di giorni interi è il giorno dopo l'ultimo
            val last = b?.toLocalDate()?.minusDays(1)?.takeIf { it > a.toLocalDate() } ?: return tr(R.string.card_all_day, Formats.fullDate(a.toLocalDate()))
            val days = ChronoUnit.DAYS.between(a, last.atStartOfDay()).toInt() + 1
            return trCount(R.plurals.card_period_days, days, days, Formats.fullDate(a.toLocalDate()), Formats.fullDate(last))
        }
        return when {
            b == null -> Cards.moment(a)
            b.toLocalDate() == a.toLocalDate() -> "${Cards.moment(a)} – ${Formats.time(b.toLocalTime())}"
            else -> tr(R.string.card_period, Cards.moment(a), Cards.moment(b))
        } + abroad(from)
    }

    private fun repeats(c: Component, start: Moment): String? {
        val extra = c.all("RDATE").flatMap { l -> l.raw.split(',').map { zones.moment(it.substringBefore('/'), l.parameter("TZID")) } }.take(1000).filterNotNull()
        val rule = c.first("RRULE")?.let { Recurrence.parse(it.raw) }
        if (rule == null && extra.isEmpty()) return null
        val until = rule?.until?.let { zones.moment(it, null) }
        // UNTIL è in ora universale: si riporta a quella dell'evento, che è quella in cui si contano le date
        val end = until?.let { u -> if (u.allDay) u.local.plusDays(1).minusSeconds(1) else if (u.zone == null) u.local else u.local.plusSeconds((start.zone?.offset(u.local) ?: home.rules.getOffset(u.local)).totalSeconds.toLong()) }
        val excluded = c.all("EXDATE").flatMap { l -> l.raw.split(',').map { zones.moment(it, l.parameter("TZID")) } }.take(5000).filterNotNull()
        val days = excluded.filter { it.allDay }.map { it.local.toLocalDate() }.toSet()
        val instants = excluded.filter { !it.allDay }.map { it.at(home) }.toSet() + changed[c.text("UID")].orEmpty().filterNotNull()
        val skip = { t: LocalDateTime -> t.toLocalDate() in days || start.with(t).at(home) in instants }
        // una data in più di un giorno, per non perdere quelle che cambiano giorno col fuso
        val dates = (rule?.dates(start.local, end, now.minusDays(1), NEXT + 2, budget, skip).orEmpty().map { start.with(it).at(home) } + extra.map { it.at(home) })
            .filter { if (start.allDay) it.toLocalDate() >= now.toLocalDate() else it >= now }.distinct().sorted().take(NEXT)
        val words = rule?.words(start.local.toLocalDate(), end?.toLocalDate()) ?: trCount(R.plurals.card_other_dates, extra.size, Formats.number(extra.size.toLong()))
        val next = dates.joinToString("") { "<li>${Html.text(if (start.allDay) Formats.fullDate(it.toLocalDate()) else Cards.moment(it))}</li>" }
        return Html.text(words) + if (next.isEmpty()) "" else "\n${tr(R.string.card_next_dates)}<ul>$next</ul>"
    }

    private fun alarm(c: Component): String? {
        val trigger = c.first("TRIGGER") ?: return null
        zones.moment(trigger)?.let { return written(it) }
        val seconds = seconds(trigger.raw) ?: return null
        val end = trigger.parameter("RELATED").equals("END", true)
        val span = Math.abs(seconds)
        val amount = when {
            seconds == 0L -> return tr(if (end) R.string.card_alarm_at_end else R.string.card_alarm_at_start)
            span % 604_800 == 0L -> amount(R.plurals.card_weeks, span / 604_800)
            span % 86_400 == 0L -> amount(R.plurals.common_days, span / 86_400)
            span % 3600 == 0L -> amount(R.plurals.card_hours, span / 3600)
            span < 3600 -> amount(R.plurals.card_minutes, span / 60)
            else -> Formats.duration(span)
        }
        return tr(if (seconds < 0) (if (end) R.string.card_alarm_before_end else R.string.card_alarm_before) else if (end) R.string.card_alarm_after_end else R.string.card_alarm_after, amount)
    }

    private fun amount(@PluralsRes unit: Int, n: Long) = trCount(unit, Formats.quantity(n), Formats.number(n))

    /** I secondi di una durata come «-PT15M» o «P1DT2H»; null se è scritta male. */
    private fun seconds(s: String): Long? {
        val m = DURATION.matchEntire(s.trim().uppercase())?.groupValues ?: return null
        val total = (2..6).sumOf { (m[it].toLongOrNull() ?: 0) * UNITS[it - 2] }
        return if (m[1] == "-") -total else total
    }

    private companion object {
        const val NEXT = 5
        const val MAX_PEOPLE = 200
        val DURATION = Regex("""([+-]?)P(?:(\d{1,6})W)?(?:(\d{1,6})D)?(?:T(?:(\d{1,8})H)?(?:(\d{1,8})M)?(?:(\d{1,9})S)?)?""")
        val UNITS = listOf(604_800L, 86_400L, 3600L, 60L, 1L)
        val ANSWERS = mapOf("ACCEPTED" to R.string.card_answer_accepted, "DECLINED" to R.string.card_answer_declined, "TENTATIVE" to R.string.card_answer_tentative, "NEEDS-ACTION" to R.string.card_answer_none, "DELEGATED" to R.string.card_answer_delegated)
    }
}
