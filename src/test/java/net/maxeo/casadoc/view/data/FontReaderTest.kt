package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.format.StoredBrotliOutputStream
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.DeflaterOutputStream

class FontReaderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun shorts(vararg v: Int) = bytes { v.forEach(::writeShort) }

    private fun names(vararg entries: Triple<Int, Int, String>): ByteArray {
        val texts = entries.map { it.third.toByteArray(Charsets.UTF_16BE) }
        return bytes {
            for (v in listOf(0, entries.size, 6 + entries.size * 12)) writeShort(v)
            var at = 0
            entries.forEachIndexed { i, (language, id, _) ->
                for (v in listOf(3, 1, language, id, texts[i].size, at)) writeShort(v)
                at += texts[i].size
            }
            texts.forEach(::write)
        }
    }

    /** Una cmap col formato 4: gli intervalli dati, più quello finale. */
    private fun map4(vararg ranges: IntRange): ByteArray {
        val all = ranges.toList() + listOf(0xFFFF..0xFFFF)
        val n = all.size
        return shorts(0, 1, 3, 1, 0, 12, 4, 16 + n * 8, 0, n * 2, 0, 0, 0) + bytes {
            all.forEach { writeShort(it.last) }
            writeShort(0)
            all.forEach { writeShort(it.first) }
            all.forEach { writeShort(1) }
            all.forEach { _ -> writeShort(0) }
        }
    }

    private fun map12(range: IntRange) = shorts(0, 1, 3, 10, 0, 12, 12, 0) + bytes { for (v in listOf(28, 0, 1, range.first, range.last, 5)) writeInt(v) }

    private fun font(tables: Map<String, ByteArray>, base: Int = 0) = bytes {
        writeInt(0x00010000)
        writeShort(tables.size)
        repeat(3) { writeShort(0) }
        var at = base + 12 + tables.size * 16
        for ((tag, data) in tables) {
            writeBytes(tag)
            for (v in listOf(0, at, data.size)) writeInt(v)
            at += data.size
        }
        tables.values.forEach(::write)
    }

    private fun open(data: ByteArray, name: String = "Prova.ttf"): PageSource = FontReader.open(folder.newFile().apply { writeBytes(data) }, name)

    private val tables = mapOf(
        "name" to names(Triple(0x409, 1, "Inventato"), Triple(0x409, 2, "Bold"), Triple(0x410, 2, "Grassetto"), Triple(0x409, 9, "Una <b>persona</b>"), Triple(0x409, 14, "javascript:alert(1)")),
        "cmap" to map4(0x20..0x7E, 0xE0..0xE0),
    )

    @Test fun readsNamesAndCharacters() {
        val data = font(tables)
        val s = open(data)
        val html = s.html(0)
        assertEquals(listOf("Inventato Grassetto"), s.info.parts)
        assertTrue(html, "Una &lt;b&gt;persona&lt;/b&gt;" in html)
        assertFalse(html, "href=\"javascript" in html)
        assertTrue(html, "Caratteri (95)" in html && "</span>0041</li>" in html && "</span>00E0</li>" in html)
        assertTrue(html, "accentate, scritte qui con un altro carattere: è é" in html)
        assertArrayEquals(data, s.resource("font-0")!!.bytes)
        assertEquals("font/ttf", s.resource("font-0")!!.type)
        assertEquals(null, s.resource("font-1"))
    }

    @Test fun signsHaveNoSentence() {
        val html = open(font(mapOf("cmap" to map4(0xF021..0xF030)))).html(0)
        assertTrue(html, "carattere di segni" in html && "volpe" !in html && "non dice come si chiama" in html)
    }

    @Test fun manyCharactersAreCut() {
        val s = open(font(mapOf("cmap" to map12(0x4E00..0x9FFF))))
        assertEquals(listOf("Il carattere ha 20.992 segni: in fondo si vedono i primi 2.000."), s.info.warnings)
        assertEquals(2000, "<li>".toRegex().findAll(s.html(0)).count())
    }

    @Test fun collectionsShowEveryFace() {
        val second = tables + ("name" to names(Triple(0x409, 4, "Secondo")))
        val one = font(tables, 20)
        val s = open(bytes { writeBytes("ttcf"); for (v in listOf(0x10000, 2, 20, 20 + one.size)) writeInt(v) } + one + font(second, 20 + one.size), "Raccolta.ttc")
        assertEquals(listOf("Inventato Grassetto", "Secondo"), s.info.parts)
        // il carattere estratto è un file che si apre da solo
        assertEquals(listOf("Secondo"), open(s.resource("font-1")!!.bytes).info.parts)
    }

    @Test fun webFonts() {
        val packed = tables.mapValues { (_, v) -> ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(v) } }.toByteArray() }
        val woff = bytes {
            writeBytes("wOFF")
            for (v in listOf(0x10000, 0)) writeInt(v)
            writeShort(2)
            write(ByteArray(30))
            var at = 44 + 40
            for ((tag, data) in packed) {
                writeBytes(tag)
                for (v in listOf(at, data.size, tables.getValue(tag).size, 0)) writeInt(v)
                at += data.size
            }
            packed.values.forEach(::write)
        }
        val woff2 = bytes {
            writeBytes("wOF2")
            for (v in listOf(0x10000, 0)) writeInt(v)
            writeShort(3)
            write(ByteArray(34))
            fun length(n: Int) { writeByte(n shr 7 or 0x80); writeByte(n and 0x7F) }
            // una tabella glyf riscritta davanti, da saltare
            writeByte(10); length(500); length(300)
            writeByte(0); length(tables.getValue("cmap").size)
            writeByte(5); length(tables.getValue("name").size)
            write(ByteArrayOutputStream().also { o -> StoredBrotliOutputStream(o).use { it.write(ByteArray(300) + tables.getValue("cmap") + tables.getValue("name")) } }.toByteArray())
        }
        for ((data, type) in listOf(woff to "font/woff", woff2 to "font/woff2")) {
            val s = open(data)
            assertEquals(type, listOf("Inventato Grassetto"), s.info.parts)
            assertTrue(type, "Caratteri (95)" in s.html(0))
            assertEquals(type, s.resource("font-0")!!.type)
        }
        // senza dati leggibili resta la prova
        val broken = open(woff2.copyOf(70), "Senza nome.woff2")
        assertEquals(listOf("Senza nome"), broken.info.parts)
        assertTrue("volpe" in broken.html(0))
    }

    /** Intervalli tutti uguali e larghissimi: si leggono una volta sola. */
    @Test(timeout = 20_000) fun repeatedRanges() {
        assertTrue("Caratteri (" in open(font(mapOf("cmap" to map4(*Array(7000) { 1..0xFFFE })))).html(0))
    }

    @Test(timeout = 60_000) fun brokenFiles() {
        assertThrows(UnreadableException::class.java) { open("non è un carattere".toByteArray()) }
        assertThrows(UnreadableException::class.java) { open(ByteArray(0)) }
        val good = font(tables)
        val random = java.util.Random(3)
        val file = folder.newFile()
        repeat(200) {
            val bad = good.copyOf(if (it % 3 == 0) random.nextInt(good.size) else good.size)
            if (bad.isNotEmpty()) repeat(4) { bad[random.nextInt(bad.size)] = random.nextInt().toByte() }
            try {
                file.writeBytes(bad)
                FontReader.open(file, "Prova.ttf").run { html(0); resource("font-0") }
            } catch (_: UnreadableException) {
            }
        }
    }
}
