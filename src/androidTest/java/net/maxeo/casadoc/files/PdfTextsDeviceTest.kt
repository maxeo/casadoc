package net.maxeo.casadoc.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import net.maxeo.casadoc.files.index.FileTexts
import net.maxeo.casadoc.files.index.Recognizer
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun found(file: File, with: Recognizer? = null) = FileTexts.read(file, folder, with)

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
        val text = FileTexts.read(pdf("lungo.pdf", *Array(300) { "parola ".repeat(12) }), folder, null) { asked++ }!!.text
        assertEquals(300, asked)
        assertEquals(300 * 12, text.split(' ').size)
    }
}
