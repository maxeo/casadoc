package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.PsdDecoder
import net.maxeo.casadoc.photoedit.psd.PsdOpener
import net.maxeo.casadoc.photoedit.psd.PsdTooLarge
import net.maxeo.casadoc.photoedit.psd.PsdWriter
import net.maxeo.casadoc.retouch.Affine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/** PSD fatti da un altro programma, con tutto quello che può esserci dentro, e i nostri riaperti. */
class PsdFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: PixelStore
    private lateinit var drawing: FlatDrawing

    @Before fun start() {
        store = PixelStore(folder.newFolder("punti"))
        drawing = FlatDrawing(store)
    }

    private fun sample(name: String) = folder.newFile(name).apply { writeBytes(PsdFilesTest::class.java.getResourceAsStream("/photoedit/$name")!!.readBytes()) }
    private fun open(name: String) = PsdOpener(sample(name), store).open()
    private fun points(r: PixelRef) = store.read(r, 0, 0, 0, r.width, r.height)

    /** La differenza più grande, e quella media, fra i livelli messi insieme qui e l'immagine composta che c'è nel file. */
    private fun difference(o: Opened): Pair<Int, Double> {
        val (a, b) = drawing.whole(o.project) to points(o.whole!!)
        val d = a.indices.map { apart(a[it], b[it]) }
        return d.max() to d.average()
    }

    @Test fun `le regolazioni degli altri danno gli stessi colori`() {
        val kinds = mapOf("levels" to Levels::class, "curves" to Curves::class, "hue" to HueSaturation::class, "bands" to HueSaturation::class, "colorize" to HueSaturation::class, "balance" to Balance::class,
            "balancekeep" to Balance::class, "bw" to BlackWhite::class, "bwtint" to BlackWhite::class, "exposure" to Exposure::class, "mixer" to Mixer::class, "invert" to Invert::class, "bright" to Curves::class, "brightlegacy" to Curves::class)
        val wrong = kinds.mapNotNull { (name, kind) ->
            val o = open("$name.psd")
            assertEquals(name, kind, o.project.layers.last().adjustment!!::class)
            assertEquals(name, emptySet<Lost>(), o.lost)
            val (most, mean) = difference(o)
            // il cubo dei colori arrotonda un poco dove le tinte girano in fretta
            "$name $most $mean".takeIf { most > (if (kind == HueSaturation::class || kind == BlackWhite::class) 9 else 4) || mean > (if (name == "bright") 2.2 else 0.8) }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `gruppi, maschere e agganci si aprono come sono`() {
        for (name in listOf("groups.psd", "groups.psb")) {
            val o = open(name)
            assertEquals(emptySet<Lost>(), o.lost)
            val (ground, sun, strip, group) = o.project.layers
            assertEquals(listOf("Background", "Sole è", "Striscia", "Gruppo"), o.project.layers.map { it.name })
            assertEquals(320 to 200, (ground.content as Picture).pixels.let { it.width to it.height })
            assertEquals(0.8f, sun.opacity, 0.003f)
            assertTrue(strip.clipped)
            assertEquals(Blend.MULTIPLY, strip.blend)
            val inside = group.content as Group
            assertTrue(inside.through)
            assertEquals(0.7f, group.opacity, 0.003f)
            assertEquals(listOf(Blend.SCREEN, Blend.NORMAL), inside.layers.map { it.blend })
            assertNotNull(inside.layers[0].mask)
            assertEquals(Curves::class, inside.layers[1].adjustment!!::class)
            difference(o).let { (most, mean) -> assertTrue("$name $most $mean", most <= 3 && mean < 1) }
        }
    }

    @Test fun `gli altri modi di colore diventano rgb e lo si dice`() {
        for ((name, lost) in mapOf("small16.psd" to setOf(Lost.DEPTH), "cmyk.psd" to setOf(Lost.COLORS), "smalllab.psd" to setOf(Lost.COLORS), "groupsgrayscale.psd" to emptySet())) {
            val o = open(name)
            assertEquals(name, lost, o.lost)
            assertEquals(name, 4, o.project.layers.size)
            val (most, mean) = difference(o)
            assertTrue("$name $most $mean", mean < (if (name == "small16.psd") 1.0 else 12.0))
        }
    }

    @Test fun `testo ed effetti restano da vedere, e l'aspetto è quello del file`() {
        val o = open("extras.psd")
        assertEquals(setOf(Lost.TEXT, Lost.EFFECTS, Lost.SHAPES, Lost.ADJUSTMENTS), o.lost)
        val c = o.checked(store, drawing, "Com'era")
        assertTrue(Lost.LOOK in c.lost)
        assertEquals("Com'era", c.project.layers.last().name)
        assertEquals(0, difference(c).first)
        // tutto quello che si sa leggere non ha bisogno di niente in cima
        val whole = open("groups.psd")
        assertEquals(whole.project.layers.size, whole.checked(store, drawing, "Com'era").project.layers.size)
    }

    @Test fun `le righe sottili di una piantina non sembrano un'immagine diversa`() {
        val (w, h) = 1501 to 1099
        val lines = picture(w, h) { x, y -> if (x % 5 == 0 || y % 7 == 0) color(0, 0, 0) else color(255, 255, 255) }
        val p = PhotoProject(w, h, listOf(Layer("a", "Piantina", Picture(lines))))
        assertEquals(p, Opened(p, emptySet(), picture(w, h) { x, y -> if (x % 5 == 0 || y % 7 == 0) color(0, 0, 0) else color(255, 255, 255) }).checked(store, drawing, "Com'era").project)
        // una parte che manca davvero si dice ancora
        val other = Opened(p, emptySet(), picture(w, h) { x, y -> if (x < 300 && y < 300) color(200, 0, 0) else if (x % 5 == 0 || y % 7 == 0) color(0, 0, 0) else color(255, 255, 255) }).checked(store, drawing, "Com'era")
        assertEquals(setOf(Lost.LOOK), other.lost)
    }

    // ---------------------------------------------------------------- i nostri

    private fun picture(w: Int, h: Int, color: (Int, Int) -> Int) = store.create(w, h, IntArray(w * h) { color(it % w, it / w) })
    private fun color(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)

    private fun project(): PhotoProject {
        val ground = picture(90, 70) { x, y -> color(x * 2, y * 3, 120) }
        val spot = picture(40, 30) { x, y -> color(250, x * 6, y * 8, if ((x - 20) * (x - 20) + (y - 15) * (y - 15) < 180) 255 else x) }
        val soft = store.create(90, 70, IntArray(90 * 70) { it % 90 * 255 / 89 }, 1)
        return PhotoProject(90, 70, listOf(
            Layer("a", "Sfondo", Picture(ground), locked = true),
            Layer("b", "Macchia girata", Picture(spot, Affine.scale(1.3).then(Affine.turn(20.0, 10.0, 10.0)).then(moved(20, 5))), opacity = 0.8f, blend = Blend.MULTIPLY),
            Layer("c", "Colori", Adjust(Light(light = 0.3f, saturation = -0.4f)), opacity = 0.6f, mask = Mask(soft)),
            Layer("d", "Gruppo «è»", Group(listOf(Layer("e", "Dentro", Picture(spot, moved(-5, 20))), Layer("f", "", Adjust(Balance(midtones = listOf(30, 0, -30))), clipped = true)), through = false), opacity = 0.5f),
            Layer("g", "Nascosto", Picture(spot, moved(60, 50)), visible = false),
        ), density = 300f)
    }

    private fun written(p: PhotoProject, name: String = "nostro.psd") = folder.newFile(name).also { PsdWriter(store, drawing, folder.root, name.endsWith("psb")).write(p, it) }

    @Test fun `un psd scritto qui si riapre uguale, con tutto ancora modificabile`() = same("nostro.psd")
    @Test fun `anche un psb`() = same("nostro.psb")

    private fun same(name: String) {
        val p = project()
        val f = written(p, name)
        assertEquals(name.takeLast(3), SaveFormat.ofLayers(f)?.extension)
        val o = PsdOpener(f, store).open()
        assertNull(o.whole)
        // cambiano solo i nomi dei file coi punti
        val names = HashMap<String, String>()
        fun same(a: Layer, b: Layer): Layer = b.copy(content = when (val c = b.content) {
            is Picture -> c.copy(pixels = c.pixels.copy(name = (a.content as Picture).pixels.name)).also { names[it.pixels.name] = c.pixels.name; assertTrue(points(it.pixels).contentEquals(points(c.pixels))) }
            is Group -> c.copy(layers = c.layers.mapIndexed { i, l -> same((a.content as Group).layers[i], l) })
            is Adjust -> c
        }, mask = b.mask?.let { it.copy(pixels = it.pixels.copy(name = a.mask!!.pixels.name)) })
        assertEquals(p, o.project.copy(layers = o.project.layers.mapIndexed { i, l -> same(p.layers[i], l) }))
        assertTrue(drawing.whole(p).contentEquals(drawing.whole(o.project)))
    }

    @Test fun `cambiato da un altro programma valgono i suoi livelli`() {
        val p = project()
        val file = written(p)
        // l'opacità di un livello, cambiata nel file come farebbe un altro
        RandomAccessFile(file, "rw").use { f ->
            val all = ByteArray(f.length().toInt()).also(f::readFully)
            val at = String(all, Charsets.ISO_8859_1).indexOf("8BIMmul ")
            f.seek(at + 8L)
            f.write(255)
        }
        val o = PsdOpener(file, store).open()
        assertNotNull(o.whole)
        assertEquals(1f, o.project.layers[1].opacity, 0f)
        assertEquals(listOf("Sfondo", "Macchia girata", "Colori", "Gruppo «è»", "Nascosto"), o.project.layers.map { it.name })
        assertTrue(o.project.layers[0].locked)
        assertTrue(!o.project.layers[4].visible)
        assertEquals(300f, o.project.density, 0f)
    }

    @Test fun `per gli altri programmi l'aspetto è lo stesso`() {
        val p = project()
        val file = written(p)
        // senza i nostri dati in fondo restano i livelli che vedono tutti
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 1) }
        val o = PsdOpener(file, store).open()
        val (now, was, whole) = listOf(drawing.whole(o.project), drawing.whole(p), points(o.whole!!))
        assertTrue(now.indices.maxOf { apart(now[it], was[it]) }.let { "$it" }, now.indices.maxOf { apart(now[it], was[it]) } <= 4)
        assertTrue(now.indices.maxOf { apart(whole[it], was[it]) } <= 1)
        // e il visore dell'app legge l'immagine composta
        val seen = Input(file).use { Decoders.decode(PsdDecoder, it, { null }) }
        assertEquals(90 to 70, seen.width to seen.height)
    }

    /** I livelli che vedono gli altri programmi, e quanto l'aspetto è lontano da quello di qui. */
    private fun forOthers(p: PhotoProject, name: String): Pair<PhotoProject, Int> {
        val file = written(p, name)
        assertEquals(p.all.map { it.adjustment }, PsdOpener(file, store).open().project.all.map { it.adjustment })
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 1) }
        val o = PsdOpener(file, store).open().project
        val (now, was) = drawing.whole(o) to drawing.whole(p)
        return o to now.indices.maxOf { apart(now[it], was[it]) }
    }

    /** I blocchi di tutti i livelli di [file], col livello, il nome del blocco e i suoi dati; ogni livello deve finire dove dice. */
    private fun blocks(file: File): List<Pair<String, ByteArray>> {
        val b = file.readBytes()
        val d = java.nio.ByteBuffer.wrap(b)
        var p = 30 + d.getInt(26)
        p += 4 + d.getInt(p) + 8
        val out = ArrayList<Pair<String, ByteArray>>()
        val count = kotlin.math.abs(d.getShort(p).toInt())
        p += 2
        repeat(count) {
            p += 18 + d.getShort(p + 16) * 6
            val end = p + 16 + d.getInt(p + 12)
            var q = p + 16
            q += 4 + d.getInt(q)
            q += 4 + d.getInt(q)
            // il nome corto riempie quattro byte per volta
            q += (b[q].toInt() + 4) / 4 * 4
            while (q < end) {
                assertEquals("8BIM", String(b, q, 4, Charsets.ISO_8859_1))
                val size = d.getInt(q + 8)
                out += String(b, q + 4, 4, Charsets.ISO_8859_1) to b.copyOfRange(q + 12, q + 12 + size)
                q += 12 + size
            }
            assertEquals(end, q)
            p = end
        }
        return out
    }

    /** I punti dei quattro canali e quelli della copia in fondo al blocco. */
    private fun counts(curve: ByteArray): List<Int> {
        val d = java.nio.ByteBuffer.wrap(curve)
        var p = 7
        val out = ArrayList<Int>()
        fun channel() = d.getShort(p).toInt().let { out += it; p += 2 + it * 4 }
        repeat(4) { channel() }
        p += 10
        repeat(4) { p += 2; channel() }
        return out
    }

    @Test fun `tutti i blocchi di un livello sono lunghi multipli di quattro`() {
        val all = listOf(Levels(), Curves(all = listOf(Knot(0, 0), Knot(90, 120), Knot(255, 255))), Curves(red = listOf(Knot(0, 9), Knot(80, 60), Knot(120, 130), Knot(255, 255))), HueSaturation(), HueSaturation(colorize = true), Balance(), BlackWhite(), BlackWhite(tint = 0x80a0c0), Exposure(0.4f), Invert, Mixer(), Light(0.3f, warmth = 0.5f, saturation = 0.4f))
        val ground = picture(20, 10) { x, y -> color(x * 9, y * 9, 40) }
        // nomi di ogni lunghezza, anche con lettere che nel nome corto non ci sono
        for (n in 0..9) {
            val name = "Àbcdefghi".take(n)
            val p = PhotoProject(20, 10, listOf(Layer("a", name, Picture(ground), locked = true)) + all.mapIndexed { i, a -> Layer("l$i", name + "x".repeat(i % 4), Adjust(a), visible = false) } + Layer("g", name, Group(listOf(Layer("b", name, Picture(ground))))))
            val found = blocks(written(p, "blocchi$n.psd"))
            assertEquals(emptyList<String>(), found.filter { it.second.size % 4 != 0 }.map { it.first })
            assertTrue(found.map { it.first }.toSet().containsAll(setOf("luni", "lspf", "lsct", "levl", "curv", "hue2", "blnc", "blwh", "expA", "nvrt", "mixr")))
        }
    }

    private val special = listOf(Blend.BURN, Blend.LINEAR_BURN, Blend.DODGE, Blend.ADD, Blend.VIVID_LIGHT, Blend.LINEAR_LIGHT, Blend.HARD_MIX, Blend.DIFFERENCE)

    @Test fun `opacità e riempimento non sono la stessa cosa in otto fusioni`() {
        val o = open("fills.psd")
        assertEquals(special + special, o.project.layers.drop(1).map { it.blend })
        assertEquals(List(8) { 1f to 77 / 255f } + List(8) { 77 / 255f to 1f }, o.project.layers.drop(1).map { it.opacity to it.fill })
        val (a, b) = drawing.whole(o.project) to points(o.whole!!)
        val d = a.indices.map { apart(a[it], b[it]) }
        // dove Luce vivida e Miscela dura saltano da un colore all'altro un arrotondamento basta a cambiare punto
        assertTrue("${d.average()}", d.count { it > 2 } < 8 && d.average() < 0.6)
    }

    @Test fun `il colore nell'elenco si conserva, anche per gli altri programmi`() {
        val picture = Picture(store.create(8, 8, IntArray(64) { -1 }))
        val p = PhotoProject(8, 8, listOf(Layer("a", "a", picture), Layer("g", "g", Group(listOf(Layer("b", "b", picture, tag = 11))), tag = 5)))
        val file = written(p, "colori.psd")
        fun tags(o: Opened) = o.project.all.associate { it.name to it.tag }
        val all = mapOf("a" to 0, "b" to 11, "g" to 5)
        assertEquals(all, tags(PsdOpener(file, store).open()))
        // senza i nostri dati in fondo restano quelli dei livelli
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 1) }
        assertEquals(all, tags(PsdOpener(file, store).open()))
    }

    @Test fun `opacità e riempimento si riscrivono come stavano`() {
        val ground = picture(48, 40) { x, y -> color(x * 5, 255 - x * 5, y * 6) }
        val spot = picture(20, 20) { x, y -> color(x * 12, y * 12, 200, if (x > 15) 120 else 255) }
        val lights = special.flatMapIndexed { i, b -> listOf(Layer("o$i", "", Picture(spot, moved(i * 4, 0)), opacity = 0.4f, blend = b), Layer("f$i", "", Picture(spot, moved(i * 4, 21)), blend = b, fill = 0.4f)) } +
            Layer("n", "", Picture(spot, moved(-5, 10)), opacity = 0.8f, fill = 0.4f)
        val p = PhotoProject(48, 40, listOf(Layer("a", "", Picture(ground))) + lights)
        assertEquals(p, ProjectJson.read(ProjectJson.write(p)))
        val file = written(p)
        assertEquals(p.layers.map { Math.round(it.fill * 255) }, blocks(file).filter { it.first == "iOpa" }.map { it.second[0].toInt() and 255 })
        val (o, most) = forOthers(p, "altri.psd")
        assertEquals(p.layers.map { Triple(it.blend, Math.round(it.opacity * 255), Math.round(it.fill * 255)) }, o.layers.map { Triple(it.blend, Math.round(it.opacity * 255), Math.round(it.fill * 255)) })
        assertTrue("$most", most <= 1)
        // l'opacità cambiata qui non tocca il riempimento
        val changed = o.copy(layers = o.layers.map { it.copy(opacity = 0.2f) })
        assertEquals(o.layers.map { it.fill }, forOthers(changed, "cambiata.psd").first.layers.map { it.fill })
    }

    @Test fun `una curva non ha mai più di sedici punti, da dovunque arrivi`() {
        val random = java.util.Random(5)
        fun rising(n: Int): List<Knot> {
            val steps = List(n) { 0.3 + random.nextDouble() }
            return List(n) { i -> Knot(i * 255 / (n - 1), (steps.take(i + 1).sum() / steps.sum() * 255).toInt()) }
        }
        val many = List(20) { rising(17 + it % 3) }
        for (k in many) {
            val few = Spline.few(k)
            assertTrue(few.size <= 16)
            val (a, b) = Spline.of(k) to Spline.of(few)
            val far = (0..255).maxOf { kotlin.math.abs(a.at(it / 255f) - b.at(it / 255f)) * 255 }
            assertTrue("$k $far", far <= 1f)
        }
        // com'è scritta in un file: nostra, e luminosità e contrasto di un altro programma
        val ground = Layer("a", "a", Picture(picture(20, 10) { x, y -> color(x * 9, y * 9, 40) }))
        val bright = listOf("bright.psd", "brightlegacy.psd").map { open(it).project.layers.last().adjustment as Curves }
        for (c in bright) assertTrue(listOf(c.all, c.red, c.green, c.blue).all { it.size <= 16 })
        val lights = listOf(Light(1f, 1f, 1f, -1f, 1f, 1f), Light(-1f, -1f, -1f, 1f, -1f, -1f))
        val curves = many.map { Curves(all = it, blue = it) } + bright + lights
        val written = blocks(written(PhotoProject(20, 10, listOf(ground) + curves.mapIndexed { i, a -> Layer("c$i", "c", Adjust(a)) }), "curve.psd")).filter { it.first == "curv" }
        assertTrue(written.size >= curves.size)
        for ((_, b) in written) assertTrue(counts(b).all { it in 2..16 })
    }

    @Test fun `vignettatura e grana non coprono quello che c'è sotto`() {
        val ground = Layer("a", "Foto", Picture(picture(90, 70) { x, y -> color(x * 255 / 89, y * 255 / 69, 120) }))
        val spot = Layer("b", "Macchia", Picture(picture(50, 40) { x, y -> color(250, x * 5, y * 6, if (x < 10) x * 20 else 255) }, moved(30, 25)))
        val soft = Mask(store.create(90, 70, IntArray(90 * 70) { it % 90 * 255 / 89 }, 1))
        for ((i, a) in listOf(Vignette(0.8f, 0.2f), Vignette(-0.6f, 0.4f), Grain(1f, 1f), Grain(0.4f, 0.3f)).withIndex()) {
            val l = Layer("v", "Sopra", Adjust(a))
            val blend = if (a is Grain) Blend.LINEAR_LIGHT else Blend.NORMAL
            val cases = listOf(listOf(ground, l), listOf(ground, spot, l.copy(opacity = 0.6f, mask = soft)), listOf(ground, spot, l.copy(clipped = true)), listOf(ground, Layer("g", "Gruppo", Group(listOf(spot, l)), opacity = 0.5f)))
            for ((j, layers) in cases.withIndex()) {
                val (o, far) = forOthers(PhotoProject(90, 70, layers), "sopra$i$j.psd")
                assertTrue("$a $j: $far", far <= 2)
                val top = o.all.first { it.name == "Sopra" }
                assertEquals(blend, top.blend)
                assertEquals(j == 2, top.clipped)
                if (a is Vignette) assertTrue((top.content as Picture).pixels.clear)
            }
            // dove sotto è trasparente un livello sopra lo riempirebbe: lì resta l'immagine intera
            val (o, far) = forOthers(PhotoProject(90, 70, listOf(spot, l)), "vuoto$i.psd")
            assertTrue("$a: $far", far <= 1)
            assertEquals(Blend.NORMAL, o.layers.last().blend)
            assertTrue(!o.layers[0].visible)
        }
    }

    @Test fun `la trasparenza resta trasparente`() {
        val spot = picture(20, 20) { x, _ -> color(200, 40, 10, x * 13) }
        val p = PhotoProject(50, 40, listOf(Layer("a", "Solo", Picture(spot, moved(10, 10)))))
        val file = written(p)
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 1) }
        val o = PsdOpener(file, store).open()
        val was = drawing.whole(p)
        assertTrue(drawing.whole(o.project).contentEquals(was))
        val whole = points(o.whole!!)
        for (i in was.indices) {
            assertEquals(was[i] ushr 24, whole[i] ushr 24)
            assertTrue(apart(was[i], whole[i]) <= 1)
        }
    }

    @Test fun `file rotti o finti danno un errore, mai altro`() {
        val ours = written(project()).readBytes()
        val theirs = PsdFilesTest::class.java.getResourceAsStream("/photoedit/extras.psd")!!.readBytes()
        val random = java.util.Random(7)
        val file = File(folder.root, "rotto.psd")
        repeat(160) { turn ->
            val b = (if (turn % 2 == 0) ours else theirs).copyOf()
            if (turn < 40) file.writeBytes(b.copyOf(random.nextInt(b.size))) else {
                repeat(1 + turn % 6) { b[26 + random.nextInt(if (turn % 3 == 0) 6000 else b.size - 26)] = random.nextInt(256).toByte() }
                file.writeBytes(b)
            }
            try {
                val o = PsdOpener(file, store).open()
                for (l in o.project.all) (l.content as? Picture)?.let { c -> store.read(c.pixels, 0, 0, 0, 1, 1) }
            } catch (e: Exception) {
                assertTrue("$turn $e", e is java.io.IOException || e is net.maxeo.casadoc.photo.decode.PhotoException)
            }
        }
    }

    @Test(expected = PsdTooLarge::class) fun `oltre trentamila punti non si scrive`() {
        PsdWriter(store, drawing, folder.root).write(project().copy(width = 30_001), File(folder.root, "grande.psd"))
    }
}
