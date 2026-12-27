package net.maxeo.casadoc.export

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.ProjectSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Ogni formato scritto dal telefono, col motore vero, e riletto: misure, colori, trasparenza, punti per pollice. */
@RunWith(AndroidJUnit4::class)
class ExportDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "export-test")
    private lateinit var store: PixelStore

    @Before fun start() {
        folder.deleteRecursively()
        folder.mkdirs()
        store = PixelStore(File(folder, "points"))
    }

    @After fun end() {
        store.close()
        folder.deleteRecursively()
    }

    /** Quattro riquadri di colore pieno; con [clear] quello in alto a sinistra è trasparente. */
    private fun source(w: Int, h: Int, clear: Boolean): ProjectSource {
        val ref = store.create(w, h).use { out ->
            val row = IntArray(w)
            for (y in 0 until h) {
                for (x in 0 until w) row[x] = when {
                    x < w / 2 && y < h / 2 -> if (clear) 0 else rgba(200, 40, 40)
                    y < h / 2 -> rgba(40, 180, 60)
                    x < w / 2 -> rgba(40, 60, 200)
                    else -> rgba(230, 200, 30)
                }
                out.rows(row, 1)
            }
            out.finish()
        }
        return ProjectSource(PhotoProject(w, h, listOf(Layer("a", "a", Picture(ref)))), store)
    }

    private fun rgba(r: Int, g: Int, b: Int) = r or (g shl 8) or (b shl 16) or (255 shl 24)

    private fun write(source: ExportSource, format: ExportFormat, options: FormatOptions, w: Int = source.width, h: Int = source.height): File {
        val file = File(folder, "out.${format.extension}")
        Exporter.write(source, format, options, w, h, null, folder, file)
        return file
    }

    private fun read(file: File): Bitmap {
        if (file.extension != "pdf") return Photos.whole(file, 0, 0, 20_000_000L).bitmap.copy(Bitmap.Config.ARGB_8888, false)
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { page ->
                Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    private fun near(what: String, expected: Int, got: Int, most: Int) {
        val apart = maxOf(abs(Color.red(expected) - Color.red(got)), abs(Color.green(expected) - Color.green(got)), abs(Color.blue(expected) - Color.blue(got)))
        assertTrue("$what: ${Integer.toHexString(got)} invece di ${Integer.toHexString(expected)}", apart <= most)
    }

    private fun check(what: String, b: Bitmap, topLeft: Int, most: Int) {
        fun at(x: Int, y: Int) = b.getPixel(b.width * x / 4, b.height * y / 4)
        if (topLeft == 0) assertEquals("$what trasparente", 0, Color.alpha(at(1, 1))) else near(what, topLeft, at(1, 1), most)
        near(what, Color.rgb(40, 180, 60), at(3, 1), most)
        near(what, Color.rgb(40, 60, 200), at(1, 3), most)
        near(what, Color.rgb(230, 200, 30), at(3, 3), most)
    }

    private val red = Color.rgb(200, 40, 40)

    @Test fun everyFormatIsReadBack() {
        val source = source(640, 480, clear = false)
        for (format in Exporter.formats()) {
            val b = read(write(source, format, FormatOptions()))
            if (format != ExportFormat.PDF) assertEquals(format.name, 640 to 480, b.width to b.height)
            check(format.name, b, red, if (format.quality) 24 else 4)
        }
    }

    @Test fun otherSizesAndWaysOfResizing() {
        val source = source(640, 480, clear = false)
        for (format in Exporter.formats().filter { it != ExportFormat.PDF }) for (resample in Resample.entries) {
            val b = read(write(source, format, FormatOptions(resample = resample), 320, 200))
            assertEquals("$format $resample", 320 to 200, b.width to b.height)
            check("$format $resample", b, red, 28)
        }
    }

    @Test fun transparencyStaysOrTakesTheChosenColor() {
        val source = source(320, 240, clear = true)
        for (format in Exporter.formats()) {
            if (format.transparency) check(format.name, read(write(source, format, FormatOptions())), 0, 24)
            val filled = read(write(source, format, FormatOptions(transparent = false, background = 0xff8000)))
            check("$format pieno", filled, Color.rgb(255, 128, 0), if (format.quality) 24 else 4)
        }
        check("png a pochi colori", read(write(source, ExportFormat.PNG, FormatOptions(fewColors = true, colors = 8))), 0, 4)
    }

    @Test fun losslessWebpAndPrintResolution() {
        val source = source(300, 200, clear = false)
        check("webp", read(write(source, ExportFormat.WEBP, FormatOptions(lossless = true))), red, 0)
        // Android non legge i punti per pollice dell'intestazione JFIF: si guardano i byte
        val jpg = write(source, ExportFormat.JPG, FormatOptions(dpi = 300)).readBytes()
        assertEquals("JFIF", String(jpg, 6, 4, Charsets.ISO_8859_1))
        assertEquals(1, jpg[13].toInt())
        assertEquals(300, (jpg[14].toInt() and 255 shl 8) or (jpg[15].toInt() and 255))
        val exif = ExifInterface(write(source, ExportFormat.TIFF, FormatOptions(dpi = 300)).path)
        assertEquals("TIFF", 300.0, exif.getAttributeDouble(ExifInterface.TAG_X_RESOLUTION, 0.0), 0.5)
    }

    @Test fun heaviestQualityStaysUnderTheWeight() {
        // coi colori pieni non c'è niente da alleggerire: qui serve del rumore
        val ref = store.create(1200, 900).use { out ->
            val random = java.util.Random(1)
            val row = IntArray(1200)
            for (y in 0 until 900) {
                for (x in 0 until 1200) row[x] = rgba(random.nextInt(256), x * 255 / 1200, y * 255 / 900)
                out.rows(row, 1)
            }
            out.finish()
        }
        val source = ProjectSource(PhotoProject(1200, 900, listOf(Layer("a", "a", Picture(ref)))), store)
        val most = write(source, ExportFormat.JPG, FormatOptions(quality = 100)).length() * 2 / 3
        val best = bestQuality(most) { write(source, ExportFormat.JPG, FormatOptions(quality = it)).length() }
        assertTrue("$best", best != null && write(source, ExportFormat.JPG, FormatOptions(quality = best)).length() <= most)
    }

    @Test fun oneEngineForManyDrawingsGivesTheSameFiles() {
        val source = source(1600, 1200, clear = true)
        val boxes = listOf(0 to 0, 700 to 500, 1200 to 800, 0 to 0)
        fun drawn(from: ExportSource) = boxes.map { (x, y) -> write(from.part(x, y, 300, 300), ExportFormat.PNG, FormatOptions()).readBytes() }
        val apart = drawn(source)
        val together = source.together { drawn(it) }
        for (i in boxes.indices) assertTrue("riquadro $i", apart[i].contentEquals(together[i]))
    }

    @Test fun aLargePictureGoesThroughThePhotoFiles() {
        val source = source(4000, 3000, clear = false)
        check("parte", read(write(source.part(1900, 1400, 200, 200), ExportFormat.PNG, FormatOptions())), red, 4)
        for (format in listOf(ExportFormat.JPG, ExportFormat.PNG, ExportFormat.TIFF)) {
            val b = read(write(source, format, FormatOptions()))
            assertEquals(4000 to 3000, b.width to b.height)
            check(format.name, b, red, 24)
        }
    }
}
