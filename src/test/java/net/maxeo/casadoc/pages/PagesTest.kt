package net.maxeo.casadoc.pages

import net.maxeo.casadoc.pdf.PhotoPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class PagesTest {
    private fun rgb(r: Int, g: Int, b: Int) = -0x1000000 or (r shl 16) or (g shl 8) or b
    private fun red(p: Int) = p shr 16 and 255
    private fun green(p: Int) = p shr 8 and 255
    private fun blue(p: Int) = p and 255
    private fun luma(p: Int) = (red(p) * 77 + green(p) * 150 + blue(p) * 29) shr 8

    /** Un'immagine disegnata punto per punto. */
    private fun image(w: Int, h: Int, color: (Int, Int) -> Int) = Pixels(w, h, IntArray(w * h) { color(it % w, it / w) })

    private fun inside(q: List<Spot>, x: Double, y: Double): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val c = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            val s = if (c > 0) 1 else if (c < 0) -1 else 0
            if (s != 0) { if (sign == 0) sign = s else if (s != sign) return false }
        }
        return true
    }

    private fun near(expected: List<Spot>, found: Corners?, w: Int, h: Int, tolerance: Double) {
        assertNotNull("foglio non trovato", found)
        found!!.points.zip(expected).forEach { (f, e) -> assertTrue("$f invece di ${e.x / w},${e.y / h}", abs(f.x * w - e.x) <= tolerance && abs(f.y * h - e.y) <= tolerance) }
    }

    // ---------------------------------------------------------------- geometria

    @Test fun perspectiveHitsTheCorners() {
        val q = listOf(Spot(10.0, 20.0), Spot(300.0, 40.0), Spot(280.0, 400.0), Spot(30.0, 380.0))
        val p = Perspective(q)
        val out = DoubleArray(2)
        listOf(0.0 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).forEachIndexed { i, (u, v) ->
            p.map(u, v, out)
            assertEquals(q[i].x, out[0], 1e-6)
            assertEquals(q[i].y, out[1], 1e-6)
        }
        // le rette restano rette: il centro sta sull'incrocio delle diagonali
        p.map(0.5, 0.5, out)
        val t = ((q[3].x - q[1].x) * (q[1].y - q[0].y) - (q[3].y - q[1].y) * (q[1].x - q[0].x)).let { _ ->
            val d1x = q[2].x - q[0].x; val d1y = q[2].y - q[0].y; val d2x = q[3].x - q[1].x; val d2y = q[3].y - q[1].y
            ((q[1].x - q[0].x) * d2y - (q[1].y - q[0].y) * d2x) / (d1x * d2y - d1y * d2x)
        }
        assertEquals(q[0].x + (q[2].x - q[0].x) * t, out[0], 1e-6)
        assertEquals(q[0].y + (q[2].y - q[0].y) * t, out[1], 1e-6)
    }

    @Test fun proportionsComeFromTheSides() {
        assertEquals(200 to 300, Perspective.size(listOf(Spot(0.0, 0.0), Spot(200.0, 0.0), Spot(200.0, 300.0), Spot(0.0, 300.0))))
        // un trapezio: la larghezza è la media dei due lati
        assertEquals(150 to 304, Perspective.size(listOf(Spot(50.0, 0.0), Spot(150.0, 0.0), Spot(200.0, 300.0), Spot(0.0, 300.0))))
    }

    @Test fun crossedOrTinyShapesAreRefused() {
        fun c(vararg v: Double) = Corners(List(4) { Spot(v[it * 2], v[it * 2 + 1]) })
        assertTrue(c(0.1, 0.1, 0.9, 0.15, 0.85, 0.9, 0.1, 0.8).usable(1000, 1400))
        assertFalse("incrociato", c(0.1, 0.1, 0.9, 0.9, 0.9, 0.1, 0.1, 0.9).usable(1000, 1400))
        assertFalse("piegato in dentro", c(0.1, 0.1, 0.9, 0.1, 0.3, 0.3, 0.1, 0.9).usable(1000, 1400))
        assertFalse("minuscolo", c(0.5, 0.5, 0.55, 0.5, 0.55, 0.53, 0.5, 0.53).usable(1000, 1400))
        assertFalse("schiacciato", c(0.1, 0.5, 0.9, 0.5, 0.9, 0.51, 0.1, 0.51).usable(1000, 1400))
    }

    @Test fun cropStraightensTheSheet() {
        // un foglio rosso nella foto blu: dopo il ritaglio la pagina è tutta rossa, con le proporzioni del foglio
        val q = listOf(Spot(40.0, 30.0), Spot(160.0, 40.0), Spot(150.0, 190.0), Spot(50.0, 180.0))
        val photo = image(200, 220) { x, y -> if (inside(q, x + 0.5, y + 0.5)) rgb(220, 20, 20) else rgb(20, 20, 220) }
        val look = PageLook(Corners(q.map { Spot(it.x / 200, it.y / 220) }))
        val page = PageRender.render(photo, 0, look, 1000)
        assertEquals(Perspective.size(q), page.width to page.height)
        val reds = (0 until page.width * page.height).count { i -> val x = i % page.width; val y = i / page.width; x in 2 until page.width - 2 && y in 2 until page.height - 2 && red(page.argb[i]) > 180 }
        assertEquals((page.width - 4) * (page.height - 4), reds)
    }

    @Test fun turnMovesTheCorners() {
        // il punto in alto a sinistra, girando di un quarto in senso orario, va in alto a destra
        val photo = image(40, 20) { x, y -> if (x < 4 && y < 4) rgb(255, 0, 0) else rgb(255, 255, 255) }
        val turned = PageRender.render(photo, 90, PageLook(), 1000)
        assertEquals(20 to 40, turned.width to turned.height)
        assertEquals(255, red(turned.argb[1 * 20 + 18]))
        assertEquals(0, green(turned.argb[1 * 20 + 18]))
        assertEquals(255, green(turned.argb[1 * 20 + 1]))
        val small = PageRender.render(photo, 0, PageLook(), 20)
        assertEquals(20 to 10, small.width to small.height)
    }

    // ---------------------------------------------------------------- il foglio

    @Test fun screenshotBandsAreFound() {
        // una schermata: barre scure sopra e sotto, in mezzo il documento bianco che va da un lato all'altro
        val w = 225
        val h = 400
        val shot = image(w, h) { x, y ->
            when {
                y < 40 -> if (y in 14..20 && x in 20..80) rgb(200, 210, 215) else rgb(12, 30, 40)
                y >= 340 -> if (y in 365..370 && x % 60 in 20..30) rgb(200, 210, 215) else rgb(12, 30, 40)
                y in 60..330 && (y - 60) % 12 < 3 && x in 20..200 -> rgb(60, 60, 60)
                else -> rgb(255, 255, 255)
            }
        }
        near(listOf(Spot(0.0, 40.0), Spot(225.0, 40.0), Spot(225.0, 340.0), Spot(0.0, 340.0)), SheetFinder.find(shot), w, h, 3.0)
    }

    @Test fun skewedSheetWithShadowIsFound() {
        val w = 300
        val h = 400
        val a = 12 * Math.PI / 180
        val q = listOf(Spot(-95.0, -135.0), Spot(95.0, -135.0), Spot(95.0, 135.0), Spot(-95.0, 135.0))
            .map { Spot(150 + it.x * cos(a) - it.y * sin(a), 205 + it.x * sin(a) + it.y * cos(a)) }
        val random = Random(7)
        val photo = image(w, h) { x, y ->
            val noise = random.nextInt(-6, 7)
            if (inside(q, x + 0.5, y + 0.5)) {
                // un'ombra scura che scende da un lato, e qualche riga di testo
                val shade = (40 * (1 - x / 300.0) * (1 - y / 400.0)).toInt()
                val text = (y / 9) % 2 == 0 && (x + y) % 5 != 0 && x in 90..230 && y in 120..300
                val v = (if (text) 70 else 238 - shade) + noise
                rgb(v, v - 3, v - 8)
            } else rgb(110 + noise, 72 + noise, 45 + noise)
        }
        near(q, SheetFinder.find(photo), w, h, 6.0)
    }

    @Test fun lightBackgroundGivesTheSheetOrNothing() {
        val w = 300
        val h = 400
        val q = listOf(Spot(60.0, 70.0), Spot(240.0, 70.0), Spot(240.0, 330.0), Spot(60.0, 330.0))
        val random = Random(3)
        val photo = image(w, h) { x, y ->
            val noise = random.nextInt(-5, 6)
            val v = if (inside(q, x + 0.5, y + 0.5)) 246 else 232
            rgb(v + noise, v + noise, v - 4 + noise)
        }
        // mai un foglio sbagliato: o quello giusto o niente
        SheetFinder.find(photo)?.let { near(q, it, w, h, 6.0) }
    }

    @Test fun noSheetGivesNothing() {
        val random = Random(11)
        // un cielo che sfuma, un prato: niente bordo netto
        val landscape = image(400, 300) { x, y -> val n = random.nextInt(-8, 9); if (y < 150) rgb(120 + y / 2 + n, 170 + y / 3 + n, 230 + n) else rgb(60 + n, 130 + x / 10 + n, 50 + n) }
        assertNull(SheetFinder.find(landscape))
        val gradient = image(400, 300) { x, _ -> rgb(x * 255 / 400, x * 255 / 400, x * 255 / 400) }
        assertNull(SheetFinder.find(gradient))
        val white = image(300, 400) { _, _ -> rgb(250, 250, 250) }
        assertNull(SheetFinder.find(white))
    }

    // ---------------------------------------------------------------- aspetti

    /** Carta grigia con un'ombra, testo nero e un timbro rosso. */
    private fun paper() = image(400, 560) { x, y ->
        val shade = 90 * x / 400
        when {
            y in 100..110 && x in 40..360 -> rgb(25, 25, 30)
            y in 200..240 && x in 40..120 -> rgb(200, 30, 30)
            else -> rgb(225 - shade, 220 - shade, 205 - shade)
        }
    }

    @Test fun documentWhitensThePaperAndKeepsInk() {
        val page = PageRender.render(paper(), 0, PageLook(appearance = Appearance.DOCUMENT), 2000)
        val a = page.argb
        val w = page.width
        // la carta, anche nell'ombra, diventa bianca
        for (x in listOf(20, 200, 380)) assertTrue("carta a $x: ${luma(a[400 * w + x])}", luma(a[400 * w + x]) > 240)
        assertTrue(luma(a[105 * w + 200]) < 60)
        val stamp = a[220 * w + 80]
        assertTrue(red(stamp) > 150 && green(stamp) < 90)
    }

    /** Un'ombra netta, che passa in un ventesimo della pagina: anche vicino al suo bordo la carta torna bianca. */
    @Test fun documentRemovesASharpShadow() {
        val photo = image(400, 560) { x, y ->
            val t = ((x + y * 0.5 - 300) / 20.0).coerceIn(0.0, 1.0)
            val v = (150 + 85 * t).toInt()
            if (y in 300..306 && x in 40..360) rgb(30, 30, 30) else rgb(v, v - 2, v - 10)
        }
        val page = PageRender.render(photo, 0, PageLook(appearance = Appearance.DOCUMENT), 2000)
        val w = page.width
        val grey = (0 until w * page.height).count { i -> val y = i / w; y !in 296..310 && luma(page.argb[i]) < 215 }
        assertTrue("$grey punti grigi", grey < w * page.height / 100)
        assertTrue(luma(page.argb[303 * w + 200]) < 80)
    }

    @Test fun greyHasNoColor() {
        val page = PageRender.render(paper(), 0, PageLook(appearance = Appearance.GREY), 2000)
        assertTrue(page.argb.all { red(it) == green(it) && green(it) == blue(it) })
    }

    @Test fun blackAndWhiteIsCleanAndSoft() {
        val random = Random(5)
        val noisy = image(400, 560) { x, y ->
            val n = random.nextInt(-10, 11)
            val shade = 80 * y / 560
            if (y % 40 in 10..14 && x in 30..370) rgb(40 + n, 40 + n, 40 + n) else if (y % 40 == 9 || y % 40 == 15) rgb(130, 130, 130) else rgb(215 - shade + n, 212 - shade + n, 200 - shade + n)
        }
        val page = PageRender.render(noisy, 0, PageLook(appearance = Appearance.BLACK_WHITE), 2000)
        val a = page.argb
        val w = page.width
        // niente puntini sulla carta
        val paperDots = (0 until w * page.height).count { i -> val y = i / w; y % 40 !in 6..18 && luma(a[i]) < 200 }
        assertEquals(0, paperDots)
        for (y in 0 until 13) assertTrue(luma(a[(y * 40 + 12) * w + 200]) < 40)
        // fra nero e bianco ci sono dei grigi, ai bordi delle righe
        assertTrue(a.any { luma(it) in 30..220 })
    }

    @Test fun vividKeepsPaperWhiteAndMakesColorsStronger() {
        // una riga rossa spenta e una grigia sulla carta un po' scura
        val source = image(400, 560) { x, y -> if (y in 100..111 && x in 40..359) rgb(150, 90, 90) else if (y in 300..311 && x in 40..359) rgb(90, 90, 90) else rgb(205, 205, 205) }
        fun at(look: Appearance, y: Int) = PageRender.render(source, 0, PageLook(appearance = look), 560).argb[y * 400 + 200]
        assertEquals(rgb(255, 255, 255), at(Appearance.VIVID, 30))
        val plain = at(Appearance.DOCUMENT, 105)
        val vivid = at(Appearance.VIVID, 105)
        assertTrue(red(vivid) - green(vivid) > red(plain) - green(plain) + 20)
        val grey = at(Appearance.VIVID, 305)
        assertEquals(red(grey), green(grey))
        assertEquals(green(grey), blue(grey))
    }

    @Test fun lightAndContrastUseTheRetouchCurves() {
        val flat = image(10, 10) { _, _ -> rgb(128, 128, 128) }
        assertTrue(luma(PageRender.render(flat, 0, PageLook(light = 0.5f), 100).argb[0]) > 150)
        assertTrue(luma(PageRender.render(flat, 0, PageLook(light = -0.5f), 100).argb[0]) < 110)
    }

    // ---------------------------------------------------------------- bozza e foglio

    @Test fun oldAndNewDraftLinesAreRead() {
        assertEquals(DraftPage(90, "a.jpg"), DraftPage.decode("90 a.jpg"))
        val look = PageLook(Corners(listOf(Spot(0.1, 0.2), Spot(0.9, 0.1), Spot(0.95, 0.9), Spot(0.05, 0.85))), Appearance.BLACK_WHITE, 0.25f, -0.5f)
        val line = DraftPage(270, "b.png", look).encoded()
        assertEquals(DraftPage(270, "b.png", look), DraftPage.decode(line))
        assertEquals("0 c.jpg", DraftPage(0, "c.jpg").encoded())
        // parole sconosciute di una versione futura si saltano
        assertEquals(DraftPage(0, "d.jpg", PageLook(appearance = Appearance.GREY)), DraftPage.decode("0 d.jpg z=9 a=g"))
        assertNull(DraftPage.decode(""))
        // ogni aspetto si rilegge; una lettera di una versione futura mostra l'originale
        for (a in Appearance.entries) assertEquals(a, DraftPage.decode(DraftPage(0, "e.jpg", PageLook(appearance = a)).encoded())!!.look.appearance)
        assertEquals("0 e.jpg a=v", DraftPage(0, "e.jpg", PageLook(appearance = Appearance.VIVID)).encoded())
        assertEquals(Appearance.ORIGINAL, DraftPage.decode("0 e.jpg a=z")!!.look.appearance)
    }

    @Test fun draftLinesTellScansPdfPagesAndCopies() {
        // una bozza della 0.4.11 non dice se è una scansione
        assertNull(DraftPage.decode("90 a.jpg a=g")!!.scan)
        for (p in listOf(DraftPage(0, "a.jpg", scan = true), DraftPage(90, "a.jpg", PageLook(light = 0.5f), false, id = "x1"), DraftPage(180, "b.pdf", scan = false, index = 0), DraftPage(0, "b.pdf", index = 311, id = "x2"), DraftPage(90, "b.pdf", PageLook(contrast = 0.5f), index = 2, cut = "c.jpg")))
            assertEquals(p, DraftPage.decode(p.encoded()))
        assertEquals("0 b.pdf s=0 p=4", DraftPage(0, "b.pdf", scan = false, index = 4).encoded())
        val uri = "content://media/picker/0/1?x=a%20b"
        for (a in listOf(DraftArrival(uri, true), DraftArrival(uri, false), DraftArrival(uri, null))) assertEquals(a, DraftArrival.decode(a.encoded()))
        assertEquals(DraftArrival("file:///data/cache/3.jpg", null), DraftArrival.decode("file:///data/cache/3.jpg"))
    }

    @Test fun defaultSheetIsTheSameAsBefore() {
        val setup = SheetSetup()
        for ((w, h) in listOf(2000 to 1000, 900 to 1600, 50 to 50)) {
            fun same(a: PhotoPlace, b: PhotoPlace) = assertEquals(listOf(a.pageWidth, a.pageHeight, a.x, a.y, a.width, a.height), listOf(b.pageWidth, b.pageHeight, b.x, b.y, b.width, b.height))
            same(PhotoPlace.of(w, h), setup.place(false, w, h))
            same(PhotoPlace.scan(w, h), setup.place(true, w, h))
        }
        assertEquals(2000, setup.side(false))
        assertEquals(net.maxeo.casadoc.pdf.PhotoPdf.SCAN_SIDE, setup.side(true))
        assertEquals(setup, SheetSetup.decode(null))
        val other = SheetSetup(PageFit.PHOTO, Margin.WIDE, Quality.HIGH)
        assertEquals(other, SheetSetup.decode(other.encoded()))
        // con il margine l'immagine sta dentro e al centro
        other.place(false, 1000, 500).let { assertEquals(Margin.WIDE.points, it.x, 0.01f); assertEquals(it.pageWidth - 2 * it.x, it.width, 0.01f) }
        assertTrue(PageLook().plain && PageLook(Corners.WHOLE).plain && !PageLook(light = 0.1f).plain)
    }
}
