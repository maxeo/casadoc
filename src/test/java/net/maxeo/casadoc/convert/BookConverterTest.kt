package net.maxeo.casadoc.convert

import net.maxeo.casadoc.convert.book.PlainText
import net.maxeo.casadoc.convert.book.Xhtml
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Books
import net.maxeo.casadoc.view.ooxml.Xml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** Gli epub scritti restano in build/convert-samples/epub, da passare a epubcheck; i libri di partenza in books, da provare sul telefono. */
class BookConverterTest {
    private val folder = File("build/convert-samples/epub").apply { mkdirs() }

    private fun book(name: String, bytes: ByteArray) = File(File.createTempFile("libri", "").let { it.delete(); it.mkdirs(); it }, name).apply { writeBytes(bytes) }.also { it.copyTo(File(File("build/convert-samples/books").apply { mkdirs() }, name), true) }

    private fun epub(source: File): Map<String, String> {
        BookConverter.convert(source, Target.EPUB, folder, Progress()) { null }
        ZipFile(File(folder, source.nameWithoutExtension + ".epub")).use { zip ->
            assertEquals("mimetype", zip.entries().nextElement().name)
            return zip.entries().asSequence().associate { e -> e.name to zip.getInputStream(e).readBytes().let { String(it) } }.also { all ->
                for ((name, text) in all) if (name.endsWith("html") || name.endsWith(".opf")) Xml.parse(text)
            }
        }
    }

    // tutto quello che i libri veri fanno e l'XHTML non ammette
    private val messy = """<html><head><title></title></head><body><p id="a b">Uno <i>corsivo<p>con un <b>capoverso</b></p></i> e <a href="#a b">qui</a> <a href="#manca">no</a> <a href="due.xhtml#x">due</a> <a href="http://">rotto</a> <a href="https://example.org/a b">fuori</a></p>
        <h2>Titolo<div>in due</div></h2><li>sola</li><ul>sparso<li>uno</li><ul><li>dentro</li></ul></ul><ol start="3"><li value="5">cinque</li></ol><dl><dd>prima</dd><dt>poi</dt></dl><dl><dt>t</dt><dd>d</dd></dl>
        <table>parole<caption>Tabella</caption><td>senza riga</td><tr><th>a</th><td>b</td></tr><tfoot><tr><td>f</td></tr></tfoot><tbody><tr></tr></tbody></table><table></table><figure><figcaption>c</figcaption><img src="f.png"/><figcaption>d</figcaption></figure>
        <ruby>漢<rp>(</rp><rt>kan</rt><rp>)</rp></ruby><ruby>solo</ruby><math><mfrac><mi>a</mi></mfrac></math><math><mfrac><mi>a</mi><mn>2</mn></mfrac></math><svg width="9" height="9"><rect width="9" height="9"/></svg><svg><script>x()</script><rect/></svg><img src="manca.png" alt="Una foto"/>
        <pre>a
  b<div>c</div></pre><hr/><a id="x"/><a href="#x"><a href="#x">due volte</a></a><p id="x">id ripetuto &#1; &amp; &lt;</p><blockquote>parole sciolte</blockquote><sup><p>1</p></sup><font size="7">Grande</font></body></html>"""

    private fun messyEpub() = Books.zip("META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"l.opf\"/></rootfiles></container>",
        "l.opf" to """<package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>Il &amp; libro</dc:title><dc:creator>Autrice</dc:creator><dc:language>it_IT</dc:language><meta name="cover" content="f"/></metadata><manifest>
            <item id="a" href="uno.xhtml" media-type="application/xhtml+xml"/><item id="b" href="due.xhtml" media-type="application/xhtml+xml"/><item id="f" href="f.png" media-type="image/png"/><item id="n" href="n.xhtml" properties="nav" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>""",
        "uno.xhtml" to messy, "due.xhtml" to "<body><h1 id='x'>Due</h1><p>Testo</p></body>", "f.png" to Books.PNG,
        "n.xhtml" to "<nav epub:type='toc'><ol><li><a href='uno.xhtml'>Uno</a><ol><li><ol><li><a href='due.xhtml#x'>Profondo</a></li></ol></li></ol></li><li><a href='due.xhtml'>Due</a></li></ol></nav>")

    @Test fun messyBooksBecomeStrict() {
        val all = epub(book("sporco.epub", messyEpub()))
        val one = all.getValue("book/c0001.xhtml")
        assertTrue(one, "href=\"c0002.xhtml#c1-x\">due</a>" in one && "<span>no</span>" !in one && "href=\"c0001.xhtml\">no</a>" in one)
        assertTrue(one, "<i>corsivo</i></p><p>con un <b>capoverso</b></p>" in one)
        assertTrue(one, "Una foto" in one && "https://example.org/a%20b" in one)
        assertEquals(1, Regex("id=\"c0-x\"").findAll(one).count())
        assertTrue("dc:language>it-IT<" in all.getValue("book/book.opf"))
        for (word in "Uno corsivo capoverso qui rotto sola sparso dentro cinque prima parole Tabella senza riga kan solo Grande ripetuto".split(' ')) assertTrue(word, word in one)
    }

    @Test fun kindleAndFictionBook() {
        epub(book("kindle8.azw3", Books.kf8()))
        epub(book("vecchio.mobi", Books.mobi6("<html><body><h1>Capitolo</h1><p>Testo abbastanza lungo da leggere <img recindex=\"00001\"></p><mbp:pagebreak/><p>Altro".toByteArray())))
        val fb2 = """<?xml version="1.0"?><FictionBook xmlns:l="http://www.w3.org/1999/xlink"><description><title-info><author><first-name>Анна</first-name></author><book-title>Книга</book-title><lang>ru</lang></title-info></description>
            <body><section><title><p>Uno</p></title><epigraph><p>M</p><text-author>Chi</text-author></epigraph><p>Testo<a l:href="#n1" type="note">1</a></p><poem><stanza><v>verso</v></stanza></poem></section></body><body name="notes"><section id="n1"><title><p>1</p></title><p>Nota</p></section></body></FictionBook>"""
        epub(book("russo.fb2", fb2.toByteArray()))
    }

    @Test fun booksBecomeText() {
        val source = book("a.epub", messyEpub())
        BookConverter.convert(source, Target.TXT, folder, Progress()) { null }
        val text = File(folder, "a.txt").readText()
        assertTrue(text, text.startsWith("Il & libro\nAutrice\n\n\n") && "\nDue\n\nTesto\n" in text && "a\tb" in text)
        assertEquals("Uno\n\ndue tre\nquattro\n\n- a\n  1. b\n- c\n\nfine", PlainText.of("<h1>Uno</h1>\n<p>due\n <b>tre</b><br>quattro</p><ul><li><p>a</p><ol><li>b</li></ol></li><li>c</li></ul><p class=\"hidden\">no</p><p>fine</p>"))
    }

    @Test fun brokenAndProtected() {
        for ((name, bytes) in listOf("a.epub" to ByteArray(500) { it.toByte() }, "b.mobi" to ByteArray(10), "c.fb2" to "<Fiction".toByteArray(), "d.mobi" to Books.mobi6("<p>x".toByteArray(), encryption = 2), "e.epub" to messyEpub().copyOf(400)))
            assertThrows(name, UnreadableException::class.java) { BookConverter.convert(book(name, bytes), Target.TXT, folder, Progress()) { null } }
    }

    @Test fun headingsKeepOnlyWords() = assertEquals("<h1>a<span class=\"line\">b</span></h1>", Xhtml({ null }, { null }).write("<h1>a<div>b</div></h1>"))
}
