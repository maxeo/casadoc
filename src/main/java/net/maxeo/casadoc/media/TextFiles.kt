package net.maxeo.casadoc.media

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** I piccoli file di testo che accompagnano un audio o un video: sottotitoli e parole delle canzoni. */
object TextFiles {
    private const val MAX = 8 * 1024 * 1024

    /** Il testo del file, o null se è troppo grande o non si legge. */
    fun read(file: File): String? = try {
        if (file.length() > MAX) null else decode(file.readBytes())
    } catch (e: IOException) {
        null
    }

    /** Il testo letto con al più [MAX] byte (un file scelto a mano). */
    fun read(input: java.io.InputStream): String? = input.readNBytesUpTo(MAX + 1).takeIf { it.size <= MAX }?.let(::decode)

    /** UTF-8 o UTF-16 se lo sono davvero, altrimenti la codifica di Windows con cui sono scritti quasi tutti i sottotitoli vecchi. */
    fun decode(b: ByteArray): String {
        fun starts(vararg x: Int) = b.size >= x.size && x.indices.all { b[it] == x[it].toByte() }
        // il testo occidentale in UTF-16 ha uno zero ogni due byte
        val zeros = (0 until minOf(b.size, 400)).filter { b[it] == 0.toByte() }
        return when {
            starts(0xef, 0xbb, 0xbf) -> String(b, 3, b.size - 3, Charsets.UTF_8)
            starts(0xff, 0xfe) -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
            starts(0xfe, 0xff) -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
            zeros.size > minOf(b.size, 400) / 4 -> String(b, if (zeros.count { it % 2 == 1 } > zeros.size / 2) Charsets.UTF_16LE else Charsets.UTF_16BE)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
            } catch (e: CharacterCodingException) {
                String(b, Charset.forName("windows-1252"))
            }
        }
    }

    // InputStream.readNBytes c'è solo da Android 13
    private fun java.io.InputStream.readNBytesUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
