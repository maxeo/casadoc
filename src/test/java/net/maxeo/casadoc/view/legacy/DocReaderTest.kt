package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundBuilder
import net.maxeo.casadoc.view.word.DocxBuilder
import net.maxeo.casadoc.view.word.PageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/** `sample.doc` è un documento inventato, scritto con Word: ogni cosa che il lettore sa leggere c'è almeno una volta. */
class DocReaderTest {
    private val sample = PageText.resource("sample.doc")
    private val page by lazy { PageText.of(open(sample)) }

    private fun open(bytes: ByteArray) = DocReader.open(PageText.file(".doc", bytes), "prova.doc")

    private fun message(bytes: ByteArray): String = try {
        open(bytes).close()
        throw AssertionError("doveva fermarsi")
    } catch (e: UnreadableException) {
        e.message!!
    }

    @Test fun textAndFormats() {
        assertEquals(listOf("Intestazione di prova", "Il giardino di prova", "Primo capitolo"), page.paragraphs.take(3))
        assertEquals("Testo normale, grassetto, corsivo, sottolineato, rosso, grande, H2O, macchina, perché città costa 5 € – “virgolette”, greco αβγ, russo да.1", page.paragraphs[3])
        assertTrue("font-weight:700" in page.runCss("grassetto"))
        assertTrue("font-style:italic" in page.runCss("corsivo"))
        assertTrue("text-decoration:underline" in page.runCss("sottolineato"))
        assertTrue("color:#ff0000" in page.runCss("rosso"))
        assertTrue("font-size:18pt" in page.runCss("grande"))
        assertTrue("vertical-align:sub" in page.runCss("2"))
        assertTrue("Courier New" in page.runCss("macchina"))
        val css = page.paragraphCss("Un paragrafo")
        assertTrue(css, listOf("text-align:justify", "48px", "24px", "16px").all { it in css })
        assertTrue(page.html, Regex("aria-level=\"1\"[^>]*>(<span[^>]*></span>)*<span[^>]*>Primo capitolo").containsMatchIn(page.html))
    }

    @Test fun listsTabsAndLinks() {
        val items = page.paragraphs.filter { p -> listOf("primo punto", "secondo punto", "uno", "due", "due dentro", "tre").any { p.endsWith(it) } }
        assertEquals(listOf("•primo punto", "•secondo punto", "1.uno", "2.due", "3.due dentro", "4.tre"), items)
        assertTrue("voce→centro→12,50" in page.paragraphs)
        assertTrue(page.html, Regex("data-tabs=\"266.67:left:none;586.67:right:dot\"").containsMatchIn(page.html))
        assertTrue(page.html, "href=\"https://example.org/pagina\"" in page.html && "HYPERLINK" !in page.html)
    }

    @Test fun tables() {
        assertEquals(1, page.count("<table"))
        assertTrue(page.cells.toString(), page.cells.containsAll(listOf("1×1 r1 c1", "2×1 r2 c2r2 c3", "1×1 r4 c3")) && page.cells.any { it.startsWith("1×2 r3 c1") })
        assertTrue(page.html, "background-color:#00b0f0" in page.html)
    }

    @Test fun notesSectionsAndShapes() {
        assertTrue(page.paragraphs.toString(), page.paragraphs.any { it.trim() == "1 La nota in fondo alla pagina." || it.trim() == "1La nota in fondo alla pagina." })
        assertTrue(page.paragraphs.toString(), "Pagina 1" in page.paragraphs && "Pagina 2" in page.paragraphs)
        assertTrue(page.paragraphs.toString(), page.paragraphs.any { it.contains("Nota di chiusura.") && it.startsWith("i") })
        assertTrue(page.html, "column-count:2" in page.html && "Dentro la casella" in page.html && "background-color:#ffffcc" in page.html)
        assertEquals(2, page.count("class=\"sky-docx-page\""))
    }

    @Test fun picturesAreReadOnRequest() {
        open(sample).use { source ->
            val names = Regex("src=\"res/([^\"]*)\"").findAll(source.html(0)).map { it.groupValues[1] }.toList()
            assertEquals(2, names.size)
            assertEquals(setOf("image/png", "image/jpeg"), names.map { source.resource(it)!!.type }.toSet())
            for (name in listOf("picture-0", "picture-99", "altro")) assertEquals(null, source.resource(name))
        }
    }

    @Test fun oldVersionsGiveTheText() {
        val text = "Caro diario,\rè una \u0013DATE\u0014prova\u0015.\r".toByteArray(charset("windows-1252"))
        val main = ByteBuffer.allocate(0x300 + text.size).order(ByteOrder.LITTLE_ENDIAN)
        main.putShort(0, 0xA5DC.toShort()).putShort(2, 104).putInt(0x18, 0x300).putInt(0x34, text.size)
        text.copyInto(main.array(), 0x300)
        val source = open(CompoundBuilder.build("WordDocument" to main.array()))
        assertEquals(1, source.info.warnings.size)
        assertEquals(listOf("Caro diario,", "è una prova."), PageText.of(source).paragraphs)
    }

    @Test fun otherFormatsWithThisName() {
        assertEquals(listOf("finto"), PageText.of(open("{\\rtf1 finto\\par}".toByteArray())).paragraphs)
        // tanti spazi davanti non devono far rimbalzare il file da un lettore all'altro
        assertEquals(listOf("finto"), PageText.of(open((" ".repeat(100) + "{\\rtf1 finto\\par}").toByteArray())).paragraphs)
        assertTrue("finto" in PageText.of(open(DocxBuilder(DocxBuilder.paragraph("finto")).save().readBytes())).html)
        for (web in listOf("<html><body>finto</body></html>", "MIME-Version: 1.0\r\nContent-Type: multipart/related; boundary=\"x\"\r\n\r\n--x\r\nContent-Type: text/html\r\n\r\n<html><body>finto</body></html>\r\n--x--\r\n"))
            open(web.toByteArray()).use { assertTrue("finto" in String(it.resource("page.html")!!.bytes)) }
        assertTrue("solo testo" in open("solo testo".toByteArray()).use { it.html(0) })
        assertTrue("troppo vecchia" in message(byteArrayOf(0xDB.toByte(), 0xA5.toByte(), 1, 2)))
        message(ByteArray(2000))
    }

    @Test fun protectedFiles() {
        val main = ByteBuffer.allocate(0x400).order(ByteOrder.LITTLE_ENDIAN).putShort(0, 0xA5EC.toShort()).putShort(2, 0xC1).putShort(10, 0x100).array()
        assertEquals("Il file è protetto da una password.", message(CompoundBuilder.build("WordDocument" to main)))
        assertEquals("Il file è protetto da una password.", message(CompoundBuilder.build("EncryptedPackage" to ByteArray(10))))
        message(CompoundBuilder.build("Altro" to ByteArray(10)))
    }

    @Test(timeout = 90_000) fun damagedFiles() {
        val random = Random(11)
        repeat(400) { round ->
            val bytes = if (round % 6 == 0) sample.copyOf(random.nextInt(sample.size)) else sample.clone().also { b -> repeat(1 + random.nextInt(30)) { b[512 + random.nextInt(b.size - 512)] = if (random.nextBoolean()) -1 else random.nextInt().toByte() } }
            try {
                open(bytes).use { source ->
                    for (m in Regex("src=\"res/([^\"]*)\"").findAll(source.html(0))) source.resource(m.groupValues[1])
                }
            } catch (_: UnreadableException) {
            }
        }
    }
}
