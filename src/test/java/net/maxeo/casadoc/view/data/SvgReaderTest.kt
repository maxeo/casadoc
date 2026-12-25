package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class SvgReaderTest {
    private val svg = """<?xml version="1.0"?><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 9 9"><script>alert(1)</script></svg>""".toByteArray()

    private fun <T> with(name: String, bytes: ByteArray, block: (File) -> T): T {
        val f = File.createTempFile("disegno", name)
        return try {
            f.writeBytes(bytes)
            block(f)
        } finally {
            f.delete()
        }
    }

    private fun packed(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** Il disegno si passa com'è, dentro un `<img>`: gli script li ferma quello. */
    @Test fun drawings() {
        for ((name, bytes) in listOf(".svg" to svg, ".svgz" to packed(svg), ".svg" to packed(svg))) with(name, bytes) { f ->
            Readers.open(f, "a\"<b$name").use {
                assertEquals("<img class=\"drawing\" src=\"res/drawing\" alt=\"a&quot;&lt;b$name\">", it.html(0))
                assertArrayEquals(svg, it.resource("drawing")!!.bytes)
                assertEquals(null, it.resource("altro"))
            }
        }
    }

    @Test fun refused() {
        for (bytes in listOf("<html></html>".toByteArray(), packed(svg).copyOf(20), packed(ByteArray(60 shl 20)))) with(".svgz", bytes) { f -> assertThrows(UnreadableException::class.java) { SvgReader.open(f, "x") } }
    }

    @Test fun kinds() {
        assertEquals(FileKind.PAGE, FileTypes.kindOf(svg, "a.svg"))
        assertEquals(FileKind.PAGE, FileTypes.kindOf(packed(svg), "a.svgz"))
        // gli scatti Canon hanno le scatole dei video ma sono foto
        assertEquals(FileKind.PHOTO, FileTypes.kindOf(byteArrayOf(0, 0, 0, 24) + "ftypcrx ".toByteArray() + ByteArray(20), "a.cr3"))
        for (x in listOf("psd", "tif", "exr", "hdr", "x3f", "jp2", "eps", "cur")) assertEquals(FileKind.PHOTO, FileTypes.kindOf(ByteArray(100) { 1 }, "a.$x"))
    }
}
