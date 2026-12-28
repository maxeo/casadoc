package net.maxeo.casadoc.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintAttributes.MediaSize
import android.print.PrintDriver
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import net.maxeo.casadoc.export.TiffWriter
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.PngWriter
import net.maxeo.casadoc.retouch.StripWriter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Il PDF che la finestra di stampa riceve per una foto: foglio, proporzioni, verso, trasparenze, e quanto ci vuole con una foto enorme. */
@RunWith(AndroidJUnit4::class)
class PrintPhotoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "print-test")
    private val target = File(folder, "out.pdf")

    @Before fun start() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    /** Comunque sia andata, di passaggio non resta niente. */
    @After fun end() {
        folder.deleteRecursively()
        assertEquals(emptyList<String>(), WorkFiles.folder("print").list().orEmpty().toList())
    }

    private val red = Color.rgb(200, 40, 40)
    private val green = Color.rgb(40, 180, 60)
    private val blue = Color.rgb(40, 60, 200)
    private val yellow = Color.rgb(230, 200, 30)

    /** Quattro riquadri: rosso (o niente) e verde sopra, blu e giallo sotto. */
    private fun squares(w: Int, h: Int, first: Int = red) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        Canvas(b).apply {
            for ((i, c) in listOf(first, green, blue, yellow).withIndex()) drawRect(Rect(i % 2 * w / 2, i / 2 * h / 2, (i % 2 + 1) * w / 2, (i / 2 + 1) * h / 2), Paint().apply { color = c })
        }
    }

    private fun save(b: Bitmap, name: String, format: Bitmap.CompressFormat) = File(folder, name).also { f -> f.outputStream().use { b.compress(format, 95, it) } }
    private fun look(size: MediaSize) = PrintAttributes.Builder().setMediaSize(size).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
    private fun driver(file: File, pages: Int = 1, size: MediaSize = MediaSize.ISO_A4) = PrintDriver(PhotoPrintAdapter(context, file, "prova", pages)).also { it.layout(look(size)) }

    private class Page(val image: Bitmap, val count: Int) {
        val shown: Rect by lazy {
            val r = Rect(image.width, image.height, 0, 0)
            for (y in 0 until image.height) for (x in 0 until image.width) if (image.getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) } < 700) r.union(x, y, x + 1, y + 1)
            r
        }
    }

    private fun page(index: Int = 0) = PdfRenderer(ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
        pdf.openPage(index).use { p ->
            Page(Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            }, pdf.pageCount)
        }
    }

    private fun near(what: String, expected: Int, got: Int) {
        val apart = maxOf(abs(Color.red(expected) - Color.red(got)), abs(Color.green(expected) - Color.green(got)), abs(Color.blue(expected) - Color.blue(got)))
        assertTrue("$what: ${Integer.toHexString(got)} invece di ${Integer.toHexString(expected)}", apart <= 24)
    }

    /** I colori dei quattro riquadri, da sinistra in alto. */
    private fun colors(what: String, p: Page, r: Rect, vararg expected: Int) =
        expected.forEachIndexed { i, c -> near("$what $i", c, p.image.getPixel(r.left + r.width() * (1 + i % 2 * 2) / 4, r.top + r.height() * (1 + i / 2 * 2) / 4)) }

    /** PdfRenderer tronca le misure: un A4 è alto 841,9. */
    private fun paper(width: Int, height: Int, p: Page) = assertTrue("${p.image.width} x ${p.image.height}", p.image.width in width - 1..width && p.image.height in height - 1..height)

    private fun centered(p: Page) {
        assertEquals(p.image.width - p.shown.right.toFloat(), p.shown.left.toFloat(), 2f)
        assertEquals(p.image.height - p.shown.bottom.toFloat(), p.shown.top.toFloat(), 2f)
    }

    /** Le misure in punti dell'immagine dentro il PDF. */
    private fun pixels() = PDDocument.load(target).use { pdf ->
        val r = pdf.getPage(0).resources
        r.xObjectNames.map { r.getXObject(it) }.filterIsInstance<PDImageXObject>().single().let { it.width to it.height }
    }

    @Test fun turnedByExifOnBothPapers() {
        val file = save(squares(1800, 1200), "girata.jpg", Bitmap.CompressFormat.JPEG)
        // il file è sdraiato, la foto dritta: il lato sinistro va in alto
        ExifInterface(file.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val driver = driver(file)
        assertEquals("ok", driver.write(target))
        assertEquals(1, driver.info!!.pageCount)
        page().let { p ->
            paper(595, 842, p)
            assertEquals(1200f / 1800, p.shown.width().toFloat() / p.shown.height(), 0.01f)
            assertEquals("margine", 36f, p.shown.top.toFloat(), 2f)
            centered(p)
            colors("in piedi", p, p.shown, blue, red, yellow, green)
        }
        // nella finestra si gira il foglio
        driver.layout(look(MediaSize.ISO_A4.asLandscape()))
        assertEquals("ok", driver.write(target))
        page().let { p ->
            paper(842, 595, p)
            assertEquals(1200f / 1800, p.shown.width().toFloat() / p.shown.height(), 0.01f)
            assertEquals("margine", 36f, p.shown.top.toFloat(), 2f)
            centered(p)
            colors("di traverso", p, p.shown, blue, red, yellow, green)
        }
        driver.layout(look(MediaSize.NA_LETTER))
        assertEquals("ok", driver.write(target))
        paper(612, 792, page())
    }

    @Suppress("DEPRECATION")
    @Test fun transparentIsWhite() {
        for ((name, format) in listOf("a.png" to Bitmap.CompressFormat.PNG, "a.webp" to Bitmap.CompressFormat.WEBP)) {
            assertEquals("ok", driver(save(squares(1500, 1000, Color.TRANSPARENT), name, format), size = MediaSize.ISO_A4.asLandscape()).write(target))
            val p = page()
            colors(name, p, Rect(36, 41, 806, 554), Color.WHITE, green, blue, yellow)
        }
    }

    private fun strips(writer: StripWriter, w: Int, h: Int) {
        val rows = IntArray(w * 8)
        var y = 0
        while (y < h) {
            val n = minOf(8, h - y)
            for (i in 0 until w * n) rows[i] = (if ((i % w) < w / 2) 0x2828c8 else 0x3cb428) or (255 shl 24)
            writer.rows(rows, n)
            y += n
        }
        writer.finish()
    }

    /** 108 megapixel, in JPEG girato e in PNG: 432 MB se si aprisse tutta. */
    @Test fun hugePhotos() {
        val (w, h) = 12_000 to 9_000
        val jpg = File(folder, "enorme.jpg").also { f -> f.outputStream().buffered().use { strips(JpegWriter(it, w, h, null, null, 80), w, h) } }
        ExifInterface(jpg.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val png = File(folder, "enorme.png").also { f -> f.outputStream().buffered().use { strips(PngWriter(it, w, h, false, null, null, 1), w, h) } }
        for ((file, shape) in listOf(jpg to 0.75f, png to 4 / 3f)) {
            var most = 0L
            val before = Debug.getNativeHeapAllocatedSize()
            val start = System.currentTimeMillis()
            var running = true
            val watch = Thread { while (running) { most = maxOf(most, Debug.getNativeHeapAllocatedSize() - before); Thread.sleep(5) } }.also { it.start() }
            val result = driver(file).write(target)
            running = false
            watch.join()
            assertEquals("${file.name}", "ok", result)
            val (iw, ih) = pixels()
            Log.i("PrintPhoto", "${file.name}: ${System.currentTimeMillis() - start} ms, $iw x $ih, picco ${most shr 20} MB, PDF ${target.length() shr 10} KB")
            assertEquals(shape, iw.toFloat() / ih, 0.01f)
            assertTrue("$iw x $ih", maxOf(iw, ih) in 3200..3210)
            assertEquals(shape, page().shown.let { it.width().toFloat() / it.height() }, 0.01f)
        }
    }

    @Test fun cancelledAndDamaged() {
        val file = File(folder, "grande.jpg").also { f -> f.outputStream().buffered().use { strips(JpegWriter(it, 8000, 6000, null, null, 80), 8000, 6000) } }
        val driver = driver(file)
        assertEquals("annullata", driver.write(target) { it.cancel() })
        assertEquals("annullata", driver.write(target) { Thread.sleep(150); it.cancel() })
        // dopo si può ancora stampare
        assertEquals("ok", driver.write(target))
        val broken = File(folder, "rotta.jpg").also { it.writeBytes(file.readBytes().copyOf(300)) }
        assertTrue(driver(broken).write(target).startsWith("errore: "))
        assertTrue(driver(File(folder, "sparita.jpg")).write(target).startsWith("errore: "))
        // finita la stampa quello che era in coda si ferma
        val adapter = PhotoPrintAdapter(context, file, "prova", 1)
        val last = PrintDriver(adapter).also { it.layout(look(MediaSize.ISO_A4)) }
        assertEquals("annullata", last.write(target) { adapter.onFinish() })
    }

    /** Due pagine grigie da 60 × 40, una scura e una chiara. */
    private fun twoPages() = File(folder, "due.tif").also { f ->
        val b = ByteBuffer.allocate(8 + 2 * (60 * 40 + 2 + 9 * 12 + 4)).order(ByteOrder.LITTLE_ENDIAN)
        b.put("II".toByteArray()).putShort(42).putInt(8 + 2400)
        for (n in 0..1) {
            val pixels = if (n == 0) 8 else b.position()
            val gray = if (n == 0) 40 else 160
            repeat(2400) { b.put(gray.toByte()) }
            b.putShort(9)
            for ((tag, value) in listOf(256 to 60, 257 to 40, 258 to 8, 259 to 1, 262 to 1, 273 to pixels, 277 to 1, 278 to 40, 279 to 2400)) b.putShort(tag.toShort()).putShort(4).putInt(1).putInt(value)
            b.putInt(if (n == 0) b.position() + 4 + 2400 else 0)
        }
        f.writeBytes(b.array())
    }

    @Test fun everyPageOrOnlyThoseAsked() {
        val file = twoPages()
        assertEquals(2, Photos.open(file).use { it.pages })
        val driver = driver(file, 2)
        assertEquals("ok", driver.write(target))
        assertEquals(2, page().count)
        near("prima", Color.rgb(40, 40, 40), page(0).let { it.image.getPixel(297, 421) })
        near("seconda", Color.rgb(160, 160, 160), page(1).let { it.image.getPixel(297, 421) })
        // un'immagine piccola resta piccola
        assertEquals(60f, page(0).shown.width().toFloat(), 2f)
        assertEquals("ok", driver.write(target, PageRange(1, 1)))
        assertEquals(1, page().count)
        near("solo la seconda", Color.rgb(160, 160, 160), page(0).let { it.image.getPixel(297, 421) })
    }

    @Test fun otherFormats() {
        val jpeg = ByteArrayOutputStream().also { squares(900, 600).compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val files = listOf(
            File(folder, "a.tif").also { f -> TiffWriter(f, 900, 600, alpha = false, compress = true, dpi = null, profile = null).use { w -> w.rows(squares(900, 600).let { b -> IntArray(900 * 600) { i -> b.getPixel(i % 900, i / 900).let { p -> Color.red(p) or (Color.green(p) shl 8) or (Color.blue(p) shl 16) or (255 shl 24) } } }, 600); w.finish() } },
            // l'anteprima dentro uno scatto; un dng che Android non sviluppa passa di lì anche lui
            File(folder, "a.nef").also { it.writeBytes(ByteArray(512) + jpeg) },
            File(folder, "a.dng").also { it.writeBytes(ByteArray(512) + jpeg) },
        )
        for (file in files) {
            assertEquals(file.name, "ok", driver(file).write(target))
            page().let { colors(file.name, it, it.shown, red, green, blue, yellow) }
        }
        // di un'animazione il primo fotogramma, rosso
        val gif = File(folder, "a.gif").also { it.writeBytes(Base64.decode(GIF, Base64.DEFAULT)) }
        assertEquals("ok", driver(gif).write(target))
        near("gif", red, page().image.getPixel(297, 421))
    }

    private companion object {
        const val GIF = "R0lGODlhPAAoAIEAAMgoKAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQA9AEAACwAAAAAPAAoAAAIUAABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJkyhTqlzJsqXLlzBjypxJs6bNmzhz6tzJs6fPn0CDCh1K1GZAACH5BAH0AQEALAAAAAA8ACgAgSg8yAAAAAAAAAAAAAhQAAEIHEiwoMGDCBMqXMiwocOHECNKnEixosWLGDNq3Mixo8ePIEOKHEmypMmTKFOqXMmypcuXMGPKnEmzps2bOHPq3Mmzp8+fQIMKHUrUZkAAOw=="
    }
}
