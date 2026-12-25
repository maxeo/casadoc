package net.maxeo.casadoc.view.ooxml

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** I disegni di Windows (EMF e WMF, anche compressi) come SVG. Degli EMF+ si leggono i comandi EMF scritti accanto, se ci sono. */
object Metafile {
    private const val MAX_BYTES = 64 shl 20
    private const val PLACEABLE = 0x9AC6CDD7.toInt()

    /** Null se il disegno non si riesce a leggere. */
    fun toSvg(bytes: ByteArray): String? = try {
        val data = unpack(bytes)
        val r = Record(data, 0, data.size)
        when {
            r.size >= 88 && r.i32(0) == 1 && r.i32(40) == EmfReader.SIGNATURE -> EmfReader(data).svg()
            r.size >= 40 && r.i32(0) == PLACEABLE -> WmfReader(data, 22).svg()
            r.size >= 18 && (r.u16(0) == 1 || r.u16(0) == 2) && r.u16(2) == 9 -> WmfReader(data, 0).svg()
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    private fun unpack(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || bytes[0] != 0x1F.toByte() || bytes[1] != 0x8B.toByte()) return bytes
        val out = java.io.ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= MAX_BYTES)
            }
        }
        return out.toByteArray()
    }
}

/** Un pezzo di file coi numeri dal byte meno importante; leggere oltre la fine è un errore. */
internal class Record(val data: ByteArray, val start: Int, val size: Int) {
    fun u8(o: Int): Int {
        if (o < 0 || o >= size) throw IndexOutOfBoundsException()
        return data[start + o].toInt() and 0xFF
    }

    fun u16(o: Int) = u8(o) or (u8(o + 1) shl 8)

    fun i16(o: Int) = u16(o).toShort().toInt()

    fun i32(o: Int) = u16(o) or (u16(o + 2) shl 16)

    fun f32(o: Int) = Float.fromBits(i32(o)).toDouble().also { if (it.isNaN() || it.isInfinite()) throw ArithmeticException() }

    /** I [length] byte da [o]. */
    fun part(o: Int, length: Int = size - o): Record {
        if (o < 0 || length < 0 || o > size - length) throw IndexOutOfBoundsException()
        return Record(data, start + o, length)
    }

    fun bytes() = data.copyOfRange(start, start + size)
}
