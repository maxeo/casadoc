package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ComicReaderTest {
    @get:Rule val temp = TemporaryFolder()

    private fun bytes(vararg parts: Any) = parts.flatMap { p -> if (p is String) p.map { it.code.toByte() } else listOf((p as Int).toByte()) }.toByteArray()

    // solo l'inizio, dove sta la misura; alti e larghi meno di 65.536
    private fun image(w: Int, h: Int, format: String) = when (format) {
        "png" -> bytes(0x89, "PNG\r\n", 0x1a, "\n", 0, 0, 0, 13, "IHDR", 0, 0, w shr 8, w, 0, 0, h shr 8, h)
        "gif" -> bytes("GIF89a", w, w shr 8, h, h shr 8)
        "bmp" -> bytes("BM", "x".repeat(16), w, w shr 8, 0, 0, h, h shr 8, 0, 0)
        "webp" -> bytes("RIFF----WEBPVP8X", 10, 0, 0, 0, 0, 0, 0, 0, w - 1, (w - 1) shr 8, 0, h - 1, (h - 1) shr 8, 0)
        "lossless" -> ((w - 1) or ((h - 1) shl 14)).let { bytes("RIFF----WEBPVP8L----", 0x2f, it, it shr 8, it shr 16, it shr 24) }
        // un segmento da saltare e poi quello con la misura
        else -> bytes(0xff, 0xd8, 0xff, 0xe0, 0, 4, 0xff, 0xc0, 0xff, 0xc2, 0, 17, 8, h shr 8, h, w shr 8, w)
    }

    private fun comic(vararg files: Pair<String, ByteArray>) = File(temp.root, "a.cbz").also { f ->
        ZipOutputStream(f.outputStream()).use { out ->
            for ((name, bytes) in files) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
            }
        }
    }

    @Test fun pagesInOrder() {
        val file = comic("Cap/pag10.png" to image(10, 11, "png"), "Cap/pag2.jpg" to image(20, 31, "jpg"), "Cap/Pag1.png" to image(300, 400, "png"), "ComicInfo.xml" to "<x/>".toByteArray())
        ComicReader.open(file, "a.cbz").use { c ->
            assertEquals(Layout.SLIDES, c.info.layout)
            assertEquals(listOf("Pagina 1", "Pagina 2", "Pagina 3"), c.info.parts)
            assertEquals(300.0 to 400.0, c.info.width to c.info.height)
            assertEquals("<img src=\"res/1\" alt=\"Pagina 2\">", c.html(1))
            assertEquals(listOf(300 to 400, 20 to 31, 10 to 11), (0..2).map { ImageSize.of(c.resource("$it")!!.bytes) })
            assertEquals("image/jpeg", c.resource("1")!!.type)
            assertNull(c.resource("3"))
            assertNull(c.resource("../x"))
        }
    }

    @Test fun imageSizes() {
        for (format in listOf("png", "jpg", "gif", "bmp", "webp", "lossless")) assertEquals(format, 1230 to 777, ImageSize.of(image(1230, 777, format)))
        assertNull(ImageSize.of(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())))
        assertNull(ImageSize.of(ByteArray(0)))
    }

    @Test fun naturalOrder() {
        assertEquals(listOf("a", "a1", "A2", "a02b", "a10", "b"), listOf("b", "a10", "a02b", "A2", "a1", "a").sortedWith(NaturalOrder))
    }

    @Test fun badComics() {
        assertThrows(UnreadableException::class.java) { ComicReader.open(comic("a.txt" to ByteArray(3)), "a.cbz") }
        assertThrows(UnreadableException::class.java) { ComicReader.open(File(temp.root, "b.cbr").apply { writeText("niente") }, "b.cbr") }
    }
}
