package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.vision.CutoutEngine
import net.maxeo.casadoc.vision.Dot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.hypot

/** Lo scontorno con un modello finto, che conosce due cerchi: il primo a sinistra, il secondo a destra. */
class CuttingTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: PixelStore

    @Before fun start() { store = PixelStore(folder.newFolder("punti")) }
    @After fun end() = store.close()

    private val w = 400
    private val h = 200
    private val left = Dot(0.25f, 0.5f)
    private val right = Dot(0.75f, 0.5f)
    private val sky = Dot(0.5f, 0.05f)
    private fun color(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)

    private fun circle(c: Dot) = FloatArray(CutoutEngine.SIDE * CutoutEngine.SIDE) { i ->
        val x = (i % CutoutEngine.SIDE + 0.5f) / CutoutEngine.SIDE
        val y = (i / CutoutEngine.SIDE + 0.5f) / CutoutEngine.SIDE
        // la foto è larga il doppio, e il modello la vede stirata
        if (hypot((x - c.x) * w, (y - c.y) * h) < 50) 1f else 0.2f
    }

    private val circles by lazy { mapOf(left to circle(left), right to circle(right)) }
    private fun thing(at: Dot, without: List<Dot>) = (circles[at] ?: FloatArray(CutoutEngine.SIDE * CutoutEngine.SIDE) { 0.1f }).takeIf { at !in without } ?: FloatArray(CutoutEngine.SIDE * CutoutEngine.SIDE)

    private val photo by lazy { Layer("a", "a", Picture(store.create(w, h, IntArray(w * h) { i ->
        if (listOf(left, right).any { hypot(i % w + 0.5 - it.x * w, i / w + 0.5 - it.y * h) < 50 }) color(250, 240, 30) else color(20, 60, 120)
    }))) }
    private val project by lazy { PhotoProject(w, h, listOf(photo)) }
    private fun tapped(at: Dot, keep: Boolean, now: IntArray? = null, before: Cut? = null) = Cutting.tapped(Cutting.source(project, photo), w, h, now, before, CutTap(at, keep), ::thing)
    private fun IntArray.at(d: Dot) = this[(d.y * h).toInt() * w + (d.x * w).toInt()]

    @Test fun aTapKeepsThatThingAndTheHazeGoesAway() {
        val (m, _) = tapped(left, true)!!
        assertEquals(255, m.at(left))
        assertEquals(0, m.at(right))
        // sotto un terzo il modello non è sicuro: niente aloni
        assertEquals(0, m.at(sky))
        assertEquals(Math.PI * 2500, m.sumOf { it } / 255.0, 200.0)
        assertNull(tapped(sky, true))
    }

    /** Fra due soggetti il modello non sa scegliere: niente maschera a metà, e il pulsante cerca lì intorno. */
    @Test fun aHazeIsNotASubject() {
        val haze = FloatArray(CutoutEngine.SIDE * CutoutEngine.SIDE) { if (it % 5 == 0) 0.9f else 0.6f }
        val none = FloatArray(haze.size)
        val gap = Dot(0.5f, 0.5f)
        assertNull(Cutting.tapped(Cutting.source(project, photo), w, h, null, null, CutTap(gap, true)) { _, _ -> haze })
        assertEquals(Dot(0.65f, 0.5f), Cutting.middle { at, _ -> if (at == gap) haze else if (at.x > 0.6f) circle(right) else none })
        assertEquals(gap, Cutting.middle { _, _ -> circle(right) })
        assertNull(Cutting.middle { _, _ -> none })
    }

    @Test fun moreTapsAddAndRemove() {
        val (one, a) = tapped(left, true)!!
        val (two, b) = tapped(right, true, one, a)!!
        assertEquals(listOf(255, 255), listOf(two.at(left), two.at(right)))
        val (three, _) = tapped(right, false, two, b)!!
        assertEquals(listOf(255, 0), listOf(three.at(left), three.at(right)))
    }

    @Test fun theBrushCountsMoreThanTheModel() {
        val (one, a) = tapped(left, true)!!
        val brushed = one.copyOf()
        val hidden = Dot(0.22f, 0.5f)
        for (y in 0 until h) for (x in 0 until w) if (x in 80..95) brushed[y * w + x] = 0 else if (y < 5) brushed[y * w + x] = 255
        val (two, b) = tapped(right, true, brushed, a)!!
        assertEquals(listOf(255, 255, 0), listOf(two.at(left), two.at(right), two.at(hidden)))
        assertEquals(255, two[2 * w + 200])
        // vale anche al tocco dopo ancora
        val (three, _) = tapped(right, false, two, b)!!
        assertEquals(listOf(255, 0, 0, 255), listOf(three.at(left), three.at(right), three.at(hidden), three[2 * w + 200]))
        // ma se si tocca proprio lì, torna
        assertEquals(255, tapped(left, true, brushed, a)!!.first.at(hidden))
    }

    @Test fun aMaskFromBeforeIsUsedNotLost() {
        // tutto visibile tranne la metà destra
        val half = IntArray(w * h) { if (it % w < w / 2) 255 else 0 }
        val inside = tapped(left, true, half)!!.first
        assertEquals(listOf(255, 0, 0), listOf(inside.at(left), inside.at(right), inside[2 * w + 20]))
        val added = tapped(right, true, half)!!.first
        assertEquals(listOf(255, 255, 255), listOf(added.at(left), added.at(right), added[2 * w + 20]))
        val less = tapped(left, false, half)!!.first
        assertEquals(listOf(0, 0, 255), listOf(less.at(left), less.at(right), less[2 * w + 20]))
    }

    private fun cut() = project.copy(layers = listOf(photo.copy(mask = Cutting.mask(project, store.create(w, h, tapped(left, true)!!.first, 1)))))

    @Test fun theMaskLandsOnATurnedPhoto() {
        // la foto è girata di un quarto e ridotta: il modello la vede dritta com'è sullo schermo, e la maschera ne segue i punti
        val turned = PhotoProject(200, 400, listOf(Layer("a", "a", Picture(photo.let { (it.content as Picture).pixels }, Affine.turn(90.0, 0.0, 0.0).then(Affine.move(200.0, 0.0))))))
        val seen = Cutting.drawn(Cutting.source(turned, turned.layers[0]), 100, 200, FlatDrawing(store))
        assertEquals(color(250, 240, 30), seen[50 * 100 + 50])
        assertEquals(color(20, 60, 120), seen[100 * 100 + 50])
        val m = Cutting.mask(turned, store.create(100, 200, IntArray(100 * 200) { if (it / 100 < 100) 255 else 0 }, 1))
        val rows = store.maskRows(m, 0, 0, 200, 400)
        assertEquals(listOf(255, 0), listOf(rows[100 * 200 + 100], rows[300 * 200 + 100]))
    }

    @Test fun backdropsReplaceEachOther() {
        val p = cut()
        assertTrue(PhotoFiles.holed(p) && PhotoFiles.cutOut(p))
        val white = Cutting.put(p, "a", Cutting.color(store, p, "a", "Sfondo", 0xff8000))
        assertEquals(listOf(Cutting.Behind.COLOR, 0xff8000), Cutting.behind(white, "a").let { listOf(Cutting.kind(it), Cutting.colorOf(it)) })
        assertFalse(PhotoFiles.holed(white))
        val drawn = FlatDrawing(store).whole(white)
        assertEquals(color(255, 128, 0), drawn[100 * w + 300])
        assertEquals(color(250, 240, 30), drawn[100 * w + 100])
        val tall = store.create(100, 300, IntArray(30_000) { color(1, 2, 3) })
        val other = Cutting.put(white, "a", Cutting.photo(white, "a", "Sfondo", tall))
        assertEquals(2, other.layers.size)
        assertEquals("a", other.layers.last().id)
        // riempie tutto
        assertFalse(PhotoFiles.holed(other))
        val blurred = Cutting.put(other, "a", Cutting.blurred(store, other, "a", "Sfondo", 0.5f, FlatDrawing(store)))
        assertEquals(Cutting.Behind.BLUR, Cutting.kind(Cutting.behind(blurred, "a")))
        assertEquals(Blur(0.5f), Cutting.soft(blurred, "a")!!.adjustment)
        assertFalse("sotto c'è la foto intera", PhotoFiles.holed(blurred))
        assertEquals(p, Cutting.put(blurred, "a", null))
        // scegliendo lo sfondo si scontorna ancora la foto
        for (id in blurred.all.map { it.id }) assertEquals("a", Cutting.target(blurred, id)!!.id)
        assertEquals("a", Cutting.target(blurred, null)!!.id)
    }

    /** Dietro allo sfocato non resta il soggetto, che farebbe un alone. */
    @Test fun nothingOfTheSubjectIsLeftBehindTheBlur() {
        val both = project.copy(layers = listOf(photo.copy(mask = Cutting.mask(project, store.create(w, h, tapped(left, true)!!.first, 1)))))
        val p = Cutting.put(both, "a", Cutting.blurred(store, both, "a", "Sfondo", 0.5f, FlatDrawing(store)))
        fun ground(q: PhotoProject) = (Cutting.behind(q, "a")!!.content as Group).layers.filter { it.adjustment == null }.let { FlatDrawing(store).whole(PhotoProject(w, h, it)) }
        val under = ground(p)
        for (y in 0 until h) for (x in 0 until w / 2) assertTrue("$x $y", apart(color(20, 60, 120), under[y * w + x]) <= 2)
        // l'altro cerchio non è stato scelto: è sfondo anche lui
        assertEquals(color(250, 240, 30), under[100 * w + 300])
        // aggiungendo anche quello, sparisce da dietro
        val more = Edits.update(p, "a") { it.copy(mask = Cutting.mask(p, store.create(w, h, IntArray(w * h) { i -> if (hypot(i % w - 300.0, i / w - 100.0) < 50 || hypot(i % w - 100.0, i / w - 100.0) < 50) 255 else 0 }, 1))) }
        val followed = Cutting.follow(store, p, more) { FlatDrawing(store) }
        assertTrue(ground(followed).all { apart(color(20, 60, 120), it) <= 2 })
        assertSame(p, Cutting.follow(store, p, p) { error("non serve") })
    }

    @Test fun clippedColorsComeAlongAndTheOrderIsKept() {
        val colors = Layer("c", "Luce", Adjust(Light(0.4f)), clipped = true)
        val p = cut().let { it.copy(layers = it.layers + colors) }
        val blurred = Cutting.put(p, "a", Cutting.blurred(store, p, "a", "Sfondo", 0.5f, FlatDrawing(store)))
        assertEquals(listOf("a", "c"), blurred.layers.drop(1).map { it.id })
        assertNotNull((blurred.layers[0].content as Group).layers.find { it.adjustment == Light(0.4f) && !it.clipped })
        // uno agganciato a un altro: lo sfondo va sotto a tutti e due
        val pair = PhotoProject(w, h, listOf(Layer("base", "", photo.content), photo.copy(clipped = true)))
        assertEquals(listOf("base", "a"), Cutting.put(pair, "a", Cutting.color(store, pair, "a", "", 0)).layers.drop(1).map { it.id })
    }

    @Test fun historyRemembersEveryStep() {
        val (second, third) = cut() to cut()
        val h = History(project).add(second).add(third)
        assertEquals(listOf(second, project), h.before.toList())
        assertEquals(listOf(project), h.undo().before.toList())
    }
}
