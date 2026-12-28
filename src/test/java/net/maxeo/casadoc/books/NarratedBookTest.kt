package net.maxeo.casadoc.books

import net.maxeo.casadoc.view.book.BookPage
import net.maxeo.casadoc.view.book.EpubReader
import net.maxeo.casadoc.view.book.Smil
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import net.maxeo.casadoc.view.book.Books as Samples

/** Gli epub con l'audio dentro (EPUB 3, «Media Overlays»). */
class NarratedBookTest {
    private val sound = ByteArray(5000) { it.toByte() }

    private fun epub(overlay: Boolean = true, vararg more: Pair<String, Any>) = EpubReader.open(Samples.file(Samples.zip(
        "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OPS/b.opf'/></rootfiles></container>",
        "OPS/b.opf" to """<package version="3.0"><metadata><title>Libro</title></metadata><manifest>
            <item id="a" href="t/uno.xhtml" media-type="application/xhtml+xml"${if (overlay) " media-overlay='sa'" else ""}/>
            <item id="b" href="t/due.xhtml" media-type="application/xhtml+xml"${if (overlay) " media-overlay='sb'" else ""}/>
            <item id="sa" href="s/uno.smil" media-type="application/smil+xml"/><item id="sb" href="s/due.smil" media-type="application/smil+xml"/>
            <item id="m" href="a/voce%201.mp3" media-type="audio/mpeg"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>""",
        "OPS/t/uno.xhtml" to "<html><body><h1 id='t'>Primo</h1><p><span id='f1'>La <b>prima</b> frase.</span> <span id='f2'>La seconda<br/> frase.</span></p></body></html>",
        "OPS/t/due.xhtml" to "<html><body><p id='g1'>Un altro capitolo.</p></body></html>",
        "OPS/s/uno.smil" to """<smil xmlns="http://www.w3.org/ns/SMIL"><body><seq epub:textref="../t/uno.xhtml">
            <par><text src="../t/uno.xhtml#t"/><audio src="../a/voce%201.mp3" clipBegin="0:00:00.500" clipEnd="0:00:02"/></par>
            <par><text src="../t/uno.xhtml#f1"/><audio src="../a/voce%201.mp3" clipBegin="2s" clipEnd="4000ms"/></par>
            <par><text src="../t/uno.xhtml#f2"/><audio src="../a/voce%201.mp3" clipBegin="4s" clipEnd="6.5"/></par>
            <par><text src="../t/uno.xhtml#f2"/></par></seq></body></smil>""",
        "OPS/s/due.smil" to "<smil><body><par><text src='../t/due.xhtml#g1'/><audio src='../a/voce%201.mp3' clipBegin='7s'/></par><par><text src='../t/due.xhtml#g1'/><audio src='../a/manca.mp3'/></par></body></smil>",
        "OPS/a/voce 1.mp3" to sound, *more), "epub"), "b.epub") as BookPage

    private fun <T> inFolder(use: (File) -> T): T {
        val folder = Files.createTempDirectory("narrated").toFile()
        return try { use(folder) } finally { folder.deleteRecursively() }
    }

    @Test fun `i tempi e il testo di ogni pezzo`() = epub().use { page ->
        val texts = page.book.narration!!.texts()
        assertEquals(listOf("Primo", "La prima frase.", "La seconda frase.", "Un altro capitolo.", "Un altro capitolo."), texts.map { it.text })
        assertEquals(listOf(0, 0, 0, 1, 1), texts.map { it.chapter })
        assertEquals(listOf(0.5, 2.0, 4.0, 7.0, 0.0), texts.map { it.start })
        assertEquals(listOf(2.0, 4.0, 6.5, null, null), texts.map { it.end })
        assertEquals("OPS/a/voce 1.mp3", texts[0].audio)
    }

    @Test fun `diventa un audiolibro coi suoi capitoli, e il testo segue la voce`() = epub().use { page -> inFolder { root ->
        File(root, "vecchio").mkdirs()
        val book = NarratedBook.load(page.book.narration!!, listOf("Uno", "Due"), root, "k") { 10.0 }!!
        assertEquals(listOf("k"), root.list()!!.toList())
        assertArrayEquals(sound, book.files.single().readBytes())
        assertEquals("mp3", book.files.single().extension)
        assertEquals(listOf(0, 1), book.chapters)
        assertEquals(listOf("Uno" to 0.5..6.5, "Due" to 7.0..10.0), book.sections.map { it.title to it.start..it.end })
        assertEquals(1, book.sectionAt(0, 8.0))
        val timed = TimedChapter(book.cues[0].filter { it.start < 7 }, Letters.of(page.html(0)))
        assertEquals(3, timed.recognized)
        assertEquals("laprimafrase.", Letters.of(page.html(0)).text.substring(timed.sentences[1]!!))
        // la seconda volta non si ricopia
        val written = book.files.single().apply { setLastModified(1_000_000) }.lastModified()
        NarratedBook.load(page.book.narration!!, emptyList(), root, "k") { 10.0 }
        assertEquals(written, book.files.single().lastModified())
    } }

    @Test fun `entrando in cassaforte si toglie solo l'audio di quel libro`() = inFolder { root ->
        val books = listOf("uno", "due!").map { File(root, "$it.epub").apply { writeText(it) } }
        for (b in books) File(root, "${NarratedBook.key("k", b)}/0.mp3").apply { parentFile!!.mkdirs() }.writeText("suono")
        NarratedBook.forget(books[0], root)
        assertEquals(listOf(NarratedBook.key("k", books[1])), root.list()!!.filter { it.startsWith("k-") })
    }

    @Test fun `senza audio, o con l'audio che manca, resta un libro da leggere`() {
        epub(overlay = false).use { assertNull(it.book.narration) }
        epub().use { page ->
            assertNotNull(page.book.narration)
            val gone = object : net.maxeo.casadoc.view.book.BookNarration by page.book.narration!! { override fun size(audio: String) = 0L }
            inFolder { assertNull(NarratedBook.load(gone, emptyList(), it, "k") { 10.0 }) }
        }
    }

    @Test fun `i modi di scrivere i tempi`() {
        assertEquals(listOf(3723.5, 62.5, 1.5, 0.25, 90.0, 7200.0, 12.0, null, null, null),
            listOf("1:02:03.5", "01:02.5", "1.5s", "250ms", "1.5min", "2h", "npt=12", "", "boh", "1:x").map(Smil::seconds))
    }
}
