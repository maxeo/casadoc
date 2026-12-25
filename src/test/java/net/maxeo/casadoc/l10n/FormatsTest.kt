package net.maxeo.casadoc.l10n

import net.maxeo.casadoc.R
import net.maxeo.casadoc.view.card.Recurrence
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** Date, numeri e frasi composte in ogni lingua dell'app. */
class FormatsTest {
    private val italian = Texts.current

    @After fun back() {
        Texts.current = italian
    }

    private fun inEveryLanguage(vararg expected: String, value: () -> String) {
        val folders = listOf("values-it" to "it-IT", "values" to "en-US", "values-es" to "es-ES", "values-fr" to "fr-FR", "values-de" to "de-DE", "values-pt-rBR" to "pt-BR",
            "values-ja" to "ja-JP", "values-zh-rCN" to "zh-CN", "values-ko" to "ko-KR")
        assertEquals(expected.toList(), folders.map { (folder, tag) ->
            Texts.current = XmlTexts(folder, Locale.forLanguageTag(tag))
            // i vari spazi fissi, e l'ora cinese a 12 o 24 ore, dipendono dalla versione dei dati di Unicode
            value().replace(Regex("[\u00a0\u202f]"), " ").replace("上午", "")
        })
    }

    private val first = LocalDate.of(2026, 3, 1)

    @Test fun dates() {
        inEveryLanguage("1° marzo 2026", "March 1, 2026", "1 de marzo de 2026", "1er mars 2026", "1. März 2026", "1º de março de 2026", "2026年3月1日", "2026年3月1日", "2026년 3월 1일") { Formats.writtenDate(first) }
        inEveryLanguage("1° marzo", "March 1", "1 de marzo", "1er mars", "1. März", "1º de março", "3月1日", "3月1日", "3월 1일") { Formats.writtenDay(1, 3) }
        inEveryLanguage("martedì 3 marzo 2026", "Tuesday, March 3, 2026", "martes, 3 de marzo de 2026", "mardi 3 mars 2026", "Dienstag, 3. März 2026", "terça-feira, 3 de março de 2026",
            "2026年3月3日火曜日", "2026年3月3日星期二", "2026년 3월 3일 화요일") { Formats.fullDate(first.plusDays(2)) }
        inEveryLanguage("01/03/2026", "03/01/2026", "01/03/2026", "01/03/2026", "01.03.2026", "01/03/2026", "2026/03/01", "2026/03/01", "2026. 03. 01.") { Formats.numericDate(first) }
    }

    @Test fun numbers() {
        inEveryLanguage("12.345,5", "12,345.5", "12.345,5", "12 345,5", "12.345,5", "12.345,5", "12,345.5", "12,345.5", "12,345.5") { Formats.number(12345.5, 1) }
        inEveryLanguage("1,4 MB", "1.4 MB", "1,4 MB", "1,4 Mo", "1,4 MB", "1,4 MB", "1.4 MB", "1.4 MB", "1.4 MB") { Formats.size(1_400_000) }
        inEveryLanguage("1 giorno e 1 h 05 min", "1 day and 1 h 05 min", "1 día y 1 h 05 min", "1 jour et 1 h 05 min", "1 Tag und 1 h 05 min", "1 dia e 1 h 05 min", "1日、1時間05分", "1天和1小时05分钟", "1일, 1시간 05분") { Formats.duration(90_300) }
        inEveryLanguage("a, b e c", "a, b and c", "a, b y c", "a, b et c", "a, b und c", "a, b e c", "a、b、c", "a、b和c", "a, b, c") { Formats.list(listOf("a", "b", "c")) }
    }

    /** Giorno, ora e ripetizioni si compongono come vuole la lingua: in giapponese e cinese senza spazi e senza la virgola occidentale. */
    @Test fun composedSentences() {
        inEveryLanguage("1° marzo 2026, 10:30", "March 1, 2026, 10:30 AM", "1 de marzo de 2026, 10:30", "1er mars 2026, 10:30", "1. März 2026, 10:30", "1º de março de 2026, 10:30",
            "2026年3月1日 10:30", "2026年3月1日 10:30", "2026년 3월 1일 오전 10:30") { Formats.writtenMoment(first.atTime(10, 30)) }
        inEveryLanguage("2 g 1 h 5 min", "2 d 1 h 5 min", "2 d 1 h 5 min", "2 j 1 h 5 min", "2 T 1 h 5 min", "2 d 1 h 5 min", "2日1時間5分", "2天1小时5分钟", "2일 1시간 5분") { Formats.shortDuration(176_700) }
        inEveryLanguage("ogni settimana di lunedì e giovedì fino al 3 marzo 2027", "every week on Monday and Thursday until March 3, 2027", "cada semana (lunes y jueves) hasta el 3 de marzo de 2027",
            "chaque semaine le lundi et jeudi jusqu'au 3 mars 2027", "jede Woche am Montag und Donnerstag bis 3. März 2027", "toda semana (segunda-feira e quinta-feira) até 3 de março de 2027",
            "毎週月曜日、木曜日、2027年3月3日まで", "每周（星期一和星期四），直到 2027年3月3日", "매주 월요일, 목요일 · 2027년 3월 3일까지") {
            Recurrence.parse("FREQ=WEEKLY;BYDAY=MO,TH")!!.words(first, LocalDate.of(2027, 3, 3))
        }
        for ((folder, words) in listOf("values" to "every year on the second Sunday in May", "values-ja" to "毎年5月の第2日曜日", "values-zh-rCN" to "每年五月的第二个星期日", "values-ko" to "매년 5월 두 번째 일요일")) {
            Texts.current = XmlTexts(folder, Locale.forLanguageTag(folder.removePrefix("values").removePrefix("-").replace("-r", "-").ifEmpty { "en" }))
            assertEquals(words, Recurrence.parse("FREQ=YEARLY;BYMONTH=5;BYDAY=2SU")!!.words(first, null))
        }
    }

    /** Le celle dei fogli di calcolo: gli stessi codici, anche già visti in un'altra lingua. */
    @Test fun cells() {
        inEveryLanguage("1.234,50", "1,234.50", "1.234,50", "1 234,50", "1.234,50", "1.234,50", "1,234.50", "1,234.50", "1,234.50") { NumberFormat.format(1234.5, "#,##0.00").text }
        inEveryLanguage("1 mar 26", "1 Mar 26", "1 mar 26", "1 mars 26", "1 Mär 26", "1 mar 26", "1 3月 26", "1 3月 26", "1 3월 26") { NumberFormat.format(46082.0, "d mmm yy").text }
    }

    /** Un testo tenuto da parte cambia lingua quando si mostra. */
    @Test fun textsFollowTheLanguage() {
        val text = UiText.plural(R.plurals.common_attachments_count, 2, 2)
        inEveryLanguage("2 allegati", "2 attachments", "2 adjuntos", "2 pièces jointes", "2 Anhänge", "2 anexos", "添付ファイル2件", "2 个附件", "첨부파일 2개") { text.toString() }
    }
}
