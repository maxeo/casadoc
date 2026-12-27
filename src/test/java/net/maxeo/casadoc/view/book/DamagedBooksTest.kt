package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** I libri rovinati si aprono con quello che c'è, o dicono subito che non si può. */
class DamagedBooksTest {
    private fun fb2(description: String, body: String = "") =
        Fb2Reader.open(Books.file("<FictionBook><description><title-info>$description</title-info></description><body><section><p>Testo</p></section></body>$body</FictionBook>".toByteArray(), "fb2"), "a.fb2").use { (it as BookPage).book }

    @Test(timeout = 30_000) fun manyEmptyDeclarations() = assertEquals(1, fb2("", "<!>".repeat(2_500_000)).chapters.size)

    @Test fun declarationWithItsOwnPart() {
        val text = StringBuilder()
        Markup.read("<!DOCTYPE a [<!ENTITY b \"c\">]><p>uno</p><!x><p>due [x]> tre</p>", object : Markup.Handler {
            override fun open(tag: Tag) {}
            override fun text(s: String) { text.append(s) }
        })
        assertEquals("unodue [x]> tre", text.toString())
    }

    @Test(timeout = 30_000) fun longTitleAndManyAuthors() {
        val book = fb2("<book-title>${("a".repeat(200) + "<b/>").repeat(5_000)}</book-title>" + "<author><last-name>Prova</last-name></author>".repeat(60_000))
        assertTrue("${book.title.length}", book.title.length <= 300)
        assertEquals("Prova, Prova, Prova, Prova", book.author)
    }

    @Test(timeout = 30_000) fun unfinishedPageBreaks() {
        val page = MobiReader.open(Books.file(Books.mobi6(("<p>Testo</p>" + "<mbp:pagebreak".repeat(150_000)).toByteArray()), "mobi"), "a.mobi")
        page.use { assertTrue("Testo" in it.html(0)) }
    }

    /** Un indice in cui tante voci indicano gli stessi numeri: si lascia perdere, e il libro si legge. */
    @Test(timeout = 30_000) fun indexThatRepeatsItself() {
        val main = Books.Bytes().text("INDX").u32(192, 0, 0, 0, 0, 1).zeros(192).text("TAGX").u32(20, 1).u8(1, 1, 3, 0).u8(0, 0, 0, 1).toByteArray()
        val data = Books.Bytes().zeros(192).u8(0, 3).bytes(Books.number(60_000)).bytes(ByteArray(60_000) { -128 })
        val (from, to) = 192 to data.size
        data.text("IDXT")
        repeat(20_000) { data.u16(from, to) }
        val b = data.toByteArray()
        Books.Bytes().text("INDX").u32(192, 0, 0, 0, to.toLong(), 40_000).toByteArray().copyInto(b)
        val file = Books.file(Books.mobi6("<p>Testo</p>".toByteArray(), mapOf(244 to 3L), extra = listOf(main, b, ByteArray(0))), "mobi")
        MobiReader.open(file, "a.mobi").use { assertTrue("Testo" in it.html(0)) }
    }

    @Test(timeout = 30_000) fun dictionaryThatRepeatsItself() {
        val huff = Books.Bytes().text("HUFF").u32(24, 24, 24 + 1024).zeros(24 + 1024 + 256).toByteArray()
        val count = 1 shl 14
        val words = Books.Bytes().text("CDIC").u32(16, count.toLong(), 14)
        repeat(count) { words.u16(count * 2) }
        words.u16(0x7FFF).bytes(ByteArray(0x7FFF))
        assertThrows(UnreadableException::class.java) { HuffmanText(huff, listOf(words.toByteArray())) }
    }
}
