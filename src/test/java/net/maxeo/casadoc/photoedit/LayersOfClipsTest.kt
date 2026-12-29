package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.psd.PsdWriter
import net.maxeo.casadoc.photoedit.xcf.XcfWriter
import net.maxeo.casadoc.photoedit.zip.KraWriter
import net.maxeo.casadoc.photoedit.zip.OraWriter
import net.maxeo.casadoc.photoedit.zip.PcraftWriter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * I livelli di una foto del montaggio si scrivono e si riaprono a ogni «Fine»: il formato di [PhotoEditor.LAYERS] non deve perdere niente di quello che l'editor
 * avanzato sa fare, nemmeno dopo tanti giri. Si provano tutti, così la scelta resta giustificata.
 */
class LayersOfClipsTest {
    @get:Rule val folder = TemporaryFolder()
    private val store by lazy { PixelStore(folder.newFolder("punti")) }
    private val formats = SaveFormat.entries.filter { it.layers }

    /** I livelli per gli altri programmi non si guardano, e gli effetti coi vicini qui non si sanno disegnare: al loro posto un grigio. */
    private val grey = object : Drawing {
        override fun strips(p: PhotoProject, ground: Int?, only: IntRange?, rows: (IntArray, Int, Int) -> Unit) {
            for (y in only ?: (0 until p.height)) rows(IntArray(p.width) { 0xff808080.toInt() }, 1, y)
        }
    }

    private fun color(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)
    private fun picture(w: Int, h: Int, color: (Int, Int) -> Int) = store.create(w, h, IntArray(w * h) { color(it % w, it / w) })

    private val adjustments: List<Adjustment> = listOf(
        Light(.1f, -.2f, .3f, -.4f, .5f, -.6f), Levels(Range(3, 1.37f, 250, 2, 251), red = Range(gamma = .8f), blue = Range(white = 200)),
        Curves(listOf(Knot(0, 10), Knot(90, 120), Knot(255, 240)), green = listOf(Knot(0, 0), Knot(128, 100), Knot(255, 255))),
        HueSaturation(Shift(12, -30, 5), List(6) { Shift(it * 10 - 20, it, -it) }), HueSaturation(Shift(200, 40, 0), colorize = true),
        Balance(listOf(1, -2, 3), listOf(-40, 50, 60), listOf(7, 8, -9), keepLight = false), BlackWhite(listOf(1, 2, 3, 4, 5, 6), 0x123456), Exposure(.7f, -.01f, 1.2f), Invert,
        Mixer(listOf(listOf(50, 25, 25, 1), listOf(0, 90, 10, -2), listOf(5, 5, 90, 3))), Sharpen(.3f, .7f), Blur(.21f), Grain(.33f, .44f), Vignette(-.4f, .6f),
    ) + Mood.entries.map(::Filter) + Trick.entries.map { Style(it, .8f, .15f) }

    private fun project(wide: Boolean): PhotoProject {
        val ground = store.create(90, 70, IntArray(90 * 70) { color(it % 90 * 2, it / 90 * 3, 120) })
        val spot = picture(40, 30) { x, y -> color(250, x * 6, y * 8, x * 6) }
        val soft = store.create(90, 70, IntArray(90 * 70) { it % 90 * 255 / 89 }, 1)
        val turned = Affine.scale(1.3).then(Affine.turn(20.0, 10.0, 10.0)).then(Affine.move(20.25, 5.5))
        val arts = Face.entries.mapIndexed { i, f ->
            Words("Testo «$i»\n😀 è & <b>", 20.5f + i, 0x10203 * i, f, i % 2 == 0, i % 3 == 0, Align.entries[i % 3], .9f + i / 10f, i / 50f, 0x445566, i % 2 == 1, if (i % 2 == 0) 0x778899 else null)
        } + FigureKind.entries.map { Figure(it, 30f, -8f, 0xABCDEF, 3.5f, 0x010203, .4f, true) } + Ink
        return PhotoProject(90, 70, listOf(Layer("sfondo", "Sfondo", Picture(ground), locked = true)) +
            arts.mapIndexed { i, a -> Layer("arte$i", "Arte <$i> & \"è\"", Picture(spot, turned, Made(a, Affine.move(3.0, 4.0))), opacity = .5f + i / 40f, visible = i % 4 != 3) } +
            Blend.entries.map { Layer("modo$it", it.name, Picture(spot), blend = it, fill = .7f) } +
            adjustments.mapIndexed { i, a -> Layer("regola$i", "", Adjust(a), opacity = .6f, mask = if (i % 2 == 0) Mask(soft, Affine.move(2.0, 1.0), 200, i % 4 == 0) else null) } +
            Layer("gruppo", "Gruppo", Group(listOf(Layer("dentro", "Dentro", Group(listOf(Layer("x", "x", Picture(spot)), Layer("y", "y", Adjust(Invert), clipped = true)), through = false)))), opacity = .4f, mask = Mask(soft)),
            wide = wide, density = 300f)
    }

    private fun write(p: PhotoProject, format: SaveFormat, name: String): File = folder.newFile("$name.${format.extension}").also { f ->
        when (format) {
            SaveFormat.PSD, SaveFormat.PSB -> PsdWriter(store, grey, folder.root, format == SaveFormat.PSB).write(p, f)
            SaveFormat.ORA -> OraWriter(store, grey, folder.root, null).write(p, f)
            SaveFormat.PCRAFT -> PcraftWriter(store, grey, folder.root, "Prova").write(p, f)
            SaveFormat.XCF -> XcfWriter(store, grey, folder.root, null).write(p, f)
            else -> KraWriter(store, grey, folder.root, null, "Prova").write(p, f)
        }
    }

    private fun points(r: PixelRef) = store.read(r, 0, 0, 0, r.width, r.height)

    /** [b] coi nomi dei file di punti che ha [a]: quelli cambiano a ogni giro, i punti no. */
    private fun named(a: Layer, b: Layer): Layer = b.copy(content = when (val c = b.content) {
        is Picture -> (a.content as Picture).pixels.let { was -> assertTrue(b.id, points(was).contentEquals(points(c.pixels))); c.copy(pixels = c.pixels.copy(name = was.name)) }
        is Group -> c.copy(layers = c.layers.mapIndexed { i, l -> named((a.content as Group).layers[i], l) })
        is Adjust -> c
    }, mask = b.mask?.let { m -> val was = a.mask!!.pixels; assertTrue(b.id, points(was).contentEquals(points(m.pixels))); m.copy(pixels = m.pixels.copy(name = was.name)) })

    @Test fun nothingIsLostGoingRound() {
        val report = StringBuilder()
        for (wide in listOf(false, true)) {
            val p = project(wide)
            for (format in formats) {
                val started = System.nanoTime()
                val broken = runCatching {
                    var now = p
                    repeat(3) { i ->
                        val f = write(now, format, "giro$i-$wide")
                        val o = LayerFiles.open(f, store)
                        assertNull("riaperto dai livelli per gli altri", o.whole)
                        assertEquals(emptySet<Lost>(), o.lost)
                        now = o.project
                        assertEquals(p, now.copy(layers = now.layers.mapIndexed { n, l -> named(p.layers[n], l) }))
                        if (i == 0) report.append("$format wide=$wide ${f.length()} byte")
                        f.delete()
                    }
                }.exceptionOrNull()
                report.append(", 3 giri ${(System.nanoTime() - started) / 1_000_000} ms: ${broken ?: "uguale"}\n")
                if (format == PhotoEditor.LAYERS) assertNull(report.toString(), broken)
            }
        }
        println(report)
    }

    /** Una foto grande piena di grana, che si comprime poco: quanto pesa e quanto ci mette ogni formato. */
    @Test fun sizeAndTimeOfALargePhoto() {
        val (w, h) = 2400 to 1800
        val random = java.util.Random(1)
        val photo = store.create(w, h, IntArray(w * h) { i -> val n = random.nextInt(12); color((i % w * 200 / w + n), (i / w * 200 / h + n), 90 + n) })
        val text = picture(600, 200) { x, y -> if ((x / 20 + y / 20) % 2 == 0) color(255, 255, 255) else 0 }
        val p = PhotoProject(w, h, listOf(Layer("a", "Foto", Picture(photo)), Layer("b", "Testo", Picture(text, Affine.move(100.0, 100.0), Made(Words("Ciao", 80f), STILL))), Layer("c", "", Adjust(Light(.2f)))))
        for (format in formats) {
            val start = System.nanoTime()
            val f = write(p, format, "grande")
            val wrote = System.nanoTime()
            assertNull(LayerFiles.open(f, store).whole)
            println("$format ${f.length() / 1024} KB, scrive ${(wrote - start) / 1_000_000} ms, riapre ${(System.nanoTime() - wrote) / 1_000_000} ms")
            f.delete()
        }
    }
}
