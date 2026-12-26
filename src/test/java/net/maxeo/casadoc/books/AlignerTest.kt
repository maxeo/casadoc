package net.maxeo.casadoc.books

import net.maxeo.casadoc.audio.PageSpeech
import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.audio.SpokenText
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.SpokenAreas
import net.maxeo.casadoc.view.text.MarkdownHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** I paragrafi letti ad alta voce ritrovati sul file: nella pagina web e sulle pagine di un PDF. */
class AlignerTest {
    private fun shown(letters: Letters, range: IntRange?) = range?.let { letters.text.substring(it.first, it.last + 1) }
    private fun plain(s: String) = Letters.plain(s).text

    @Test fun `ogni paragrafo di un Markdown si ritrova al suo posto`() {
        val html = MarkdownHtml("""
            # Titolo del piano

            Un paragrafo con **grassetto**, `codice` e un [collegamento](https://example.org/pagina).

            - Prima voce dell'elenco
            - Seconda voce, con dentro
              1. un numero
              2. un altro numero

            | Nome | Valore | Nota |
            |---|---|---|
            | Uno | 1 | sì |
            | Due | 22 | no |

            > Una citazione su
            > due righe.

            ```kotlin
            val x = 1
            ```

            Titolo del piano

            L'ultimo paragrafo, uguale a niente.
        """.trimIndent()).html()
        val letters = Letters.of(html)
        val paragraphs = PageSpeech.read(html, 0).paragraphs
        val text = ChapterText(letters, paragraphs)
        assertTrue(text.placed)
        var last = -1
        for ((i, p) in paragraphs.withIndex()) if (!p.silent) {
            val range = text.range(i)
            assertNotNull("«${p.text}»", range)
            assertTrue("«${p.text}» è in ordine", range!!.first > last)
            last = range.last
        }
        // il secondo «Titolo del piano» è quello in fondo, non il titolo
        val again = paragraphs.indexOfLast { it.text == "Titolo del piano" }
        assertTrue(text.range(again)!!.first > text.range(0)!!.last + 50)
        // le celle di una riga, che la voce unisce col punto e virgola
        val row = paragraphs.indexOfFirst { it.text.startsWith("Due") }
        assertEquals("due22no", shown(letters, text.range(row)))
    }

    @Test fun `dei paragrafi che mancano non fanno perdere quelli dopo`() {
        val page = (1..60).joinToString(" ") { "Questo è il paragrafo numero $it, che dice la sua cosa $it con parole sue." }
        val missing = List(20) { "Una nota lunga che sulla pagina non è scritta da nessuna parte, la ${it}esima." }
        val texts = listOf("Questo è il paragrafo numero 1, che dice la sua cosa 1") + missing + (41..60).map { "Questo è il paragrafo numero $it, che dice la sua cosa $it con parole sue." }
        val found = Aligner(Letters.plain(page)).findAll(texts)
        assertTrue(found[0].found > 0)
        assertTrue(found.subList(1, 21).all { it.found == 0 })
        val letters = Letters.plain(page)
        for (i in 21 until texts.size) assertEquals(plain(texts[i]), shown(letters, found[i].range(0, texts[i].length)))
    }

    @Test fun `quello che sulla pagina c'è in più non si segna e non confonde`() {
        val letters = Letters.plain("A capo automatico Primo paragrafo di prova. " + "Riquadro che la voce salta. ".repeat(40) + " Secondo paragrafo di prova.")
        val found = Aligner(letters).findAll(listOf("Primo paragrafo di prova.", "Secondo paragrafo di prova."))
        assertEquals("primoparagrafodiprova.", shown(letters, found[0].range(0, 99)))
        assertEquals("secondoparagrafodiprova.", shown(letters, found[1].range(0, 99)))
    }

    @Test fun `un pezzo corto non si prende dentro il paragrafo dopo`() {
        val letters = Letters.plain("Capitolo Uno. Il numero 12 è scritto qui dentro il paragrafo lungo.")
        // «12» come paragrafo a sé sulla pagina non c'è
        val found = Aligner(letters).findAll(listOf("Capitolo Uno.", "12", "Il numero 12 è scritto qui dentro il paragrafo lungo."))
        assertEquals(0, found[1].found)
        assertEquals("ilnumero12èscrittoquidentroilparagrafolungo.", shown(letters, found[2].range(0, 99)))
    }

    @Test fun `la parola di un paragrafo si trova dentro il paragrafo, anche dopo delle differenze`() {
        val letters = Letters.plain("• Prima voce con una nota12 in mezzo e la coda.")
        val p = "Prima voce con una nota in mezzo e la coda."
        val text = ChapterText(letters, listOf(Paragraph(0, p)))
        val at = p.indexOf("coda")
        assertEquals("coda", shown(letters, text.range(0, at until at + 4)))
        assertEquals(Place(0, 0), text.sentenceAt(text.range(0)!!.first + 5))
    }

    @Test fun `un testo lungo si abbina in poco tempo anche se non torna niente`() {
        val letters = Letters.plain("parola diversa e ancora parole ".repeat(60_000))
        val start = System.nanoTime()
        assertTrue(Aligner(letters).findAll(List(3000) { "Questo pezzo numero $it non c'è proprio, da nessuna parte del testo." }).all { it.found == 0 })
        assertTrue((System.nanoTime() - start) / 1e9 < 20)
    }

    // ---------------------------------------------------------------- PDF

    /** Una pagina scritta a macchina: ogni carattere largo un centesimo, ogni riga alta tre. */
    private fun page(vararg lines: String): PageText {
        val text = lines.joinToString("\n")
        val boxes = FloatArray(text.length * 4)
        var row = 0
        var column = 0
        for ((i, c) in text.withIndex()) {
            if (c == '\n') {
                row++
                column = 0
                continue
            }
            if (c != ' ') {
                boxes[i * 4] = 0.1f + column * 0.01f
                boxes[i * 4 + 1] = 0.1f + row * 0.04f
                boxes[i * 4 + 2] = 0.11f + column * 0.01f
                boxes[i * 4 + 3] = 0.13f + row * 0.04f
            }
            column++
        }
        return PageText(text, boxes)
    }

    private fun pdf(vararg pages: PageText) = PdfText(pages.toList(), null, null, null, null)

    @Test fun `su un PDF ogni paragrafo ha un rettangolo per riga, e la parola il suo`() {
        val text = pdf(
            page("Relazione annuale", "Questo paragrafo continua sulla riga di sot-", "to e finisce qui. Poi un'altra frase."),
            page("Relazione annuale", "Seconda pagina, col suo testo da leggere."),
            page("Relazione annuale", "Terza pagina, e il testo finisce davvero."),
        )
        val paragraphs = SpokenText.of(text.pages.map { it.text })
        val areas = SpokenAreas(text, paragraphs)
        assertTrue(areas.placed)
        val i = paragraphs.indexOfFirst { it.text.startsWith("Questo") }
        assertTrue("sotto e finisce" in paragraphs[i].text)
        val lines = areas.of(i)
        assertEquals(2, lines.size)
        assertEquals(0.14f, lines[0].top, 0.001f)
        assertEquals(0.18f, lines[1].top, 0.001f)
        val at = paragraphs[i].text.indexOf("finisce")
        val word = areas.of(i, at until at + 7).single()
        assertEquals(0.1f + 5 * 0.01f, word.left, 0.001f)
        assertEquals(0.18f, word.top, 0.001f)
        // toccando la seconda frase si comincia da lì; nel vuoto da nessuna parte
        assertEquals(Place(i, paragraphs[i].text.indexOf("Poi")), areas.at(0, 0.1f + 25 * 0.01f, 0.19f))
        assertNull(areas.at(0, 0.5f, 0.8f))
        val second = paragraphs.indexOfFirst { it.text.startsWith("Seconda") }
        assertEquals(Place(second), areas.below(1, 0f))
        assertEquals(Place(second), areas.at(1, 0.12f, 0.15f))
    }

    @Test fun `senza posizioni sulla pagina non si segna niente`() {
        val text = pdf(PageText("Una scansione letta altrove.", FloatArray(28 * 4)))
        val areas = SpokenAreas(text, SpokenText.of(text.pages.map { it.text }))
        assertFalse(areas.placed)
        assertTrue(areas.of(0).isEmpty())
        assertNull(areas.at(0, 0.5f, 0.5f))
    }
}
