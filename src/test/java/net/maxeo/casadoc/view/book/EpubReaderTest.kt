package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubReaderTest {
    private val container = "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"OPS/libro.opf\"/></rootfiles></container>"

    private fun opf(spine: String, more: String = "") = "OPS/libro.opf" to """<package unique-identifier="i" xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:identifier id="i">urn:1</dc:identifier><dc:title>Il
        libro</dc:title><dc:creator>Uno</dc:creator><dc:creator>Due</dc:creator><dc:language>it</dc:language><meta name="cover" content="cover"/></metadata><manifest>
        <item id="a" href="testo/uno%20.xhtml" media-type="application/xhtml+xml"/><item id="b" href="testo/due.xhtml" media-type="application/xhtml+xml"/><item id="img" href="img/f.png" media-type="image/png"/><item id="cover" href="img/copertina.png" media-type="image/png"/>
        <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>$more</manifest><spine toc="ncx">$spine</spine></package>"""

    private val spine = "<itemref idref=\"a\"/><itemref idref=\"b\"/>"
    private val one = "OPS/testo/uno .xhtml" to "<html><head><link rel='stylesheet' href='../s.css'/></head><body><h1>Uno</h1><p>Abbastanza testo da non sembrare una copertina.</p><p class='i'>a <a href='due.xhtml#n%31'>1</a></p><img src='../img/f.png'/><img src='http://x/y.png'/></body></html>"
    private val two = "OPS/testo/due.xhtml" to "<html><body><h1>Due</h1><p id='n1'>nota</p></body></html>"
    private val css = "OPS/s.css" to ".i{font-style:italic}"
    private val png = "OPS/img/f.png" to Books.PNG
    private val cover = "OPS/img/copertina.png" to Books.PNG
    private val ncx = "OPS/toc.ncx" to "<ncx><navMap><navPoint><navLabel><text>Capitolo uno</text></navLabel><content src='testo/uno%20.xhtml'/><navPoint><navLabel><text>Nota</text></navLabel><content src='testo/due.xhtml#n1'/></navPoint></navPoint></navMap></ncx>"

    private fun open(vararg entries: Pair<String, Any>) = EpubReader.open(Books.file(Books.zip(*entries), "epub"), "libro.epub")

    @Test fun versionTwo() = open(container, opf(spine), one, two, css, png, cover, ncx).use { page ->
        assertEquals(listOf("Capitolo uno", "Nota"), page.info.parts)
        val html = page.html(0)
        assertTrue(html, "<p class=\"italic\">a <a href=\"#c1-n1\" data-part=\"1\">1</a></p>" in html)
        assertTrue(html, "src=\"res/OPS/img/f.png\"" in html && "http" !in html && "lang=\"it\"" in html)
        assertTrue(html, "<header class=\"front\"><img src=\"res/OPS/img/copertina.png\" alt=\"Copertina\"><p class=\"book-title\">Il libro</p><p class=\"book-author\">Uno, Due</p>" in html)
        assertArrayEquals(Books.PNG, page.resource("OPS/img/f.png")!!.bytes)
        val json = Books.json(page)
        assertTrue(json, "\"level\":1,\"part\":1,\"id\":\"c1-n1\"" in json && "epub:urn:1:Il libro" in json)
        assertNull(page.resource("OPS/niente.png"))
    }

    @Test fun versionThree() {
        val nav = "OPS/nav.xhtml" to "<nav epub:type='landmarks'><ol><li><a href='testo/due.xhtml'>No</a></li></ol></nav><nav epub:type='toc'><ol><li><a href='testo/uno%20.xhtml'>Primo &amp; solo</a><ol><li><a href='testo/due.xhtml'>Secondo</a></li></ol></li></ol></nav>"
        open(container, opf(spine, "<item id='n' href='nav.xhtml' properties='nav'/>"), one, two, nav).use { assertEquals(listOf("Primo & solo", "Secondo"), it.info.parts) }
    }

    @Test fun protectedBooks() {
        fun encryption(uri: String) = "META-INF/encryption.xml" to "<encryption><EncryptedData><CipherData><CipherReference URI='$uri'/></CipherData></EncryptedData></encryption>"
        val e = assertThrows(UnreadableException::class.java) { open(container, opf(spine), one, two, encryption("OPS/testo/due.xhtml")) }
        assertEquals(Book.PROTECTED, e.message)
        assertThrows(UnreadableException::class.java) { open(container, opf(spine), "OPS/testo/uno .xhtml" to ByteArray(300) { (it * 7 + 1).toByte() }, two, "META-INF/rights.xml" to "<rights/>") }
        // solo i caratteri offuscati: il libro è libero
        open(container, opf(spine), one, two, encryption("OPS/font.ttf"), "META-INF/rights.xml" to "<rights/>").close()
    }

    @Test fun damaged() {
        open(container, opf(spine), one).use {
            assertEquals(1, it.info.parts.size)
            assertEquals(1, it.info.warnings.size)
        }
        open(container, opf(spine), one, two, "OPS/toc.ncx" to "<ncx><navMap>").use { assertEquals(2, it.info.parts.size) }
        for (entries in listOf(arrayOf<Pair<String, Any>>(container), arrayOf(container, opf("")), arrayOf(container, "OPS/libro.opf" to "<package"), arrayOf("a.txt" to "x"))) assertThrows(UnreadableException::class.java) { open(*entries) }
        val whole = Books.zip(container, opf(spine), one, two)
        for (cut in 0 until whole.size step 97) runCatching { EpubReader.open(Books.file(whole.copyOf(cut), "epub"), "a.epub").close() }.onFailure { assertTrue(it.toString(), it is UnreadableException || it is java.io.IOException) }
    }

    @Test fun hostileNames() = open(container, opf(spine), "OPS/testo/uno .xhtml" to "<p>x</p><img src='../../../../etc/passwd'/><img src='../img/f.png\" onerror=\"x'/>", two).use {
        assertFalse(it.html(0), "<img" in it.html(0))
        assertNull(it.resource("../../etc/passwd"))
    }
}
