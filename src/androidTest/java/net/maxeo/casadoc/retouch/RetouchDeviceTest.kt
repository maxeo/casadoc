package net.maxeo.casadoc.retouch

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Il ritocco coi decodificatori veri. Le prime prove si fanno le foto da sole; le altre passano i file messi in `files/retouch-samples` dell'app,
 * se ci sono, e lasciano le copie in `files/retouch-out`, da controllare sul PC con ffprobe e uno strumento EXIF.
 */
@RunWith(AndroidJUnit4::class)
class RetouchDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val samples = File(context.filesDir, "retouch-samples")
    private val out = File(context.filesDir, "retouch-out").also { it.mkdirs() }

    /** Quattro colori, uno per angolo, in uno spazio colore. */
    private fun picture(w: Int, h: Int, space: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, space).also { b ->
        for (y in 0 until h) for (x in 0 until w) b.setPixel(x, y, listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)[(if (x < w / 2) 0 else 1) + (if (y < h / 2) 0 else 2)])
    }

    private fun decoded(f: File) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    private fun same(a: Bitmap, b: Bitmap, by: Int) {
        assertEquals(a.width to a.height, b.width to b.height)
        for (y in 5 until a.height step 10) for (x in 5 until a.width step 10) {
            val (p, q) = a.getPixel(x, y) to b.getPixel(x, y)
            assertTrue("$x,$y: ${Integer.toHexString(p)} ${Integer.toHexString(q)}", listOf(0, 8, 16, 24).all { abs((p ushr it and 255) - (q ushr it and 255)) <= by })
        }
    }

    @Test fun everyOrientationTurnsAndCropsTheSame() {
        val jpeg = File(context.cacheDir, "o.jpg")
        for (o in 1..8) {
            // i punti stanno nel file come sono: cambia solo come vanno guardati
            val plain = File(context.cacheDir, "plain.jpg")
            plain.outputStream().use { picture(200, 120).compress(Bitmap.CompressFormat.JPEG, 100, it) }
            plain.copyTo(jpeg, true)
            val marked = ExifBlock.empty().also { it.orient(o) }
            val bytes = plain.readBytes()
            jpeg.outputStream().use {
                it.write(bytes, 0, 2)
                if (o > 1) JpegFile.writeExif(it, marked)
                it.write(bytes, 2, bytes.size - 2)
            }
            val upright = decoded(jpeg)
            val photo = RetouchPhoto.open(context, jpeg)
            assertEquals(upright.width to upright.height, photo.width to photo.height)
            for (q in 0..3) {
                val target = File(context.cacheDir, "copy.jpg")
                val turned = Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, android.graphics.Matrix().apply { postRotate(90f * q) }, true)
                var r = Retouch()
                repeat(q) { r = r.turned(photo.width, photo.height) }
                if (q > 0) {
                    // senza ricomprimere, e ricomprimendo
                    photo.write(context, r, target, true, Progress())
                    assertEquals(ExifBlock.turned(o, q), JpegFile.read(target).exif!!.orientation)
                    same(turned, decoded(target), 2)
                }
                val crop = Box(20.0, 10.0, turned.width - 10.0, turned.height - 40.0)
                photo.write(context, r.copy(crop = crop), target, true, Progress())
                assertEquals(1, JpegFile.read(target).exif?.orientation ?: 1)
                same(Bitmap.createBitmap(turned, 20, 10, turned.width - 30, turned.height - 50), decoded(target), 12)
            }
        }
    }

    @Test fun displayP3Stays() {
        val f = File(context.cacheDir, "p3.jpg")
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888, false, p3).also { it.eraseColor(Color.pack(1f, 0f, 0f, 1f, p3)) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        val target = File(context.cacheDir, "p3-copy.jpg")
        RetouchPhoto.open(context, f).write(context, Retouch(crop = Box(0.0, 0.0, 32.0, 32.0)), target, true, Progress())
        val copy = decoded(target)
        assertTrue("${copy.colorSpace}", copy.colorSpace.toString().contains("P3"))
        // un rosso che in sRGB non esiste
        val red = copy.getColor(10, 10).components
        assertTrue(red.joinToString(), red[0] > 0.97f && red[1] < 0.04f)
    }

    @Test fun transparencyIsExact() {
        val f = File(context.cacheDir, "a.png")
        val b = picture(100, 60).also { for (x in 0 until 100) it.setPixel(x, 30, Color.argb(x * 2, 200, 100, 50)) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val target = File(context.cacheDir, "a-copy.png")
        val photo = RetouchPhoto.open(context, f)
        assertEquals("png", photo.extension)
        photo.write(context, Retouch(crop = Box(10.0, 10.0, 90.0, 50.0)), target, true, Progress())
        val copy = decoded(target)
        assertTrue(copy.hasAlpha())
        same(Bitmap.createBitmap(b, 10, 10, 80, 40), copy, 1)
    }

    @Test fun samplePhotos() {
        val files = samples.listFiles().orEmpty().filter { it.extension in setOf("jpg", "png", "webp", "heic") }.sorted()
        assumeTrue(files.isNotEmpty())
        for (f in files) {
            val start = System.nanoTime()
            val photo = RetouchPhoto.open(context, f)
            val g = Geometry(photo.width, photo.height, Retouch())
            val tries = mapOf(
                "crop" to Retouch(crop = Box(g.w * 0.25, g.h * 0.25, g.w * 0.75, g.h * 0.75)),
                "tilt" to Retouch(quarters = 1, angle = 7.5, look = Look(light = 0.3f, contrast = 0.3f, saturation = 0.2f, warmth = 0.2f)),
                "turn" to Retouch(quarters = 1),
            )
            for ((name, r) in tries) {
                val from = System.nanoTime()
                val target = File(out, "${f.nameWithoutExtension}-${f.extension}-$name.${photo.extension}")
                photo.write(context, r, target, keepPlace = name != "tilt", Progress())
                Log.i("RetouchTest", "${target.name}: ${(System.nanoTime() - from) / 1_000_000} ms, ${target.length()} su ${photo.weight(r)}")
                assertTrue(target.name, target.length() <= photo.weight(r))
            }
            Log.i("RetouchTest", "${f.name}: ${(System.nanoTime() - start) / 1_000_000} ms, HDR ${photo.data.bright}, EXIF ${photo.data.exif != null}")
        }
    }

    @Test fun sampleVideos() {
        val files = samples.listFiles().orEmpty().filter { it.extension in setOf("mp4", "mkv", "mpg", "mov", "webm") }.sorted()
        assumeTrue(files.isNotEmpty())
        // i tempi sono per un video di otto secondi, negli altri in proporzione
        for (f in files) for ((name, start, end, mute) in listOf(Try("end", 0, 5_000_000), Try("start", 3_300_000, 7_000_000), Try("key", 4_000_000, 6_000_000), Try("mute", 1_000_000, 3_000_000, true))) {
            val from = System.nanoTime()
            val target = File(out, "${f.nameWithoutExtension}-${f.extension}-$name.mp4").also { it.delete() }
            val how = try {
                val source = VideoSource.open(context, f)
                val cut = VideoCut(context, source, TrimRange(start * source.length / 8_000_000, end * source.length / 8_000_000, source.length), mute)
                cut.run(target, Progress()).let { "ricompresso ${it.recompressed}, audio cambiato ${it.audioChanged}, ${target.length()} su ${cut.weight}" }
            } catch (e: FileProblem) {
                target.delete()
                "NO: ${e.text}"
            }
            Log.i("RetouchTest", "${target.name}: ${(System.nanoTime() - from) / 1_000_000} ms, $how")
        }
        // annullando non resta il file di appoggio
        val two = File(samples, "two.mp4")
        if (two.isFile) {
            val before = out.list()!!.toSet()
            val progress = Progress()
            progress.cancel()
            val source = VideoSource.open(context, two)
            assertTrue(runCatching { VideoCut(context, source, TrimRange(500_000, 7_000_000, source.length), false).run(File(out, "gone.mp4"), progress) }.exceptionOrNull() is CancellationException)
            assertEquals(before, out.list()!!.toSet() - "gone.mp4")
            File(out, "gone.mp4").delete()
        }
        assertNull(out.listFiles()!!.firstOrNull { it.name.length > 34 && '-' in it.name && '.' !in it.name })
    }

    private data class Try(val name: String, val start: Long, val end: Long, val mute: Boolean = false)
}
