package net.maxeo.casadoc.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import net.maxeo.casadoc.audio.SpokenText
import net.maxeo.casadoc.audio.SpokenWindows
import net.maxeo.casadoc.cases.HardPdf
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** La lettura a gruppi con pdfbox, che senza le risorse di Android non estrae testo: per questo non sta fra le prove del computer. */
@RunWith(AndroidJUnit4::class)
class PdfWindowsDeviceTest {
    @get:Rule val temp = TemporaryFolder()

    @Before fun resources() = PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun pdf(pages: Int) = temp.newFile().also { HardPdf.pages(it, pages, long = true) }

    /** Lo stesso contenuto, ma senza file: come dalla Cassaforte. */
    private fun hidden(file: File) = object : Content {
        override val name = "nascosto.pdf"
        override val size = file.length()
        override fun stream() = file.inputStream()
        override fun channel() = file.inputStream().channel
    }

    private fun assertWindow(text: PdfText, window: IntRange, count: Int) {
        assertEquals(window, text.window)
        assertEquals(count, text.pages.size)
        for ((i, p) in text.pages.withIndex()) {
            assertEquals("pagina $i", i in window, p.read)
            if (p.read) assertTrue("pagina $i: ${p.text.take(30)}", p.text.startsWith("Pagina ${i + 1} di $count")) else assertSame(PageText.UNREAD, p)
        }
        assertFalse(text.isBlank)
    }

    @Test fun siLeggonoSoloLePagineVolute() {
        val file = pdf(120)
        val before = temp.root.list()!!.toSet()
        for (content in listOf(file.content(), hidden(file))) assertWindow(PdfText.read(content, temp.root, 40..59), 40..59, 120)
        assertEquals("niente resta sul disco", before, temp.root.list()!!.toSet())
    }

    @Test fun sottoIlLimiteSiLeggeTuttoSopraAGruppi() {
        val file = pdf(400).content()
        val whole = PdfText.read(file, temp.root)
        val length = whole.pages.sumOf { it.text.length }
        val (all, none) = PdfText.read(file, temp.root, 350, length + 1)
        assertNull(none)
        assertNull(all.window)
        assertEquals(whole.pages.map { it.text }, all.pages.map { it.text })
        // appena sopra ci si accorge leggendo, molto sopra dalle prime pagine
        for (limit in listOf(length * 99 / 100, length * 4 / 5)) {
            val (part, size) = PdfText.read(file, temp.root, 350, limit)
            assertEquals(300, size)
            assertWindow(part, 300..399, 400)
        }
        var read = 0
        val each = length / 400
        val (small, size) = PdfText.read(file, temp.root, 10, each * 130) { read++ }
        assertEquals(100, size)
        assertWindow(small, 0..99, 400)
        // pdfbox chiede di ogni pagina, anche fuori dal gruppo: le prime finché il limite lo permette, poi tutte e 400 per il gruppo più corto
        assertTrue("$read pagine", read <= 600)
        assertThrows(IllegalStateException::class.java) { PdfText.read(file, temp.root, 0, 10_000_000) { error("basta") } }
    }

    private fun search(content: Content, query: String, from: Int, count: Int, size: Int, most: Int = Int.MAX_VALUE): Pair<List<Int>, Int> {
        val found = ArrayList<Int>()
        var seen = 0
        for (part in PdfSearch.parts(from, count, size)) {
            if (found.size >= most) break
            PdfText.search(content, temp.root, query, part) { page, text, areas ->
                seen++
                assertTrue(text.text.startsWith("Pagina ${page + 1} di"))
                if (areas.isNotEmpty()) found += page
                found.size < most
            }
        }
        return found to seen
    }

    @Test fun laRicercaParteDallaPaginaCheSiGuarda() {
        val file = pdf(300)
        for (content in listOf(file.content(), hidden(file))) {
            assertEquals(listOf(299) to 300, search(content, "ZAFFERANO", 150, 300, 70))
        }
        assertEquals((200 until 300).toList() + (0 until 200), search(file.content(), "parole inventate", 200, 300, 70).first)
        // ci si ferma quando si vuole
        assertEquals(listOf(200, 201, 202) to 3, search(file.content(), "parole inventate", 200, 300, 70, most = 3))
    }

    @Test fun laVoceAGruppiLeggeGliStessiParagrafi() {
        val file = pdf(250)
        val document = SpokenWindows(250, 100, file) { range -> PdfText.read(file.content(), temp.root, range).pages.subList(range.first, range.last + 1).map { it.text } }
        val whole = SpokenText.of(PdfText.read(file.content(), temp.root).pages.map { it.text })
        assertEquals(whole.filter { it.page in 100..199 }.map { it.page to it.text }, document.read(1).map { it.page to it.text })
    }
}
