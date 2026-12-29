package net.maxeo.casadoc.hide

import net.maxeo.casadoc.ocr.OcrWord
import net.maxeo.casadoc.pdf.Spot
import net.maxeo.casadoc.retouch.StripWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min
import kotlin.random.Random

/** La forza minima: di quello che sta sotto non deve passare niente, a nessuna grandezza. Immagini fatte qui di punti a caso. */
class CoveringTest {
    private class Picture(val width: Int, val height: Int, val pixels: IntArray)

    private fun random(w: Int, h: Int, seed: Int) = Random(seed).let { r -> Picture(w, h, IntArray(w * h) { r.nextInt() or (255 shl 24) }) }

    /** La media dei quadrati di [by] punti, come l'anteprima di una foto grande. */
    private fun small(p: Picture, by: Int) = Picture(p.width / by, p.height / by, IntArray(p.width / by * (p.height / by)) { i ->
        val (x, y) = i % (p.width / by) * by to i / (p.width / by) * by
        (0..2).fold(255 shl 24) { v, c -> v or ((0 until by * by).sumOf { p.pixels[(y + it / by) * p.width + x + it % by] shr 8 * c and 255 } / (by * by) shl 8 * c) }
    })

    private fun covered(p: Picture, zones: List<Zone>, style: CoverStyle, by: Int): Picture {
        val s = small(p, by)
        val out = p.pixels.copyOf()
        Covering(zones, style, p.width, p.height, s.width, s.height) { x, y -> s.pixels[y * s.width + x] }.rows(out, 0, p.height)
        return Picture(p.width, p.height, out)
    }

    private fun inside(zones: List<Zone>, x: Int, y: Int) = zones.any { it.near(x + .5f, y + .5f) }

    private val slanted = Zone(listOf(Spot(120f, 80f), Spot(300f, 130f), Spot(290f, 166f), Spot(110f, 116f)))
    private val cases = listOf(
        listOf(Zone.of(200f, 100f, 420f, 140f)),
        // una cifra per riquadro, uno attaccato all'altro: ognuno non deve prendere i colori dal vicino
        List(8) { Zone.of(100f + it * 20, 200f, 120f + it * 20, 230f) },
        listOf(slanted),
        // piccolissimo, sul bordo, e quasi tutta la foto
        listOf(Zone.of(50f, 50f, 52f, 53f)),
        listOf(Zone.of(-20f, -20f, 90f, 60f), Zone.of(560f, 380f, 700f, 500f)),
        listOf(Zone.of(5f, 5f, 635f, 395f)),
        listOf(Zone.of(0f, 0f, 640f, 400f)),
        listOf(Zone.of(100f, 100f, 300f, 300f), Zone.of(250f, 150f, 400f, 350f)),
    )

    @Test fun whatIsUnderneathNeverChangesTheResult() {
        for (style in CoverStyle.entries) for (by in listOf(1, 2, 4)) for ((n, zones) in cases.withIndex()) {
            val a = random(640, 400, 1)
            val other = random(640, 400, 2)
            // le due foto sono uguali fuori dalle zone, e diverse in ogni punto dentro
            val b = Picture(640, 400, IntArray(640 * 400) { i -> if (inside(zones, i % 640, i / 640)) other.pixels[i] else a.pixels[i] })
            val (x, y) = covered(a, zones, style, by) to covered(b, zones, style, by)
            assertArrayEquals("$style, ridotta di $by, caso $n", x.pixels, y.pixels)
        }
    }

    @Test fun everyPointInsideIsReplacedAndTheRestIsNot() {
        for (style in CoverStyle.entries) for ((n, zones) in cases.withIndex()) {
            // un colore che le zone non possono dare: intorno è tutto verde
            val p = Picture(640, 400, IntArray(640 * 400) { i -> if (inside(zones, i % 640, i / 640)) MAGENTA else GREEN })
            val out = covered(p, zones, style, 1)
            for (i in out.pixels.indices) {
                if (inside(zones, i % 640, i / 640)) assertTrue("$style caso $n in ${i % 640},${i / 640}", out.pixels[i] != MAGENTA)
                else if (zones.none { it.near(i % 640 + .5f, i / 640 + .5f, 1.5f) }) assertEquals("$style caso $n in ${i % 640},${i / 640}", GREEN, out.pixels[i])
            }
        }
    }

    @Test fun stripsAndReducedPicturesMatchTheWhole() {
        val p = random(640, 400, 3)
        for (style in CoverStyle.entries) {
            val zones = cases[1] + slanted
            val c = Covering(zones, style, 640, 400, 640, 400) { x, y -> p.pixels[y * 640 + x] }
            val whole = p.pixels.copyOf().also { c.rows(it, 0, 400) }
            val got = ArrayList<Int>()
            val writer = c.writer(object : StripWriter {
                override fun rows(pixels: IntArray, count: Int) { for (i in 0 until count * 640) got += pixels[i] }
                override fun finish() = Unit
            })
            for (y in 0 until 400 step 24) min(24, 400 - y).let { n -> writer.rows(p.pixels.copyOfRange(y * 640, (y + n) * 640), n) }
            assertArrayEquals(whole, got.toIntArray())
            // ridotta a un quarto, ogni punto che tocca una zona è coperto
            val reduced = IntArray(160 * 100) { MAGENTA }.also { c.rows(it, 0, 100, 160, 100) }
            for (y in 0 until 400) for (x in 0 until 640) if (inside(zones, x, y)) assertTrue(reduced[y / 4 * 160 + x / 4] != MAGENTA)
        }
    }

    @Test fun withNothingAroundItIsGrey() {
        val p = Picture(100, 100, IntArray(10_000) { MAGENTA })
        assertEquals(128, covered(p, listOf(Zone.of(0f, 0f, 100f, 100f)), CoverStyle.PIXELS, 1).pixels[5050] and 255)
    }

    @Test fun wordsGetAMarginEvenWhenSlanted() {
        fun quad(vararg v: Float) = v.toList().chunked(2).map { (x, y) -> Spot(x, y) }
        val words = listOf(OcrWord("333", quad(100f, 100f, 160f, 115f, 155f, 135f, 95f, 120f)), OcrWord("1234567", quad(180f, 120f, 320f, 155f, 315f, 175f, 175f, 140f)))
        val z = Zone.of(words)
        for (c in words.flatMap { it.corners }) for ((dx, dy) in listOf(4f to 0f, -4f to 0f, 0f to 4f, 0f to -4f)) assertTrue(z.near(c.x + dx, c.y + dy))
        assertFalse("la riga sotto resta", z.near(110f, 190f))
        // una parola a testa in giù
        assertTrue(Zone.of(listOf(OcrWord("1", quad(50f, 50f, 40f, 50f, 40f, 30f, 50f, 30f)))).let { it.near(39f, 28f) && it.near(52f, 53f) })
    }

    @Test fun theSameDataFoundTwiceIsOne() {
        val a = Found(DataKind.PHONE, listOf(Zone.of(100f, 100f, 300f, 130f)))
        val cut = Found(DataKind.PHONE, listOf(Zone.of(180f, 101f, 302f, 131f)))
        val far = Found(DataKind.PHONE, listOf(Zone.of(100f, 200f, 300f, 230f)))
        assertEquals(2, Findings.single(listOf(a, cut, far)).size)
        // il pezzo di un IBAN preso per un telefono
        val iban = Found(DataKind.IBAN, listOf(Zone.of(90f, 90f, 600f, 140f)))
        assertEquals(listOf(iban, far), Findings.single(listOf(a, iban, far)))
        // una riga storta ha un riquadro grande, ma quello che ci passa accanto resta
        val line = Found(DataKind.IBAN, listOf(slanted))
        val beside = Found(DataKind.PHONE, listOf(Zone.of(240f, 84f, 290f, 96f)))
        assertEquals(2, Findings.single(listOf(line, beside)).size)
    }

    private companion object {
        const val MAGENTA = 0xffff00ff.toInt()
        const val GREEN = 0xff00c000.toInt()
    }
}
