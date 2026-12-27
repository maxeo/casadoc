package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.xcf.XcfOpener
import net.maxeo.casadoc.photoedit.xcf.XcfWriter
import net.maxeo.casadoc.photoedit.zip.Kra
import net.maxeo.casadoc.photoedit.zip.KraOpener
import net.maxeo.casadoc.photoedit.zip.KraWriter
import net.maxeo.casadoc.photoedit.zip.Lzf
import net.maxeo.casadoc.photoedit.zip.Ora
import net.maxeo.casadoc.photoedit.zip.OraOpener
import net.maxeo.casadoc.photoedit.zip.OraWriter
import net.maxeo.casadoc.photoedit.zip.Pcraft
import net.maxeo.casadoc.photoedit.zip.PcraftOpener
import net.maxeo.casadoc.photoedit.zip.PcraftWriter
import net.maxeo.casadoc.photoedit.zip.PngReader
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.PngWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** I formati a livelli oltre al PSD: file fatti da altri, e i nostri riaperti. */
class ZipFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var store: PixelStore
    private lateinit var drawing: FlatDrawing

    @Before fun start() {
        store = PixelStore(folder.newFolder("punti"))
        drawing = FlatDrawing(store)
    }

    private fun sample(name: String) = folder.newFile(name).apply { writeBytes(ZipFilesTest::class.java.getResourceAsStream("/photoedit/$name")!!.readBytes()) }
    private fun points(r: PixelRef) = store.read(r, 0, 0, 0, r.width, r.height)
    private fun difference(o: Opened): Pair<Int, Double> {
        val (a, b) = drawing.whole(o.project) to points(o.whole!!)
        val d = a.indices.map { apart(a[it], b[it]) }
        return d.max() to d.average()
    }

    @Test fun `le regolazioni di un pcraft danno gli stessi colori`() {
        val kinds = mapOf("levels" to Levels::class, "curves" to Curves::class, "hue" to HueSaturation::class, "bands" to HueSaturation::class, "colorize" to HueSaturation::class, "balance" to Balance::class,
            "bw" to BlackWhite::class, "bwtint" to BlackWhite::class, "exposure" to Exposure::class, "mixer" to Mixer::class, "invert" to Invert::class, "bright" to Curves::class, "brightlegacy" to Curves::class)
        val wrong = kinds.mapNotNull { (name, kind) ->
            val o = PcraftOpener(sample("$name.pcraft"), store).open()
            assertEquals(name, kind, o.project.layers.last().adjustment!!::class)
            assertEquals(name, emptySet<Lost>(), o.lost)
            val (most, mean) = difference(o)
            "$name $most $mean".takeIf { most > (if (kind == HueSaturation::class || kind == BlackWhite::class) 9 else 4) || mean > (if (name == "bright") 2.2 else 0.8) }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `gruppi e maschere di un pcraft, in tutti i modi di colore`() {
        val o = PcraftOpener(sample("groups.pcraft"), store).open()
        assertEquals(emptySet<Lost>(), o.lost)
        assertEquals(listOf("Background", "Sole è", "Striscia", "Gruppo"), o.project.layers.map { it.name })
        assertTrue(o.project.layers[2].clipped)
        assertNotNull((o.project.layers[3].content as Group).layers[0].mask)
        difference(o).let { (most, mean) -> assertTrue("$most $mean", most <= 3 && mean < 1) }
        // chi ha fatto il file mostra gli inchiostri col loro profilo e fonde i livelli in Lab, qui si va a occhio: per quello poi c'è «Com'era»
        for ((name, lost) in mapOf("small16" to setOf(Lost.DEPTH), "cmyk" to setOf(Lost.COLORS), "smalllab" to setOf(Lost.COLORS), "groupsgrayscale" to emptySet())) {
            val c = PcraftOpener(sample("$name.pcraft"), store).open()
            assertEquals(name, lost, c.lost)
            assertEquals(name, 4, c.project.layers.size)
            difference(c).let { (most, mean) -> assertTrue("$name $most $mean", mean < (when (name) { "small16", "groupsgrayscale" -> 1.0; else -> 25.0 })) }
            // dove c'è solo lo sfondo il colore è quello
            if (name == "small16" || name == "groupsgrayscale") assertTrue(name, apart(points(c.whole!!)[0], drawing.whole(c.project)[0]) <= 1)
        }
    }

    @Test fun `quello che di un pcraft non si sa tenere si dice, e l'aspetto resta`() {
        val o = PcraftOpener(sample("extras.pcraft"), store).open()
        assertTrue(o.lost.toString(), Lost.TEXT in o.lost && Lost.EFFECTS in o.lost)
        assertEquals(0, difference(o.checked(store, drawing, "Com'era")).first)
        assertEquals(setOf(Lost.ADJUSTMENTS), PcraftOpener(sample("vibrance.pcraft"), store).open().lost)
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
            Layer("b", "Macchia <girata> & \"co\"", Picture(spot, Affine.scale(1.3).then(Affine.turn(20.0, 10.0, 10.0)).then(moved(20, 5)), Made(Words("Ciao", 20f, outline = 0.1f, back = 0x102030), Affine.move(3.0, 4.0))), opacity = 0.8f, blend = Blend.MULTIPLY),
            Layer("c", "Colori", Adjust(Light(light = 0.3f, saturation = -0.4f)), opacity = 0.6f, mask = Mask(soft)),
            Layer("d", "Gruppo «è»", Group(listOf(Layer("e", "Dentro", Picture(spot, moved(-5, 20), Made(Figure(FigureKind.ARROW, 30f, -8f), STILL))), Layer("f", "", Adjust(Balance(midtones = listOf(30, 0, -30))), clipped = true)), through = false), opacity = 0.5f),
            Layer("h", "Filtro", Adjust(Filter(net.maxeo.casadoc.retouch.Mood.VINTAGE)), opacity = 0.7f),
            Layer("g", "Nascosto", Picture(spot, moved(60, 50), Made(Ink, STILL)), visible = false),
        ), density = 300f)
    }

    private fun written(p: PhotoProject, format: SaveFormat): File {
        val f = File(folder.root, "nostro.${format.extension}")
        when (format) {
            SaveFormat.ORA -> OraWriter(store, drawing, folder.root, null)
            SaveFormat.PCRAFT -> PcraftWriter(store, drawing, folder.root, "Prova")
            SaveFormat.XCF -> XcfWriter(store, drawing, folder.root, null)
            else -> KraWriter(store, drawing, folder.root, null, "Prova")
        }.write(p, f)
        return f
    }

    private fun open(f: File, format: SaveFormat) = when (format) {
        SaveFormat.ORA -> OraOpener(f, store).open()
        SaveFormat.PCRAFT -> PcraftOpener(f, store).open()
        SaveFormat.XCF -> XcfOpener(f, store).open()
        else -> KraOpener(f, store).open()
    }

    private val formats = listOf(SaveFormat.ORA, SaveFormat.PCRAFT, SaveFormat.XCF, SaveFormat.KRA)

    /** Riscrive lo ZIP cambiando una voce, come farebbe un altro programma che salva il file. */
    private fun changed(f: File, name: String, by: (String) -> String) = File(folder.root, "cambiato-${f.name}").also { to ->
        ZipFile(f).use { zip ->
            ZipOutputStream(to.outputStream()).use { out ->
                for (e in zip.entries()) {
                    out.putNextEntry(ZipEntry(e.name))
                    val b = zip.getInputStream(e).readBytes()
                    out.write(if (e.name == name) by(b.decodeToString()).toByteArray() else b)
                }
            }
        }
    }

    @Test fun `scritti qui si riaprono uguali, con tutto ancora modificabile`() {
        val p = project()
        for (format in formats) {
            val f = written(p, format)
            assertEquals(format, SaveFormat.ofLayers(f))
            val o = open(f, format)
            assertNull(o.whole)
            fun same(a: Layer, b: Layer): Layer = b.copy(content = when (val c = b.content) {
                is Picture -> c.copy(pixels = c.pixels.copy(name = (a.content as Picture).pixels.name)).also { assertTrue(points(it.pixels).contentEquals(points(c.pixels))) }
                is Group -> c.copy(layers = c.layers.mapIndexed { i, l -> same((a.content as Group).layers[i], l) })
                is Adjust -> c
            }, mask = b.mask?.let { it.copy(pixels = it.pixels.copy(name = a.mask!!.pixels.name)) })
            assertEquals(p, o.project.copy(layers = o.project.layers.mapIndexed { i, l -> same(p.layers[i], l) }))
        }
    }

    @Test fun `per gli altri programmi l'aspetto è lo stesso`() {
        val p = project()
        val was = drawing.whole(p)
        // salvati da un altro valgono i suoi livelli, non più i nostri dati
        for ((format, name) in listOf(SaveFormat.ORA to "stack.xml", SaveFormat.PCRAFT to Pcraft.MANIFEST, SaveFormat.KRA to Kra.DOCUMENT)) {
            val o = open(changed(written(p, format), name) { it.replace("Sfondo", "Fondo") }, format)
            assertNotNull(o.whole)
            assertEquals("Fondo", o.project.layers[0].name)
            assertTrue(o.project.layers[0].locked)
            assertTrue(!o.project.layers.last().visible)
            val (now, whole) = drawing.whole(o.project) to points(o.whole!!)
            val (most, far) = now.indices.maxOf { apart(now[it], was[it]) } to now.indices.maxOf { apart(whole[it], was[it]) }
            assertTrue("$name $most $far", most <= 5 && far <= 1)
        }
    }

    @Test fun `un xcf cambiato da altri vale per i suoi livelli`() {
        val p = project()
        val f = written(p, SaveFormat.XCF)
        val b = f.readBytes()
        val at = String(b, Charsets.ISO_8859_1).indexOf("Sfondo")
        "Scuro!".toByteArray().copyInto(b, at)
        f.writeBytes(b)
        val o = XcfOpener(f, store).open()
        assertEquals("Scuro!", o.project.layers[0].name)
        assertTrue(o.project.layers[0].locked)
        assertTrue(!o.project.layers.last().visible)
        assertEquals(300f, o.project.density)
        val (now, was) = drawing.whole(o.project) to drawing.whole(p)
        val most = now.indices.maxOf { apart(now[it], was[it]) }
        assertTrue("$most", most <= 5)
    }

    private fun png(name: String): IntArray = PngReader(ZipFilesTest::class.java.getResourceAsStream("/photoedit/$name")!!).use { r -> IntArray(r.width * r.height).also { all -> IntArray(r.width).let { line -> repeat(r.height) { y -> r.row(line); line.copyInto(all, y * r.width) } } } }

    @Test fun `i file di gimp si vedono come lì, a ogni profondità`() {
        for ((name, lost) in mapOf("g8" to emptySet(), "g16l" to setOf(Lost.DEPTH), "gf" to setOf(Lost.DEPTH), "ggray" to emptySet<Lost>())) {
            val o = XcfOpener(sample("$name.xcf"), store).open()
            assertEquals(name, lost, o.lost)
            assertEquals(name, listOf("Fondo", "Sole è", "Gruppo", "Nascosto"), o.project.layers.map { it.name })
            val inside = (o.project.layers[2].content as Group).layers
            assertEquals(listOf("Dentro", "Sopra"), inside.map { it.name })
            assertNotNull(inside[0].mask)
            assertEquals(Blend.SCREEN, inside[0].blend)
            assertEquals(0.6f, o.project.layers[2].opacity, 0.01f)
            val (now, was) = drawing.whole(o.project) to png("$name-xcf.png")
            val d = now.indices.map { apart(now[it], was[it]) }
            assertTrue("$name ${d.max()} ${d.average()}", d.max() <= 3 && d.average() < 1)
        }
    }

    @Test fun `i file degli altri si aprono anche in una cartella che non c'è ancora`() {
        for ((i, name) in listOf("groups.kra", "groups.pcraft", "g8.xcf", "groups.psd").withIndex()) PixelStore(File(folder.root, "mai/fatta$i")).use { new ->
            val o = LayerFiles.open(sample(name), new)
            assertTrue("$name ${o.lost}", Lost.DAMAGED !in o.lost && o.project.layers.size > 1)
        }
    }

    @Test fun `i file di krita si vedono come lì`() {
        val o = KraOpener(sample("groups.kra"), store).open()
        assertEquals(listOf("Background", "Sole è", "Striscia", "Gruppo"), o.project.layers.map { it.name })
        difference(o).let { (most, mean) -> assertTrue("$most $mean", most <= 3 && mean < 1) }
        val deep = KraOpener(sample("small16.kra"), store).open()
        assertTrue(Lost.DEPTH in deep.lost)
        assertEquals(4, deep.project.layers.size)
        // Krita qui fonde la luce vera: dove c'è solo lo sfondo il colore è quello
        assertTrue(apart(points(deep.whole!!)[0], drawing.whole(deep.project)[0]) <= 1)
    }

    @Test fun `la compressione di krita torna indietro uguale`() {
        val random = java.util.Random(5)
        repeat(60) { turn ->
            val b = ByteArray(1 + random.nextInt(20_000)) { i -> if (turn % 3 == 0) (i / 700).toByte() else if (turn % 3 == 1) random.nextInt(3).toByte() else random.nextInt(256).toByte() }
            Lzf.pack(b)?.let { p ->
                assertTrue(p.size < b.size)
                assertTrue(Lzf.unpack(p, 0, b.size).contentEquals(b))
            } ?: assertTrue("$turn", turn % 3 == 2 || b.size < 200)
        }
    }

    @Test fun `si legge un openraster fatto da altri`() {
        fun png(w: Int, h: Int, c: Int) = ByteArrayOutputStream().also { o -> PngWriter(o, w, h, true, null, null).run { rows(IntArray(w * h) { c }, h); finish() } }.toByteArray()
        val f = File(folder.root, "altri.ora")
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(name: String, b: ByteArray) = z.run { putNextEntry(ZipEntry(name)); write(b) }
            put("mimetype", Ora.MIME.toByteArray())
            put("data/a.png", png(20, 10, color(255, 255, 255)))
            put("data/b.png", png(4, 4, color(200, 0, 0)))
            put("stack.xml", """<?xml version='1.0' encoding='UTF-8'?><image w="20" h="10"><stack x="0" y="0"><stack x="2" y="1" name="g" composite-op="svg:multiply" opacity="0.5"><layer name="b" src="data/b.png" x="3" y="2"/><layer name="manca" src="data/no.png"/></stack>
                <text x="1" y="1">x</text><layer name="a" src="data/a.png" visibility="visible" composite-op="altro:cosa"/></stack></image>""".toByteArray())
        }
        val o = OraOpener(f, store).open()
        assertEquals(listOf("a", "g"), o.project.layers.map { it.name })
        assertEquals(Blend.MULTIPLY, o.project.layers[1].blend)
        assertEquals(setOf(Lost.TEXT, Lost.DAMAGED, Lost.BLENDING), o.lost)
        val all = drawing.whole(o.project)
        // il gruppo è spostato di (2, 1), il livello dentro di (3, 2)
        assertEquals(color(255, 255, 255), all[3 * 20 + 4])
        assertTrue(apart(color(228, 128, 128), all[3 * 20 + 5]) <= 1)
    }

    @Test fun `file rotti o finti danno un errore, mai altro`() {
        val files = formats.map { written(project(), it) to it } + listOf(sample("groups.pcraft") to SaveFormat.PCRAFT, sample("g8.xcf") to SaveFormat.XCF, sample("gf.xcf") to SaveFormat.XCF, sample("groups.kra") to SaveFormat.KRA)
        val random = java.util.Random(3)
        repeat(400) { turn ->
            val (from, format) = files[turn % files.size]
            val b = from.readBytes()
            val f = File(folder.root, "rotto")
            if (turn < 80) f.writeBytes(b.copyOf(random.nextInt(b.size))) else {
                repeat(1 + turn % 9) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
                f.writeBytes(b)
            }
            try {
                open(f, format)
            } catch (e: Exception) {
                assertTrue("$turn $e", e is java.io.IOException)
            }
        }
    }

    /** Nel file ci sono otto PNG di 13 × 9 punti fatti da un altro programma: lunghezza, file e i colori che deve dare. */
    @Test fun `i png si leggono in tutti i modi`() {
        java.io.DataInputStream(ZipFilesTest::class.java.getResourceAsStream("/photoedit/pngs.bin")!!).use { d ->
            repeat(8) { n ->
                val file = ByteArray(d.readInt()).also(d::readFully)
                PngReader(file.inputStream()).use { r ->
                    assertEquals(13 to 9, r.width to r.height)
                    val line = IntArray(13)
                    for (y in 0 until 9) {
                        r.row(line)
                        for (x in 0 until 13) assertEquals("$n $x $y", Integer.reverseBytes(d.readInt()), line[x])
                    }
                }
            }
        }
    }
}
