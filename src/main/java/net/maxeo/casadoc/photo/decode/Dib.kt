package net.maxeo.casadoc.photo.decode

import java.io.IOException
import kotlin.math.abs

/** Una bitmap di Windows senza intestazione di file, com'è dentro le icone e i metafile. */
object Dib {
    /** [icon]: alta il doppio, perché la seguono i bit che dicono che cosa è trasparente. */
    fun decode(f: Input, at: Long, max: Int, icon: Boolean): Pixels {
        f.little = true
        val header = f.u32(at)
        val width = f.s32(at + 4)
        val tall = f.s32(at + 8)
        val bits = f.u16(at + 14)
        val packing = f.s32(at + 16)
        if (header < 40 || bits !in setOf(1, 4, 8, 16, 24, 32) || packing != 0 && packing != 3) throw IOException("bitmap")
        val raster = Raster(width, if (icon) tall / 2 else abs(tall), max)
        val colors = if (bits > 8) 0 else f.s32(at + 32).let { if (it in 1..256) it else 1 shl bits }
        val map = IntArray(colors) { OPAQUE or f.s32(at + header + it * 4L) }
        val from = at + header + colors * 4L + if (packing == 3 && header == 40L) 12 else 0
        val green6 = packing == 3 && bits == 16 && f.s32(at + 44) == 0x7e0
        val stride = (width.toLong() * bits + 31) / 32 * 4
        val masks = from + stride * raster.height
        val maskStride = (width + 31L) / 32 * 4
        // un 32 bit con l'alfa tutto a zero è fatto da programmi che lo ignoravano: vale la maschera
        val alpha = icon && bits == 32 && (0 until raster.height).any { y -> (0 until width).any { x -> f.u8(from + y * stride + x * 4L + 3) != 0 } }
        return raster.fill {
            for (i in 0 until height) {
                val line = from + i * stride
                for (x in 0 until width) {
                    val c = when (bits) {
                        32 -> f.s32(line + x * 4L)
                        24 -> rgb(f.u8(line + x * 3L + 2), f.u8(line + x * 3L + 1), f.u8(line + x * 3L))
                        16 -> f.u16(line + x * 2L).let {
                            if (green6) rgb((it shr 11 and 31) * 255 / 31, (it shr 5 and 63) * 255 / 63, (it and 31) * 255 / 31)
                            else rgb((it shr 10 and 31) * 255 / 31, (it shr 5 and 31) * 255 / 31, (it and 31) * 255 / 31)
                        }
                        else -> map.getOrElse(f.u8(line + x.toLong() * bits / 8) shr (8 - bits - x * bits % 8) and (1 shl bits) - 1) { OPAQUE }
                    }
                    val hidden = icon && !alpha && masks + (i + 1) * maskStride <= f.size && f.u8(masks + i * maskStride + x / 8) shr (7 - x % 8) and 1 == 1
                    row[x] = if (alpha) c else if (hidden) 0 else OPAQUE or c
                }
                put(if (tall < 0) i else height - 1 - i)
            }
        }
    }
}
