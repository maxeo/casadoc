package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class SelectionsTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: PixelStore
    private lateinit var selections: Selections
    private lateinit var brushes: Brushes

    @Before fun start() {
        store = PixelStore(folder.newFolder("punti"))
        selections = Selections(store)
        brushes = Brushes(store)
    }

    @After fun end() = store.close()

    private val w = 300
    private val h = 200
    private fun color(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)
    private fun picture(color: (Int, Int) -> Int) = Picture(store.create(w, h, IntArray(w * h) { color(it % w, it / w) }))
    private fun project(p: Picture = picture { x, y -> if (hypot(x - 80.0, y - 90.0) < 40) color(220, 60, 50) else if (x > 200) color(210, 70, 60) else color(40, 90, 160) }) = PhotoProject(w, h, listOf(Layer("a", "a", p)))
    private fun values(m: Mask?) = if (m == null) IntArray(w * h) else store.maskRows(m, 0, 0, w, h)
    private fun area(m: Mask?) = values(m).sumOf { it } / 255.0
    private fun Mask?.at(x: Int, y: Int) = values(this)[y * w + x]

    @Test fun shapesCoverTheirArea() {
        val p = project()
        val r = selections.rectangle(p, Box(10.0, 20.5, 60.25, 50.0), Joining.NEW)
        assertEquals(50.25 * 29.5, area(r), 3.0)
        assertEquals(64, r.at(60, 30), )
        assertEquals(PI * 50 * 30, area(selections.ellipse(p, Box(100.0, 50.0, 200.0, 110.0), Joining.NEW)), 12.0)
        // una linea che esce dall'immagine e una che si incrocia
        assertEquals(100.0 * 200, area(selections.shape(p, listOf(Spot(-50.0, -50.0), Spot(100.0, -50.0), Spot(100.0, 900.0), Spot(-50.0, 900.0)), Joining.NEW)), 1.0)
        assertTrue(area(selections.shape(p, listOf(Spot(10.0, 10.0), Spot(90.0, 90.0), Spot(90.0, 10.0), Spot(10.0, 90.0)), Joining.NEW)) > 3000)
        assertNull(selections.rectangle(p, Box(400.0, 0.0, 500.0, 50.0), Joining.NEW))
    }

    @Test fun selectionsJoin() {
        fun p(m: Mask?) = project().copy(selection = m)
        val a = selections.rectangle(p(null), Box(0.0, 0.0, 100.0, 100.0), Joining.NEW)
        val b = Box(50.0, 0.0, 150.0, 100.0)
        assertEquals(15_000.0, area(selections.rectangle(p(a), b, Joining.ADD)), 1.0)
        assertEquals(5_000.0, area(selections.rectangle(p(a), b, Joining.SUBTRACT)), 1.0)
        assertEquals(5_000.0, area(selections.rectangle(p(a), b, Joining.INTERSECT)), 1.0)
        assertEquals(10_000.0, area(selections.rectangle(p(a), b, Joining.NEW)), 1.0)
        assertNull(selections.rectangle(p(a), Box(0.0, 0.0, 300.0, 200.0), Joining.SUBTRACT))
        assertEquals(50_000.0, area(selections.inverted(p(a))), 1.0)
        assertEquals(60_000.0, area(selections.all(p(null))), 0.1)
    }

    @Test fun theWandTakesWhatIsAlike() {
        val p = project()
        val drawing = FlatDrawing(store)
        val near = selections.wand(p, p, drawing, listOf(Spot(80.5, 90.5)), 0.3f, false, Joining.NEW)
        assertEquals(PI * 1600, area(near), 160.0)
        assertEquals(0, near.at(250, 90))
        val all = selections.wand(p, p, drawing, listOf(Spot(80.5, 90.5)), 0.3f, true, Joining.NEW)
        assertEquals(255, all.at(250, 90))
        assertEquals(0, all.at(150, 20))
        // con la tolleranza al massimo prende tutto
        assertEquals(60_000.0, area(selections.wand(p, p, drawing, listOf(Spot(80.5, 90.5)), 1f, false, Joining.NEW)), 1.0)
    }

    @Test fun growingShrinkingAndFeathering() {
        val p = project().copy(selection = selections.ellipse(project(), Box(60.0, 60.0, 140.0, 140.0), Joining.NEW))
        assertEquals(PI * 50 * 50, area(selections.grown(p, 10)), 200.0)
        assertEquals(PI * 30 * 30, area(selections.grown(p, -10)), 150.0)
        val soft = selections.feathered(p, 12)
        assertEquals(PI * 1600, area(soft), 60.0)
        assertTrue(soft.at(60, 100) in 90..150)
        assertTrue(soft.at(100, 100) > 250)
        // quello che tocca il margine non si stacca
        val side = p.copy(selection = selections.rectangle(p, Box(0.0, 0.0, 100.0, 200.0), Joining.NEW))
        assertEquals(255, selections.feathered(side, 20).at(0, 100))
        assertEquals(80.0 * 200, area(selections.grown(side, -20)), 220.0)
        // e le giunte fra le strisce non si vedono
        val v = values(selections.feathered(side, 30))
        for (y in 1 until h) assertTrue(abs(v[y * w + 100] - v[(y - 1) * w + 100]) <= 1)
    }

    @Test fun aSelectionBecomesAMask() {
        val p = project().let { it.copy(selection = selections.rectangle(it, Box(0.0, 0.0, 100.0, 200.0), Joining.NEW)) }
        val keep = selections.masked(p, null, true)
        assertEquals(20_000.0, area(keep), 1.0)
        assertEquals(40_000.0, area(selections.masked(p, null, false)), 1.0)
        val both = selections.masked(p.copy(selection = selections.rectangle(p, Box(50.0, 0.0, 300.0, 200.0), Joining.NEW)), keep, true)
        assertEquals(10_000.0, area(both), 1.0)
    }

    @Test fun aStrokeIsTheSameAtEverySize() {
        val s = Stroke(listOf(Spot(20.0, 20.0), Spot(90.0, 60.0), Spot(40.0, 90.0)), 12.0, 0.5)
        val big = IntArray(120 * 120).also { s.cover(it, 0, 0, 120, 120) }
        val small = IntArray(60 * 60).also { s.moved(Affine.scale(0.5)).cover(it, 0, 0, 60, 60) }
        for (y in 0 until 60) for (x in 0 until 60) {
            val mean = (big[y * 240 + x * 2] + big[y * 240 + x * 2 + 1] + big[y * 240 + 120 + x * 2] + big[y * 240 + 121 + x * 2]) / 4
            assertTrue("$x $y", abs(mean - small[y * 60 + x]) <= 26)
        }
        // cresciuta un tratto per volta è uguale
        val grown = IntArray(120 * 120)
        for (n in 1..3) s.copy(points = s.points.take(n)).add(grown, 0, 0, 120, 120, n - 2)
        assertTrue(grown.contentEquals(big))
    }

    @Test fun healingHidesASpot() {
        // una sfumatura con un po' di grana, e sopra una macchia
        fun ground(x: Int, y: Int) = ((x * 31 xor y * 17) and 7).let { n -> color(80 + x / 3 + n, 100 + y / 2 + n, 160 - x / 5 + n) }
        val c = picture { x, y -> if (hypot(x - 150.0, y - 100.0) < 9) color(20, 10, 10) else ground(x, y) }
        val done = store.read(brushes.paint(c, Stroke(listOf(Spot(150.0, 100.0)), 14.0, 0.7), Brush.HEAL, 1f, null)!!, 0, 0, 0, w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val (a, b) = done[y * w + x] to ground(x, y)
            for (s in listOf(0, 8, 16)) assertTrue("$x $y ${a ushr s and 255} ${b ushr s and 255}", abs((a ushr s and 255) - (b ushr s and 255)) <= 14)
            if (hypot(x - 150.0, y - 100.0) > 16) assertEquals(b, a)
        }
    }

    @Test fun brushesFollowTheLayerAndTheSelection() {
        val c = picture { _, _ -> color(100, 120, 140) }
        // il livello è ingrandito due volte e spostato: la pennellata è in punti dell'immagine
        val placed = c.copy(place = Affine.scale(2.0).then(Affine.move(-100.0, -50.0)))
        val s = Stroke(listOf(Spot(100.0, 100.0), Spot(140.0, 100.0)), 10.0, 1.0)
        val erased = store.read(brushes.paint(placed, s, Brush.ERASE, 1f, null)!!, 0, 0, 0, w, h)
        assertEquals(0, erased[75 * w + 105] ushr 24)
        assertEquals(255, erased[75 * w + 130] ushr 24)
        val half = selections.rectangle(project(), Box(0.0, 0.0, 120.0, 200.0), Joining.NEW)
        val less = store.read(brushes.paint(placed, s, Brush.ERASE, 1f, half)!!, 0, 0, 0, w, h)
        assertEquals(0, less[75 * w + 105] ushr 24)
        assertEquals(255, less[75 * w + 118] ushr 24)
        val light = store.read(brushes.paint(c, s, Brush.DODGE, 1f, null)!!, 0, 0, 0, w, h)[100 * w + 120]
        assertTrue(light and 255 > 125)
        val dark = store.read(brushes.paint(c, s, Brush.BURN, 1f, null)!!, 0, 0, 0, w, h)[100 * w + 120]
        assertTrue(dark and 255 < 75)
        assertNull(brushes.paint(c, s.copy(points = listOf(Spot(900.0, 900.0))), Brush.ERASE, 1f, null))
        // clonare prende i punti da un'altra parte
        val two = picture { x, _ -> if (x < 150) color(200, 0, 0) else color(0, 0, 200) }
        val cloned = store.read(brushes.paint(two, Stroke(listOf(Spot(60.0, 60.0)), 8.0, 1.0), Brush.CLONE, 1f, null, Spot(150.0, 0.0))!!, 0, 0, 0, w, h)
        assertEquals(color(0, 0, 200), cloned[60 * w + 60])
        assertEquals(color(200, 0, 0), cloned[60 * w + 80])
        // sfocare ammorbidisce il bordo e basta
        val soft = store.read(brushes.paint(two, Stroke(listOf(Spot(150.0, 100.0)), 20.0, 0.8), Brush.BLUR, 1f, null)!!, 0, 0, 0, w, h)
        assertTrue(soft[100 * w + 149] and 255 in 70..130)
        assertEquals(color(200, 0, 0), soft[100 * w + 100])
    }

    @Test fun paintingAMask() {
        val m = brushes.mask(null, Stroke(listOf(Spot(100.0, 100.0)), 20.0, 1.0), 0, 1f, null, w to h)
        assertEquals(60_000 - PI * 400, area(m), 90.0)
        val back = brushes.mask(m, Stroke(listOf(Spot(100.0, 100.0)), 30.0, 1.0), 255, 1f, null, w to h)
        assertEquals(60_000.0, area(back), 1.0)
    }
}
