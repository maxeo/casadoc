package net.maxeo.casadoc.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Quale pagina si sta guardando in un PDF che scorre: in uno schermo alto 1000, con 10 di spazio fra le pagine. */
class PdfScrollTest {
    private fun rows(first: Int, vararg heights: Int): List<IntRange> {
        var y = first
        return heights.map { h -> (y..y + h).also { y += h + 10 } }
    }

    private fun watched(rows: List<IntRange>, top: Boolean = false, bottom: Boolean = false) = PdfScrollState.watched(rows, 1000, top, bottom)

    @Test fun inCimaLaPrimaEInFondoLUltima() {
        val wide = rows(0, 300, 300, 300, 300)
        assertEquals(0, watched(wide, top = true))
        assertEquals(3, watched(rows(-230, 300, 300, 300, 300), bottom = true))
        // anche quando della prima o dell'ultima c'è solo una striscia
        assertEquals(0, watched(rows(0, 50, 1400), top = true))
        assertEquals(1, watched(rows(-460, 1400, 50), bottom = true))
    }

    @Test fun unDocumentoCheStaTuttoSulloSchermo() {
        assertEquals(0, watched(rows(200, 600), top = true, bottom = true))
        assertEquals(0, watched(rows(195, 300, 300), top = true, bottom = true))
    }

    @Test fun inMezzoQuellaCheSiVedeDiPiu() {
        assertEquals(0, watched(rows(-300, 900, 900)))
        assertEquals(1, watched(rows(-600, 900, 900)))
        // una larga intera e un pezzo più grande di una alta
        assertEquals(1, watched(rows(-10, 300, 1400)))
        // ingrandita, riempie lo schermo da sola
        assertEquals(1, watched(rows(-2990, 3000, 3000)))
    }

    /** Su uno schermo basso, mentre sale la tastiera, fra la barra e il riquadro del modulo non resta posto. */
    @Test fun senzaPostoLaPrima() {
        assertEquals(0, PdfScrollState.watched(rows(-100, 900, 900), -12, top = false, bottom = false))
        assertEquals(0, PdfScrollState.watched(rows(40, 900), -12, top = false, bottom = false))
    }

    @Test fun fraPagineIntereQuellaPiuInAlto() {
        assertEquals(0, watched(rows(0, 300, 300, 300, 300)))
        // spostata appena
        assertEquals(0, watched(rows(-3, 300, 300, 300, 300)))
        assertEquals(1, watched(rows(-100, 300, 300, 300, 300)))
        // sopra, dietro la barra, non si vede
        assertEquals(1, watched(rows(-310, 300, 300, 300, 300)))
    }
}
