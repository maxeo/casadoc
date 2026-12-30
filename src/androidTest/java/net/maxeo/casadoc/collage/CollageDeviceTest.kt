package net.maxeo.casadoc.collage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import androidx.heifwriter.HeifWriter
import net.maxeo.casadoc.export.Exporter
import net.maxeo.casadoc.export.ExportFormat
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photoedit.PixelStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.abs

/** Il collage fatto davvero: foto inventate, girate, P3, trasparenti, HEIC, rovinate e da 50 megapixel. */
@RunWith(AndroidJUnit4::class)
class CollageDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "collage-test-${UUID.randomUUID()}").also { it.mkdirs() }

    @After fun tidy() { folder.deleteRecursively() }

    private fun bitmap(w: Int, h: Int, color: Int, space: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, space).also { it.eraseColor(color) }

    private fun save(name: String, b: Bitmap, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG) = File(folder, name).also { f ->
        f.outputStream().use { b.compress(format, 95, it) }
    }

    private fun photo(name: String, w: Int = 800, h: Int = 600, color: Int = Color.RED) = save(name, bitmap(w, h, color))

    private fun open(vararg files: File) = files.map { CollagePictures.open(it, it.name, Collage.previewSide(files.size)) }

    private fun look(n: Int, layout: Int = 0, color: Int = 0xffffff, gap: Float = 0.02f, corners: Float = 0f) = CollageLook(layout, gap = gap, corners = corners, color = color, framings = List(n) { Framing() })

    /** Il collage salvato come lo salva l'app, e riletto. */
    private fun made(photos: List<CollagePhoto>, look: CollageLook, name: String = "out"): Bitmap {
        val work = File(folder, "work-$name").also { it.mkdirs() }
        val out = File(folder, "$name.jpg")
        PixelStore(File(work, "points").also { it.mkdirs() }).use { store ->
            val p = CollagePictures.build(photos, look, store, List(photos.size + 1) { "livello $it" }, Progress())
            assertEquals(photos.size + 1, p.layers.size)
            assertTrue(p.layers.drop(1).all { it.mask != null })
            CollagePictures.write(p, store, out, Progress())
        }
        keep(out, "$name.jpg")
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(out)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
    }

    // le immagini fatte restano fra i file dell'app, da guardare
    private fun keep(file: File, name: String) {
        val to = File(context.getExternalFilesDir(null), "collage").apply { mkdirs() }
        file.copyTo(File(to, name), overwrite = true)
    }

    private fun near(expected: Int, actual: Int, within: Int = 12) = assertTrue("atteso ${Integer.toHexString(expected)}, c'è ${Integer.toHexString(actual)}",
        abs(Color.red(expected) - Color.red(actual)) <= within && abs(Color.green(expected) - Color.green(actual)) <= within && abs(Color.blue(expected) - Color.blue(actual)) <= within)

    private fun at(b: Bitmap, x: Float, y: Float) = b.getPixel((x * (b.width - 1)).toInt(), (y * (b.height - 1)).toInt())

    @Test fun spacesBordersAndCornersAreWhereTheyShould() {
        val photos = open(photo("a.jpg", color = Color.RED), photo("b.jpg", color = Color.GREEN), photo("c.jpg", color = Color.BLUE), photo("d.jpg", color = Color.BLACK))
        for (gap in listOf(0.005f, Collage.GAP)) {
            val look = look(4, gap = gap, corners = 1f)
            val out = made(photos, look, "spazi-$gap")
            val cells = look.cells(out.width, out.height)
            val g = Collage.gap(gap, out.width, out.height)
            assertEquals(3840, out.width)
            // in mezzo ai due riquadri, e sul bordo, c'è il fondo; subito dentro c'è la foto
            val first = cells[0]
            near(Color.WHITE, out.getPixel(g / 2, out.height / 4))
            near(Color.WHITE, out.getPixel(first.left + first.width + g / 2, first.top + first.height / 2))
            near(Color.RED, out.getPixel(first.left + 6, first.top + first.height / 2))
            near(Color.RED, out.getPixel(first.left + first.width - 7, first.top + first.height / 2))
            near(Color.GREEN, out.getPixel(cells[1].left + 6, cells[1].top + cells[1].height / 2))
            // l'angolo arrotondato lascia vedere il fondo
            near(Color.WHITE, out.getPixel(first.left + 4, first.top + 4))
            out.recycle()
        }
    }

    /** Un JPEG che si guarda come [upright] ma coi punti girati nel file secondo l'orientamento [o]. */
    private fun oriented(upright: Bitmap, o: Int): File {
        val back = Matrix().apply {
            if (o in setOf(2, 4, 5, 7)) postScale(-1f, 1f)
            when (o) { 3, 4 -> postRotate(180f); 6, 7 -> postRotate(90f); 5, 8 -> postRotate(270f) }
        }.let { f -> Matrix().also { assertTrue(f.invert(it)) } }
        val file = save("girata-$o.jpg", Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, back, true))
        ExifInterface(file.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "$o"); saveAttributes() }
        return file
    }

    /** Quattro quarti di colori diversi: si vede subito se è girata male. */
    private fun quarters(w: Int, h: Int) = bitmap(w, h, Color.RED).also {
        val c = Canvas(it)
        fun part(x: Int, y: Int, color: Int) = c.drawRect(x * w / 2f, y * h / 2f, (x + 1) * w / 2f, (y + 1) * h / 2f, Paint().apply { this.color = color })
        part(1, 0, Color.GREEN)
        part(0, 1, Color.BLUE)
        part(1, 1, Color.YELLOW)
    }

    @Test fun turnedPhotosComeOutUpright() {
        for (o in 2..8) {
            val photos = open(oriented(quarters(1200, 1200), o), photo("altra.jpg", 600, 1200, Color.BLACK))
            assertEquals(1200, photos[0].width)
            // due riquadri di fianco: la prima è tagliata ai lati, i quattro colori restano
            val look = look(2, gap = 0.005f)
            val out = made(photos, look, "girata-$o")
            val c = look.cells(out.width, out.height)[0]
            fun p(x: Float, y: Float) = out.getPixel(c.left + (c.width * x).toInt(), c.top + (c.height * y).toInt())
            near(Color.RED, p(0.25f, 0.25f), 30)
            near(Color.GREEN, p(0.75f, 0.25f), 30)
            near(Color.BLUE, p(0.25f, 0.75f), 30)
            near(Color.YELLOW, p(0.75f, 0.75f), 30)
            out.recycle()
        }
    }

    @Test fun displayP3StaysWide() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val red = bitmap(800, 800, 0, p3).apply { eraseColor(Color.pack(1f, 0f, 0f, 1f, p3)) }
        val photos = open(save("p3.jpg", red), photo("srgb.jpg", color = Color.RED))
        assertTrue(photos[0].wide)
        val out = made(photos, look(2), "p3")
        assertEquals(p3, out.colorSpace)
        // nei colori dell'immagine: il rosso P3 resta pieno, quello sRGB in P3 è meno acceso
        // (getPixel darebbe tutti e due convertiti in sRGB)
        val (a, b) = out.getColor(out.width / 4, out.height / 2) to out.getColor(out.width * 3 / 4, out.height / 2)
        assertTrue("$a", a.red() > 0.98f && a.green() < 0.03f)
        assertTrue("$b", b.red() < 0.95f && b.green() > 0.15f)
        // il fondo bianco resta bianco
        near(Color.WHITE, at(out, 0.001f, 0.001f), 3)
    }

    @Test fun transparentPartsShowTheBackground() {
        val half = bitmap(800, 800, 0).also { Canvas(it).drawRect(0f, 0f, 400f, 800f, Paint().apply { color = Color.RED }) }
        val photos = open(save("vetro.png", half, Bitmap.CompressFormat.PNG), photo("b.jpg", color = Color.BLACK))
        val look = look(2, color = 0x00ff00)
        val out = made(photos, look, "trasparente")
        near(Color.RED, at(out, 0.1f, 0.5f), 20)
        near(Color.GREEN, at(out, 0.4f, 0.5f), 20)
    }

    @Test fun heicOpensAndGoesIn() {
        assumeTrue("qui non si scrivono HEIC", ExportFormat.HEIC in Exporter.formats())
        val file = File(folder, "foto.heic")
        HeifWriter.Builder(file.path, 1024, 1024, HeifWriter.INPUT_MODE_BITMAP).setQuality(95).build().use { w ->
            w.start()
            w.addBitmap(quarters(1024, 1024))
            w.stop(60_000)
        }
        val photos = open(file, photo("b.jpg", color = Color.BLACK))
        assertEquals(1024, photos[0].width)
        val out = made(photos, look(2, gap = 0.005f), "heic")
        near(Color.RED, at(out, 0.12f, 0.25f), 40)
        near(Color.BLUE, at(out, 0.12f, 0.75f), 40)
    }

    @Test fun aBrokenFileDoesNotOpen() {
        val broken = File(folder, "rotta.jpg").also { it.writeBytes(ByteArray(64) { 7 }) }
        assertThrows(Exception::class.java) { CollagePictures.open(broken, broken.name, 800) }
    }

    private fun status(name: String) = File("/proc/self/status").readLines().first { it.startsWith("$name:") }.filter { it.isDigit() }.toLong() / 1024

    @Test fun ninePhotosOfFiftyMegapixels() {
        val big = bitmap(8160, 6120, Color.DKGRAY)
        Canvas(big).apply {
            val paint = Paint()
            for (i in 0 until 8160 step 80) { paint.color = Color.HSVToColor(floatArrayOf(i * 360f / 8160, 0.7f, 0.9f)); drawRect(i.toFloat(), 1000f, i + 40f, 5000f, paint) }
        }
        val first = save("grande.jpg", big)
        big.recycle()
        val files = List(9) { first.copyTo(File(folder, "grande-$it.jpg")) }
        System.gc()
        val before = status("VmRSS")
        var peak = before
        var running = true
        val watch = Thread { while (running) { peak = maxOf(peak, status("VmRSS")); Thread.sleep(10) } }.apply { start() }
        val start = System.currentTimeMillis()
        try {
            val photos = open(*files.toTypedArray())
            val opened = System.currentTimeMillis()
            // lo schema con la foto grande, e una ingrandita al massimo
            var look = look(9, layout = 3)
            look = look.framed(0, Framing(Framing.MOST, 0.3f, -0.2f))
            val out = made(photos, look, "nove")
            assertEquals(3840, out.width)
            out.recycle()
            Log.i("Collage", "nove da 50 MP: apertura ${opened - start} ms, collage ${System.currentTimeMillis() - opened} ms")
        } finally {
            running = false
            watch.join()
        }
        val memory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        Log.i("Collage", "nove da 50 MP: residente $before MB prima, $peak MB al picco; adesso PSS ${memory.totalPss / 1024} MB; file ${first.length() / 1024} KB l'uno")
        File(context.getExternalFilesDir(null), "collage").apply { mkdirs() }.resolve("memoria.txt").writeText("prima $before MB, picco $peak MB\n")
        assertTrue("picco di $peak MB", peak - before < 900)
        assertFalse(File(folder, "work-nove/points").list().isNullOrEmpty())
    }
}
