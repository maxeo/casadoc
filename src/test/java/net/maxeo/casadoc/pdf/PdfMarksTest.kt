package net.maxeo.casadoc.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfMarksTest {
    // una pagina 200 × 100 che parte da (10, 20): l'angolo in alto a sinistra e quello in basso a destra di come si vede
    private fun corners(rotation: Int) = PageFrame(10f, 20f, 200f, 100f, rotation).let { listOf(it.map(0f, 0f), it.map(1f, 1f), it.map(1f, 0f)) }

    @Test fun rotatedPages() {
        assertEquals(listOf(Spot(10f, 120f), Spot(210f, 20f), Spot(210f, 120f)), corners(0))
        assertEquals(listOf(Spot(10f, 20f), Spot(210f, 120f), Spot(10f, 120f)), corners(90))
        assertEquals(listOf(Spot(210f, 20f), Spot(10f, 120f), Spot(10f, 20f)), corners(180))
        assertEquals(listOf(Spot(210f, 120f), Spot(10f, 20f), Spot(210f, 20f)), corners(270))
        assertEquals(corners(270), corners(-90))
        assertEquals(100f, PageFrame(0f, 0f, 200f, 100f, 90).shownWidth)
        for (r in listOf(0, 90, 180, 270)) {
            val f = PageFrame(10f, 20f, 200f, 100f, r)
            val back = f.map(0.25f, 0.75f).let { f.unmap(it.x, it.y) }
            assertEquals(0.25f, back.x, 0.0001f)
            assertEquals(0.75f, back.y, 0.0001f)
        }
    }

    @Test fun signatureIsCropped() {
        assertNull(Signature.of(emptyList(), 2f))
        val s = Signature.of(listOf(listOf(Spot(12f, 22f), Spot(108f, 48f))), 2f)!!
        assertEquals(100f / 30f, s.aspect, 0.001f)
        assertEquals(0.02f, s.pen, 0.0001f)
        assertEquals(Spot(0.02f, 2f / 30f), s.strokes[0][0])
    }

    @Test fun searchIgnoresCaseAccentsAndLineBreaks() {
        val text = "Città di\nProva, citta"
        // ogni carattere largo un centesimo; «Prova» sta sulla seconda riga
        val boxes = FloatArray(text.length * 4)
        text.forEachIndexed { i, c ->
            if (c.isWhitespace()) return@forEachIndexed
            val row = if (i > 8) 1 else 0
            val x = (if (row == 1) i - 9 else i) / 100f
            listOf(x, row * 0.1f, x + 0.01f, row * 0.1f + 0.05f).forEachIndexed { k, v -> boxes[i * 4 + k] = v }
        }
        val page = PageText(text, boxes)
        assertEquals(2, page.find("CITTA").size)
        assertEquals(2, page.find("  di  prova ").single().size)
        assertEquals(0.05f, page.find("città")[0].single().right, 0.0001f)
        assertEquals(emptyList<List<Area>>(), page.find("  "))
        assertEquals(emptyList<List<Area>>(), page.find("assente"))
    }
}
