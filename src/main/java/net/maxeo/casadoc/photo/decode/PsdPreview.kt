package net.maxeo.casadoc.photo.decode

import java.io.EOFException
import java.io.InputStream

/** La miniatura JPEG che Photoshop salva fra le risorse; con [swapped] rosso e blu sono scambiati (la vecchia, 1033). */
class PsdThumbnail(val jpeg: ByteArray, val swapped: Boolean)

/**
 * Trova la miniatura di un psd o psb leggendo solo l'inizio del file, in ordine: va bene anche per un file remoto. Si ferma appena trova la 1036,
 * e non legge mai più di [limit] byte. Le lunghezze vengono dal file: una che non torna dà null.
 */
object PsdPreview {
    const val LIMIT = 4 * 1024 * 1024
    private const val NEW = 1036
    private const val OLD = 1033

    fun find(input: InputStream, limit: Int = LIMIT): PsdThumbnail? = try {
        Reader(input, limit).search()
    } catch (_: EOFException) {
        // troncato, o oltre il limite
        null
    }

    private class Reader(private val input: InputStream, private val limit: Int) {
        var read = 0L

        fun search(): PsdThumbnail? {
            if (String(bytes(4), Charsets.ISO_8859_1) != "8BPS" || u16() !in 1..2) return null
            skip(6 + 2 + 4 + 4 + 2 + 2)
            skip(u32())
            val end = u32().let { if (it > limit) limit.toLong() else it } + read
            var old: PsdThumbnail? = null
            while (read + 12 <= end) {
                val sign = String(bytes(4), Charsets.ISO_8859_1)
                if (sign != "8BIM" && sign != "MeSa") break
                val id = u16()
                val name = u8()
                skip((name + 1 + (name + 1 and 1) - 1).toLong())
                val size = u32()
                if (size > end - read) break
                val padded = size + (size and 1)
                if ((id == NEW || id == OLD && old == null) && size > 28) {
                    val found = thumbnail(size, id == OLD)
                    if (found != null && id == NEW) return found
                    if (found != null) old = found
                    skip(padded - size)
                } else skip(padded)
            }
            return old
        }

        /** Le intestazioni della risorsa: formato (1 = JPEG), lati, righe, misure, bit e piani; poi il JPEG. */
        private fun thumbnail(size: Long, swapped: Boolean): PsdThumbnail? {
            val format = u32()
            val width = u32()
            val height = u32()
            skip(4 + 4)
            val compressed = u32()
            skip(2 + 2)
            val left = size - 28
            if (format != 1L || width !in 1L..10_000L || height !in 1L..10_000L || compressed !in 4L..left) {
                skip(left)
                return null
            }
            val jpeg = bytes(compressed.toInt())
            skip(left - compressed)
            // un JPEG comincia così
            if (jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null
            return PsdThumbnail(jpeg, swapped)
        }

        private fun budget(n: Long) {
            if (n < 0 || read + n > limit) throw EOFException("oltre il limite")
        }

        fun bytes(n: Int): ByteArray {
            budget(n.toLong())
            val out = ByteArray(n)
            var at = 0
            while (at < n) {
                val got = input.read(out, at, n - at)
                if (got < 0) throw EOFException("fine del file")
                at += got
            }
            read += n
            return out
        }

        fun skip(n: Long) {
            budget(n)
            val buffer = ByteArray(16384)
            var left = n
            while (left > 0) {
                val got = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (got < 0) throw EOFException("fine del file")
                left -= got
            }
            read += n
        }

        fun u8(): Int = bytes(1)[0].toInt() and 0xff
        fun u16(): Int = bytes(2).let { (it[0].toInt() and 0xff shl 8) or (it[1].toInt() and 0xff) }
        fun u32(): Long = bytes(4).fold(0L) { v, b -> (v shl 8) or (b.toLong() and 0xff) }
    }
}
