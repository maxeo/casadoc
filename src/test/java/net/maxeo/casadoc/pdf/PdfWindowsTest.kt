package net.maxeo.casadoc.pdf

import net.maxeo.casadoc.audio.Mark
import net.maxeo.casadoc.audio.Reading
import net.maxeo.casadoc.audio.SpokenWindows
import net.maxeo.casadoc.ocr.OcrPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Di un PDF molto lungo si legge un gruppo di pagine per volta: «non letta» non è «senza testo». */
class PdfWindowsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun page(text: String) = PageText(text, FloatArray(text.length * 4))

    @Test fun `le pagine non lette non sono scansioni`() {
        val own = PdfText(PdfText.spread(listOf(page("propria"), page("  "), page("")), 2..4, 8), null, null, null, null, 2..4)
        assertEquals(listOf(3, 4), OcrPlan.missing(own.pages))
        val found = mapOf(0 to page("non letta"), 3 to page("riconosciuta"), 7 to page("non letta"))
        for (whole in listOf(false, true)) {
            val merged = OcrPlan.merge(own, found, whole)
            assertEquals(listOf("", "", "propria", "riconosciuta", "", "", "", ""), merged.pages.map { it.text })
            assertEquals(2..4, merged.window)
            assertEquals(listOf(2, 3, 4), merged.pages.indices.filter { merged.pages[it].read })
        }
    }

    @Test fun `pdfbox si usa solo dove resta un terzo della memoria`() {
        for ((memory, most) in listOf(96 to 2000, 128 to 2000, 192 to 6640, 256 to 14_090, 512 to 43_900)) {
            assertTrue("$most pagine con $memory MB", PdfWindows.fits(most, memory.toLong() shl 20))
            assertFalse("oltre $most pagine con $memory MB", PdfWindows.fits(most + 100, memory.toLong() shl 20))
        }
    }

    @Test fun `la ricerca parte dalla pagina che si guarda e torna in cima`() {
        assertEquals(listOf(200..269, 270..299, 0..69, 70..139, 140..199), PdfSearch.parts(200, 300, 70))
    }

    @Test fun `la voce ha i numeri di pagina veri e passa da un gruppo all'altro`() {
        val file = temp.newFile()
        val document = SpokenWindows(250, 100, file) { range -> range.map { "Pagina ${it + 1} di 250. Qualche parola inventata per la voce." } }
        assertEquals(3, document.sections)
        assertEquals(250, document.titles.size)
        assertEquals(listOf(0, 0, 1, 2, 2), listOf(0, 99, 100, 200, 249).map(document::sectionOf))
        assertEquals(200, document.firstPage(2))
        val pages = (0 until 3).flatMap { s -> document.read(s).map { it.page }.distinct() }
        assertEquals((0 until 250).toList(), pages)
        val reading = Reading(document.read(1))
        assertEquals(100, reading.page)
        assertTrue(reading.isLast(-1))
        assertFalse(reading.isLast(1))
        reading.toPage(199)
        assertTrue(reading.isLast(1))
        // il segnalibro sa il gruppo: riaprendo si torna alla stessa pagina
        val mark = Mark(reading.place, 1)
        assertEquals(199, Reading(document.read(mark.section), mark.place).page)
    }
}
