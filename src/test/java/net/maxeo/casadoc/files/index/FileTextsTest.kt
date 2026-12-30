package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.view.book.Books
import net.maxeo.casadoc.view.cfb.CompoundBuilder
import net.maxeo.casadoc.view.legacy.PptSample
import net.maxeo.casadoc.view.mail.MailSamples
import net.maxeo.casadoc.view.odf.OdpSample
import net.maxeo.casadoc.view.powerpoint.PptxSample
import net.maxeo.casadoc.view.sheet.ExcelSamples
import net.maxeo.casadoc.view.word.DocxBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class FileTextsTest {
    @get:Rule val temp = TemporaryFolder()

    private val recognizer = object : Recognizer {
        override fun photo(file: File) = "Scontrino  della\nfarmacia"
        override fun pages(file: File, pages: List<Int>, check: () -> Unit) = pages.associateWith { "pagina riconosciuta $it" }
    }

    private fun file(name: String, bytes: ByteArray) = File(temp.root, name).apply { writeBytes(bytes) }
    private fun file(name: String, text: String) = file(name, text.toByteArray())
    private fun named(name: String, from: File) = from.copyTo(File(temp.root, name), true)
    private fun found(file: File, with: Recognizer? = null, check: () -> Unit = {}): FoundText? {
        assertTrue(file.name, FileTexts.supports(file.name, file.length()))
        return FileTexts.read(file, temp.root, with, check = check)
    }

    private fun has(file: File, vararg words: String) {
        val text = found(file)!!.text
        for (w in words) assertTrue("«$w» manca in ${file.name}: ${text.take(400)}", w in text)
    }

    /** Un PDF troppo lungo per pdfbox: le pagine arrivano una per volta, e di un documento intero non si tengono tutte. */
    @Test fun longPdfPageByPage() {
        val pdf = file("a.pdf", "%PDF-1.7 finto")
        fun long(vararg pages: String) = LongPdfs { _, check, page -> pages.all { check(); page(it) }; true }
        fun read(with: Recognizer?, pages: LongPdfs, check: () -> Unit = {}) = FileTexts.read(pdf, temp.root, with, pages, check)!!
        read(null, long("Prima\npagina", "", "Terza")).run { assertTrue(text, text == "Prima pagina Terza" && scanned && !recognized) }
        read(recognizer, long("Prima", "", "Terza")).run { assertTrue(text, text == "Prima Terza pagina riconosciuta 1" && !scanned && recognized) }
        // prima di Android 15 non arriva niente: il file resta nell'indice senza testo, e non si riprova
        read(null, long()).run { assertTrue(text.isEmpty() && !scanned && !recognized) }
        var asked = 0
        val page = "parola ".repeat(10_000)
        assertEquals(FileTexts.LIMIT, read(null, long(*Array(1000) { page })) { asked++ }.text.length)
        assertEquals(FileTexts.LIMIT / page.length + 1, asked)
        // se non è lungo lo apre pdfbox, che questo non lo sa leggere
        try {
            read(null, LongPdfs { _, _, _ -> false })
            fail()
        } catch (e: Exception) {
        }
    }

    @Test fun textsAndData() {
        has(file("a.txt", "Riga uno\r\n\tRiga   due\n"), "Riga uno Riga due")
        has(file("LEGGIMI", "senza estensione"), "senza estensione")
        has(file("a.kt", "val zampogna = 1 // commento"), "val zampogna = 1")
        has(file("a.ts", "export const zampogna = 1"), "zampogna")
        has(file("a.md", "# Titolo\n\n- *voce*"), "Titolo", "voce")
        has(file("a.csv", "Nome;Città\nAnna;Forlì\n"), "Nome;Città Anna;Forlì")
        has(file("a.json", "{\"nome\": \"zampogna\"}"), "nome", "zampogna")
        has(file("a.xml", "<?xml version=\"1.0\"?><a><b>zampogna</b></a>"), "zampogna")
        has(file("a.ipynb", "{\"cells\": [\"zampogna\"]}"), "zampogna")
        has(file("a.log", "2026-12-25 avvio"), "avvio")
        has(file("latino.txt", "perché città".toByteArray(Charsets.ISO_8859_1)), "perché città")
        has(file("largo.txt", byteArrayOf(-1, -2) + "perché".toByteArray(Charsets.UTF_16LE)), "perché")
    }

    @Test fun webPagesWithoutTheirCode() {
        val text = found(file("a.html", "<html><head><title>t</title><style>p { color: red }</style><script>var segreto = 1</script></head><body><h1>Perch&eacute;</h1><p>Una <b>zampo</b>gna</p></body></html>"))!!.text
        assertTrue(text, "Perché" in text && "Una zampogna" in text)
        assertFalse(text, "segreto" in text || "color" in text)
    }

    @Test fun officeAndOpenDocument() {
        has(named("a.docx", DocxBuilder(DocxBuilder.paragraph("Relazione inventata") + DocxBuilder.paragraph("Perché no")).save()), "Relazione inventata", "Perché no")
        fun resource(name: String) = javaClass.getResourceAsStream("/text/$name")!!.readBytes()
        has(file("a.doc", resource("sample.doc")), "Intestazione di prova", "Il giardino di prova", "perché città")
        has(file("a.odt", resource("sample.odt")), "Il giardino di prova")
        has(file("a.rtf", "{\\rtf1\\ansi Testo {\\b in grassetto}\\par Seconda riga}"), "Testo in grassetto", "Seconda riga")
        for (x in listOf("excel8.xls", "excel5.xls", "excel.ods")) has(named(x, ExcelSamples.file(x)), "Tanti")
        has(PptxSample(PptxSample.shape(PptxSample.place(0, 0, 300, 200), PptxSample.paragraph("Gita al lago"))).write(File(temp.root, "a.pptx")), "Gita al lago")
        has(OdpSample(OdpSample.box(OdpSample.place(0, 0, 300, 90), "<text:p>Gita al lago</text:p>")).write(File(temp.root, "a.odp")), "Gita al lago")
        has(file("a.ppt", PptSample(PptSample.slide(PptSample.shape(1, PptSample.anchor(0, 0, 900, 900), PptSample.text(1, "Gita al lago")))).bytes()), "Gita al lago")
    }

    @Test fun sheetsAsTheyAreShown() {
        // il nome del foglio con uno spazio Excel in ods lo scrive col trattino basso
        fun text(name: String) = found(named("a.${name.substringAfter('.')}", ExcelSamples.file(name)))!!.text.replace('_', ' ')
        assertEquals(text("excel8.xls"), text("excel.ods"))
    }

    @Test fun booksAndMail() {
        has(named("a.azw3", Books.file(Books.kf8(), "azw3")), "Eccolo")
        has(file("a.mobi", Books.mobi6("<html><body><p>Il capitolo della zampogna</p></body></html>".toByteArray())), "capitolo della zampogna")
        has(file("a.epub", Books.zip("META-INF/container.xml" to "<container><rootfiles><rootfile full-path='b.opf'/></rootfiles></container>",
            "b.opf" to "<package><metadata/><manifest><item id='a' href='a.xhtml' media-type='application/xhtml+xml'/></manifest><spine><itemref idref='a'/></spine></package>",
            "a.xhtml" to "<html><body><p>Il capitolo della zampogna</p></body></html>")), "capitolo della zampogna")
        has(file("a.fb2", "<FictionBook><body><section><title><p>Uno</p></title><p>La zampogna</p></section></body></FictionBook>"), "La zampogna")
        // chi l'ha mandata, a chi e il testo citato si devono trovare
        has(file("a.eml", "Subject: Cena\nFrom: Anna Prova <anna@esempio.invalid>\nTo: bruno@esempio.invalid\nContent-Type: text/plain; charset=utf-8\n\nPorta il vino!\n\n> Quando ci vediamo?\n"),
            "Cena", "anna@esempio.invalid", "bruno@esempio.invalid", "Porta il vino", "Quando ci vediamo")
        has(file("a.msg", MailSamples.msg()), "@")
    }

    @Test fun photosOnlyWithTheRecognizer() {
        val photo = file("a.jpg", Samples.JPEG)
        assertNull(found(photo))
        assertEquals("Scontrino della farmacia", found(photo, recognizer)!!.run { if (recognized) text else "" })
    }

    @Test fun whatIsNotRead() {
        for (name in listOf("a.zip", "a.7z", "a.apk", "a.mp3", "a.mp4", "a.casadoc", "a.key", "a.pem", "a.stl", "a.sconosciuto", "a.ttf", "a.cbz", "a.gif")) assertFalse(name, FileTexts.supports(name, 1000))
        assertFalse(FileTexts.supports("vuoto.txt", 0))
        assertFalse(FileTexts.supports("enorme.docx", 1L shl 30))
        // un archivio o un filmato chiamati come un testo
        assertNull(found(file("finto.txt", Samples.MP4)))
    }

    /** Con un file rovinato o chiuso si ha un'eccezione da prendere, mai del testo che non c'è e mai un errore che ferma l'app. */
    @Test(timeout = 120_000) fun brokenAndProtected() {
        fun refused(file: File) = try {
            found(file)?.let { fail("${file.name}: ${it.text.take(100)}") }
        } catch (e: Exception) {
        }
        refused(file("finto.docx", "Rar!\u001a\u0007\u0000".toByteArray() + ByteArray(600)))
        refused(file("a.docx", "PK\u0003\u0004 rovinato"))
        refused(file("chiuso.docx", CompoundBuilder.build("EncryptedPackage" to ByteArray(10))))
        refused(file("rotto.pdf", "%PDF-1.7\nniente"))
        refused(file("a.epub", ByteArray(3000) { 7 }))
        val whole = DocxBuilder(DocxBuilder.paragraph("Prova")).save().readBytes()
        for (cut in 1..20) try {
            found(file("t.docx", whole.copyOf(whole.size * cut / 21)))
        } catch (e: Exception) {
        }
    }

    @Test(timeout = 120_000) fun hugeFilesStopEarly() {
        val big = File(temp.root, "grande.txt")
        big.bufferedWriter().use { w -> repeat(1_500_000) { w.write("riga numero $it del registro\n") } }
        val text = found(big)!!.text
        assertTrue("${text.length}", text.length in FileTexts.LIMIT - 300..FileTexts.LIMIT && text.startsWith("riga numero 0 del"))
        var checks = 0
        val table = File(temp.root, "grande.csv").apply { bufferedWriter().use { w -> repeat(300_000) { w.write("$it;valore\n") } } }
        try {
            found(table) { if (++checks == 2) throw CancellationException() }
            fail()
        } catch (e: CancellationException) {
            assertEquals(2, checks)
        }
    }

    @Test fun keepsOnlyWhatCanBeSearched() {
        assertEquals("uno due tre", IndexText.clean("  uno\n\n\tdue\u0000\u0001 tre  "))
        assertEquals("perché documento", IndexText.clean("per\u00adché docu\u200bmento"))
        assertEquals("prima \"\" dopo", IndexText.clean("prima \"" + "QUJD".repeat(5000) + "\" dopo").replace(Regex("\"[A-Z]*\""), "\"\""))
        assertTrue(IndexText.clean("QUJD".repeat(5000)).length <= 200)
        val short = IndexText(10)
        assertFalse(short.add("dodici lettere"))
        assertEquals("dodici let", short.toString())
    }
}
