package net.maxeo.casadoc.retouch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GeometryTest {
    private fun near(a: Double, b: Double, by: Double = 1e-6) = assertEquals(a, b, by)

    /** Dove finisce un punto della foto, in quella girata. */
    private fun Retouch.at(x: Double, y: Double, w: Int = 400, h: Int = 300) = Geometry(w, h, this).placed.let { it.x(x, y) to it.y(x, y) }

    @Test fun turnsClockwise() {
        // l'angolo in alto a sinistra va in alto a destra, poi in basso a destra…
        var r = Retouch()
        val corners = listOf(0.0 to 0.0, 300.0 to 0.0, 400.0 to 300.0, 0.0 to 400.0, 0.0 to 0.0)
        for (c in corners) {
            val (x, y) = r.at(0.0, 0.0)
            near(c.first, x)
            near(c.second, y)
            r = r.turned(400, 300)
        }
        assertEquals(1, r.quarters)
    }

    @Test fun mirrorsWhatIsSeen() {
        for (turns in 0..3) {
            var r = Retouch()
            repeat(turns) { r = r.turned(400, 300) }
            val g = Geometry(400, 300, r)
            val (x, y) = r.at(100.0, 50.0)
            val (mx, my) = r.flipped(400, 300).at(100.0, 50.0)
            near(g.w - x, mx)
            near(y, my)
            assertEquals(r, r.flipped(400, 300).flipped(400, 300))
        }
    }

    @Test fun cropFollowsTheTurn() {
        val r = Retouch(crop = Box(10.0, 20.0, 110.0, 80.0))
        // il punto della foto nell'angolo del ritaglio resta nell'angolo del ritaglio
        val turned = r.turned(400, 300)
        val (x, y) = turned.at(10.0, 20.0)
        val f = Geometry(400, 300, turned).frame
        near(f.right, x)
        near(f.top, y)
        assertEquals(60, Geometry(400, 300, turned).outWidth)
        assertEquals(100, Geometry(400, 300, turned).outHeight)
        assertEquals(r.copy(tall = false), turned.turned(400, 300).turned(400, 300).turned(400, 300))
        val mirrored = Geometry(400, 300, r.flipped(400, 300))
        near(290.0, mirrored.frame.left)
        near(390.0, mirrored.frame.right)
    }

    @Test fun straightenedNeverTakesEmptyCorners() {
        val random = Random(7)
        repeat(300) {
            val w = random.nextInt(20, 9000)
            val h = random.nextInt(20, 9000)
            val angle = random.nextDouble(-45.0, 45.0)
            val a = random.nextDouble(0.0, w - 10.0)
            val b = random.nextDouble(0.0, h - 10.0)
            val r = Retouch(random.nextInt(4), random.nextBoolean(), angle)
            val g0 = Geometry(w, h, r)
            val crop = if (it % 3 == 0) null else Box(a.coerceAtMost(g0.w - 5), b.coerceAtMost(g0.h - 5), g0.w, g0.h)
            val g = Geometry(w, h, r.copy(crop = crop))
            val back = g.placed.inverse()
            for ((x, y) in g.frame.corners()) {
                assertTrue("$w $h $angle $crop", back.x(x, y) in 0.0..w.toDouble())
                assertTrue("$w $h $angle $crop", back.y(x, y) in 0.0..h.toDouble())
            }
            if (crop != null) near(crop.width / crop.height, g.frame.width / g.frame.height, 1e-3)
        }
    }

    @Test fun angleBackToZeroGivesTheCropBack() {
        val r = Retouch(crop = Box(0.0, 0.0, 200.0, 300.0))
        assertTrue(Geometry(400, 300, r.copy(angle = 20.0)).frame.width < 200)
        assertEquals(Box(0.0, 0.0, 200.0, 300.0), Geometry(400, 300, r.copy(angle = 20.0).copy(angle = 0.0)).frame)
    }

    @Test fun inverseUndoes() {
        val m = Geometry(4000, 3000, Retouch(3, true, 12.5)).output
        val back = m.then(m.inverse())
        near(123.0, back.x(123.0, 456.0))
        near(456.0, back.y(123.0, 456.0))
    }

    @Test fun shapes() {
        fun out(shape: CropShape, tall: Boolean = false, turns: Int = 0) = Retouch(quarters = turns).shaped(4000, 3000, shape, tall).let { Geometry(4000, 3000, it) }.let { it.outWidth to it.outHeight }
        assertEquals(3000 to 3000, out(CropShape.SQUARE))
        assertEquals(4000 to 2250, out(CropShape.SIXTEEN_NINE))
        assertEquals(1688 to 3000, out(CropShape.SIXTEEN_NINE, tall = true))
        assertEquals(4000 to 3000, out(CropShape.FOUR_THREE))
        assertEquals(2250 to 3000, out(CropShape.FOUR_THREE, tall = true))
        assertEquals(3000 to 4000, out(CropShape.ORIGINAL, turns = 1))
        // girando, un 16:9 coricato diventa in piedi
        val turned = Geometry(4000, 3000, Retouch().shaped(4000, 3000, CropShape.SIXTEEN_NINE).turned(4000, 3000))
        assertEquals(2250 to 4000, turned.outWidth to turned.outHeight)
        near(9.0 / 16, turned.ratio!!)
    }

    @Test fun dragging() {
        val g = Geometry(400, 300, Retouch())
        val all = Box(0.0, 0.0, 400.0, 300.0)
        assertEquals(Box(50.0, 30.0, 400.0, 300.0), g.dragged(all, Grip.TOP_LEFT, 50.0, 30.0))
        // fuori dalla foto non si va, e non ci si rovescia
        assertEquals(all, g.dragged(all, Grip.BOTTOM_RIGHT, 500.0, 500.0))
        assertEquals(Box(385.0, 0.0, 400.0, 300.0), g.dragged(all, Grip.LEFT, 900.0, 40.0))
        val small = Box(100.0, 100.0, 200.0, 200.0)
        assertEquals(Box(300.0, 0.0, 400.0, 100.0), g.dragged(small, Grip.WHOLE, 700.0, -300.0))
        val square = Geometry(400, 300, Retouch(shape = CropShape.SQUARE))
        for (grip in Grip.entries) for ((dx, dy) in listOf(30.0 to -20.0, 500.0 to 500.0, -500.0 to 900.0)) {
            val b = square.dragged(small, grip, dx, dy)
            near(b.width, b.height)
            assertTrue("$grip $b", b.left >= -1e-3 && b.top >= -1e-3 && b.right <= 400.001 && b.bottom <= 300.001 && b.width >= 14.9)
        }
        // raddrizzata, qualunque gesto lascia il ritaglio dentro la foto
        val tilted = Geometry(400, 300, Retouch(angle = 15.0))
        val back = tilted.placed.inverse()
        for (grip in Grip.entries) for ((dx, dy) in listOf(200.0 to 100.0, -200.0 to 50.0)) for ((x, y) in tilted.dragged(tilted.frame, grip, dx, dy).corners()) {
            assertTrue(back.x(x, y) in -1e-3..400.001 && back.y(x, y) in -1e-3..300.001)
        }
    }

    @Test fun knowsWhatIsJustATurn() {
        fun g(r: Retouch) = Geometry(400, 300, r)
        assertTrue(g(Retouch()).untouched)
        assertTrue(g(Retouch(quarters = 1)).onlyTurned)
        assertFalse(g(Retouch(quarters = 1, mirrored = true)).onlyTurned)
        assertFalse(g(Retouch(quarters = 1, look = Look(light = 0.1f))).onlyTurned)
        assertFalse(g(Retouch(quarters = 1, crop = Box(0.0, 0.0, 299.0, 400.0))).onlyTurned)
        assertTrue(g(Retouch(crop = Box(0.0, 0.0, 400.0, 300.0))).untouched)
    }

    @Test fun undoAndRedo() {
        var s = Steps(0)
        assertFalse(s.canUndo)
        s = s.add(1).add(2)
        // un gesto passa per tanti valori ma si annulla in una volta
        s = s.copy(now = 7).add(9, before = 2)
        assertEquals(2, s.undo().now)
        assertEquals(9, s.undo().undo().redo().redo().now)
        assertFalse(s.undo().add(5).canRedo)
        assertEquals(s, s.add(9))
        assertNotNull(s.redo())
    }
}
