package net.maxeo.casadoc.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class FaceMathTest {
    private fun box(l: Float, t: Float, r: Float, b: Float, score: Float = .9f) = FaceBox(l, t, r, b, score)

    /** I risultati del modello senza volti. */
    private fun empty() = List(12) { i ->
        val cells = listOf(6400, 1600, 400)[i % 3]
        FloatArray(cells * listOf(1, 1, 4, 10)[i / 3])
    }

    @Test fun `i pezzi coprono tutta l'immagine, anche in piedi o minuscola`() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 641 to 640, 5000 to 20, 7 to 3, 1 to 1)) {
            val pieces = FaceMath.pieces(w, h)
            assertEquals(6, pieces.size)
            for (p in pieces) assertTrue("$w x $h: $p", p.x >= 0 && p.y >= 0 && p.width > 0 && p.height > 0 && p.x + p.width <= w && p.y + p.height <= h)
            assertTrue((0 until w).all { x -> pieces.any { x >= it.x && x < it.x + it.width } })
            assertTrue((0 until h).all { y -> pieces.any { y >= it.y && y < it.y + it.height } })
        }
    }

    @Test fun `un volto si legge al suo posto nella griglia`() {
        assertEquals(emptyList<FaceBox>(), FaceMath.decode(empty()))
        val out = empty()
        // griglia di 16 punti, 40 per riga: terza riga, quinta colonna
        val i = 2 * 40 + 4
        out[1][i] = .9f
        out[4][i] = .9f
        floatArrayOf(.5f, .25f, ln(3f), ln(4f)).copyInto(out[7], i * 4)
        val f = FaceMath.decode(out).single()
        assertEquals(72f, (f.left + f.right) / 2, .01f)
        assertEquals(36f, (f.top + f.bottom) / 2, .01f)
        assertEquals(48f, f.right - f.left, .01f)
        assertEquals(64f, f.bottom - f.top, .01f)
        out[4][i] = .5f
        assertEquals(emptyList<FaceBox>(), FaceMath.decode(out))
    }

    @Test fun `un volto tagliato dal pezzo non vale, dal bordo dell'immagine si`() {
        val p = Piece(0, 100, 500, 400)
        assertTrue(FaceMath.whole(box(0f, 200f, 100f, 300f), p, 1000, 500))
        assertTrue(FaceMath.whole(box(200f, 400f, 300f, 500f), p, 1000, 500))
        assertFalse(FaceMath.whole(box(400f, 200f, 499f, 300f), p, 1000, 500))
        assertFalse(FaceMath.whole(box(200f, 101f, 300f, 200f), p, 1000, 500))
    }

    @Test fun `lo stesso volto trovato due volte resta uno, due vicini restano due`() {
        val sure = box(100f, 100f, 200f, 200f, .95f)
        assertEquals(listOf(sure), FaceMath.single(listOf(box(105f, 98f, 207f, 202f, .8f), sure)))
        // solo mezzo volto, dentro quello intero
        assertEquals(listOf(sure), FaceMath.single(listOf(sure, box(100f, 150f, 200f, 200f, .7f))))
        assertEquals(2, FaceMath.single(listOf(sure, box(190f, 100f, 290f, 200f))).size)
    }
}
