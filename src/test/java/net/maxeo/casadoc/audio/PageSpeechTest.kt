package net.maxeo.casadoc.audio

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Books
import net.maxeo.casadoc.view.powerpoint.PptxSample
import net.maxeo.casadoc.view.word.DocxBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PageSpeechTest {
    @get:Rule val folder = TemporaryFolder()

    private fun all(html: String, frame: String? = null) = PageSpeech.read(html, 0) { frame }.paragraphs
    private fun spoken(html: String, frame: String? = null) = all(html, frame).filter { !it.silent }.map { it.text }
    private fun silent(html: String, frame: String? = null) = all(html, frame).filter { it.silent }.map { it.text }
    private fun email(body: String) = "<header><h1>Oggetto</h1><div class=\"who\">Da: Anna Prova &lt;anna@esempio.invalid&gt;</div><div class=\"who\">A: Bruno</div><button>file.pdf</button></header><iframe data-foreign src=\"res/body-0.html\"></iframe>" to body
    private fun file(name: String, text: String): File = folder.newFile(name).apply { writeText(text) }
    private fun read(file: File, type: String = "") = SpokenFile(file, type)
    private fun List<Paragraph>.said() = filter { !it.silent }.map { it.text }

    @Test fun `titoli e paragrafi restano separati e le entità diventano lettere`() {
        assertEquals(listOf("Perché", "Primo testo, con grassetto.", "Secondo & ultimo"),
            spoken("<h1>Perch&eacute;</h1>\n<p>Primo\n   testo, con <b>grass</b>etto.</p><div>Secondo &amp;&nbsp;ultimo</div>"))
    }

    @Test fun `quello che non si vede e le descrizioni delle immagini non si leggono`() {
        assertEquals(listOf("Uno", "Due", "Tre"), spoken("<style>p{}</style><script>var a = '<p>no</p>'</script><p>Uno<img alt=\"foto\"></p><p style=\"display: none\">no<b>no</b></p><p>Due</p><nav class=\"switch\"><button>no</button></nav>" +
            "<div aria-hidden=\"true\">no</div><svg><text>no</text></svg><p class=\"note\">Avviso dell'app</p><p>Tr\u00ade\u200b</p>"))
    }

    @Test fun `le voci di un elenco hanno il loro numero ma non il pallino`() {
        assertEquals(listOf("pane", "latte", "3. Accendi", "4. Aspetta", "a) quattro minuti", "5. Spegni"),
            spoken("<ul><li>pane<li><p>latte</p></ul><ol start=\"3\"><li><p>Accendi</p></li><li>Aspetta<ol type=\"a\"><li>quattro minuti</li></ol></li><li>Spegni</li></ol>"))
        assertEquals(listOf("1. Primo punto", "Punto senza numero"),
            spoken("<div class=\"sky-docx-p\"><span class=\"sky-docx-marker\">1.</span><span>Primo punto</span></div><div><span class=\"sky-pptx-bullet\">•</span><span>Punto senza numero</span></div>"))
    }

    @Test fun `le celle corte di una riga si dicono con una pausa, i testi impaginati da soli`() {
        assertEquals(listOf("Nome; Quantità; Prezzo", "Mele; 3 kg; 4,50"),
            spoken("<table><tr><th>Nome</th><th>Quantità</th><th>Prezzo</th></tr><tr><td><p>Mele</p><td>3 kg<td></td><td>4,50</table>"))
        assertEquals(listOf("Colonna di sinistra", "con due paragrafi", "Destra"), spoken("<table><tr><td><p>Colonna di sinistra</p><p>con due paragrafi</p></td><td>Destra</td></tr></table>"))
        assertEquals(listOf("Fuori", "a; b", "Dopo"), spoken("<table><tr><td><p>Fuori</p><table><tr><td>a</td><td>b</td></tr></table></td></tr></table><p>Dopo</p>"))
    }

    @Test fun `le righe andate a capo a mano tornano un paragrafo`() {
        assertEquals(listOf("Una frase lunga che va a capo dove capita e poi finisce.", "Un'altra."), spoken("<p>Una frase lunga che va a capo<br>dove capita e poi finisce.<br><br>Un'altra.</p>"))
    }

    @Test fun `le note vanno in fondo mute e i loro richiami spariscono`() {
        val word = "<div class=\"sky-docx-header\">Intestazione</div><div>La casa<span style=\"font-size:7pt;vertical-align:super;\">1</span> misura 80 m<span style=\"vertical-align:super;\">2</span>.</div>" +
            "<div class=\"sky-docx-notes\"><div>1 Quella di sopra.</div></div><div>Segue</div><div class=\"sky-docx-footer\">Pagina 1</div>"
        assertEquals(listOf("La casa misura 80 m2.", "Segue"), spoken(word))
        assertEquals(listOf("1 Quella di sopra."), silent(word))
        val book = "<p>Disse<sup><a href=\"#c0-n1\">1</a></sup> così<a class=\"noteref\" href=\"#c0-n2\">2</a>, il 10<sup>2</sup>.</p><aside class=\"note-text\"><p>Nota</p></aside>"
        assertEquals(listOf("Disse così, il 102."), spoken(book))
        assertEquals(listOf("Nota"), silent(book))
    }

    @Test fun `di un'email si leggono oggetto, mittente e testo, non le risposte citate`() {
        val (page, body) = email("<html lang=\"it-IT\"><head><title>no</title></head><body><p class=\"casadoc-note\">Le immagini non si vedono</p><p class=\"note\">Ciao Bruno,</p>va bene domani.<div>Il giorno 3 marzo Bruno ha scritto:</div>" +
            "<blockquote type=\"cite\"><p>Domani va bene?</p></blockquote></body></html>")
        assertEquals(listOf("Oggetto", "Da Anna Prova", "Ciao Bruno,", "va bene domani."), spoken(page, body))
        assertEquals(listOf("Il giorno 3 marzo Bruno ha scritto:", "Domani va bene?"), silent(page, body))
        assertEquals("it-IT", PageSpeech.read(page) { body }.language)
        // Outlook non chiude il testo citato in un elemento
        assertEquals(listOf("Oggetto", "Da Anna Prova", "Risposta"), spoken(page, "<p>Risposta</p><div id=\"divRplyFwdMsg\">Da: Bruno</div><div>Domanda</div>"))
        // inoltrata senza aggiungere niente
        assertEquals(listOf("Oggetto", "Da Anna Prova", "Testo inoltrato"), spoken(page, "<div class=\"gmail_quote\"><p>Testo inoltrato</p></div>"))
    }

    @Test fun `un'email di solo testo`() {
        val mail = file("a.eml", "Subject: Cena\nFrom: Anna Prova <anna@esempio.invalid>\nTo: b@esempio.invalid\nContent-Type: text/plain; charset=utf-8\n\nCi vediamo stasera alle otto davanti\nal cinema.\n\nPorta il vino!\n\n> Quando ci vediamo?\n> Bruno\n")
        read(mail).use { d ->
            assertEquals(1, d.sections)
            assertEquals(listOf("Cena", "Da Anna Prova", "Ci vediamo stasera alle otto davanti al cinema.", "Porta il vino!"), d.read(0).said())
            // riletto dopo la chiusura
            assertEquals(4, d.read(0).said().size)
        }
    }

    @Test fun `un documento Word`() {
        fun p(text: String) = "<w:p><w:r><w:t>$text</w:t></w:r></w:p>"
        val file = DocxBuilder(p("Relazione inventata") + p("Primo capoverso.") + "<w:tbl><w:tblGrid><w:gridCol w:w=\"2000\"/><w:gridCol w:w=\"2000\"/></w:tblGrid><w:tr><w:tc>${p("Voce")}</w:tc><w:tc>${p("Importo")}</w:tc></w:tr></w:tbl>").save()
        read(file).use {
            assertEquals(listOf("Relazione inventata", "Primo capoverso.", "Voce; Importo"), it.read(0).said())
            assertEquals("Capoverso", 1, it.titles.size)
        }
    }

    @Test fun `un libro va a capitoli, coi loro titoli e la sua lingua`() {
        val file = Books.file(Books.kf8(), "azw3")
        read(file).use {
            assertEquals(SpokenUnit.CHAPTER, it.unit)
            assertEquals(listOf("Primo", "Due"), it.titles)
            assertEquals(listOf("Due", "Eccolo"), it.read(1).said())
            assertEquals(1, it.read(1)[0].page)
            assertEquals("it", it.language)
        }
    }

    @Test fun `le slide sono pagine e il loro numero non si legge`() {
        fun shape(text: String, y: Int) = "<p:sp><p:nvSpPr><p:cNvPr id=\"$y\" name=\"x\"/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"0\" y=\"$y\"/><a:ext cx=\"5000000\" cy=\"900000\"/></a:xfrm></p:spPr><p:txBody><a:bodyPr/><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody></p:sp>"
        val file = PptxSample(shape("Prima", 0), shape("Seconda", 0) + shape("Un punto", 1000000) + shape("2", 5000000)).write(folder.newFile("a.pptx"))
        read(file).use {
            assertEquals(2, it.sections)
            assertEquals(listOf("Seconda", "Un punto"), it.read(1).said())
            assertEquals("2", it.read(1).last().text)
        }
    }

    @Test fun `testi e Markdown, senza il codice`() {
        read(file("a.txt", "Titolo\n\nUna riga di testo che va a capo\nin mezzo alla frase.\n\nFine")).use { assertEquals(listOf("Titolo", "Una riga di testo che va a capo in mezzo alla frase.", "Fine"), it.read(0).said()) }
        read(file("a.md", "# Ricetta\n\nPrendi *due* uova.\n\n```\nval x = 1\n```\n\n- sale\n- pepe\n")).use { assertEquals(listOf("Ricetta", "Prendi due uova.", "sale", "pepe"), it.read(0).said()) }
        // i blocchi in cui la pagina divide le righe non spezzano i paragrafi
        read(file("b.txt", (1..450).joinToString("\n") { "questa riga numero $it continua sempre" })).use { d -> assertTrue(d.read(0).all { it.text.length > 1000 || it === d.read(0).last() || !it.text.endsWith(".") }) }
    }

    @Test fun `un testo lungo si legge a parti`() {
        read(file("a.txt", "Una riga qualunque del testo.\n".repeat(20_000))).use {
            assertTrue(it.sections >= 3)
            assertEquals(SpokenUnit.PART, it.unit)
            assertEquals("Parte 2", it.name(1))
            assertFalse(Reading(it.read(1)).isEmpty)
        }
    }

    @Test fun `si leggono i testi, non codice, dati e fogli`() {
        for (name in listOf("a.docx", "a.odt", "a.rtf", "a.doc", "a.epub", "a.fb2", "a.mobi", "a.eml", "a.msg", "a.txt", "a.md", "a.pptx", "a.odp", "a.ppt", "a.html", "a.mht")) assertTrue(name, SpokenFile.supports(name, ""))
        for (name in listOf("a.kt", "a.json", "a.log", "a.xlsx", "a.csv", "a.stl", "a.srt", "a.ini", "a.db", "a")) assertFalse(name, SpokenFile.supports(name, ""))
        assertTrue(SpokenFile.supports("senza nome", "text/plain"))
        assertThrows(UnreadableException::class.java) { read(file("finto.docx", "\u0000\u0001 non è un documento")) }
    }

    @Test fun `una pagina rovinata si legge senza fermarsi`() {
        assertEquals(listOf("Uno", "Due"), spoken("</p></td><li><p>Uno<table><td><p>Due"))
        assertEquals("fondo", spoken("<div>".repeat(50_000) + "fondo" + "</b>".repeat(50_000)).single())
        assertNull(PageSpeech.read("").language)
    }

    @Test fun `di una pagina web si legge la pagina, non il suo codice`() {
        val html = file("a.html", "<!DOCTYPE html><html lang=\"it\"><head><title>no</title><style>p{}</style></head><body><h1>Orari</h1><p>Aperto dalle <b>nove</b>.</p><script>var a = 1</script></body></html>")
        read(html).use {
            assertEquals(1, it.sections)
            assertEquals(listOf("Orari", "Aperto dalle nove."), it.read(0).said())
            assertEquals("it", it.language)
        }
    }
}
