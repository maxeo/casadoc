package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class Fb2ReaderTest {
    private val picture = Base64.getMimeEncoder().encodeToString(Books.PNG)
    private val book = """<?xml version="1.0" encoding="windows-1251"?><FictionBook xmlns:l="http://www.w3.org/1999/xlink"><description><title-info><author><first-name>Анна</first-name><last-name>Б</last-name></author>
        <book-title>Книга</book-title><lang>ru</lang><coverpage><image l:href="#c.png"/></coverpage></title-info><document-info><author><nickname>no</nickname></author><id>42</id></document-info></description>
        <body><title><p>Книга</p></title><epigraph><p>Motto</p><text-author>Chi</text-author></epigraph>
        <section><title><p>Parte</p></title><section id="s1"><title><p>Глава</p><p>1</p></title><p>Testo <emphasis>em</emphasis><a l:href="#n1" type="note">1</a></p><empty-line/><poem><stanza><v>verso</v></stanza></poem><image l:href="#c.png"/></section>
        <section><title><p>Due</p></title><cite><p>cit</p></cite><script>x()</script></section></section></body>
        <body name="notes"><title><p>Note</p></title><section id="n1"><title><p>1</p></title><p>La nota</p></section><section id="n2"><p>Altra</p></section></body>
        <binary id="c.png" content-type="image/png">$picture</binary><binary id="d.png" content-type="image/png">$picture</binary></FictionBook>"""

    private fun check(bytes: ByteArray, extension: String) = Fb2Reader.open(Books.file(bytes, extension), "a.$extension").use { page ->
        assertEquals(listOf("Книга", "Parte", "Глава 1", "Due", "Note"), page.info.parts)
        assertEquals(emptyList<String>(), page.info.warnings)
        val first = page.html(0)
        assertTrue(first, "<header class=\"front\"><img src=\"res/picture/0\"" in first && "<blockquote class=\"epigraph\">" in first && "lang=\"ru\"" in first)
        val chapter = page.html(2)
        assertTrue(chapter, "<a class=\"noteref\" href=\"#c4-n1\" data-part=\"4\">1</a>" in chapter && "<p class=\"verse\">verso</p>" in chapter && "<em>em</em>" in chapter && "<img src=\"res/picture/0\"" in chapter)
        assertTrue(page.html(4), "id=\"c4-n1\"" in page.html(4) && "Altra" in page.html(4))
        assertTrue("x()" !in page.html(3))
        assertArrayEquals(Books.PNG, page.resource("picture/0")!!.bytes)
        assertArrayEquals(Books.PNG, page.resource("picture/1")!!.bytes)
        assertTrue(Books.json(page), "fb2:42:Книга" in Books.json(page))
    }

    @Test fun plain() = check(book.toByteArray(charset("windows-1251")), "fb2")

    @Test fun zipped() = check(Books.zip("libro.fb2" to book.toByteArray(charset("windows-1251"))), "fbz")

    @Test fun damaged() {
        val bytes = book.toByteArray(charset("windows-1251"))
        for (cut in 0 until bytes.size step 41) runCatching { Fb2Reader.open(Books.file(bytes.copyOf(cut), "fb2"), "a.fb2").use { p -> p.info.parts.indices.forEach(p::html) } }.onFailure { assertTrue(it.toString(), it is UnreadableException) }
        Fb2Reader.open(Books.file(bytes.copyOf(bytes.size - 30), "fb2"), "a.fb2").use { assertEquals(1, it.info.warnings.size) }
        assertThrows(UnreadableException::class.java) { Fb2Reader.open(Books.file("<html><p>no".toByteArray(), "fb2"), "a.fb2") }
        assertThrows(UnreadableException::class.java) { Fb2Reader.open(Books.file(Books.zip("a.txt" to "x"), "fbz"), "a.fbz") }
    }

    // la copertina ripetuta in mezzo al testo non fa da frontespizio
    @Test fun coverInsideTheText() {
        val text = "<FictionBook><description><title-info><book-title>Fiume</book-title><coverpage><image href='#c'/></coverpage></title-info></description><body><section><p>Un inizio abbastanza lungo.</p><image href='#c'/></section></body><binary id='c'>$picture</binary></FictionBook>"
        Fb2Reader.open(Books.file(text.toByteArray(), "fb2"), "a.fb2").use { assertTrue(it.html(0), it.html(0).startsWith("<header class=\"front\"><img src=\"res/picture/0\" alt=\"Copertina\"><p class=\"book-title\">Fiume</p>")) }
    }

    @Test fun thousandsOfSections() {
        val many = "<FictionBook><body>" + "<section><title><p>t</p></title><p>x</p></section>".repeat(20_000) + "</body></FictionBook>"
        Fb2Reader.open(Books.file(many.toByteArray(), "fb2"), "a.fb2").use { assertTrue("${it.info.parts.size}", it.info.parts.size in 100..600) }
    }
}
