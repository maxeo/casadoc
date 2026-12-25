package net.maxeo.casadoc.photo.decode

import java.nio.ByteBuffer
import java.util.zip.CRC32

/** Per rimettere insieme un png a pezzi. */
object PngPieces {
    val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)

    fun chunk(kind: String, data: ByteArray): ByteArray {
        val name = kind.toByteArray(Charsets.ISO_8859_1)
        val crc = CRC32().apply {
            update(name)
            update(data)
        }
        return ByteBuffer.allocate(data.size + 12).putInt(data.size).put(name).put(data).putInt(crc.value.toInt()).array()
    }
}
