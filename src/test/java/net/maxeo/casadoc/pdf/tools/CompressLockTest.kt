package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.dict
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.jpeg
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.name
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.photo
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.texts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CompressLockTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var work: File
    private val codec = FakeImages()
    private val target get() = File(temp.root, "out.pdf")

    @Before fun folder() {
        work = temp.newFolder("work")
    }

    private fun compress(file: File, level: ShrinkLevel = ShrinkLevel.MEDIUM, password: String = "") = PdfTools.compress(PdfSource(file, password), target, level, work, Progress(), codec)

    private fun SamplePdf.picture(data: ByteArray, filter: COSName?, side: Int, space: COSBase?, bits: Int = 8, vararg more: Pair<String, COSBase>): COSStream =
        stream(data, filter.takeIf { it != COSName.DCT_DECODE }, "Type" to name("XObject"), "Subtype" to name("Image"), "Width" to COSInteger.get(side.toLong()), "Height" to COSInteger.get(side.toLong()),
            "BitsPerComponent" to COSInteger.get(bits.toLong()), *more).apply {
            space?.let { setItem(COSName.COLORSPACE, it) }
            if (filter == COSName.DCT_DECODE) setItem(COSName.FILTER, filter as COSBase)
        }

    private fun images(pdf: PDDocument) = pdf.getPage(0).cosObject.dictionary(COSName.RESOURCES)!!.dictionary(COSName.XOBJECT)!!.let { all -> all.keySet().associate { it.name to all.getDictionaryObject(it) as COSStream } }
    private fun raw(s: COSStream) = s.createRawInputStream().use { it.readBytes() }

    @Test fun picturesGetSmallerAndTextStays() {
        val file = SamplePdf("A", 1).apply {
            // 600 punti su due pollici: 300 per pollice
            image(0, "Raw", picture(photo(600, 600, 3), COSName.FLATE_DECODE, 600, COSName.DEVICERGB), 144)
            image(0, "Jpeg", picture(jpeg(600, 600), COSName.DCT_DECODE, 600, COSName.DEVICERGB), 144)
            image(0, "Gray", picture(jpeg(600, 600, 1), COSName.DCT_DECODE, 600, COSName.DEVICEGRAY), 144)
        }.save(temp.root)
        val sizes = ShrinkLevel.entries.map { level ->
            assertTrue(compress(file, level))
            PDDocument.load(target).use { pdf ->
                assertEquals(listOf("A1"), texts(pdf))
                for ((id, s) in images(pdf)) {
                    val wide = level.density * 2
                    assertEquals(id, wide, s.getInt(COSName.WIDTH))
                    assertEquals(id, COSName.DCT_DECODE, s.filters)
                    val head = JpegHead.of(raw(s))!!
                    assertEquals(listOf(wide, wide, 3), listOf(head.width, head.height, head.channels))
                    assertEquals(COSName.DEVICERGB, s.getDictionaryObject(COSName.COLORSPACE))
                }
            }
            // da scuro a chiaro verso destra, come prima; il blu è di 10 più chiaro del rosso
            codec.received.last().let { p ->
                val wide = level.density * 2
                val (left, right) = listOf(wide / 10, wide * 9 / 10).map { p[20 * wide + it] }
                assertTrue("$left, $right", (left shr 16 and 0xff) in 20..30 && (right shr 16 and 0xff) in 180..190 && (left and 0xff) - (left shr 16 and 0xff) in 7..13)
            }
            target.length()
        }
        assertTrue("$sizes su ${file.length()}", sizes[0] < file.length() / 2 && sizes[1] < sizes[0] && sizes[2] < sizes[1])
    }

    @Test fun whatCannotBeRedoneIsLeftAlone() {
        val file = SamplePdf("A", 1).apply {
            fun flat(id: String, channels: Int, space: COSBase?, vararg more: Pair<String, COSBase>) = image(0, id, picture(photo(400, 400, channels), COSName.FLATE_DECODE, 400, space, 8, *more), 72)
            val mask = picture(photo(400, 400, 1), COSName.FLATE_DECODE, 400, COSName.DEVICEGRAY)
            flat("Good", 3, COSName.DEVICERGB, "SMask" to mask)
            flat("Cmyk", 4, COSName.DEVICECMYK)
            flat("Palette", 1, com.tom_roush.pdfbox.cos.COSArray().apply {
                add(name("Indexed") as COSBase)
                add(COSName.DEVICERGB as COSBase)
                add(COSInteger.get(255) as COSBase)
                add(COSString(ByteArray(768) { it.toByte() }) as COSBase)
            })
            flat("Keyed", 3, COSName.DEVICERGB, "Mask" to SamplePdf.numbers(0, 1, 0, 1, 0, 1))
            flat("Matte", 3, COSName.DEVICERGB, "SMask" to picture(photo(400, 400, 1), COSName.FLATE_DECODE, 400, COSName.DEVICEGRAY, 8, "Matte" to SamplePdf.numbers(0, 0, 0)))
            flat("Reversed", 3, COSName.DEVICERGB, "Decode" to SamplePdf.numbers(1, 0, 1, 0, 1, 0))
            image(0, "Bits", picture(photo(50, 400, 1), COSName.FLATE_DECODE, 400, COSName.DEVICEGRAY, 1), 72)
            image(0, "Stencil", picture(photo(50, 400, 1), COSName.FLATE_DECODE, 400, null, 1, "ImageMask" to com.tom_roush.pdfbox.cos.COSBoolean.TRUE), 72)
            image(0, "Broken", picture(ByteArray(5000) { 7 }, COSName.DCT_DECODE, 400, COSName.DEVICERGB), 72)
            image(0, "Cut", picture(jpeg(400, 400, 3, 0).dropLast(2).toByteArray() + ByteArray(50_000), COSName.DCT_DECODE, 400, COSName.DEVICERGB), 72)
            image(0, "Short", picture(photo(400, 100, 3), COSName.FLATE_DECODE, 400, COSName.DEVICERGB), 72)
        }.save(temp.root)
        val before = PDDocument.load(file).use { pdf -> images(pdf).mapValues { raw(it.value) } to raw(images(pdf).getValue("Good").getDictionaryObject(COSName.SMASK) as COSStream) }
        assertTrue(compress(file, ShrinkLevel.STRONG))
        PDDocument.load(target).use { pdf ->
            val after = images(pdf)
            val good = after.getValue("Good")
            assertEquals(100, good.getInt(COSName.WIDTH))
            assertArrayEquals(before.second, raw(good.getDictionaryObject(COSName.SMASK) as COSStream))
            for ((id, data) in before.first) if (id != "Good") assertArrayEquals(id, data, raw(after.getValue(id)))
        }
    }

    @Test fun largestUseCounts() {
        val file = SamplePdf("A", 2).apply {
            val shared = picture(photo(600, 600, 3), COSName.FLATE_DECODE, 600, COSName.DEVICERGB)
            image(0, "Im", shared, 10)
            // la seconda volta è dentro un disegno, girata e ingrandita
            val form = stream("q 0 100 -100 0 0 0 cm /Im Do Q".toByteArray(), COSName.FLATE_DECODE, "Type" to name("XObject"), "Subtype" to name("Form"), "Matrix" to SamplePdf.numbers(2, 0, 0, 2, 0, 0),
                "BBox" to SamplePdf.numbers(0, 0, 100, 100), "Resources" to dict("XObject" to dict("Im" to shared)))
            objects(1).setItem("Fm", form as COSBase)
            write(1, "/Fm Do")
        }.save(temp.root)
        assertTrue(compress(file, ShrinkLevel.STRONG))
        PDDocument.load(target).use { assertEquals(278, images(it).getValue("Im").getInt(COSName.WIDTH)) }
    }

    @Test fun uselessCopyIsNotKept() {
        assertFalse(compress(SamplePdf("A", 3).save(temp.root).also { f -> PDDocument.load(f).use { it.save(File(temp.root, "again.pdf")) } }.let { File(temp.root, "again.pdf") }))
        assertFalse(target.exists())
    }

    @Test fun profileOfTheJpegIsDropped() {
        val plain = jpeg(40, 30)
        val profile = byteArrayOf(0xff.toByte(), 0xe2.toByte(), 0, 6, 1, 2, 3, 4)
        val head = JpegHead.of(plain.copyOf(2) + profile + plain.copyOfRange(2, plain.size))!!
        assertEquals(listOf(40, 30, 3), listOf(head.width, head.height, head.channels))
        assertArrayEquals(plain, head.bytes)
    }

    @Test fun readingMovesForwardLittleByLittle() {
        val file = SamplePdf("A", 20).apply { for (i in 0 until 20) image(i, "Im", picture(jpeg(200, 200), COSName.DCT_DECODE, 200, COSName.DEVICERGB), 72) }.save(temp.root)
        val seen = ArrayList<Long>()
        assertEquals(20, PdfTools.pages(PdfSource(file), work, Progress { done, _, _ -> seen += done }))
        // l'indice in fondo si legge per primo: non deve sembrare già finito
        assertTrue("${seen.last()}", seen.last() > 800)
        assertTrue(seen.zipWithNext().all { (x, y) -> y - x in 0..150 })
    }

    @Test fun lockedCopyOpensOnlyWithItsPassword() {
        val file = SamplePdf("A", 3).apply { field("nome", "Prova", 0) }.save(temp.root)
        val original = file.readBytes()
        val password = "Città 密码 1"
        PdfTools.lock(PdfSource(file), target, password, work, Progress())
        assertArrayEquals(original, file.readBytes())
        assertTrue(PdfTools.traits(target).locked && !PdfTools.traits(file).locked)
        assertTrue("Prova" in original.decodeToString())
        assertFalse("Prova" in target.readBytes().decodeToString() || password in target.readBytes().decodeToString())
        assertNotNull(runCatching { PDDocument.load(target) }.exceptionOrNull())
        PDDocument.load(target, password).use { pdf ->
            assertEquals(listOf(5, 6, 256), listOf(pdf.encryption.version, pdf.encryption.revision, pdf.encryption.length))
            assertEquals("AESV3", pdf.encryption.stdCryptFilterDictionary.cryptFilterMethod.name)
            assertEquals(listOf("A1", "A2", "A3"), texts(pdf))
        }
        val free = File(temp.root, "free.pdf")
        PdfTools.unlock(PdfSource(target, password), free, work, Progress())
        PDDocument.load(free).use { pdf ->
            assertFalse(pdf.isEncrypted)
            assertEquals(listOf("A1", "A2", "A3"), texts(pdf))
            assertEquals("Prova", pdf.documentCatalog.getAcroForm(null).fields.single().valueAsString)
        }
        assertFalse(PdfTools.traits(free).locked)
    }

    @Test fun compressedCopyKeepsThePassword() {
        val file = SamplePdf("A", 1).apply { image(0, "Raw", picture(photo(600, 600, 3), COSName.FLATE_DECODE, 600, COSName.DEVICERGB), 144) }.save(temp.root)
        val locked = File(temp.root, "locked.pdf")
        PdfTools.lock(PdfSource(file), locked, "segreta", work, Progress())
        assertTrue(compress(locked, password = "segreta"))
        assertTrue(PdfTools.traits(target).locked)
        PDDocument.load(target, "segreta").use { assertEquals(300, images(it).getValue("Raw").getInt(COSName.WIDTH)) }
    }

    @Test fun signatureIsSeen() {
        val file = SamplePdf("A", 1).apply { pdf.documentCatalog.cosObject.setItem("Prova", dict("Type" to name("Sig"), "ByteRange" to SamplePdf.numbers(0, 1, 2, 3)) as COSBase) }.save(temp.root)
        assertTrue(PdfTools.traits(file).signed)
        assertFalse(PdfTools.traits(file).locked)
        // a cavallo di due letture
        val edge = File(temp.root, "edge").apply { writeBytes(ByteArray(256 * 1024 - 4) { 32 } + "/Encrypt 5 0 R".toByteArray()) }
        assertTrue(PdfTools.traits(edge).locked)
    }
}
