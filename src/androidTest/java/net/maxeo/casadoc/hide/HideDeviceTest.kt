package net.maxeo.casadoc.hide

import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import net.maxeo.casadoc.HidingPhoto
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrScript
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.MotionPhoto
import net.maxeo.casadoc.retouch.ExifBlock
import net.maxeo.casadoc.retouch.JpegFile
import net.maxeo.casadoc.vision.FaceFinder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import kotlin.math.abs

/** «Nascondi i dati» coi modelli veri: le foto sono fogli scritti qui, con dati inventati. */
@RunWith(AndroidJUnit4::class)
class HideDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "hide-test-${UUID.randomUUID()}").also { it.mkdirs() }

    @After fun tidy() { folder.deleteRecursively() }

    private val secrets = listOf(DataKind.PHONE to "333 1234567", DataKind.EMAIL to "mario.rossi@example.com", DataKind.IBAN to "IT60 X054 2811 1010 0000 0123 456",
        DataKind.CARD to "4111 1111 1111 1111", DataKind.TAX_CODE to "RSSMRA85T10A562S")

    private fun Canvas.write(text: String, x: Float, y: Float, size: Float, color: Int = Color.BLACK) = drawText(text, x, y, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color })

    /** Un foglio con tutti i dati, le lettere alte [size]. */
    private fun page(w: Int, h: Int, size: Float, space: ColorSpace.Named = ColorSpace.Named.SRGB, slant: Float = 0f) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, false, ColorSpace.get(space)).also { b ->
        Canvas(b).apply {
            drawColor(0xfff4f0e6.toInt())
            rotate(slant, w / 2f, h / 2f)
            write("Buona giornata", w * .1f, h * .12f, size)
            secrets.forEachIndexed { i, (_, t) -> write(t, w * .1f, h * (.24f + i * .13f), size) }
            write("Arrivederci", w * .1f, h * .92f, size)
        }
    }

    private fun jpeg(b: Bitmap, quality: Int = 92) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /** Un JPEG che si guarda come [upright], coi punti girati nel file secondo l'orientamento [o]. */
    private fun oriented(upright: Bitmap, o: Int): ByteArray {
        // il contrario di come si raddrizza
        val m = Matrix().apply {
            if (o in setOf(2, 4, 5, 7)) postScale(-1f, 1f)
            when (o) { 3, 4 -> postRotate(180f); 6, 7 -> postRotate(90f); 5, 8 -> postRotate(270f) }
        }.let { f -> Matrix().also { assertTrue(f.invert(it)) } }
        val bytes = jpeg(Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, m, true))
        return ByteArrayOutputStream().also {
            it.write(bytes, 0, 2)
            JpegFile.writeExif(it, ExifBlock.empty().apply { orient(o) })
            it.write(bytes, 2, bytes.size - 2)
        }.toByteArray()
    }

    private fun decoded(bytes: ByteArray) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    private fun copy(photo: HidePhoto, zones: List<Zone>, style: CoverStyle) = ByteArrayOutputStream().also { photo.write(it, photo.covering(zones, style), Progress()) }.toByteArray()

    /** Tutto il testo che si legge, senza spazi. */
    private fun text(b: Bitmap): String = OcrEngine(context, listOf(OcrScript.LATIN)).use { it.readings(b)!! }.flatten().joinToString("\n") { l -> l.words.joinToString("") { it.text } }.uppercase()

    /** Di ogni dato nessun pezzo di quattro lettere si legge ancora; il resto del foglio sì. */
    private fun assertHidden(what: String, b: Bitmap) {
        val read = text(b)
        for ((_, t) in secrets) t.uppercase().replace(" ", "").windowed(4).forEach { assertFalse("$what: «$it» si legge ancora in $read", it in read) }
        assertTrue("$what: $read", "BUONA" in read && "ARRIVEDERCI" in read)
    }

    private fun assertAll(what: String, f: Findings) {
        assertTrue("$what: non ha letto", f.text && f.faces)
        assertEquals(what, secrets.map { it.first }.toSet(), f.items.map { it.kind }.filter { it != DataKind.FACE }.toSet())
    }

    @Test fun nothingCoveredCanBeReadInTheCopy() {
        val upright = page(1600, 1200, 60f)
        assertTrue("la prova non vale se non si leggeva", secrets.all { (_, t) -> t.uppercase().replace(" ", "").take(6) in text(upright) })
        for (o in 1..8) HidePhoto.open(context, BytesContent("foglio.jpg", oriented(upright, o))).use { photo ->
            assertEquals(1600 to 1200, photo.width to photo.height)
            val found = DataFinder(context).look(photo)
            assertAll("orientamento $o", found)
            val zones = found.items.flatMap { it.zones }
            // girate, tutte e tre le maniere; specchiate basta la prima
            for (style in if (o in listOf(1, 6)) CoverStyle.entries else listOf(CoverStyle.SOLID)) {
                val made = decoded(copy(photo, zones, style))
                assertEquals(1600 to 1200, made.width to made.height)
                assertHidden("orientamento $o, $style", made)
                assertHidden("anteprima $o, $style", photo.shown(photo.covering(zones, style)).copy(Bitmap.Config.ARGB_8888, false))
            }
        }
    }

    @Test fun slantedTextIsCoveredToo() = HidePhoto.open(context, BytesContent("storto.jpg", jpeg(page(2000, 1500, 60f, slant = 7f)))).use { photo ->
        val found = DataFinder(context).look(photo)
        assertAll("storto", found)
        for (style in CoverStyle.entries) assertHidden("$style", decoded(copy(photo, found.items.flatMap { it.zones }, style)))
    }

    @Test fun smallTextInAFiftyMegapixelPhoto() {
        val file = File(folder, "grande.jpg")
        page(8160, 6120, 44f).let { b -> file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }; b.recycle() }
        val before = file.readBytes()
        HidePhoto.open(context, file.content()).use { photo ->
            assertEquals(8160 to 6120, photo.width to photo.height)
            var start = System.nanoTime()
            val found = DataFinder(context).look(photo)
            Log.i("HideTest", "50 MP: cercato in ${(System.nanoTime() - start) / 1_000_000} ms")
            assertAll("50 MP", found)
            assertEquals("lo stesso dato una volta sola", secrets.size, found.items.count { it.kind != DataKind.FACE })
            val target = File(folder, "copia.jpg")
            start = System.nanoTime()
            target.outputStream().buffered().use { photo.write(it, photo.covering(found.items.flatMap { f -> f.zones }, CoverStyle.PIXELS), Progress()) }
            Log.i("HideTest", "50 MP: scritto in ${(System.nanoTime() - start) / 1_000_000} ms, ${target.length()} byte su ${photo.weight}")
            assertTrue(target.length() <= photo.weight)
            // la zona scritta, a grandezza piena
            @Suppress("DEPRECATION") val region = BitmapRegionDecoder.newInstance(target.path, false)!!
            assertEquals(8160 to 6120, region.width to region.height)
            assertHidden("50 MP", region.decodeRegion(Rect(700, 500, 2700, 5900), null))
        }
        assertArrayEquals("l'originale è cambiato", before, file.readBytes())
    }

    // ---------------------------------------------------------------- quello che non deve restare nel file

    private fun boxed(kind: String, bytes: ByteArray) = java.nio.ByteBuffer.allocate(8 + bytes.size).putInt(8 + bytes.size).put(kind.toByteArray()).put(bytes).array()

    /** I pezzi di un JPEG fino all'immagine, e quanti byte restano dopo la sua fine. */
    private fun parts(b: ByteArray): Pair<List<String>, Int> {
        val out = ArrayList<String>()
        var at = 2
        while (true) {
            assertEquals(0xff, b[at].toInt() and 255)
            val marker = b[at + 1].toInt() and 255
            val size = (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255)
            out += "%02x".format(marker) + if (marker in 0xe0..0xef || marker == 0xfe) ":" + String(b, at + 4, 4, Charsets.ISO_8859_1) else ""
            at += 2 + size
            if (marker == 0xda) break
        }
        while (!(b[at] == 0xff.toByte() && b[at + 1] == 0xd9.toByte())) at++
        return out to b.size - at - 2
    }

    @Test fun onlyThePictureIsLeftInTheFile() {
        val file = File(folder, "scatto.jpg")
        file.writeBytes(jpeg(page(1600, 1200, 60f)))
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_MAKE, "Marca")
            setAttribute(ExifInterface.TAG_DATETIME, "2026:01:02 03:04:05")
            setAttribute(ExifInterface.TAG_USER_COMMENT, "mario.rossi@example.com")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "45/1,27/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "9/1,11/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            saveAttributes()
        }
        // un commento, l'XMP, e il video di una foto in movimento in coda
        val xmp = "http://ns.adobe.com/xap/1.0/\u0000<x>GPSLatitude MicroVideoOffset</x>".toByteArray()
        val note = "Tel 333 1234567".toByteArray()
        val b = file.readBytes()
        val video = boxed("ftyp", "isom0000isom".toByteArray()) + boxed("moov", ByteArray(40)) + boxed("mdat", "333 1234567".toByteArray())
        fun segment(m: Int, d: ByteArray) = byteArrayOf(0xff.toByte(), m.toByte(), (d.size + 2 shr 8).toByte(), (d.size + 2).toByte()) + d
        file.writeBytes(b.copyOf(2) + segment(0xe1, xmp) + segment(0xfe, note) + b.copyOfRange(2, b.size) + video)
        val before = file.readBytes()
        assertTrue("la prova non vale", MotionPhoto.find(file) != null && ExifInterface(file.path).getAttribute(ExifInterface.TAG_MAKE) != null)

        HidePhoto.open(context, file.content()).use { photo ->
            val target = File(folder, "copia.jpg").apply { writeBytes(copy(photo, DataFinder(context).look(photo).items.flatMap { it.zones }, CoverStyle.SOLID)) }
            val (parts, tail) = parts(target.readBytes())
            assertEquals("$parts", emptyList<String>(), parts.filter { it !in listOf("e0:JFIF", "db", "c0", "c4", "dd", "da") })
            assertEquals("dopo l'immagine non c'è niente", 0, tail)
            val exif = ExifInterface(target.path)
            assertFalse(exif.hasThumbnail())
            assertFalse(exif.getLatLong(FloatArray(2)))
            for (tag in listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_DATETIME, ExifInterface.TAG_USER_COMMENT, ExifInterface.TAG_XMP)) assertNull(tag, exif.getAttribute(tag))
            assertNull(MotionPhoto.find(target))
            assertHidden("ripulita", decoded(target.readBytes()))
        }
        assertArrayEquals("l'originale è cambiato", before, file.readBytes())
    }

    @Test fun theThumbnailInsideNeverComesAlong() {
        // una miniatura vera dentro l'EXIF, fatta a mano: la prima cartella con l'orientamento (vuota, Android non va oltre), poi quella della miniatura
        val small = jpeg(Bitmap.createScaledBitmap(page(1600, 1200, 60f), 160, 120, true))
        val exif = java.nio.ByteBuffer.allocate(56 + small.size).put("MM".toByteArray()).putShort(42).putInt(8).putShort(1).putShort(0x112).putShort(3).putInt(1).putShort(1).putShort(0).putInt(26)
            .putShort(2).putShort(0x201).putShort(4).putInt(1).putInt(56).putShort(0x202).putShort(4).putInt(1).putInt(small.size).putInt(0).put(small).array()
        val bytes = jpeg(page(1600, 1200, 60f))
        val file = File(folder, "miniatura.jpg").apply { outputStream().use { it.write(bytes, 0, 2); JpegFile.writeExif(it, ExifBlock.of(exif)!!); it.write(bytes, 2, bytes.size - 2) } }
        assertTrue("la prova non vale", ExifInterface(file.path).hasThumbnail())
        HidePhoto.open(context, file.content()).use { photo ->
            val made = copy(photo, listOf(Zone.of(0f, 0f, 1600f, 1100f)), CoverStyle.BLUR)
            assertFalse(ExifInterface(made.inputStream()).hasThumbnail())
            // un'altra immagine dentro comincerebbe così
            assertEquals(1, (0 until made.size - 2).count { made[it] == 0xff.toByte() && made[it + 1] == 0xd8.toByte() && made[it + 2] == 0xff.toByte() })
        }
    }

    @Test fun hdrLightsNeverComeAlong() {
        assumeTrue("solo da Android 14", Build.VERSION.SDK_INT >= 34)
        val b = page(1600, 1200, 60f).also { it.gainmap = Gainmap(Bitmap.createScaledBitmap(it, 400, 300, true)) }
        val bytes = jpeg(b)
        assertTrue("la prova non vale", decoded(bytes).hasGainmap())
        HidePhoto.open(context, BytesContent("hdr.jpg", bytes)).use { photo ->
            val made = copy(photo, listOf(Zone.of(100f, 200f, 900f, 400f)), CoverStyle.SOLID)
            assertFalse(decoded(made).hasGainmap())
            assertEquals(0, parts(made).second)
        }
    }

    @Test fun pngTextsNeverComeAlongAndTheRestIsExact() {
        val source = page(900, 700, 34f).copy(Bitmap.Config.ARGB_8888, true).also { it.setHasAlpha(true); for (x in 0 until 900) it.setPixel(x, 690, Color.argb(x % 256, 200, 100, 50)) }
        val png = ByteArrayOutputStream().also { source.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        fun chunk(name: String, d: ByteArray) = java.nio.ByteBuffer.allocate(12 + d.size).putInt(d.size).put(name.toByteArray()).put(d).putInt(CRC32().apply { update(name.toByteArray() + d) }.value.toInt()).array()
        val bytes = png.copyOf(33) + chunk("tEXt", "Comment\u0000333 1234567".toByteArray()) + png.copyOfRange(33, png.size) + "333 1234567".toByteArray()
        HidePhoto.open(context, BytesContent("foglio.png", bytes)).use { photo ->
            assertEquals("png", photo.extension)
            val zone = Zone.of(80f, 100f, 700f, 200f)
            val made = copy(photo, listOf(zone), CoverStyle.SOLID)
            val names = ArrayList<String>()
            var at = 8
            while (at < made.size) {
                names += String(made, at + 4, 4)
                at += 12 + java.nio.ByteBuffer.wrap(made, at, 4).int
            }
            assertEquals(made.size, at)
            assertEquals(setOf("IHDR", "IDAT", "IEND"), names.toSet())
            val (a, b) = source to decoded(made)
            for (y in 0 until 700 step 3) for (x in 0 until 900 step 3) {
                val (p, q) = a.getPixel(x, y) to b.getPixel(x, y)
                if (zone.near(x + .5f, y + .5f)) assertEquals(Color.BLACK, q) else assertTrue("$x,$y", listOf(0, 8, 16, 24).all { abs((p ushr it and 255) - (q ushr it and 255)) <= 1 })
            }
        }
    }

    @Test fun displayP3KeepsItsColors(): Unit = HidePhoto.open(context, BytesContent("p3.jpg", jpeg(page(800, 600, 30f, ColorSpace.Named.DISPLAY_P3)))).use { photo ->
        assertTrue(decoded(copy(photo, listOf(Zone.of(0f, 0f, 100f, 100f)), CoverStyle.BLUR)).colorSpace.toString().contains("P3"))
    }

    // ---------------------------------------------------------------- volti, errori, memoria

    private fun Canvas.face(x: Float, y: Float, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun oval(dx: Float, dy: Float, w: Float, h: Float, color: Int) {
            p.color = color
            drawOval(RectF(x + (dx - w / 2) * size, y + (dy - h / 2) * size, x + (dx + w / 2) * size, y + (dy + h / 2) * size), p)
        }
        oval(0f, -.08f, .92f, 1.12f, 0xff3b2417.toInt())
        oval(0f, 0f, .76f, 1f, 0xffe0ac8a.toInt())
        for (side in listOf(-1, 1)) {
            oval(side * .17f, -.17f, .19f, .035f, 0xff3b2417.toInt())
            oval(side * .17f, -.08f, .16f, .075f, Color.WHITE)
            oval(side * .17f, -.08f, .07f, .075f, 0xff20140e.toInt())
        }
        oval(0f, .08f, .1f, .16f, 0xffc98f6d.toInt())
        oval(0f, .14f, .15f, .05f, 0xffb0765a.toInt())
        oval(0f, .27f, .27f, .08f, 0xffa8434a.toInt())
    }

    @Test fun facesAreFoundAndGone() {
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(0xff8fa3ad.toInt()); face(400f, 500f, 400f); face(1200f, 700f, 200f) } }
        HidePhoto.open(context, BytesContent("volti.jpg", oriented(b, 6))).use { photo ->
            val found = DataFinder(context).look(photo)
            assertEquals(2, found.items.count { it.kind == DataKind.FACE })
            assertTrue(found.items.any { it.zones[0].near(400f, 500f) } && found.items.any { it.zones[0].near(1200f, 700f) })
            for (style in CoverStyle.entries) FaceFinder(context).use { assertEquals("$style", emptyList<Any>(), it.find(decoded(copy(photo, found.items.flatMap { f -> f.zones }, style)))) }
        }
    }

    @Test fun anEmptyPageIsNotAFailure() {
        val blank = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        HidePhoto.open(context, BytesContent("vuoto.jpg", jpeg(blank))).use { photo ->
            val f = DataFinder(context).look(photo)
            assertTrue(f.text && f.faces && f.items.isEmpty())
        }
        // anche una più piccola di quanto il riconoscitore accetta
        HidePhoto.open(context, BytesContent("minuscola.png", ByteArrayOutputStream().also { Bitmap.createScaledBitmap(blank, 5, 3, true).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())).use { photo ->
            assertTrue(DataFinder(context).look(photo).let { it.text && it.faces })
        }
    }

    @Test fun aPhotoThatCannotBeReadSaysSo() {
        val photo = HidePhoto.open(context, BytesContent("foglio.jpg", jpeg(page(4000, 3200, 80f))))
        photo.close()
        Thread.sleep(500)
        val f = DataFinder(context).look(photo)
        assertFalse("un errore non è come non trovare niente", f.text || f.faces)
    }

    /** Un contenuto senza file, come quelli della Cassaforte: di quello che si legge sul disco non deve arrivare niente. */
    private fun sheet(use: (HidePhoto) -> Unit) = HidePhoto.open(context, BytesContent("foglio.jpg", jpeg(page(1600, 1200, 60f)))).use(use)

    @Test fun theSecondLookOnlyAdds() = sheet { photo ->
        var first = emptyList<Found>()
        val f = DataFinder(context).look(photo) { first = it }
        assertEquals("i primi restano in testa", first, f.items.take(first.size))
        val hidden = first.flatMap { it.zones }
        assertTrue("senza doppioni", f.items.drop(first.size).all { Findings.fresh(it, hidden) })
        assertAll("due sguardi", f)
        // sulla copia coperta non si trova più niente di nuovo
        val again = HidePhoto.open(context, BytesContent("copia.jpg", copy(photo, f.items.flatMap { it.zones }, CoverStyle.SOLID))).use { DataFinder(context).look(it).items }
        assertEquals("$again", 0, again.count { Findings.fresh(it, f.items.flatMap { x -> x.zones }) })
    }

    @Test fun theSecondLookCanBeStopped() = sheet { photo ->
        var first = false
        assertThrows(CancellationException::class.java) { DataFinder(context).look(photo, { if (first) throw CancellationException() }) { first = true } }
        assertTrue(first)
    }

    /** Da qui in poi la foto non si legge più: restano i primi dati, e non si dice che non si è potuto guardare. */
    @Test fun ifTheSecondLookFailsTheFirstStays() = sheet { photo ->
        var first = emptyList<Found>()
        val f = DataFinder(context).look(photo) {
            first = it
            photo.close()
        }
        assertEquals(first, f.items)
        assertAll("il primo sguardo", f)
    }

    @Test fun choicesStayWhenMoreDataArrives() = sheet { photo ->
        fun found(top: Float) = Found(DataKind.PHONE, listOf(Zone.of(100f, top, 300f, top + 40)))
        val (a, b, c) = listOf(found(500f), found(300f), found(100f))
        val s = HidingPhoto(photo, null, null)
        s.arrived(listOf(a, b))
        assertEquals("in ordine dall'alto", listOf(b.zones, a.zones), s.found.map { it.zones })
        assertNull("si cerca ancora", s.findings)
        val shown = s.found[0].id
        s.toggle(shown)
        s.done(Findings(listOf(a, b, c), text = true, faces = true))
        assertEquals("quello nuovo va in fondo, gli altri non cambiano nome", listOf(b.zones to 1, a.zones to 2, c.zones to 3), s.found.map { it.zones to it.number })
        assertEquals("quello scoperto non torna coperto", setOf(shown), s.now.shown)
        assertEquals(a.zones + c.zones, s.zones)
        // riprovando si ricomincia
        s.arrived(listOf(found(100f)))
        assertEquals(1, s.found.size)
    }

    @Test fun nothingIsWrittenOnTheDisk() {
        val content: Content = BytesContent("foglio.jpg", jpeg(page(4000, 3200, 80f)))
        // la prima volta i modelli possono prepararsi qualcosa di loro
        HidePhoto.open(context, content).use { DataFinder(context).look(it) }
        fun files() = listOf(context.filesDir.parentFile!!, context.externalCacheDir!!).flatMap { d -> d.walk().filter { it.isFile } }.map { Triple(it.path, it.lastModified(), it.length()) }.toSet()
        val before = files()
        HidePhoto.open(context, content).use { photo ->
            val found = DataFinder(context).look(photo)
            assertAll("in memoria", found)
            assertHidden("in memoria", Photos.shrink(decoded(copy(photo, found.items.flatMap { it.zones }, CoverStyle.BLUR)), 2000))
        }
        assertEquals(emptySet<Any>(), files() - before)
    }
}
