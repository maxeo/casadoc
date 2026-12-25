package net.maxeo.casadoc.view.ooxml

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/** Un'immagine dentro un disegno, già nella forma che un browser sa mostrare. */
internal class MetafileBitmap private constructor(val width: Int, val height: Int, val bottomUp: Boolean, val type: String, val bytes: ByteArray) {
    /** Quanto occuperà nell'SVG, in base64. */
    val size get() = bytes.size / 3 * 4 + 4

    companion object {
        private const val MAX_PIXELS = 24_000_000L

        /** Intestazione, colori e punti uno dopo l'altro, come nei WMF. */
        fun packed(r: Record): MetafileBitmap? {
            val header = r.i32(0)
            val bits = if (header == 12) 12 + (if (r.u16(10) <= 8) 3 shl r.u16(10) else 0) else header + maskBytes(r) + colors(r) * 4
            return read(r, r.part(bits))
        }

        /**
         * [info] è l'intestazione coi colori, [bits] i punti. Con [alpha] il quarto byte è l'opacità, già moltiplicata nei colori;
         * [clear] è il colore che non si disegna.
         */
        fun read(info: Record, bits: Record, alpha: Boolean = false, clear: Int? = null): MetafileBitmap? {
            val header = info.i32(0)
            val old = header == 12
            if (!old && header < 40) return null
            val width = if (old) info.u16(4) else info.i32(4)
            val rows = if (old) info.i16(6) else info.i32(8)
            if (width <= 0 || rows == 0 || rows == Int.MIN_VALUE) return null
            val height = Math.abs(rows)
            val depth = info.u16(if (old) 10 else 14)
            val compression = if (old) 0 else info.i32(16)
            if (compression == 4 || compression == 5) return MetafileBitmap(width, height, rows > 0, if (compression == 4) "image/jpeg" else "image/png", bits.bytes())
            if (width.toLong() * height > MAX_PIXELS) return null
            // i punti compressi a corse li sa leggere il browser
            if (compression == 1 || compression == 2) return MetafileBitmap(width, height, rows > 0, "image/bmp", bmp(info, bits))
            if (compression != 0 && compression != 3 || depth !in listOf(1, 4, 8, 16, 24, 32)) return null

            val palette = if (depth > 8) IntArray(0) else IntArray(1 shl depth) { i ->
                val at = if (old) 12 + i * 3 else header + i * 4
                if (at + 3 > info.size) 0 else info.u8(at + 2) shl 16 or (info.u8(at + 1) shl 8) or info.u8(at)
            }
            val masks = when {
                compression == 3 -> IntArray(3) { info.i32(40 + it * 4) }
                depth == 16 -> intArrayOf(0x7C00, 0x3E0, 0x1F)
                else -> intArrayOf(0xFF0000, 0xFF00, 0xFF)
            }
            val stride = ((width.toLong() * depth + 31) / 32 * 4).toInt()
            // misure molto più grandi dei punti che ci sono: l'intestazione è rovinata
            if (stride.toLong() * height > bits.size * 8L) return null
            val channels = if (alpha && depth == 32 || clear != null) 4 else 3
            val out = ByteArrayOutputStream()
            val deflater = Deflater(Deflater.BEST_SPEED)
            val row = ByteArray(1 + width * channels)
            DeflaterOutputStream(out, deflater, 1 shl 15).use { z ->
                for (y in 0 until height) {
                    val line = (if (rows > 0) height - 1 - y else y).toLong() * stride
                    // un'immagine tagliata resta bianca dove mancano i punti
                    if (line + stride > bits.size) row.fill(-1, 1) else for (x in 0 until width) {
                        val at = line.toInt()
                        var opacity = 255
                        val c = when (depth) {
                            1 -> palette[bits.u8(at + x / 8) shr (7 - x % 8) and 1]
                            4 -> palette[bits.u8(at + x / 2) shr (if (x % 2 == 0) 4 else 0) and 15]
                            8 -> palette[bits.u8(at + x)]
                            24 -> bits.u16(at + x * 3) or (bits.u8(at + x * 3 + 2) shl 16)
                            else -> {
                                val v = if (depth == 16) bits.u16(at + x * 2) else bits.i32(at + x * 4)
                                if (alpha && depth == 32) opacity = v ushr 24
                                if (depth == 32 && compression == 0) v and 0xFFFFFF else channel(v, masks[0]) shl 16 or (channel(v, masks[1]) shl 8) or channel(v, masks[2])
                            }
                        }
                        val o = 1 + x * channels
                        for (k in 0..2) (c shr (16 - k * 8) and 0xFF).let { v -> row[o + k] = (if (opacity in 1..254) minOf(255, v * 255 / opacity) else v).toByte() }
                        if (channels == 4) row[o + 3] = (if (c == clear) 0 else opacity).toByte()
                    }
                    row[0] = 0
                    z.write(row)
                }
            }
            deflater.end()
            return MetafileBitmap(width, height, rows > 0, "image/png", png(width, height, channels == 4, out.toByteArray()))
        }

        private fun channel(v: Int, mask: Int): Int {
            if (mask == 0) return 0
            val shift = Integer.numberOfTrailingZeros(mask)
            val top = (mask ushr shift).toLong()
            return ((v and mask ushr shift).toLong() * 255 / top).toInt()
        }

        private fun maskBytes(info: Record) = if (info.i32(0) == 40 && info.i32(16) == 3) 12 else 0

        private fun colors(info: Record): Int {
            val used = info.i32(32)
            val depth = info.u16(14)
            return if (used in 1..256) used else if (used == 0 && depth <= 8) 1 shl depth else 0
        }

        private fun bmp(info: Record, bits: Record): ByteArray {
            val head = info.bytes()
            val b = ByteBuffer.allocate(14 + head.size + bits.size).order(ByteOrder.LITTLE_ENDIAN)
            b.put('B'.code.toByte()).put('M'.code.toByte()).putInt(b.capacity()).putInt(0).putInt(14 + head.size).put(head).put(bits.bytes())
            return b.array()
        }

        private fun png(width: Int, height: Int, alpha: Boolean, data: ByteArray): ByteArray {
            val b = ByteBuffer.allocate(8 + 25 + 12 + data.size + 12)
            b.putLong(-0x76AFB1B8F2F5E5F6)
            fun chunk(name: String, content: ByteArray) {
                b.putInt(content.size)
                val from = b.position()
                b.put(name.toByteArray()).put(content)
                b.putInt(CRC32().apply { update(b.array(), from, content.size + 4) }.value.toInt())
            }
            chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(8).put(if (alpha) 6 else 2).array())
            chunk("IDAT", data)
            chunk("IEND", ByteArray(0))
            return b.array()
        }
    }
}
