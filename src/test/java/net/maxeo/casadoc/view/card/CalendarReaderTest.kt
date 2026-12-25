package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarReaderTest {
    private val rome = ZoneId.of("Europe/Rome")
    private val now = LocalDateTime.of(2026, 12, 24, 12, 0)

    private fun open(name: String, text: String) = CalendarReader.open(file(name, text.trimIndent().replace("\n", "\r\n")), name, rome, now)

    private fun event(lines: String) = open("evento.ics", "BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nUID:x\nSUMMARY:Prova\n$lines\nEND:VEVENT\nEND:VCALENDAR").all()

    private fun next(html: String) = Regex("<li>(.*?)</li>").findAll(html).map { it.groupValues[1] }.toList()

    private val agenda = """
        BEGIN:VCALENDAR
        VERSION:2.0
        X-WR-CALNAME:Agenda inventata
        BEGIN:VTIMEZONE
        TZID:Fuso di prova
        BEGIN:STANDARD
        DTSTART:16010101T030000
        TZOFFSETFROM:+0200
        TZOFFSETTO:+0100
        RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=10
        END:STANDARD
        BEGIN:DAYLIGHT
        DTSTART:16010101T020000
        TZOFFSETFROM:+0100
        TZOFFSETTO:+0200
        RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=3
        END:DAYLIGHT
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:1
        SUMMARY:Corso di ceramica
        DTSTART;TZID=Fuso di prova:20261005T183000
        DTEND;TZID=Fuso di prova:20261005T200000
        RRULE:FREQ=WEEKLY;BYDAY=MO;UNTIL=20270303T225959Z
        EXDATE;TZID=Fuso di prova:20261228T183000
        LOCATION:Via dei Prati 7\, Rimini
        DESCRIPTION:Portare il grembiule.\nIscrizioni su https://example.com/corso.
        ORGANIZER;CN=Ada Bianchi:mailto:ada@example.com
        ATTENDEE;CN="Neri, Bruno";PARTSTAT=ACCEPTED:mailto:bruno@example.com
        ATTENDEE;CN=Carla;PARTSTAT=DECLINED;ROLE=OPT-PARTICIPANT:mailto:carla@example.com
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-PT30M
        END:VALARM
        BEGIN:VALARM
        TRIGGER:-P1D
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:2
        SUMMARY:Vacanza in montagna
        DTSTART;VALUE=DATE:20260810
        DTEND;VALUE=DATE:20260815
        STATUS:TENTATIVE
        END:VEVENT
        BEGIN:VEVENT
        UID:3
        SUMMARY:Telefonata con l'ufficio americano
        DTSTART;TZID=America/New_York:20260810T090000
        DURATION:PT45M
        ATTACH;FILENAME=ordine.txt;ENCODING=BASE64;VALUE=BINARY:Y2lhbw==
        END:VEVENT
        BEGIN:VTODO
        SUMMARY:Pagare l'abbonamento
        DUE;VALUE=DATE:20261231
        PRIORITY:1
        STATUS:NEEDS-ACTION
        END:VTODO
        END:VCALENDAR
    """

    @Test fun agenda() {
        open("Agenda.ics", agenda).use { page ->
            val html = page.all()
            for (x in listOf("Agenda inventata · 3 eventi", "<h1>lunedì 10 agosto 2026</h1>", "da lunedì 10 agosto 2026 a venerdì 14 agosto 2026, tutto il giorno (5 giorni)", "Da confermare", "lunedì 10 agosto 2026, 15:00 – 15:45 (09:00 con l'ora di New York)",
                "lunedì 5 ottobre 2026, 18:30 – 20:00", "ogni settimana di lunedì fino al 3 marzo 2027", "Neri, Bruno</a> — partecipa", "Carla</a> (presenza facoltativa) — non partecipa", "30 minuti prima\n1 giorno prima",
                "href=\"https://example.com/corso\"", "Pagare l'abbonamento", "giovedì 31 dicembre 2026", "alta", "Da fare")) assertTrue(x, x in html)
            assertTrue(html.indexOf("Vacanza") < html.indexOf("Telefonata") && html.indexOf("Telefonata") < html.indexOf("Corso di"))
            // il 28 dicembre è tolto dalla serie
            assertEquals(listOf("4", "11", "18", "25").map { "lunedì $it gennaio 2027, 18:30" } + "lunedì 1° febbraio 2027, 18:30", next(html))
            val target = file("ordine.txt", "")
            page.extract(0, target)
            assertEquals("ciao", target.readText())
        }
        CardFiles.survives("Agenda.ics", agenda.trimIndent().toByteArray(), CalendarReader::open)
    }

    @Test fun zones() {
        fun offset(stamp: String, id: String) = CalendarZones(listOf(Component("VCALENDAR"))).moment(stamp, id)!!.at(rome).toString()
        assertEquals("2026-07-01T10:00", offset("20260701T080000Z", ""))
        assertEquals("2026-07-01T10:00", offset("20260701T090000", "/mozilla.org/20050126_1/Europe/London"))
        assertEquals("2026-01-01T15:00", offset("20260101T090000", "Eastern Standard Time"))
        // un fuso sconosciuto vale come ora locale
        assertEquals("2026-01-01T09:00", offset("20260101T090000", "Luna"))
        // il fuso descritto nel file cambia l'ora con la stagione
        val html = open("fuso.ics", agenda.replace("+0100", "+0400").replace("+0200", "+0500").replace("20261005T183000", "20261005T233000").replace("20261005T200000", "20261005T235000")).all()
        assertTrue("20:30 – 20:50 (23:30 con l'ora di Fuso di prova)" in html)
    }

    @Test fun rules() {
        fun words(rule: String, start: LocalDate = LocalDate.of(2026, 1, 15)) = Recurrence.parse(rule)!!.words(start, null)
        assertEquals("ogni giorno per 10 volte", words("FREQ=DAILY;COUNT=10"))
        assertEquals("ogni 2 settimane di martedì e giovedì", words("FREQ=WEEKLY;INTERVAL=2;BYDAY=TH,TU"))
        assertEquals("ogni settimana dal lunedì al venerdì", words("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"))
        assertEquals("ogni mese il giorno 15", words("FREQ=MONTHLY"))
        assertEquals("ogni mese l'ultimo giorno", words("FREQ=MONTHLY;BYMONTHDAY=-1"))
        assertEquals("ogni mese il secondo lunedì e l'ultima domenica", words("FREQ=MONTHLY;BYDAY=2MO,-1SU"))
        assertEquals("ogni mese l'ultimo giorno feriale", words("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1"))
        assertEquals("ogni anno il 25 dicembre", words("FREQ=YEARLY;BYMONTH=12;BYMONTHDAY=25"))
        assertEquals("ogni anno il 15 gennaio", words("FREQ=YEARLY"))
        assertEquals("ogni anno la prima domenica di maggio", words("FREQ=YEARLY;BYMONTH=5;BYDAY=1SU"))
        assertEquals("ogni anno l'8 dicembre fino all'11 aprile 2027", Recurrence.parse("FREQ=YEARLY;BYMONTH=12;BYMONTHDAY=8")!!.words(LocalDate.of(2026, 1, 15), LocalDate.of(2027, 4, 11)))
        assertEquals("ogni mese il secondo ultimo venerdì e la terza ultima domenica", words("FREQ=MONTHLY;BYDAY=-2FR,-3SU"))
        assertEquals("ogni anno il 6° lunedì e la 7ª ultima domenica dell'anno", words("FREQ=YEARLY;BYDAY=6MO,-7SU"))
        assertEquals("ogni mese nei giorni 1 e 15 di marzo e aprile", words("FREQ=MONTHLY;BYMONTHDAY=1,15;BYMONTH=4,3"))
        // un giorno che non esiste si dice lo stesso
        assertEquals("ogni anno il 30 febbraio", words("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30"))
        assertEquals("ogni 4 ore", words("FREQ=HOURLY;INTERVAL=4"))
    }

    @Test fun dates() {
        fun dates(rule: String, start: String, from: String = start) = Recurrence.parse(rule)!!.dates(LocalDateTime.parse(start), null, LocalDateTime.parse(from), 5, Recurrence.Budget(100_000)).map { it.toLocalDate().toString() }
        assertEquals(listOf("2024-02-29", "2028-02-29", "2032-02-29", "2036-02-29", "2040-02-29"), dates("FREQ=YEARLY", "2024-02-29T10:00"))
        assertEquals(listOf("2026-01-31", "2026-03-31", "2026-05-31", "2026-07-31", "2026-08-31"), dates("FREQ=MONTHLY", "2026-01-31T10:00"))
        assertEquals(listOf("2026-01-30", "2026-02-27", "2026-03-31", "2026-04-30", "2026-05-29"), dates("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", "2026-01-01T10:00"))
        // l'esempio della norma: con la settimana che comincia di lunedì o di domenica le date cambiano
        assertEquals(listOf("1997-08-05", "1997-08-10", "1997-08-19", "1997-08-24"), dates("FREQ=WEEKLY;INTERVAL=2;COUNT=4;BYDAY=TU,SU;WKST=MO", "1997-08-05T09:00"))
        assertEquals(listOf("1997-08-05", "1997-08-17", "1997-08-19", "1997-08-31"), dates("FREQ=WEEKLY;INTERVAL=2;COUNT=4;BYDAY=TU,SU;WKST=SU", "1997-08-05T09:00"))
        // contata dall'inizio, anche se si chiede da molto dopo
        assertEquals(listOf("2020-04-09"), dates("FREQ=DAILY;COUNT=100", "2020-01-01T10:00", "2020-04-09T00:00"))
        assertEquals("2026-12-24", dates("FREQ=DAILY;INTERVAL=1", "1950-01-01T10:00", "2026-12-24T00:00").first())
        assertEquals(emptyList<String>(), dates("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30", "2026-01-01T10:00"))
    }

    @Test fun series() {
        val html = event("DTSTART;VALUE=DATE:19850401\nRRULE:FREQ=YEARLY\n")
        assertEquals("giovedì 1° aprile 2027", next(html).first())
        assertFalse("<ul" in event("DTSTART:20200101T100000\nRRULE:FREQ=DAILY;COUNT=3"))
        // una data spostata non compare fra quelle della serie
        val moved = open("spostata.ics", "BEGIN:VCALENDAR\nBEGIN:VEVENT\nUID:a\nSUMMARY:Serie\nDTSTART;TZID=Europe/Rome:20261201T100000\nRRULE:FREQ=WEEKLY\nEND:VEVENT\nBEGIN:VEVENT\nUID:a\nRECURRENCE-ID;TZID=Europe/Rome:20261229T100000\nSUMMARY:Spostato\nDTSTART;TZID=Europe/Rome:20261230T110000\nEND:VEVENT\nEND:VCALENDAR").all()
        assertEquals("martedì 5 gennaio 2027, 10:00", next(moved).first())
        assertTrue("Cambia la data del" in moved)
    }

    @Test fun broken() {
        CardFiles.unreadable { open("altro.ics", "ciao") }
        assertTrue("Calendario vuoto" in open("vuoto.ics", "BEGIN:VCALENDAR\nEND:VCALENDAR").all())
    }
}
