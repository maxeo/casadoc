package net.maxeo.casadoc.photo.similar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

/** Le impronte lette da Android: formati, orientamento, date, file che non si leggono. */
@RunWith(AndroidJUnit4::class)
class PhotoReaderTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "similar-test").also {
        it.deleteRecursively()
        it.mkdirs()
    }

    private fun scene(seed: Int, w: Int = 1600, h: Int = 1200): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val r = Random(seed.toLong())
        val c = Canvas(b)
        c.drawColor(Color.rgb(90, 120, 150))
        repeat(90) {
            val size = if (it < 12) 0.3f else 0.08f
            val x = r.nextFloat() * w
            val y = r.nextFloat() * h
            c.drawOval(x, y, x + r.nextFloat() * size * w, y + r.nextFloat() * size * h, Paint().apply { color = Color.rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256)) })
        }
        // una foto non ha tinte piatte: un'ombra e un po' di grana
        val line = IntArray(w)
        for (y in 0 until h) {
            b.getPixels(line, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val more = 40 * x / w - 30 * y / h + r.nextInt(9)
                fun part(shift: Int) = ((line[x] shr shift and 255) * 4 / 5 + more).coerceIn(0, 255) shl shift
                line[x] = (255 shl 24) or part(16) or part(8) or part(0)
            }
            b.setPixels(line, 0, w, 0, y, w, 1)
        }
    }

    private fun save(b: Bitmap, name: String, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, quality: Int = 92) = File(folder, name).also { f -> f.outputStream().use { b.compress(format, quality, it) } }

    @Suppress("DEPRECATION")
    @Test fun formatsAndSizes() {
        val b = scene(1)
        val original = PhotoReader.full(save(b, "a.jpg"))!!
        val small = Bitmap.createScaledBitmap(b, 1024, 768, true)
        for (copy in listOf(save(small, "a-piccola.jpg", quality = 60), save(small, "a.png", Bitmap.CompressFormat.PNG), save(small, "a.webp", Bitmap.CompressFormat.WEBP, 70)))
            assertNotNull(copy.name, Likeness.copy(original, PhotoReader.full(copy)!!))
        assertNull(Likeness.copy(original, PhotoReader.full(save(scene(2), "b.jpg"))!!))
        assertEquals(1600 to 1200, original.width to original.height)
        assertFalse(original.blurred)
    }

    @Test fun orientationAndDate() {
        val b = scene(3)
        val straight = PhotoReader.full(save(b, "dritta.jpg"))!!
        for ((exif, degrees) in listOf(6 to 270f, 3 to 180f, 8 to 90f)) {
            val f = save(Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees) }, true), "girata$exif.jpg")
            ExifInterface(f.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "$exif")
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "1970:01:02 00:00:03")
                if (exif == 6) setAttribute(ExifInterface.TAG_MODEL, "Prova")
                saveAttributes()
            }
            val p = PhotoReader.full(f)!!
            assertEquals(1600 to 1200, p.width to p.height)
            assertNotNull("$exif", Likeness.copy(straight, p))
            // senza il nome della fotocamera quella data può essere di una schermata
            assertEquals(if (exif == 6) 86_403_000L else 0L, p.taken)
        }
    }

    @Test fun unreadableFilesAreSkipped() {
        val broken = File(folder, "rotta.jpg").also { it.writeBytes(ByteArray(4000) { i -> i.toByte() }) }
        val cut = File(folder, "tagliata.heic").also { it.writeBytes(byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(40)) }
        for (f in listOf(broken, cut, File(folder, "non c'è.jpg"), save(scene(4, 64, 64), "icona.png", Bitmap.CompressFormat.PNG))) {
            assertNull(f.name, PhotoReader.full(f))
            assertNull(f.name, PhotoReader.quick(f))
        }
    }

    @Test fun sharpnessTellsBlur() {
        val b = scene(5)
        val soft = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, 60, 45, true), 1600, 1200, true)
        assertTrue(PhotoReader.full(save(soft, "sfocata.jpg"))!!.blurred)
    }
}
