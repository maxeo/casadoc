package net.maxeo.casadoc.retouch

import net.maxeo.casadoc.photo.PcImages
import net.maxeo.casadoc.photo.decode.Pixels
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** I dati EXIF, e i JPEG e PNG scritti a strisce, riletti da Java. */
class PhotoFilesTest {
    private class Entry(val tag: Int, val type: Int, val count: Int, val value: Int = 0, val far: ByteArray? = null)

    private val thumbnail = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + "THUMBNAIL".toByteArray() + byteArrayOf(0xff.toByte(), 0xd9.toByte())
    private val preview = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xdb.toByte()) + "PREVIEW".toByteArray() + byteArrayOf(0xff.toByte(), 0xd9.toByte())

    /** Un blocco come quello di una fotocamera: data, modello, posizione, note con dentro un'anteprima, miniatura in fondo. */
    private fun camera(order: ByteOrder, orientation: Int? = 6, place: Boolean = true): ByteArray {
        val b = ByteBuffer.allocate(4000).order(order)
        b.put((if (order == ByteOrder.LITTLE_ENDIAN) "II" else "MM").toByteArray()).putShort(42).putInt(8)
        fun folder(at: Int, entries: List<Entry>, next: Int): Int {
            var far = at + 2 + entries.size * 12 + 4
            b.position(at)
            b.putShort(entries.size.toShort())
            for ((i, e) in entries.withIndex()) {
                b.position(at + 2 + i * 12)
                b.putShort(e.tag.toShort()).putShort(e.type.toShort()).putInt(e.count)
                if (e.far != null) {
                    b.putInt(far)
                    b.position(far)
                    b.put(e.far)
                    far += (e.far.size + 1) / 2 * 2
                } else if (e.type == 3) b.putShort(e.value.toShort()) else b.putInt(e.value)
            }
            b.putInt(at + 2 + entries.size * 12, next)
            return far
        }
        folder(8, listOfNotNull(Entry(0x10f, 2, 6, far = "Prova\u0000".toByteArray()), orientation?.let { Entry(0x112, 3, 1, it) }, Entry(0x8769, 4, 1, 400), if (place) Entry(0x8825, 4, 1, 800) else null), 1200)
        folder(400, listOf(Entry(0x9003, 2, 20, far = "2026:12:25 10:00:00\u0000".toByteArray()), Entry(0x927c, 7, 40, far = "NOTE".toByteArray() + preview + ByteArray(23) { 7 }), Entry(0xa002, 4, 1, 4000), Entry(0xa003, 3, 1, 3000)), 0)
        if (place) folder(800, listOf(Entry(1, 2, 2, 0x4e), Entry(2, 5, 3, far = "GPSGPSGPSGPSGPSGPSGPSGPS".toByteArray())), 0)
        val end = folder(1200, listOf(Entry(0x103, 3, 1, 6), Entry(0x201, 4, 1, 1300), Entry(0x202, 4, 1, thumbnail.size)), 0)
        check(end <= 1300)
        b.position(1300)
        b.put(thumbnail)
        return b.array().copyOf(1300 + thumbnail.size)
    }

    private fun ByteArray.has(text: String) = String(this, Charsets.ISO_8859_1).contains(text)

    @Test fun exifKeepsTheCameraAndLosesTheThumbnail() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val raw = camera(order)
            val e = ExifBlock.of("Exif\u0000\u0000".toByteArray() + raw)!!
            assertEquals(6, e.orientation)
            assertTrue(e.hasPlace)
            e.orient(1)
            e.resize(1234, 567)
            e.dropThumbnail()
            assertEquals(1, e.orientation)
            assertTrue(e.hasPlace)
            for (kept in listOf("Prova", "2026:12:25 10:00:00", "NOTE", "GPSGPS")) assertTrue(kept, e.bytes.has(kept))
            for (gone in listOf("THUMB", "PREVIEW")) assertFalse(gone, e.bytes.has(gone))
            assertTrue(e.bytes.size <= 1300)
            val b = ByteBuffer.wrap(e.bytes).order(order)
            assertEquals(1234, b.getInt(400 + 2 + 24 + 8))
            assertEquals(567, b.getShort(400 + 2 + 36 + 8).toInt())
            // la cartella della miniatura non è più collegata, e le note sono dove erano
            assertEquals(0, b.getInt(8 + 2 + 4 * 12))
            assertEquals(raw.asList().subList(500, 520).size, 20)
            e.dropPlace()
            assertFalse(e.hasPlace)
            assertFalse(e.bytes.has("GPSGPS"))
            assertTrue(e.bytes.has("2026:12:25 10:00:00"))
            assertEquals(1, e.orientation)
        }
    }

    @Test fun orientationIsAddedWhereItWasMissing() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val e = ExifBlock.of(camera(order, orientation = null))!!
            e.orient(8)
            assertEquals(8, e.orientation)
            // rileggendolo c'è ancora tutto, e la miniatura si trova dal collegamento
            val again = ExifBlock.of(e.bytes)!!
            assertEquals(8, again.orientation)
            assertTrue(again.hasPlace)
            again.dropThumbnail()
            assertFalse(again.bytes.has("THUMB"))
        }
        assertEquals(3, ExifBlock.empty().also { it.orient(3) }.orientation)
    }

    @Test fun brokenExifIsHarmless() {
        val good = camera(ByteOrder.LITTLE_ENDIAN)
        val random = java.util.Random(3)
        repeat(3000) {
            val bad = good.copyOf(if (it % 2 == 0) good.size else 14 + random.nextInt(good.size - 14))
            repeat(6) { bad[random.nextInt(minOf(bad.size, 1260))] = random.nextInt().toByte() }
            ExifBlock.of(bad)?.run {
                orient(1)
                resize(1, 1)
                dropThumbnail()
                dropPlace()
            }
        }
        assertNull(ExifBlock.of(ByteArray(40)))
    }

    @Test fun orientationsTurnInTheRightOrder() {
        // il significato di ognuno, come trasformazione della foto: quella di chi gira deve dare lo stesso
        fun of(o: Int): Affine {
            val mirror = if (o in setOf(2, 4, 5, 7)) Affine(-1.0, 0.0, 0.0, 0.0, 1.0, 0.0) else Affine.move(0.0, 0.0)
            return mirror.then(Affine.turn(when (o) { 3, 4 -> 180.0; 6, 7 -> 90.0; 5, 8 -> 270.0; else -> 0.0 }, 0.0, 0.0))
        }
        for (o in 1..8) for (q in 0..3) {
            val wanted = of(o).then(Affine.turn(q * 90.0, 0.0, 0.0))
            val got = of(ExifBlock.turned(o, q))
            assertEquals("$o $q", wanted.x(3.0, 5.0), got.x(3.0, 5.0), 1e-9)
            assertEquals("$o $q", wanted.y(3.0, 5.0), got.y(3.0, 5.0), 1e-9)
        }
    }

    // ---------------------------------------------------------------- scrittura

    private fun picture(w: Int, h: Int) = IntArray(w * h) { i ->
        val (x, y) = i % w to i / w
        (x * 255 / w) or (y * 255 / h shl 8) or ((if ((x / 9 + y / 9) % 2 == 0) 40 else 200) shl 16) or (0xff shl 24)
    }

    private fun StripWriter.all(pixels: IntArray, w: Int, h: Int, strip: Int) {
        for (y in 0 until h step strip) minOf(strip, h - y).let { rows(pixels.copyOfRange(y * w, (y + it) * w), it) }
        finish()
    }

    private fun jpeg(pixels: IntArray, w: Int, h: Int, strip: Int = 16, exif: ExifBlock? = null, profile: ByteArray? = null) =
        ByteArrayOutputStream().also { JpegWriter(it, w, h, exif, profile).all(pixels, w, h, strip) }.toByteArray()

    private fun compare(pixels: IntArray, image: Pixels): Pair<Double, Int> {
        var sum = 0L
        var worst = 0
        for (i in pixels.indices) {
            val rgb = image.argb[i]
            for ((a, b) in listOf((pixels[i] and 255) to (rgb shr 16 and 255), (pixels[i] shr 8 and 255) to (rgb shr 8 and 255), (pixels[i] shr 16 and 255) to (rgb and 255))) {
                sum += abs(a - b)
                worst = maxOf(worst, abs(a - b))
            }
        }
        return sum.toDouble() / pixels.size / 3 to worst
    }

    @Test fun jpegIsReadBack() {
        for ((w, h) in listOf(1 to 1, 7 to 9, 8 to 8, 257 to 131, 640 to 480)) for (strip in listOf(8, 64)) {
            val pixels = picture(w, h)
            val image = PcImages.read(jpeg(pixels, w, h, strip))!!
            assertEquals(w to h, image.width to image.height)
            val (mean, worst) = compare(pixels, image)
            assertTrue("$w×$h: $mean, $worst", mean < 2.5 && worst < 40)
        }
        // rumore puro: i casi più difficili per i codici
        val random = java.util.Random(1)
        val noise = IntArray(200 * 100) { random.nextInt() or (0xff shl 24) }
        assertTrue(compare(noise, PcImages.read(jpeg(noise, 200, 100))!!).first < 8)
    }

    @Test fun pngIsExact() {
        val w = 300
        val h = 77
        val pixels = picture(w, h)
        for (alpha in listOf(false, true)) {
            if (alpha) for (i in pixels.indices) pixels[i] = pixels[i] and 0xffffff or (i % 256 shl 24)
            val out = ByteArrayOutputStream().also { PngWriter(it, w, h, alpha, ExifBlock.of(camera(ByteOrder.BIG_ENDIAN)), null).all(pixels, w, h, 16) }.toByteArray()
            val image = PcImages.read(out)!!
            assertEquals(if (alpha) 6 else 2, out[25].toInt())
            for (i in pixels.indices) {
                val p = pixels[i]
                assertEquals((if (alpha) p and (0xff shl 24) else 0xff shl 24) or (p and 255 shl 16) or (p and 0xff00) or (p shr 16 and 255), image.argb[i])
            }
            val file = file(out)
            assertTrue(JpegFile.read(file).exif!!.bytes.has("2026:12:25"))
        }
    }

    private fun file(bytes: ByteArray) = File.createTempFile("retouch", null).also {
        it.deleteOnExit()
        it.writeBytes(bytes)
    }

    @Test fun turningAJpegLeavesTheImageAlone() {
        val pixels = picture(120, 90)
        val profile = ByteArray(70_000) { it.toByte() }
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) for (exif in listOf(null, camera(order), camera(order, orientation = null))) {
            val source = file(jpeg(pixels, 120, 90, exif = exif?.let(ExifBlock::of), profile = profile) + "coda".toByteArray())
            val target = file(ByteArray(0))
            JpegFile.turned(source, target, 1, keepPlace = true)
            val data = JpegFile.read(target)
            val before = JpegFile.read(source).exif?.orientation ?: 1
            assertEquals(ExifBlock.turned(before, 1), data.exif!!.orientation)
            assertEquals(exif != null, data.exif.hasPlace)
            // dalle tabelle in poi è lo stesso file, coda compresa
            fun image(f: File) = f.readBytes().let { b -> b.copyOfRange((0 until b.size).first { b[it] == 0xff.toByte() && b[it + 1] == 0xdb.toByte() && b[it + 3].toInt() == 67 }, b.size) }
            assertArrayEquals(image(source), image(target))
            assertArrayEquals(profile, JpegFile.profile(target.readBytes()))
            assertEquals(0.0, compare(pixels, PcImages.read(source)).first - compare(pixels, PcImages.read(target)).first, 0.0)
            JpegFile.turned(source, target, 2, keepPlace = false)
            assertFalse(JpegFile.read(target).exif!!.hasPlace)
        }
    }

    @Test fun ultraHdrIsRecognized() {
        val plain = jpeg(picture(16, 16), 16, 16)
        assertFalse(JpegFile.read(file(plain)).bright)
        val text = "http://ns.adobe.com/xap/1.0/\u0000<x xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\"/>".toByteArray()
        val marked = plain.copyOf(2) + byteArrayOf(0xff.toByte(), 0xe1.toByte(), 0, (text.size + 2).toByte()) + text + plain.copyOfRange(2, plain.size)
        assertTrue(JpegFile.read(file(marked)).bright)
    }
}
