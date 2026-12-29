package net.maxeo.casadoc.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.Cut
import net.maxeo.casadoc.photoedit.CutTap
import net.maxeo.casadoc.photoedit.Cutting
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.LayerFiles
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.ExifBlock
import net.maxeo.casadoc.retouch.JpegFile
import net.maxeo.casadoc.retouch.RetouchPhoto
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.hypot

/**
 * Lo scontorno col modello vero e un soggetto disegnato: una palla davanti a un prato. Il modello non è nel repository: si mette a mano in
 * `no_backup/cutout` dell'app di prova (encoder.tflite e decoder.tflite, da tools/vision/cutout.py); se non c'è, le prove si saltano.
 */
@RunWith(AndroidJUnit4::class)
class CutoutDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "cutout-test")
    private val model = CutoutModel(File(context.noBackupFilesDir, "cutout"))
    private lateinit var store: PixelStore

    @Before fun start() {
        assumeTrue("manca il modello", model.present)
        folder.deleteRecursively()
        folder.mkdirs()
        store = PixelStore(File(folder, "points"))
    }

    @After fun end() {
        if (::store.isInitialized) store.close()
        folder.deleteRecursively()
    }

    private fun report(what: String) = Log.i("CutoutDevice", what)

    private fun <T> timed(what: String, block: () -> T): T {
        val start = System.nanoTime()
        val out = block()
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        report("$what: ${(System.nanoTime() - start) / 1_000_000} ms, memoria ${info.totalPss / 1024} MB")
        return out
    }

    /** La palla ha il centro a tre quarti della larghezza e a metà altezza; il raggio è un quinto del lato corto. */
    private fun scene(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xff9cc4e8.toInt(), 0xffd8e6ee.toInt(), 0xff6f9a4a.toInt(), 0xff4d7a32.toInt()), floatArrayOf(0f, .5f, .55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        val r = minOf(w, h) / 5f
        p.shader = RadialGradient(w * .75f - r * .4f, h * .5f - r * .4f, r * 1.7f, 0xffff7a4a.toInt(), 0xff8a1410.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(w * .75f, h * .5f, r, p)
    }

    private fun jpeg(b: Bitmap, orientation: Int = 1) = File(folder, "photo.jpg").also { f ->
        val bytes = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        f.outputStream().use {
            it.write(bytes, 0, 2)
            if (orientation != 1) JpegFile.writeExif(it, ExifBlock.empty().also { e -> e.orient(orientation) })
            it.write(bytes, 2, bytes.size - 2)
        }
    }

    private fun open(f: File): PhotoProject = PhotoFiles.bring(context, RetouchPhoto.open(context, f), store, false, Progress()).let { PhotoProject(it.width, it.height, listOf(Layer("a", "a", Picture(it)))) }

    private fun look(e: CutoutEngine, p: PhotoProject) = Cutting.source(p, p.find("a")!!).also { s -> e.look(Painter(store).use { Cutting.drawn(s, CutoutEngine.SIDE, CutoutEngine.SIDE, it) }) }

    private fun tap(e: CutoutEngine, p: PhotoProject, source: PhotoProject, x: Float, y: Float, before: Cut? = null, keep: Boolean = true): Pair<PhotoProject, Cut> {
        val (w, h) = Cutting.grid(p)
        val now = p.find("a")!!.mask?.let { Cutting.rows(store, p, it, w, h) }
        val (values, cut) = Cutting.tapped(source, w, h, now, before, CutTap(Dot(x, y), keep), e::thing)!!
        return Edits.update(p, "a") { it.copy(mask = Cutting.mask(p, store.create(w, h, values, 1))) } to cut
    }

    /** Quanto la maschera somiglia al cerchio col centro in ([x], [y]), in proporzione all'immagine: 1 è uguale. */
    private fun like(p: PhotoProject, x: Double, y: Double): Double {
        val (w, h) = Cutting.grid(p, 800)
        val m = Cutting.rows(store, p, p.find("a")!!.mask!!, w, h)
        val r = minOf(w, h) / 5.0
        var both = 0
        var any = 0
        for (i in m.indices) {
            val a = m[i] >= 128
            val b = hypot(i % w + 0.5 - x * w, i / w + 0.5 - y * h) <= r
            if (a && b) both++
            if (a || b) any++
        }
        return both.toDouble() / any
    }

    @Test fun theMaskIsWhereTheSubjectIsEvenInTurnedPhotos() {
        CutoutEngine(model).use { e ->
            // dove finisce la palla girando la foto come dice il file
            for ((o, at) in listOf(1 to (.75 to .5), 3 to (.25 to .5), 6 to (.5 to .75), 8 to (.5 to .25), 5 to (.5 to .75))) {
                val p = open(jpeg(scene(1600, 1200), o))
                assertEquals(if (o >= 5) 1200 to 1600 else 1600 to 1200, p.width to p.height)
                val (cut, _) = tap(e, p, look(e, p), at.first.toFloat(), at.second.toFloat())
                val like = like(cut, at.first, at.second)
                report("orientamento $o: $like")
                assertTrue("orientamento $o: $like", like > 0.93)
            }
        }
    }

    @Test fun theSameTapGivesTheSameAnswer() = CutoutEngine(model).use { e ->
        val p = open(jpeg(scene(1200, 900)))
        look(e, p)
        val first = e.thing(Dot(.75f, .5f)).copyOf()
        e.thing(Dot(.1f, .1f))
        look(e, p)
        assertArrayEquals(first, e.thing(Dot(.75f, .5f)), 0.02f)
    }

    /** Dietro al soggetto sfocato non c'è alone, e l'immagine copre tutto: si salva come una foto normale. */
    @Test fun theBlurredBackdropHasNoHalo() {
        val p = open(jpeg(scene(1600, 1200)))
        val cut = CutoutEngine(model).use { e -> tap(e, p, look(e, p), .75f, .5f).first }
        assertTrue(PhotoFiles.holed(cut))
        val made = Painter(store).use { Cutting.put(cut, "a", Cutting.blurred(store, cut, "a", "b", Cutting.BLUR, it)) }
        assertTrue(!PhotoFiles.holed(made))
        val image = Painter(store).use { it.small(made, 1600) }
        for (x in 0 until 1600 step 7) for (y in listOf(0, 1, 600, 1198, 1199)) assertEquals("$x $y", 255, Color.alpha(image.getPixel(x, y)))
        // appena fuori dalla palla, in alto: cielo, senza rosso
        for (d in listOf(8, 14, 25, 50)) image.getPixel(1200, 600 - 240 - d).let { c -> assertTrue("$d ${Integer.toHexString(c)}", Color.blue(c) > Color.red(c)) }
    }

    @Test fun layersComeBackWithTheMask() {
        val p = open(jpeg(scene(1600, 1200)))
        val cut = CutoutEngine(model).use { e -> tap(e, p, look(e, p), .75f, .5f).first }
        // un contesto per volta: anche chi salva ne apre uno suo
        fun small(p: PhotoProject, side: Int) = Painter(store).use { it.small(p, side) }
        val blurred = Painter(store).use { Cutting.put(cut, "a", Cutting.blurred(store, cut, "a", "b", Cutting.BLUR, it)) }
        for (made in listOf(cut, Cutting.put(cut, "a", Cutting.color(store, cut, "a", "b", 0x3366cc)), blurred)) {
            val shown = small(made, 500)
            for (f in listOf(SaveFormat.PSD, SaveFormat.ORA, SaveFormat.PCRAFT)) {
                val file = File(folder, "out.${f.extension}")
                PhotoFiles.write(made, store, SaveChoice(f), file, folder, null, Progress())
                val back = LayerFiles.open(file, store)
                assertEquals("$f", made.all.size, back.project.all.size)
                assertTrue("$f", back.lost.isEmpty())
                assertTrue("$f", back.project.layers.last().mask != null)
                val again = small(back.project, 500)
                var most = 0
                for (y in 0 until shown.height step 3) for (x in 0 until shown.width step 3) for (s in listOf(0, 8, 16, 24)) most = maxOf(most, kotlin.math.abs((shown.getPixel(x, y) ushr s and 255) - (again.getPixel(x, y) ushr s and 255)))
                assertTrue("$f $most", most <= 6)
            }
        }
        val was = small(cut, 200)
        // finita e trasparente
        val png = File(folder, "out.png")
        PhotoFiles.write(cut, store, SaveChoice(SaveFormat.PNG), png, folder, null, Progress())
        val b = android.graphics.BitmapFactory.decodeFile(png.path)
        assertEquals(0, Color.alpha(b.getPixel(100, 100)))
        assertEquals(255, Color.alpha(b.getPixel(1200, 600)))
        assertEquals(200, was.width)
    }

    /** 50 megapixel; tempi e memoria finiscono nel registro. Il modello non lascia file: ci sono solo i punti dell'editor. */
    @Test fun fiftyMegapixels() {
        val p = scene(8160, 6120).let { b -> jpeg(b).also { b.recycle() } }.let { f -> timed("foto aperta") { open(f) } }
        fun files() = (context.dataDir.walkTopDown() + (context.externalCacheDir?.walkTopDown() ?: emptySequence())).filter { it.isFile && !it.path.startsWith(File(folder, "points").path) && "shared_prefs" !in it.path && "profile" !in it.path }.map { it.path }.toSet()
        val before = files()
        val e = timed("modello aperto") { CutoutEngine(model) }
        val cut = e.use {
            val source = timed("foto guardata") { look(it, p) }
            val (one, a) = timed("primo tocco") { tap(it, p, source, .75f, .5f) }
            timed("tocco dopo") { tap(it, one, source, .1f, .9f, a, keep = false) }
            one
        }
        timed("modello chiuso") { }
        assertEquals(before, files())
        assertTrue("${like(cut, .75, .5)}", like(cut, .75, .5) > 0.93)
        val made = timed("sfocato") { Painter(store).use { Cutting.put(cut, "a", Cutting.blurred(store, cut, "a", "b", Cutting.BLUR, it)) } }
        timed("jpg") { PhotoFiles.write(made, store, SaveChoice(SaveFormat.JPG), File(folder, "out.jpg"), folder, null, Progress()) }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(File(folder, "out.jpg").path, it) }
        assertEquals(8160 to 6120, bounds.outWidth to bounds.outHeight)
    }
}
