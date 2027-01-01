package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EditsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun picture(id: String, w: Int = 100, h: Int = 50, place: Affine = STILL, clipped: Boolean = false) = Layer(id, id, Picture(PixelRef("$id.px", w, h), place), clipped = clipped)
    private fun ids(p: PhotoProject) = p.layers.map { it.id }

    @Test fun undoHasNoLimitAndForgetsTheFutureOnlyWithANewStep() {
        val start = PhotoProject(100, 100, listOf(picture("a")))
        var h = History(start)
        repeat(5000) { h = h.add(h.now.copy(width = 200 + it)) }
        repeat(5000) { h = h.undo() }
        assertEquals(start, h.now)
        assertFalse(h.canUndo)
        repeat(3) { h = h.redo() }
        assertEquals(202, h.now.width)
        assertFalse(h.add(start).canRedo)
        assertSame(h.now, h.add(h.now).now)
        assertTrue(h.add(h.now).canRedo)
    }

    @Test fun historyKnowsWhichFilesAreStillNeeded() {
        val a = PhotoProject(10, 10, listOf(picture("a")))
        val h = History(a).add(a.copy(layers = listOf(picture("b")))).add(a.copy(layers = listOf(picture("c")))).undo()
        assertEquals(setOf("a.px", "b.px", "c.px"), h.files)
    }

    @Test fun aNewLayerGoesAboveTheClippedOnes() {
        val p = PhotoProject(100, 100, listOf(picture("a"), picture("b", clipped = true), picture("c")))
        assertEquals(listOf("a", "b", "n", "c"), ids(Edits.add(p, picture("n"), "a")))
        assertEquals(listOf("a", "n", "b", "c"), ids(Edits.add(p, picture("n", clipped = true), "a")))
        assertEquals(listOf("a", "b", "c", "n"), ids(Edits.add(p, picture("n"))))
    }

    @Test fun insideAGroupLayersMoveAmongTheirNeighbours() {
        val g = Layer("g", "g", Group(listOf(picture("x"), picture("y", clipped = true))))
        val p = PhotoProject(100, 100, listOf(picture("a"), g))
        val moved = Edits.shift(p, "y", -5)
        assertEquals(listOf("y", "x"), (moved.find("g")!!.content as Group).layers.map { it.id })
        assertFalse(moved.find("y")!!.clipped)
        assertEquals(p, Edits.shift(p, "a", -1))
        assertEquals(listOf("g", "a"), ids(Edits.shift(p, "a", 1)))
        assertEquals(1, (Edits.remove(p, "x").find("g")!!.content as Group).layers.size)
        val two = Edits.duplicate(p, "g", "copia")
        assertEquals(two.all.size, two.all.map { it.id }.toSet().size)
        // l'ultima immagine non si può togliere
        val one = PhotoProject(100, 100, listOf(picture("a")))
        assertEquals(one, Edits.remove(one, "a"))
    }

    @Test fun cropAndResizeMoveEveryLayerAndItsMask() {
        val l = picture("a", place = Affine.move(10.0, 20.0)).copy(mask = Mask(PixelRef("m.px", 100, 50)))
        val p = Edits.crop(PhotoProject(100, 100, listOf(l)), Box(5.0, 10.0, 55.0, 90.0))
        assertEquals(50 to 80, p.width to p.height)
        assertEquals(5.0 to 10.0, (p.layers[0].content as Picture).place.let { it.c to it.f })
        assertEquals(-5.0, p.layers[0].mask!!.place.c, 1e-9)
        val r = Edits.resize(p, 100, 160)
        assertEquals(2.0, (r.layers[0].content as Picture).place.zoom, 1e-9)
        assertEquals(20.0, (r.layers[0].content as Picture).place.f, 1e-9)
    }

    @Test fun snapsToTheCenterAndTheEdges() {
        val p = PhotoProject(200, 100, listOf(picture("a")))
        val s = Edits.snap(p, Box(47.0, 3.0, 147.0, 53.0), 5.0)
        assertEquals(3.0, s.dx, 1e-9)
        assertEquals(100.0, s.x!!, 1e-9)
        assertEquals(-3.0, s.dy, 1e-9)
        assertEquals(0.0, s.y!!, 1e-9)
        assertNull(Edits.snap(p, Box(20.0, 10.0, 90.0, 40.0), 5.0).x)
        val c = Edits.centered(p, 1000, 1000)
        assertEquals(0.08, c.zoom, 1e-9)
    }

    @Test fun aMirroredPictureTurnsTheSameWay() {
        val flip = Affine(-1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        for (d in listOf(-170.0, -30.0, 0.0, 45.0, 90.0, 180.0)) {
            val t = Affine.turn(d, 0.0, 0.0)
            assertEquals(d, t.degrees, 1e-6)
            assertEquals(d, flip.then(t).degrees, 1e-6)
        }
        assertEquals(0.0, flip.degrees, 0.0)
        assertEquals(180.0, kotlin.math.abs(Affine(1.0, 0.0, 0.0, 0.0, -1.0, 0.0).degrees), 1e-6)
    }

    @Test fun aTouchTakesTheTopmostLayerWithSomethingThere() {
        val store = PixelStore(folder.newFolder("tocco"))
        fun full(id: String, w: Int, h: Int, x: Int, y: Int, color: (Int) -> Int = { -1 }) = Layer(id, id, Picture(store.create(w, h, IntArray(w * h) { color(it % w) }), moved(x, y)))
        val ground = full("a", 100, 100, 0, 0)
        // a sinistra è trasparente
        val half = full("b", 40, 40, 10, 10) { if (it < 20) 0 else -1 }
        val mask = Mask(store.create(100, 100, IntArray(10_000) { if (it / 100 < 30) 0 else 255 }, 1))
        fun hit(layers: List<Layer>, x: Int, y: Int) = store.hit(PhotoProject(100, 100, layers), x + 0.5, y + 0.5)?.id
        assertEquals("a", hit(listOf(ground, half), 15, 20))
        assertEquals("b", hit(listOf(ground, half), 35, 20))
        assertEquals("a", hit(listOf(ground, half.copy(mask = mask)), 35, 20))
        assertEquals("b", hit(listOf(ground, half.copy(mask = mask)), 35, 40))
        assertEquals("b", hit(listOf(ground, half.copy(mask = mask.copy(on = false))), 35, 20))
        assertEquals("a", hit(listOf(ground, half.copy(visible = false)), 35, 20))
        assertEquals("a", hit(listOf(ground, half.copy(locked = true)), 35, 20))
        assertNull(hit(listOf(ground.copy(locked = true)), 5, 5))
        // fuori dall'immagine non c'è niente, anche se un livello sporge
        assertNull(hit(listOf(full("e", 200, 200, 0, 0)), 150, 20))
        // le regolazioni non hanno niente da prendere
        assertEquals("b", hit(listOf(ground, half, Layer("c", "c", Adjust(Invert))), 35, 20))
        // dentro un gruppo si prende il livello, se il gruppo e la sua maschera lo fanno vedere
        val g = Layer("g", "g", Group(listOf(half)))
        assertEquals("b", hit(listOf(ground, g), 35, 20))
        assertEquals("a", hit(listOf(ground, g.copy(visible = false)), 35, 20))
        assertEquals("a", hit(listOf(ground, g.copy(mask = mask)), 35, 20))
        assertEquals("a", hit(listOf(ground, g.copy(locked = true)), 35, 20))
        // quelli agganciati si vedono solo dove c'è il loro
        val over = full("d", 100, 100, 0, 0).copy(clipped = true)
        assertEquals("d", hit(listOf(ground, half, over), 35, 20))
        assertEquals("a", hit(listOf(ground, half, over), 15, 20))
        val p = PhotoProject(100, 100, listOf(ground, g.copy(visible = false)))
        assertFalse(Edits.shown(p, "b"))
        assertTrue(Edits.shown(p, "a"))
    }

    @Test fun aPlainPhotoHasNoLayersToKeep() {
        val photo = picture("a", 100, 100)
        fun layered(vararg l: Layer) = PhotoFiles.layered(PhotoProject(100, 100, l.toList()))
        val light = Layer("l", "", Adjust(Light(0.3f)))
        assertFalse(layered(photo))
        assertFalse(layered(photo, light, light.copy(id = "m")))
        assertTrue(layered(photo, picture("b")))
        assertTrue(layered(photo.copy(mask = Mask(PixelRef("m.px", 100, 100)))))
        assertTrue(layered(photo, light.copy(mask = Mask(PixelRef("m.px", 100, 100)))))
        assertTrue(layered(Layer("g", "", Group(listOf(photo)))))
        assertTrue(layered(photo.copy(content = Picture(PixelRef("t.px", 9, 9), made = Made(Words("Ciao", 20f), STILL)))))
    }

    @Test fun onlySeeThroughPicturesAreHoled() {
        fun holed(w: Int, h: Int, place: Affine = STILL, clear: Boolean = false) = PhotoFiles.holed(PhotoProject(w, h, listOf(Layer("a", "", Picture(PixelRef("a.px", 100, 50, clear), place)))))
        assertFalse(holed(100, 50))
        assertTrue(holed(100, 50, clear = true))
        // girata di un quarto, e raddrizzata con un ritaglio che ci sta tutto
        assertFalse(holed(50, 100, Affine(0.0, -1.0, 50.0, 1.0, 0.0, 0.0)))
        assertFalse(holed(60, 30, Affine.turn(5.0, 50.0, 25.0).then(Affine.move(-20.0, -10.0))))
        // girata senza ritaglio, o più piccola del foglio: gli angoli restano vuoti
        assertTrue(holed(100, 50, Affine.turn(5.0, 50.0, 25.0)))
        assertTrue(holed(100, 80))
    }

    @Test fun curvesPassThroughTheirPointsAndNeverLeaveTheRange() {
        val k = listOf(Knot(0, 0), Knot(40, 200), Knot(60, 20), Knot(255, 255))
        val s = Spline.of(k)
        for (x in k) assertEquals(x.y / 255f, s.at(x.x / 255f), 0.002f)
        for (i in 0..1000) assertTrue(s.at(i / 1000f) in -1e-4f..1.0001f)
        for (i in 0..255) assertEquals(i / 255f, Spline.of(Curves.LINE).at(i / 255f), 0.002f)
    }

    private val every = listOf(
        Light(0.1f, -0.2f, 0.3f, -0.4f, 0.5f, -0.6f), Levels(all = Range(10, 1.5f, 240, 5, 250), blue = Range(gamma = 0.5f)), Curves(red = listOf(Knot(0, 10), Knot(100, 120), Knot(255, 240))),
        HueSaturation(Shift(10, 20, -30), List(6) { Shift(it, -it, it * 2) }), HueSaturation(Shift(210, 25, 0), colorize = true), Balance(listOf(1, 2, 3), listOf(-4, 5, 6), listOf(7, -8, 9), false),
        BlackWhite(List(6) { it * 10 }, 0xe1d3b3), Exposure(1.5f, -0.1f, 0.8f), Invert, Mixer(List(3) { r -> List(4) { r * 10 + it } }), Sharpen(0.2f, 0.7f), Blur(0.4f), Grain(0.1f, 0.9f), Vignette(-0.5f, 0.2f),
    )

    @Test fun aDraftComesBackAsItWas() {
        val drafts = Drafts(folder.newFolder("photo-edit"))
        val pixels = PixelStore(drafts.folder("one")).use { it.create(4, 3, IntArray(12) { i -> i * 0x01010101 }) }
        val gray = PixelStore(drafts.folder("one")).use { it.create(4, 3, IntArray(12) { i -> i }, 1) }
        val base = Layer("a", "Una «foto»", Picture(pixels, Affine(0.5, 0.1, 3.0, -0.1, 0.5, 7.25)), 0.35f, Blend.SOFT_LIGHT, visible = false, locked = true, mask = Mask(gray, Affine.move(1.0, 2.0), 255, false))
        val p = PhotoProject(40, 30, listOf(base, Layer("g", "gruppo", Group(every.mapIndexed { i, x -> Layer("$i", "", Adjust(x), clipped = i % 2 == 1) }, through = false))), wide = true, density = 300f)
        val info = DraftInfo("Mare", PhotoPlace("/storage/a.psd", "/storage"), PhotoPlace(null, document = "d", item = "i"), SaveFormat.PSD, "12-34", setOf(Lost.TEXT, Lost.LOOK), changed = true, exif = true)
        drafts.save("one", p, info)
        assertEquals("one", drafts.last())
        assertEquals(p to info, drafts.load("one"))
        // coi punti che mancano non si può riprendere, e una cartella a metà si butta
        File(drafts.folder("one"), pixels.name).delete()
        assertNull(drafts.load("one"))
        File(drafts.folder("two"), "x").also { it.parentFile!!.mkdirs() }.writeText("x")
        drafts.tidy(emptySet())
        assertFalse(drafts.folder("two").exists())
        assertTrue(drafts.folder("one").exists())
        drafts.delete("one")
        assertNull(drafts.last())
    }

    @Test fun neutralAdjustmentsChangeNoColor() {
        for (a in listOf(Light(), Levels(), Curves(), HueSaturation(), Balance(), Exposure(), Mixer())) assertTrue("$a", a.neutral)
        for (a in every) assertFalse("$a", a.neutral)
    }

    @Test fun piuLivelliInsieme() {
        val p = PhotoProject(100, 50, listOf(picture("a"), picture("b"), picture("c", clipped = true), picture("d")))
        // in mezzo c'è un altro livello, o quello in basso è agganciato a chi resta fuori
        assertEquals(null, Edits.together(p, setOf("a", "d")))
        assertEquals(null, Edits.together(p, setOf("c", "d")))
        assertEquals(null, Edits.together(p, setOf("a")))
        // gli agganciati seguono la loro base
        assertEquals(listOf("a", "b", "c"), Edits.together(p, setOf("a", "b"))!!.map { it.id })
        val grouped = Edits.group(p, Edits.together(p, setOf("a", "b"))!!, "g", "g")
        assertEquals(listOf("g", "d"), ids(grouped))
        assertEquals(listOf("g"), Edits.picked(grouped, setOf("g", "a")))
        assertEquals(null, Edits.together(grouped, setOf("a", "d")))
        assertEquals(p, Edits.ungroup(grouped, "g"))
        assertEquals(listOf("d"), ids(Edits.remove(p, setOf("a", "b", "c"))))
        assertEquals("almeno uno resta", p, Edits.remove(p, setOf("a", "b", "c", "d")))
    }

    @Test fun dentroEFuoriDaUnGruppo() {
        val g = Layer("g", "g", Group(listOf(picture("x"), picture("y", clipped = true))))
        val p = PhotoProject(100, 50, listOf(picture("a"), g, picture("b")))
        fun inside(q: PhotoProject) = (q.find("g")!!.content as Group).layers
        val into = Edits.into(p, "a", "g")
        assertEquals(listOf("g", "b"), ids(into))
        assertEquals(listOf("x", "y", "a"), inside(into).map { it.id })
        assertEquals("un gruppo non entra in sé stesso", p, Edits.into(p, "g", "g"))
        val out = Edits.out(p, "x")
        assertEquals(listOf("a", "g", "x", "b"), ids(out))
        assertEquals("rimasto in fondo non è più agganciato", false, inside(out).single().clipped)
        assertEquals("vuoto se ne va", listOf("a", "y", "x", "b"), ids(Edits.out(out, "y")))
        assertEquals(p, Edits.out(p, "a"))
    }
}
