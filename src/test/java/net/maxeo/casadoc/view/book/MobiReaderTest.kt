package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MobiReaderTest {
    private fun open(bytes: ByteArray) = MobiReader.open(Books.file(bytes, "mobi"), "libro.mobi")

    private fun mobipocket(): ByteArray {
        fun text(toc: Int, two: Int) = "<html><head><guide><reference type=\"toc\" filepos=%010d /></guide></head><body><p align=\"center\"><font size=\"7\">Uno</font></p><p>Perché no, dopotutto <img recindex=\"00001\"><script>x()</script><mbp:pagebreak/><p>Due</p><mbp:pagebreak/><a filepos=%010d>Vai a due</a></body></html>".format(toc, two)
        val draft = text(0, 0).toByteArray()
        return text(MobiPositions.find(draft, "<a filepos")[0], MobiPositions.find(draft, "<p>Due")[0]).toByteArray()
    }

    @Test fun mobipocketWithoutIndex() = open(Books.mobi6(mobipocket())).use { page ->
        assertEquals(listOf("", "Vai a due", ""), page.info.parts)
        val html = page.html(0)
        assertTrue(html, "<p class=\"center\"><span class=\"larger\">Uno</span></p><p>Perché no, dopotutto <img src=\"res/image/1\"" in html && "script" !in html && "Autrice Prova" in html)
        assertTrue(page.html(1), Regex("id=\"c1-p\\d+\"></span><p>Due</p>") in page.html(1))
        assertTrue(page.html(2), Regex("href=\"#c1-p\\d+\" data-part=\"1\">Vai a due</a>") in page.html(2))
        assertArrayEquals(Books.PNG, page.resource("image/1")!!.bytes)
    }

    @Test fun mobipocketIndex() {
        val html = mobipocket()
        val index = Books.index(listOf(1 to 1, 3 to 1, 4 to 1), listOf("0" to listOf(MobiPositions.find(html, "<p>Due")[0], 0, 0)), Books.number(5) + "Città".toByteArray())
        // sei byte e non cinque: la à ne occupa due
        index[2].also { it[0] = (6 or 128).toByte() }
        open(Books.mobi6(html, mapOf(244 to 3L), extra = index)).use { assertEquals(listOf("", "Città", ""), it.info.parts) }
    }

    @Test fun kindleEight() = open(Books.kf8()).use { page ->
        assertEquals(listOf("Primo", "Due"), page.info.parts)
        val one = page.html(0)
        assertTrue(one, "<h1>Primo</h1><p class=\"italic\">Perché no? Non sembra una copertina. <a href=\"#c1-p" in one && "src=\"res/image/1\"" in one && "Libro KF8" in one && "lang=\"it\"" in one)
        val id = one.substringAfter("href=\"#").substringBefore('"')
        val two = page.html(1)
        assertTrue(two, "<span id=\"$id\"></span><p id=\"c1-qui\">Eccolo</p>" in two && "script" !in two)
        assertEquals("image/svg+xml", page.resource("flow/2")!!.type)
        assertEquals(null, page.resource("flow/1"))
        assertTrue(Books.json(page), "\"title\":\"Due\",\"level\":1,\"part\":1" in Books.json(page))
    }

    // un file misto: la prima metà per i vecchi Kindle, poi il segno di confine e la seconda, con le immagini nella prima
    @Test fun bothHalves() {
        val old = "<p>vecchio</p>".toByteArray()
        val new = "<html><body><p>nuovo</p><img src=\"kindle:embed:0001\"/></body></html>".toByteArray()
        val records = listOf(Books.header(old, 1, 6, mapOf(108 to 2L), exth = mapOf(121 to byteArrayOf(0, 0, 0, 4))), old, Books.PNG, "BOUNDARY".toByteArray(), Books.header(new, 1, 8), new)
        open(Books.palm("BOOKMOBI", records)).use {
            assertTrue(it.html(0), "nuovo" in it.html(0) && "res/image/1" in it.html(0))
            assertArrayEquals(Books.PNG, it.resource("image/1")!!.bytes)
        }
    }

    @Test fun palmDoc() {
        assertEquals("abcabcabc d", String(MobiText.palmDoc.unpack(byteArrayOf(97, 98, 99, 0x80.toByte(), (3 shl 3 or 3).toByte(), ('d'.code or 0x80).toByte()), 6)))
        // una coda di due byte, che dice da sé quanto è lunga, e prima i due del carattere spezzato
        assertEquals(4, MobiText.trailing(byteArrayOf(65, 66, 1, 7, 0x82.toByte()), 3))
        val text = "Primo\nSecondo <b>\n".toByteArray()
        open(Books.palm("TEXtREAd", listOf(Books.Bytes().u16(1, 0).u32(text.size.toLong()).u16(1, 4096, 0, 0).toByteArray(), text))).use { assertTrue(it.html(0), "<p>Primo</p><p>Secondo &lt;b&gt;</p>" in it.html(0)) }
    }

    // codici di otto bit: il byte 255-n è la voce n del dizionario
    @Test fun huffman() {
        val huff = Books.Bytes().text("HUFF").u32(24, 24, 24 + 1024).zeros(24)
        repeat(256) { huff.u32(0xFF88) }
        repeat(64) { huff.u32(0) }
        val phrases = listOf("Ciao " to true, "mondo" to true, "" to false)
        val words = Books.Bytes()
        val offsets = ArrayList<Int>()
        for ((s, ready) in phrases) {
            offsets += words.size + phrases.size * 2
            // la terza è compressa: due volte la prima e poi la seconda
            if (ready) words.u16(s.length or 0x8000).text(s) else words.u16(3).u8(255, 255, 254)
        }
        fun dictionary(body: ByteArray) = Books.Bytes().text("CDIC").u32(16, 3, 8).also { b -> offsets.forEach { b.u16(it) } }.bytes(body).toByteArray()
        val text = HuffmanText(huff.toByteArray(), listOf(dictionary(words.toByteArray())))
        assertEquals("mondoCiao Ciao mondo", String(text.unpack(byteArrayOf(254.toByte(), 253.toByte()), 2)))
        // una voce che contiene sé stessa non gira per sempre
        val loop = words.toByteArray().also { it[it.size - 1] = 253.toByte() }
        assertThrows(UnreadableException::class.java) { HuffmanText(huff.toByteArray(), listOf(dictionary(loop))).unpack(byteArrayOf(253.toByte()), 1) }
    }

    @Test fun protectedOrUnknown() {
        assertEquals(Book.PROTECTED, assertThrows(UnreadableException::class.java) { open(Books.mobi6(mobipocket(), encryption = 2)) }.message)
        assertThrows(UnreadableException::class.java) { open(Books.palm("DATAcont", listOf(ByteArray(10)))) }
        assertThrows(UnreadableException::class.java) { open("CONT....".toByteArray()) }
    }

    @Test fun damaged() {
        val random = Random(7)
        // sempre lo stesso file: crearne migliaia è quello che costa
        val file = Books.file(ByteArray(0), "mobi")
        for (whole in listOf(Books.kf8(), Books.mobi6(mobipocket()))) {
            fun attempt(b: ByteArray) = runCatching { MobiReader.open(file.apply { writeBytes(b) }, "a.mobi").use { p -> p.info.parts.indices.forEach(p::html) } }.onFailure { assertTrue(it.stackTraceToString(), it is UnreadableException) }
            for (cut in 0 until whole.size step 53) attempt(whole.copyOf(cut))
            repeat(Integer.getInteger("fuzz", 300)) { attempt(whole.copyOf().also { b -> repeat(4) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }) }
        }
    }
}
