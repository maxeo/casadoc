package net.maxeo.casadoc.files

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import net.maxeo.casadoc.cases.HardPdf
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.index.AndroidLongPdfs
import net.maxeo.casadoc.files.index.FileTexts
import net.maxeo.casadoc.files.index.Recognizer
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.PdfWindows
import net.maxeo.casadoc.view.card.SignedFiles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Il testo dei PDF per l'indice: i caratteri di pdfbox stanno negli assets, sul PC non si leggono. */
@RunWith(AndroidJUnit4::class)
class PdfTextsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "pdf-texts-test")

    @Before fun prepare() {
        folder.mkdirs()
        PDFBoxResourceLoader.init(context)
    }

    @After fun clean() {
        folder.deleteRecursively()
    }

    private val recognizer = object : Recognizer {
        override fun photo(file: File): String? = null
        override fun pages(file: File, pages: List<Int>, check: () -> Unit) = pages.associateWith { "pagina riconosciuta $it" }
    }

    private val long = AndroidLongPdfs(context)

    private fun found(file: File, with: Recognizer? = null) = FileTexts.read(file, folder, with, long)

    private fun pdf(name: String, vararg pages: String, password: String? = null) = File(folder, name).also { target ->
        PDDocument().use { pdf ->
            for (text in pages) PDPage().also(pdf::addPage).let { page ->
                PDPageContentStream(pdf, page).use {
                    if (text.isEmpty()) it.addRect(10f, 10f, 50f, 50f) else {
                        it.beginText()
                        it.setFont(PDType1Font.HELVETICA, 12f)
                        it.newLineAtOffset(50f, 700f)
                        it.showText(text)
                        it.endText()
                    }
                }
            }
            if (password != null) pdf.protect(StandardProtectionPolicy(password, password, AccessPermission()))
            pdf.save(target)
        }
    }

    @Test fun pdfWithAndWithoutText() {
        assertEquals("Prima pagina Seconda pagina", found(pdf("a.pdf", "Prima pagina", "Seconda pagina"))!!.text)
        val mixed = pdf("b.pdf", "Prima", "", "Terza")
        assertTrue(found(mixed)!!.run { scanned && !recognized && "Prima" in text && "Terza" in text })
        val seen = found(mixed, recognizer)!!
        assertTrue(seen.text, seen.recognized && !seen.scanned && seen.text == "Prima pagina riconosciuta 1 Terza")
    }

    /** Oltre il limite legge Android, a gruppi e fermandosi al tetto; prima della versione 15 il file resta senza testo, ma senza errori. */
    @Test fun tooLongForPdfbox() {
        val file = File(folder, "lunghissimo.pdf").also { HardPdf.pages(it, 700, long = true) }
        var asked = 0
        val text = FileTexts.read(file, folder, null, AndroidLongPdfs(context) { false }) { asked++ }!!
        assertFalse(text.scanned)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return assertEquals("", text.text)
        // una pagina ha circa 3.500 caratteri: il milione si passa nel primo gruppo, e gli altri non si aprono
        assertEquals(PdfText.GROUP, asked)
        assertTrue(text.text.length in FileTexts.LIMIT - 1..FileTexts.LIMIT)
        assertTrue(text.text.startsWith("Pagina 1 di 700 Riga 1 della pagina 1,"))
        // con pagine corte si passa da un gruppo all'altro, e il testo è quello di pdfbox
        val short = pdf("corto.pdf", *Array(650) { "Foglio numero $it" })
        assertEquals(found(short)!!.text, FileTexts.read(short, folder, null, AndroidLongPdfs(context) { false })!!.text)
    }

    /** Un PDF che non ci sta davvero nella memoria di questo telefono, con le regole di sempre. */
    @Test fun reallyTooLong() {
        val count = generateSequence(2_001) { it + 500 }.first { !PdfWindows.fits(it) }
        val file = File(folder, "enorme.pdf").also { HardPdf.pages(it, count, long = true) }
        val text = found(file)!!.text
        assertEquals(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM, "Pagina 200 di $count" in text)
    }

    /** Una fattura firmata col «.p7m» tolto dal nome: il PDF sta dentro la busta, intero o a pezzi. */
    @Test fun signedAndRenamed() {
        val whole = pdf("dentro.pdf", "Prima pagina", "Seconda pagina").readBytes()
        val ada = SignedFiles.Person("Ada", "Bianchi", "BNCDAA80A41H294X", 1001)
        for ((name, bytes) in mapOf("intera.pdf" to SignedFiles.envelope(whole, ada), "pezzi.pdf" to SignedFiles.chunked(whole, ada))) {
            val file = File(folder, name).apply { writeBytes(bytes) }
            val before = folder.list()!!.toSet()
            assertEquals(name, "Prima pagina Seconda pagina", found(file)!!.text)
            for (content in listOf(file.content(), BytesContent(name, bytes))) assertEquals(name, 1, PdfText.read(content, folder).pages[1].find("seconda").size)
            assertEquals("niente resta sul disco", before, folder.list()!!.toSet())
            assertNull(PdfForm.read(file, folder))
            for (content in listOf(file.content(), BytesContent(name, bytes))) PdfPages(content, context).use { assertEquals(name, 2, it.count) }
        }
    }

    @Test fun protectedAndBroken() {
        val locked = pdf("chiuso.pdf", "Testo segreto", password = "x")
        try {
            found(locked)
            fail()
        } catch (e: Exception) {
        }
        val whole = pdf("intero.pdf", "Prima pagina", "Seconda").readBytes()
        for (cut in 1..20) try {
            found(File(folder, "t.pdf").apply { writeBytes(whole.copyOf(whole.size * cut / 21)) })
        } catch (e: Exception) {
        }
    }

    /** Fra una pagina e l'altra si può fermare. */
    @Test fun asksAtEveryPage() {
        var asked = 0
        val text = FileTexts.read(pdf("lungo.pdf", *Array(300) { "parola ".repeat(12) }), folder, null, long) { asked++ }!!.text
        assertEquals(300, asked)
        assertEquals(300 * 12, text.split(' ').size)
    }
}
