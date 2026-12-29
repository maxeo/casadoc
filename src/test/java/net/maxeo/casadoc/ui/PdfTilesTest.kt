package net.maxeo.casadoc.ui

import net.maxeo.casadoc.ui.PdfTiles.Tile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quanto fitte si disegnano le pagine di un PDF e quali riquadri servono ingrandendo, su uno schermo di 1080 × 2400. */
class PdfTilesTest {
    private fun spot(scale: Float, left: Float = (1080 - 1080 * scale) / 2, top: Float = 0f, ratio: Float = 1.414f) =
        PageSpot(left, top, 1080 * scale, 1080 * scale * ratio, 1080, 2400)

    @Test fun ilLatoVaDietroAlloSchermo() {
        assertEquals(1528, PdfTiles.sharp(1.414f, 1080))
        // una pagina più larga che alta ha il lato lungo in orizzontale
        assertEquals(1081, PdfTiles.sharp(0.707f, 1080))
        // dove deve starci tutta conta l'altezza del posto
        assertEquals(1024, PdfTiles.sharp(1.414f, 2400, 1000))
        assertEquals(PdfTiles.WHOLE, PdfTiles.sharp(1.414f, 2400))
    }

    @Test fun senzaIngrandireBastaLImmagine() {
        assertTrue(PdfTiles.needed(spot(1f), 1536).isEmpty())
        // anche una vicina, meno fitta, finché copre lo schermo
        assertTrue(PdfTiles.needed(spot(1f), 1600).isEmpty())
        // non ancora disegnata
        assertTrue(PdfTiles.needed(spot(3f), 0).isEmpty())
    }

    @Test fun ingrandendoSoloQuelloCheSiVede() {
        // larga 2700 e alta 3818: si vede la striscia in mezzo, da 810 a 1890, per 2400 di altezza
        val tiles = PdfTiles.needed(spot(2.5f), 1536)
        assertEquals(setOf(3840), tiles.map { it.side }.toSet())
        assertEquals(setOf(1, 2), tiles.map { it.column }.toSet())
        assertEquals(setOf(0, 1, 2, 3), tiles.map { it.row }.toSet())
        // prima quelli in mezzo
        assertTrue(tiles.first().row in 1..2)
    }

    @Test fun unaPaginaTagliataInCima() {
        val tiles = PdfTiles.needed(spot(2.5f, top = -3000f), 1536)
        assertEquals(3, tiles.minOf { it.row })
        assertEquals(4, tiles.maxOf { it.row })
        assertTrue(PdfTiles.needed(spot(2.5f, top = -4000f), 1536).isEmpty())
    }

    @Test fun nonSiEsceDallaPagina() {
        val area = PdfTiles.area(Tile(3840, 3, 4), 1.414f)
        assertEquals(1f, area.right, 1e-4f)
        assertEquals(1f, area.bottom, 1e-4f)
        val first = PdfTiles.area(Tile(3840, 0, 0), 0.5f)
        assertEquals(768f / 3840, first.right, 1e-4f)
        assertEquals(768f / 1920, first.bottom, 1e-4f)
    }

    @Test fun nessunRiquadroOltreIlFondo() {
        // alta 3840 giuste: con la virgola mobile non deve spuntare una sesta riga
        val tiles = PdfTiles.needed(PageSpot(0f, -2000f, 2715.7f, 3840f, 1080, 2400), 1536)
        assertEquals(4, tiles.maxOf { it.row })
    }

    /** Dove l'immagine intera non arriva a coprire lo schermo, come di traverso, i riquadri servono anche senza ingrandire. */
    @Test fun diTraverso() {
        val tiles = PdfTiles.needed(PageSpot(0f, 0f, 2400f, 3394f, 2400, 1080), PdfTiles.WHOLE)
        assertEquals(setOf(3584), tiles.map { it.side }.toSet())
    }
}
