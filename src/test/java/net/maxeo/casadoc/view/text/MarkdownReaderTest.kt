package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.view.PageSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownReaderTest {
    private fun open(text: String) = MarkdownReader.open(TextFile(text.toByteArray()))

    private fun PageSource.all() = info.parts.indices.map(::html)

    // capitoli brevi, con blocchi di codice pieni di righe vuote, fino a [characters]
    private fun chapters(characters: Int) = buildString {
        append("Vai alla [fine][arrivo].\n\n")
        var i = 0
        while (length < characters) {
            append("## Capitolo ${++i}\n\n").append("Testo del capitolo è già così. ".repeat(20)).append("\n\n```\nprima\n\n# non è un titolo\n```\n\n")
        }
        append("## Ultimo capitolo\n\nFine con zafferano.\n\n[arrivo]: https://example.org/fine\n")
    }

    @Test fun longFilesAreReadToTheEnd() {
        val text = chapters(8_000_000)
        val page = open(text)
        assertTrue(page.info.parts.size in 14..18)
        assertEquals(1, page.info.warnings.size)
        val parts = page.all()
        // la pagina sa di doverne disegnare meno per cercare
        assertTrue(parts.all { " data-long>" in it })
        assertTrue("zafferano" in parts.last())
        // il riferimento scritto in fondo vale anche in cima
        assertTrue("https://example.org/fine" in parts.first())
        val titles = parts.sumOf { Regex("<h2 ").findAll(it).count() }
        assertEquals(Regex("(?m)^## ").findAll(text).count(), titles)
        // nessun blocco di codice si è tagliato: «non è un titolo» resta codice
        assertTrue(parts.none { "<h1" in it })
        // di nuovo una parte già vista, e dalla Cassaforte lo stesso
        assertEquals(parts[1], page.html(1))
        assertEquals(parts, MarkdownReader.open(TextFile(HiddenContent("a.md", text.toByteArray()))).all())
    }

    @Test fun shortFilesAreUnchanged() {
        val text = chapters(100_000)
        val page = open(text)
        assertTrue(page.info.warnings.isEmpty())
        assertEquals(MarkdownHtml(text).parts(), page.all())
    }

    @Test fun withoutEmptyLinesItCutsAtTheEndOfALine() {
        val page = open((0 until 100_000).joinToString("") { "riga numero $it di un testo senza righe vuote\n" })
        val parts = page.all()
        assertTrue(parts.size in 4..6)
        assertEquals(100_000, parts.sumOf { Regex("riga numero ").findAll(it).count() })
    }

    // un blocco di codice enorme non si taglia e non si impagina: si mostra come testo, a parti
    @Test fun hugeCodeBlocksAreShownAsPlainText() {
        val code = (0 until 300_000).joinToString("") { "**codice** numero $it\n\n" }
        val page = open("# Titolo\n\n${"prosa. ".repeat(160_000)}\n\n```\n$code```\n\n## Dopo\n\nFine.\n")
        val parts = page.all()
        assertEquals(300_000, parts.sumOf { Regex("\\*\\*codice\\*\\*").findAll(it).count() })
        assertTrue(parts.none { "<b>codice" in it || "<strong>codice" in it })
        assertTrue("Dopo</h2>" in parts.last())
    }

    @Test fun oneEndlessLineIsReadToo() {
        val page = open("parola ".repeat(1_500_000) + "zafferano")
        assertTrue(page.info.parts.size > 1)
        assertTrue("zafferano" in page.html(page.info.parts.size - 1))
    }
}
