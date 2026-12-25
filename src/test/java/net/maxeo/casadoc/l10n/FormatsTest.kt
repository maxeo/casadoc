package net.maxeo.casadoc.l10n

import net.maxeo.casadoc.R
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
        val folders = listOf("values-it" to "it-IT", "values" to "en-US", "values-es" to "es-ES", "values-fr" to "fr-FR", "values-de" to "de-DE", "values-pt-rBR" to "pt-BR")
        assertEquals(expected.toList(), folders.map { (folder, tag) ->
            Texts.current = XmlTexts(folder, Locale.forLanguageTag(tag))
            // i vari spazi fissi dipendono dalla versione dei dati di Unicode
            value().replace(Regex("[\u00a0\u202f]"), " ")
        })
    }

    private val first = LocalDate.of(2026, 3, 1)

    @Test fun dates() {
        inEveryLanguage("1° marzo 2026", "March 1, 2026", "1 de marzo de 2026", "1er mars 2026", "1. März 2026", "1º de março de 2026") { Formats.writtenDate(first) }
        inEveryLanguage("1° marzo", "March 1", "1 de marzo", "1er mars", "1. März", "1º de março") { Formats.writtenDay(1, 3) }
        inEveryLanguage("martedì 3 marzo 2026", "Tuesday, March 3, 2026", "martes, 3 de marzo de 2026", "mardi 3 mars 2026", "Dienstag, 3. März 2026", "terça-feira, 3 de março de 2026") { Formats.fullDate(first.plusDays(2)) }
        inEveryLanguage("01/03/2026", "03/01/2026", "01/03/2026", "01/03/2026", "01.03.2026", "01/03/2026") { Formats.numericDate(first) }
    }

    @Test fun numbers() {
        inEveryLanguage("12.345,5", "12,345.5", "12.345,5", "12 345,5", "12.345,5", "12.345,5") { Formats.number(12345.5, 1) }
        inEveryLanguage("1,4 MB", "1.4 MB", "1,4 MB", "1,4 Mo", "1,4 MB", "1,4 MB") { Formats.size(1_400_000) }
        inEveryLanguage("1 giorno e 1 h 05 min", "1 day and 1 h 05 min", "1 día y 1 h 05 min", "1 jour et 1 h 05 min", "1 Tag und 1 h 05 min", "1 dia e 1 h 05 min") { Formats.duration(90_300) }
        inEveryLanguage("a, b e c", "a, b and c", "a, b y c", "a, b et c", "a, b und c", "a, b e c") { Formats.list(listOf("a", "b", "c")) }
    }

    /** Le celle dei fogli di calcolo: gli stessi codici, anche già visti in un'altra lingua. */
    @Test fun cells() {
        inEveryLanguage("1.234,50", "1,234.50", "1.234,50", "1 234,50", "1.234,50", "1.234,50") { NumberFormat.format(1234.5, "#,##0.00").text }
        inEveryLanguage("1 mar 26", "1 Mar 26", "1 mar 26", "1 mars 26", "1 Mär 26", "1 mar 26") { NumberFormat.format(46082.0, "d mmm yy").text }
    }

    /** Un testo tenuto da parte cambia lingua quando si mostra. */
    @Test fun textsFollowTheLanguage() {
        val text = UiText.plural(R.plurals.common_attachments_count, 2, 2)
        inEveryLanguage("2 allegati", "2 attachments", "2 adjuntos", "2 pièces jointes", "2 Anhänge", "2 anexos") { text.toString() }
    }
}
