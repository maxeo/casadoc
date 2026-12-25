package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException

/** Le texture dei giochi: non compresse o a blocchi di 4 × 4 (BC1-BC5, BC7); solo la prima immagine, alla grandezza piena. */
object DdsDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, "DDS ")

    private const val RGBA = 100
    private const val BGRA = 101
    private const val BGRX = 102

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = true
        val raster = Raster(f.s32(16), f.s32(12), job.max)
        val flags = f.s32(80)
        val extended = f.has(84, "DX10")
        val at = if (extended) 148L else 128L
        // il numero è quello della compressione a blocchi (BC1 = 1…)
        val kind = when {
            extended -> when (f.s32(128)) {
                in 70..72 -> 1
                in 73..75 -> 2
                in 76..78 -> 3
                in 79..80 -> 4
                in 82..83 -> 5
                in 97..99 -> 7
                in 27..32 -> RGBA
                87, 90, 91 -> BGRA
                88, 92, 93 -> BGRX
                else -> 0
            }
            flags and 4 == 0 -> -1
            else -> when (f.text(84, 4)) {
                "DXT1" -> 1
                "DXT2", "DXT3" -> 2
                "DXT4", "DXT5" -> 3
                "ATI1", "BC4U" -> 4
                "ATI2", "BC5U" -> 5
                else -> 0
            }
        }
        if (kind == 0) throw PhotoException(UiText(R.string.photo_texture_compression))
        return if (kind in 1..7) blocks(f, at, kind, raster) else plain(f, at, kind, raster, flags)
    }

    private fun plain(f: Input, at: Long, kind: Int, raster: Raster, flags: Int): Pixels {
        val bits = if (kind < 0) f.s32(88) else 32
        if (bits !in setOf(8, 16, 24, 32)) throw IOException("profondità")
        val masks = when (kind) {
            RGBA -> intArrayOf(0xff, 0xff00, 0xff0000, OPAQUE)
            BGRA -> intArrayOf(0xff0000, 0xff00, 0xff, OPAQUE)
            BGRX -> intArrayOf(0xff0000, 0xff00, 0xff, 0)
            else -> IntArray(4) { f.s32(92 + it * 4L) }.also { if (flags and 0x3 == 0) it[3] = 0 }
        }
        // 0x20000: solo luminosità; 0x2: solo trasparenza
        val single = kind < 0 && flags and 0x20000 != 0
        fun part(v: Int, mask: Int): Int {
            if (mask == 0) return 0
            val shift = Integer.numberOfTrailingZeros(mask)
            return ((v and mask ushr shift).toLong() * 255 / (mask ushr shift).toLong().and(0xffffffffL)).toInt()
        }
        val size = bits / 8
        return raster.fill {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val i = at + (y.toLong() * width + x) * size
                    val v = when (size) {
                        1 -> f.u8(i)
                        2 -> f.u16(i)
                        3 -> f.u16(i) or (f.u8(i + 2) shl 16)
                        else -> f.s32(i)
                    }
                    val a = if (masks[3] == 0) 255 else part(v, masks[3])
                    val r = part(v, masks[0])
                    row[x] = if (single) argb(a, r, r, r) else argb(a, r, part(v, masks[1]), part(v, masks[2]))
                }
                put(y)
            }
        }
    }

    private fun blocks(f: Input, at: Long, kind: Int, raster: Raster): Pixels {
        val size = if (kind == 1 || kind == 4) 8 else 16
        val across = (raster.width + 3) / 4
        val data = ByteArray(across * size)
        val pixels = IntArray(across * 4 * 4)
        val block = IntArray(16)
        val lines = Array(4) { IntArray(raster.width) }
        return raster.fill {
            for (by in 0 until (height + 3) / 4) {
                if (f.read(at + by.toLong() * data.size, data) == 0) throw IOException("fine dei dati")
                for (bx in 0 until across) {
                    Blocks.decode(kind, data, bx * size, block)
                    for (i in 0..15) pixels[(i / 4) * across * 4 + bx * 4 + i % 4] = block[i]
                }
                for (y in 0..3) {
                    System.arraycopy(pixels, y * across * 4, lines[y], 0, width)
                    put(by * 4 + y, lines[y])
                }
            }
        }
    }
}
