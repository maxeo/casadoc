package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.pdf.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanTitleTest {
    private fun line(text: String, y: Float, height: Float, confidence: Float = 0.9f): OcrLine {
        var x = 100f
        return OcrLine(text.split(' ').map { w ->
            val width = w.length * height * 0.5f
            OcrWord(w, listOf(Spot(x, y), Spot(x + width, y), Spot(x + width, y + height), Spot(x, y + height))).also { x += width + height * 0.3f }
        }, confidence)
    }

    private val body = List(8) { line("testo normale di una lettera qualunque", 600f + it * 60, 30f) }

    @Test fun clearTitleIsFound() {
        assertEquals("Verbale di assemblea", ScanTitle.of(body + line("Verbale di assemblea:", 200f, 60f), 2000))
    }

    @Test fun anyDoubtMeansNoTitle() {
        assertNull("niente di più grande", ScanTitle.of(body, 2000))
        assertNull("letto male", ScanTitle.of(body + line("Verbale di assemblea", 200f, 60f, 0.6f), 2000))
        assertNull("due righe grandi", ScanTitle.of(body + line("Verbale di assemblea", 200f, 60f) + line("Condominio dei Tigli", 280f, 58f), 2000))
        assertNull("in fondo", ScanTitle.of(body + line("Verbale di assemblea", 1500f, 60f), 2000))
        assertNull("un numero", ScanTitle.of(body + line("0123 456 789", 200f, 60f), 2000))
        assertNull("poche righe", ScanTitle.of(listOf(line("Verbale di assemblea", 200f, 60f), body[0]), 2000))
    }
}
