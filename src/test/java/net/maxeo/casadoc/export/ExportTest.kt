package net.maxeo.casadoc.export

import net.maxeo.casadoc.photo.PcImages
import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Embedded
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.Pixels
import net.maxeo.casadoc.retouch.StripWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

class ExportTest {
    @Test fun lockedSidesFollowEachOther() {
        val s = Sizing(4000, 3000)
        assertEquals(2000 to 1500, s.width(2000).let { it.width to it.height })
        assertEquals(1333 to 1000, s.height(1000).let { it.width to it.height })
        assertEquals(25, s.width(1000).percent)
        assertEquals(1280 to 960, s.longSide(1280).let { it.width to it.height })
        assertEquals(2000 to 1500, s.percent(50).let { it.width to it.height })
        assertTrue(s.width(5000).enlarged)
        assertTrue(s.width(2000).original().same)
        // un lato sottile non arriva mai a zero
        assertEquals(1, Sizing(10_000, 10).width(100).height)
    }

    @Test fun openLockDeformsAndClosingKeepsTheWidth() {
        val s = Sizing(4000, 3000).lock(false).width(1000).height(1000)
        assertEquals(1000 to 1000, s.width to s.height)
        assertEquals(1000 to 750, s.lock(true).let { it.width to it.height })
    }

    @Test fun wrongSizesSayWhy() {
        val s = Sizing(4000, 3000)
        assertEquals(SizeProblem.EMPTY, s.width(0).problem(16_383, 100_000_000))
        assertEquals(SizeProblem.FORMAT, s.width(20_000).problem(16_383, 1_000_000_000))
        assertEquals(SizeProblem.MEMORY, s.width(12_000).problem(65_500, 50_000_000))
        assertNull(s.problem(65_500, 1))
        assertEquals(listOf(2048, 1280), Sizing.sides(3000, 2000))
        assertEquals(10.16, Sizing.centimeters(1200, 300), 0.001)
    }

    @Test fun qualityFromWeight() {
        val weigh = { q: Int -> q * 1000L }
        assertEquals(73, bestQuality(73_500, weigh))
        assertEquals(100, bestQuality(1_000_000, weigh))
        assertNull(bestQuality(999, weigh))
    }

    /** Un'immagine con le sfumature, un angolo trasparente e un bordo a metà. */
    private fun picture(w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val a = if (x < w / 4 && y < h / 4) 0 else if (x == w / 4 && y < h / 4) 200 else 255
        if (a == 0) 0 else (x * 255 / w) or ((y * 255 / h) shl 8) or (128 shl 16) or (a shl 24)
    }

    private fun feed(to: StripWriter, pixels: IntArray, w: Int, step: Int = 7) {
        val h = pixels.size / w
        for (top in 0 until h step step) to.rows(pixels.copyOfRange(top * w, minOf(h, top + step) * w), minOf(step, h - top))
        to.finish()
    }

    private fun bytes(write: (ByteArrayOutputStream) -> StripWriter, pixels: IntArray, w: Int) = ByteArrayOutputStream().also { feed(write(it), pixels, w) }.toByteArray()

    private fun decoded(data: ByteArray, extension: String): Pixels {
        val input = Input(data)
        return Decoders.decode(Decoders.find(input, extension)!!, input, Embedded { null })
    }

    /** Come li ridà un lettore: 0xAARRGGBB. */
    private fun argb(p: Int) = (p and 0xff00ff00.toInt()) or (p and 255 shl 16) or (p shr 16 and 255)

    private fun near(expected: Int, actual: Int, by: Int) = listOf(0, 8, 16, 24).all { abs((expected ushr it and 255) - (actual ushr it and 255)) <= by }

    @Test fun tiffReadBack() {
        val (w, h) = 301 to 517
        val src = picture(w, h)
        for (compress in listOf(true, false)) for (alpha in listOf(true, false)) {
            val file = File.createTempFile("export", ".tif").apply { deleteOnExit() }
            TiffWriter(file, w, h, alpha, compress, 300, null).use { feed(it, src, w) }
            val got = decoded(file.readBytes(), "tif")
            assertEquals(w to h, got.width to got.height)
            val expected = IntArray(src.size) { argb(src[it]).let { c -> if (alpha) c else c or (255 shl 24) } }
            assertArrayEquals("compress $compress alpha $alpha", expected, got.argb)
        }
    }

    @Test fun tgaReadBack() {
        val (w, h) = 90 to 60
        val src = picture(w, h)
        for (alpha in listOf(true, false)) {
            val got = decoded(bytes({ TgaWriter(it, w, h, alpha) }, src, w), "tga")
            val expected = IntArray(src.size) { argb(src[it]).let { c -> if (alpha) c else c or (255 shl 24) } }
            assertArrayEquals(expected, got.argb)
        }
    }

    @Test fun bmpReadBack() {
        val (w, h) = 91 to 33
        val src = picture(w, h)
        val got = PcImages.read(bytes({ BmpWriter(it, w, h) }, src, w))!!
        for (y in 0 until h) for (x in 0 until w) assertEquals(argb(src[y * w + x]) and 0xffffff, got.argb[y * w + x] and 0xffffff)
    }

    private fun palette(src: IntArray, w: Int, most: Int, transparent: Boolean, edge: Int = 0xffffff) =
        FewColors.Count(w, transparent, edge).also { feed(it, src, w) }.colors(most)

    @Test fun fewExactColorsStayTheirs() {
        val w = 40
        val colors = intArrayOf(0xff0000ff.toInt(), 0xff00ff00.toInt(), 0xffff0000.toInt(), 0xff123456.toInt())
        val src = IntArray(w * 20) { colors[(it / 3) % colors.size] }
        for (most in listOf(4, 256)) {
            val got = PcImages.read(bytes({ IndexedPngWriter(it, w, 20, palette(src, w, most, false), 0xffffff, 100, null) }, src, w))!!
            for (i in src.indices) assertEquals(argb(src[i]), got.argb[i])
        }
    }

    @Test fun fewColorsWithClearParts() {
        val (w, h) = 128 to 96
        val src = picture(w, h)
        for (most in listOf(2, 16, 200, 256)) {
            val p = palette(src, w, most, true, 0x000000)
            assertTrue(p.size <= most)
            val png = PcImages.read(bytes({ IndexedPngWriter(it, w, h, p, 0x000000, 100, 150) }, src, w))!!
            val gif = PcImages.read(bytes({ StillGifWriter(it, w, h, p, 0x000000, 100) }, src, w))!!
            for (got in listOf(png, gif)) {
                assertEquals(w to h, got.width to got.height)
                assertEquals("trasparente, $most", 0, got.argb[0] ushr 24)
                assertEquals(255, got.argb[w * h - 1] ushr 24)
                if (most >= 200) assertTrue(near(argb(src[src.size - 1]), got.argb[w * h - 1], 24))
            }
            // le due scritture hanno gli stessi punti
            for (y in 0 until h) for (x in 0 until w) if (png.argb[y * w + x] ushr 24 != 0) assertEquals(png.argb[y * w + x], gif.argb[y * w + x])
        }
    }

    @Test fun edgeColorFillsHalfClearPoints() {
        val half = 0x80ffffff.toInt()
        assertEquals(0x808080, FewColors.solid(half, true, 0x000000))
        assertEquals(0xffffff, FewColors.solid(half, true, 0xffffff))
        assertEquals(-1, FewColors.solid(0x7fffffff, true, 0))
    }

    private class Kept(val width: Int) : StripWriter {
        val pixels = ArrayList<Int>()
        val counts = ArrayList<Int>()
        override fun rows(pixels: IntArray, count: Int) {
            counts += count
            this.pixels.addAll(pixels.copyOf(count * width).asList())
        }

        override fun finish() = Unit
    }

    @Test fun resizingKeepsFlatColorsAndSize() {
        val src = IntArray(100 * 80) { 0xff336699.toInt() }
        for (how in listOf(Resample.SHARP, Resample.DOTS)) for ((w, h) in listOf(33 to 27, 250 to 201)) {
            val got = Kept(w)
            feed(resized(got, 100, 80, w, h, how), src, 100, 13)
            assertEquals(w * h, got.pixels.size)
            assertTrue(got.pixels.all { it == src[0] })
            // il JPEG vuole righe a multipli di otto, tranne le ultime
            assertTrue(got.counts.dropLast(1).all { it % 8 == 0 })
        }
    }

    @Test fun dotsCopyPointsAsTheyAre() {
        val src = intArrayOf(-1, 0xff000000.toInt(), 0xff000000.toInt(), -1)
        val got = Kept(4)
        feed(resized(got, 2, 2, 4, 4, Resample.DOTS), src, 2)
        assertEquals(listOf(-1, -1, 0xff000000.toInt(), 0xff000000.toInt()), got.pixels.take(4))
    }

    @Test fun blurSoftensAnEdge() {
        val w = 20
        val src = IntArray(w * w) { if (it % w < w / 2) 0xff000000.toInt() else -1 }
        val got = Kept(w)
        feed(blurred(got, w, w, 1.5f), src, w)
        assertTrue(got.pixels[w / 2 - 1] and 255 in 1..127)
        assertEquals(-1, got.pixels[w - 1])
    }
}
