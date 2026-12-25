package net.maxeo.casadoc.view.book

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset

/** I byte di un testo XML o HTML come stringa: la codifica la dicono i primi byte o la dichiarazione. */
object BookText {
    /** I primi [max] byte, o tutti se sono meno. */
    fun read(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (out.size() < max) {
            val n = input.read(buffer, 0, minOf(buffer.size, max - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    fun decode(b: ByteArray): String {
        val charset = when {
            b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            else -> declared(String(b, 0, minOf(b.size, 200), Charsets.ISO_8859_1))
        }
        return String(b, charset).removePrefix("\uFEFF")
    }

    // Android legge da solo solo gli XML in UTF e latino: i libri russi sono quasi sempre in windows-1251
    private fun declared(head: String): Charset {
        if (!head.trimStart('ï', '»', '¿', ' ', '\r', '\n').startsWith("<?xml")) return Charsets.UTF_8
        val name = head.substringBefore("?>").substringAfter("encoding", "").trimStart(' ', '=', '"', '\'').takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        return try {
            if (name.isEmpty() || name.startsWith("utf-16", true)) Charsets.UTF_8 else Charset.forName(name)
        } catch (e: IllegalArgumentException) {
            Charsets.UTF_8
        }
    }
}
