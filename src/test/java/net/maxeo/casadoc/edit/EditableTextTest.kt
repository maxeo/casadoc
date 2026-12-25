package net.maxeo.casadoc.edit

import net.maxeo.casadoc.format.CasadocException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.charset.Charset

class EditableTextTest {
    private val windows = Charset.forName("windows-1252")
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun everyEncodingComesBackTheSame() {
        val s = "Perché no? «Sì» €\r\nseconda\r\n"
        val files = mapOf(
            TextEncoding(Charsets.UTF_8) to s.toByteArray(),
            TextEncoding(Charsets.UTF_8, bom = true) to bytes(0xef, 0xbb, 0xbf) + s.toByteArray(),
            TextEncoding(Charsets.UTF_16LE, bom = true) to bytes(0xff, 0xfe) + s.toByteArray(Charsets.UTF_16LE),
            TextEncoding(Charsets.UTF_16BE, bom = true) to bytes(0xfe, 0xff) + s.toByteArray(Charsets.UTF_16BE),
            TextEncoding(windows) to s.toByteArray(windows),
        )
        for ((encoding, data) in files) {
            val read = EditableText.read(data)
            assertEquals(encoding, read.encoding)
            assertEquals(s, read.text)
            val (same, kept) = read.encoding.encode(read.text)
            assertArrayEquals(data, same)
            assertEquals(encoding, kept)
            // modificato, il resto non cambia
            assertEquals("più $s", EditableText.read(read.encoding.encode("più $s").first).text)
        }
        assertEquals("", EditableText.read(ByteArray(0)).text)
    }

    @Test fun whatDoesNotFitGoesToUtf8() {
        val old = EditableText.read("perché".toByteArray(windows)).encoding
        assertEquals(windows, old.charset)
        val (data, encoding) = old.encode("perché 😀")
        assertEquals(TextEncoding(Charsets.UTF_8), encoding)
        assertEquals("perché 😀", String(data))
    }

    @Test fun whatWouldBeRuinedIsRefused() {
        val refused = listOf(
            ByteArray(100),
            "testo\u0000con uno zero".toByteArray(),
            ByteArray(200) { (it % 8 + 1).toByte() },
            // UTF-8 con un byte rovinato in mezzo
            "è".repeat(100).toByteArray() + 0xff.toByte(),
            // UTF-16 interrotto a metà di un carattere
            bytes(0xff, 0xfe, 0x41, 0x00, 0x42),
            ByteArray(EditableText.MAX_BYTES + 1) { 'a'.code.toByte() },
        )
        for (b in refused) assertThrows(CasadocException::class.java) { EditableText.read(b) }
        assertEquals(EditableText.MAX_BYTES, EditableText.read(ByteArray(EditableText.MAX_BYTES) { 'a'.code.toByte() }).text.length)
    }

    @Test fun lineEndingsStay() {
        fun check(original: String, change: (String) -> String, expected: String) = assertEquals(expected, LineEndings.restore(original, change(LineEndings.plain(original))))
        for (end in listOf("\n", "\r\n", "\r")) {
            check("uno${end}due$end", { it }, "uno${end}due$end")
            check("uno${end}due", { it.replace("due", "due\ntre") }, "uno${end}due${end}tre")
        }
        assertEquals("a\nb", LineEndings.restore("", "a\nb"))
        // misti: chi non si tocca tiene il suo
        val mixed = "a\r\nb\nc\r\nd\r\n"
        check(mixed, { it }, mixed)
        check(mixed, { it.replace("b", "B") }, "a\r\nB\nc\r\nd\r\n")
        check(mixed, { it.replace("a\n", "a\nnuova\n") }, "a\r\nnuova\r\nb\nc\r\nd\r\n")
        check(mixed, { it.replace("a\n", "") }, "b\nc\r\nd\r\n")
        check(mixed, { "" }, "")
        // cambiati in più punti: anche quelle in mezzo tengono il loro
        check(mixed, { "Z" + it + "fine" }, "Za\r\nb\nc\r\nd\r\nfine")
        check(mixed, { it.replace("a\n", "") + "e\n" }, "b\nc\r\nd\r\ne\r\n")
        check(mixed, { it.replace("a", "a\nnuova").replace("c", "C") + "e" }, "a\r\nnuova\r\nb\nC\r\nd\r\ne")
        check("a\r\n\n\nb\r\n\nc\r\n", { "1\n" + it + "2" }, "1\r\na\r\n\n\nb\r\n\nc\r\n2")
    }
}
