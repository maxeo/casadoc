package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.Apng
import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.EpsDecoder
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.Jpeg
import net.maxeo.casadoc.photo.decode.MotionPhoto
import net.maxeo.casadoc.photo.decode.Pixels
import net.maxeo.casadoc.photo.decode.PngPieces
import net.maxeo.casadoc.photo.decode.RawPreview
import net.maxeo.casadoc.photo.decode.argb
import net.maxeo.casadoc.photo.decode.gray
import net.maxeo.casadoc.photo.decode.rgb
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Immagini dentro altri file: anteprime dei raw e degli EPS, foto in movimento, png animati, Photo CD, puntatori, HAM. */
class ContainerTest {
    private fun jpeg(w: Int, h: Int, color: Int = 0x3366cc): ByteArray = PcImages.plain(w, h, color, "jpg")

    private fun bytes(size: Int, little: Boolean = true, block: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN).apply(block).array()
    private fun ByteBuffer.text(s: String) = put(s.toByteArray(Charsets.ISO_8859_1))

    /** Una cartella tiff in [at] con campi (numero, tipo, quanti, valore). */
    private fun ByteBuffer.folder(at: Int, next: Int, vararg fields: List<Int>) {
        position(at)
        putShort(fields.size.toShort())
        for ((tag, type, count, value) in fields) {
            putShort(tag.toShort()).putShort(type.toShort()).putInt(count)
            if (type == 3 && count == 1) putShort(value.toShort()).putShort(0) else putInt(value)
        }
        putInt(next)
    }

    private fun check(raw: ByteArray, width: Int, height: Int, orientation: Int, at: Int) {
        val f = Input(raw)
        val p = RawPreview.find(f)!!
        assertEquals("$width × $height, $orientation, $at", "${p.width} × ${p.height}, ${p.orientation}, ${p.at}")
        assertEquals(width, PcImages.read(p.bytes(f))!!.width)
    }

    /** Un crw rovinato, col mucchio che contiene sé stesso: si smette di cercare. */
    @Test(timeout = 20_000) fun crwInsideItself() {
        val entries = 500
        val size = 14 + 2 + entries * 10 + 4
        assertNull(RawPreview.find(Input(bytes(size) {
            text("II").putInt(14).text("HEAPCCDR")
            putShort(entries.toShort())
            repeat(entries) { putShort(0x2800).putInt(size - 14).putInt(0) }
        })))
    }

    @Test fun rawWithFolders() {
        val small = jpeg(160, 120)
        val big = jpeg(1200, 800)
        // come cr2, nef, arw, pef, srw: miniatura nella seconda cartella, foto grande in una sotto
        for (little in listOf(true, false)) check(bytes(400 + small.size + big.size + 5000, little) {
            text(if (little) "II" else "MM").putShort(42).putInt(8)
            folder(8, 100, listOf(274, 3, 1, 6), listOf(330, 4, 1, 200), listOf(259, 3, 1, 1))
            folder(100, 0, listOf(0x201, 4, 1, 400), listOf(0x202, 4, 1, small.size))
            folder(200, 0, listOf(259, 3, 1, 6), listOf(273, 4, 1, 400 + small.size), listOf(279, 4, 1, big.size))
            position(400)
            put(small).put(big)
        }, 1200, 800, 6, 400 + small.size)
        // Panasonic: numero di versione suo, jpeg in un campo
        check(bytes(100 + big.size) {
            text("II").putShort(0x55).putInt(8)
            folder(8, 0, listOf(0x2e, 7, big.size, 100), listOf(274, 3, 1, 8))
            position(100)
            put(big)
        }, 1200, 800, 8, 100)
        // cartella in un cerchio, e jpeg solo «da qualche parte»: si trova cercando
        check(bytes(3000 + big.size) {
            text("II").putShort(42).putInt(8)
            folder(8, 8, listOf(274, 3, 1, 3))
            position(3000)
            put(big)
        }, 1200, 800, 3, 3000)
    }

    @Test fun rawWithOwnBlocks() {
        val big = jpeg(900, 700)
        check(bytes(200 + big.size, false) {
            text("FUJIFILMCCD-RAW ")
            putInt(84, 200).putInt(88, big.size)
            position(200)
            put(big)
        }, 900, 700, 1, 200)
        // Sigma: l'elenco è in fondo
        check(bytes(300 + big.size + 40) {
            text("FOVb")
            putInt(36, 90)
            position(100)
            text("SECi").putInt(0).putInt(2).putInt(18).putInt(900).putInt(700).putInt(0).put(big)
            val directory = 128 + big.size
            position(directory)
            text("SECd").putInt(0).putInt(1).putInt(100).putInt(28 + big.size).text("IMA2")
            putInt(capacity() - 4, directory)
        }, 900, 700, 6, 128)
        // Canon CRW: un mucchio con l'elenco in fondo
        check(bytes(26 + 64 + big.size + 40) {
            text("II").putInt(26).text("HEAPCCDR")
            position(26 + 28)
            put(big)
            val table = 28 + big.size
            putShort(1).putShort(0x2007).putInt(big.size).putInt(28)
            putInt(capacity() - 4, table)
        }, 900, 700, 1, 54)
    }

    /** CR3: scatole come i video; l'orientamento sta in un tiff dentro CMT1, la foto grande nella prima traccia. */
    @Test fun rawInBoxes() {
        fun box(kind: String, data: ByteArray) = bytes(8 + data.size, false) { putInt(8 + data.size).text(kind).put(data) }
        val big = jpeg(1600, 1000)
        val exif = bytes(40) { text("II").putShort(42).putInt(8); folder(8, 0, listOf(274, 3, 1, 8)) }
        val head = box("ftyp", "crx     isom".toByteArray())
        fun moov(at: Long) = box("moov", box("uuid", byteArrayOf(0x85.toByte(), 0xc0.toByte()) + ByteArray(14) + box("CMT1", exif)) +
            box("trak", box("mdia", box("minf", box("stbl", box("stsz", bytes(12, false) { putInt(0).putInt(big.size).putInt(1) }) + box("co64", bytes(16, false) { putInt(0).putInt(1).putLong(at) }))))))
        val at = head.size + moov(0).size + 8
        check(head + moov(at.toLong()) + box("mdat", big), 1600, 1000, 8, at)
    }

    @Test fun jpegHeaders() {
        assertNull(Jpeg.read(Input(byteArrayOf(-1, -40, -1)), 0))
        assertEquals(0, Jpeg.read(Input(jpeg(30, 20)), 0)!!.orientation)
    }

    // ---------------------------------------------------------------- foto in movimento

    private val video = bytes(24, false) { putInt(24).text("ftypmp42").putInt(0).text("mp42isom") } + bytes(16, false) { putInt(16).text("moov").putLong(0) } + bytes(1008, false) { putInt(1008).text("mdat") }

    private fun motion(b: ByteArray): MotionPhoto? {
        val f = File.createTempFile("foto", ".jpg")
        try {
            f.writeBytes(b)
            val m = MotionPhoto.find(f) ?: return null
            val out = File(f.path + ".mp4")
            m.extract(f, out)
            assertArrayEquals(video, out.readBytes().also { out.delete() })
            return m
        } finally {
            f.delete()
        }
    }

    @Test fun motionPhotos() {
        val photo = jpeg(64, 48)
        assertNull(motion(photo))
        assertNull(motion(photo + ByteArray(500) + "ftyp".toByteArray() + ByteArray(500)))
        assertEquals(photo.size.toLong(), motion(photo + video)!!.at)
        // Samsung: un nome prima e un elenco dopo
        assertEquals(photo.size + 16L, motion(photo + "MotionPhoto_Data".toByteArray() + video + "SEFH".toByteArray() + ByteArray(40) + "SEFT".toByteArray())!!.at)
        fun box(kind: String, data: ByteArray) = bytes(8 + data.size, false) { putInt(8 + data.size).text(kind).put(data) }
        val heic = box("ftyp", "heic    mif1".toByteArray()) + box("meta", ByteArray(40))
        assertNull(motion(heic))
        assertEquals(heic.size + 8L, motion(heic + box("mpvd", video))!!.at)
        assertEquals(heic.size.toLong(), motion(heic + video)!!.at)
    }

    // ---------------------------------------------------------------- png animati

    private fun pieces(w: Int, h: Int, color: Int): List<Pair<String, ByteArray>> {
        val png = PcImages.plain(w, h, color, "png")
        val b = ByteBuffer.wrap(png)
        var at = 8
        return buildList {
            while (at < png.size) {
                val n = b.getInt(at)
                add(String(png, at + 4, 4) to png.copyOfRange(at + 8, at + 8 + n))
                at += n + 12
            }
        }
    }

    @Test fun animatedPng() {
        val red = 0xffff0000.toInt()
        val blue = 0x800000ff.toInt()
        fun control(n: Int, w: Int, h: Int, x: Int, y: Int, dispose: Int, blend: Int) = PngPieces.chunk("fcTL", bytes(26, false) { putInt(n).putInt(w).putInt(h).putInt(x).putInt(y).putShort(1).putShort(20).put(dispose.toByte()).put(blend.toByte()) })
        val first = pieces(8, 6, red)
        val second = pieces(3, 2, blue).filter { it.first == "IDAT" }
        val b = PngPieces.SIGNATURE + PngPieces.chunk("IHDR", first[0].second) + PngPieces.chunk("acTL", bytes(8, false) { putInt(3).putInt(0) }) + control(0, 8, 6, 0, 0, 0, 0) +
            first.filter { it.first == "IDAT" }.map { PngPieces.chunk("IDAT", it.second) }.reduce(ByteArray::plus) +
            control(1, 3, 2, 1, 1, 2, 1) + second.map { PngPieces.chunk("fdAT", bytes(4, false) { putInt(2) } + it.second) }.reduce(ByteArray::plus) +
            control(3, 3, 2, 5, 4, 1, 0) + second.map { PngPieces.chunk("fdAT", bytes(4, false) { putInt(4) } + it.second) }.reduce(ByteArray::plus) + PngPieces.chunk("IEND", ByteArray(0))
        val a = Apng.open(Input(b), onPc)!!
        assertEquals(3, a.count)
        assertEquals(50, a.next())
        assertTrue(a.canvas.all { it == red })
        a.next()
        assertEquals(argb(255, 127, 0, 128), a.canvas[1 * 8 + 1])
        a.next()
        // il secondo è tornato indietro, il terzo sostituisce anche la trasparenza
        assertEquals(red, a.canvas[1 * 8 + 1])
        assertEquals(blue, a.canvas[4 * 8 + 5])
        a.next()
        assertTrue(a.canvas.all { it == red })
        assertNull(Apng.open(Input(File("src/test/resources/photo/rgb.png")), onPc))
    }

    // ---------------------------------------------------------------- altri

    private fun decode(b: ByteArray, extension: String): Pixels = Input(b).let { Decoders.decode(Decoders.find(it, extension)!!, it, onPc) }

    @Test fun epsPreviews() {
        val sample = File("src/test/resources/photo/rgb-lzw.tif").readBytes()
        val expected = PcImages.read(File("src/test/resources/photo/rgb.png"))
        val script = "%!PS-Adobe-3.0 EPSF-3.0\n".toByteArray()
        assertEquals(0, distance(decode(bytes(30 + script.size + sample.size) {
            putInt(0xc6d3d0c5.toInt()).putInt(30).putInt(script.size).putInt(0).putInt(0).putInt(30 + script.size).putInt(sample.size)
            position(30)
            put(script).put(sample)
        }, "eps"), expected))
        // WMF con una bitmap a 24 bit dentro uno StretchDIBits
        val dib = bytes(40 + 16) { putInt(40).putInt(2).putInt(2).putShort(1).putShort(24); position(40); put(byteArrayOf(0, 0, -1, 0, -1, 0, 0, 0, -1, 0, 0, -1, -1, -1, 0, 0)) }
        val record = bytes(28 + dib.size) { putInt((28 + dib.size) / 2).putShort(0x0f43); position(28); put(dib) }
        val wmf = bytes(18 + record.size + 6) { putShort(1).putShort(9); position(18); put(record).putInt(3).putShort(0) }
        val p = decode(bytes(30 + wmf.size) { putInt(0xc6d3d0c5.toInt()).putInt(30).putInt(0).putInt(30).putInt(wmf.size); position(30); put(wmf) }, "eps")
        assertArrayEquals(intArrayOf(rgb(0, 0, 255), rgb(255, 255, 255), rgb(255, 0, 0), rgb(0, 255, 0)), p.argb)
        assertArrayEquals(intArrayOf(gray(0), gray(255), gray(255), gray(0)), decode("%!PS-Adobe-3.0 EPSF-3.0\n%%BeginPreview: 2 2 1 2\n% 80\n% 40\n%%EndPreview\n".toByteArray(), "eps").argb)
        assertEquals(EpsDecoder.NO_PREVIEW.toString(), runCatching { decode(script, "eps") }.exceptionOrNull()?.message)
    }

    @Test fun photoCd() {
        val b = ByteArray(96 * 2048 + 768 * 512 * 3 / 2)
        "PCD_IPI".toByteArray().copyInto(b, 2048)
        // grigio a sinistra, bianco a destra: i colori neutri sono 156 e 137
        for (y in 0 until 256) (96 * 2048 + y * 2304).let { at ->
            for (x in 0 until 1536) b[at + x] = (if (x % 768 < 384) 94 else 190).toByte()
            b.fill(156.toByte(), at + 1536, at + 1920)
            b.fill(137.toByte(), at + 1920, at + 2304)
        }
        decode(b, "pcd").let { assertEquals("768 × 512", "${it.width} × ${it.height}"); assertEquals(gray(127), it.argb[0]); assertEquals(gray(255), it.argb[767]) }
        b[2048 + 1538] = 1
        // girata a sinistra: quello che era a destra va in alto
        decode(b, "pcd").let { assertEquals("512 × 768", "${it.width} × ${it.height}"); assertEquals(gray(255), it.argb[0]); assertEquals(gray(127), it.argb.last()) }
    }

    @Test fun cursor() {
        val b = File("src/test/resources/photo/sizes.ico").readBytes().also { it[2] = 2 }
        assertEquals(0, distance(decode(b, "cur"), PcImages.read(File("src/test/resources/photo/ico.png"))))
    }

    /** HAM dell'Amiga: un colore della tavolozza e poi un canale alla volta. */
    @Test fun heldColors() {
        fun chunk(kind: String, data: ByteArray) = bytes(8 + data.size, false) { text(kind).putInt(data.size).put(data) }
        val codes = listOf(0x01, 0x1f, 0x2f, 0x30)
        val body = ByteArray(12) { p -> if (p % 2 == 1) 0 else codes.indices.sumOf { (codes[it] shr (p / 2) and 1) shl (7 - it) }.toByte() }
        val inside = "ILBM".toByteArray() + chunk("BMHD", bytes(20, false) { putShort(4).putShort(1).putInt(0).put(6) }) + chunk("CMAP", byteArrayOf(0, 0, 0, 0x10, 0x20, 0x30)) + chunk("CAMG", bytes(4, false) { putInt(0x800) }) + chunk("BODY", body)
        assertArrayEquals(intArrayOf(rgb(0x10, 0x20, 0x30), rgb(0x10, 0x20, 0xff), rgb(0xff, 0x20, 0xff), rgb(0xff, 0, 0xff)), decode(chunk("FORM", inside), "iff").argb)
    }
}
