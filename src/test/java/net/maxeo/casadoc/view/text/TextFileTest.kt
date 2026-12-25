package net.maxeo.casadoc.view.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFileTest {
    @Test fun encodings() {
        val s = "Perché no? «Sì» €\r\nseconda"
        val read = "Perché no? «Sì» €\nseconda"
        assertEquals(read, TextFile(s.toByteArray()).text(0))
        assertEquals(read, TextFile(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + s.toByteArray()).text(0))
        assertEquals(read, TextFile(byteArrayOf(0xff.toByte(), 0xfe.toByte()) + s.toByteArray(Charsets.UTF_16LE)).text(0))
        assertEquals(read, TextFile(byteArrayOf(0xfe.toByte(), 0xff.toByte()) + s.toByteArray(Charsets.UTF_16BE)).text(0))
        assertEquals(read, TextFile(s.toByteArray(TextFile.WINDOWS)).text(0))
        // un byte rovinato in un file UTF-8 non lo fa sembrare di Windows
        assertEquals(Charsets.UTF_8, TextFile("è".repeat(100).toByteArray() + 0xff.toByte()).charset)
        assertEquals(1, TextFile(ByteArray(0)).parts)
    }

    @Test fun partsPutTogetherAreTheFile() {
        val lines = (1..30_000).map { "riga $it però lunga abbastanza" }
        for (charset in listOf(Charsets.UTF_8, TextFile.WINDOWS, Charsets.UTF_16LE)) {
            val file = TextFile((if (charset == Charsets.UTF_16LE) byteArrayOf(0xff.toByte(), 0xfe.toByte()) else ByteArray(0)) + (lines.joinToString("\n") + "\n").toByteArray(charset))
            assertTrue(file.parts > 3)
            assertEquals(lines, (0 until file.parts).flatMap { file.text(it).split('\n') })
            for (p in 0 until file.parts) assertEquals(lines[file.firstLine(p).toInt() - 1], file.text(p).substringBefore('\n'))
        }
    }

    @Test fun veryLongLineIsBrokenBetweenCharacters() {
        val s = "è€😀".repeat(1_100_000)   // una riga sola di 10 MB
        val file = TextFile(s.toByteArray())
        assertTrue(file.parts > 30)
        assertFalse(file.startsInside(0))
        assertTrue(file.startsInside(1))
        assertEquals(1L, file.firstLine(file.parts - 1))
        assertEquals(s, (0 until file.parts).joinToString("") { file.text(it) })
    }

    @Test fun linesKeepTheirNumbersAcrossParts() {
        val text = "corta\n" + "x".repeat(300_000) + "\nultima"
        val source = TextSource(TextFile(text.toByteArray()), numbered = true)
        assertEquals(2, source.info.parts.size)
        assertTrue(source.html(0).contains("--n:0;"))
        // la seconda parte comincia dentro la riga 2: la prossima è la 3
        assertTrue(source.html(1).contains("--n:2;") && source.html(1).contains("<span class=\"l i\">"))
    }

    @Test fun nothingFromTheFileBecomesHtml() {
        val bad = "</pre></script><script>alert(1)</script><img src=x onerror=\"alert(1)\"> & fine"
        for (name in listOf("a.txt", "a.kt", "a.log", "a.csv", "a.yaml", "a.html.j2", "a.php", "a.diff", "a.pem", "a.m3u", "a.srt", "a.unknown", "a.json", "a.xml", "a.md", "a.sql", "a.sh")) withText(name, "$bad\n$bad") {
            val html = it.all()
            assertFalse(name, html.contains("<script") || html.contains("<img"))
        }
        withText("a.srt", "1\n00:00:01,000 --> 00:00:02,000\n$bad & <b>x") { assertFalse(it.all().contains("<script") || it.all().contains("<img")) }
        withText("a.lrc", "[00:01.00]$bad") { assertFalse(it.all().contains("<script")) }
    }

    @Test fun emptyFiles() {
        for (name in listOf("a.txt", "a.json", "a.jsonl", "a.xml", "a.csv", "a.md", "a.log", "a.srt", "a.m3u", "a.pem", "a.kt")) withText(name, "") { it.all() }
        withText("a.txt", "") { assertTrue(it.all().contains("vuoto")) }
    }
}
