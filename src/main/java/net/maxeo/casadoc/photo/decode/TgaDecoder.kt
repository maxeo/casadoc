package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** Targa: indicizzato, colori e grigi, anche compresso; niente firma, conta l'estensione. */
object TgaDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = extension in setOf("tga", "targa", "icb", "vda", "vst") && input.size > 18 && input.u8(1) <= 1 && input.u8(2) and 7 in 1..3

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = true
        val kind = f.u8(2) and 7
        val packed = f.u8(2) and 8 != 0
        val depth = f.u8(16)
        val flags = f.u8(17)
        val raster = Raster(f.u16(12), f.u16(14), job.max)
        val size = (depth + 7) / 8
        if (size !in 1..4 || kind == 2 && size == 1) throw IOException("profondità")
        val mapSize = f.u16(5)
        val mapDepth = f.u8(7)
        val mapAt = 18L + f.u8(0)
        val mapBytes = (mapDepth + 7) / 8
        var at = mapAt + if (f.u8(1) == 1) mapSize.toLong() * mapBytes else 0
        // l'alfa vale solo se l'intestazione lo dichiara: molti programmi ci lasciano zeri
        val alpha = flags and 15 > 0
        fun color(at: Long, bytes: Int, depth: Int): Int = when (bytes) {
            1 -> gray(f.u8(at))
            2 -> if (kind == 3) argb(f.u8(at + 1), f.u8(at), f.u8(at), f.u8(at)) else f.u16(at).let { v ->
                argb(if (alpha && depth == 16 && v and 0x8000 == 0) 0 else 255, (v shr 10 and 31) * 255 / 31, (v shr 5 and 31) * 255 / 31, (v and 31) * 255 / 31)
            }
            3 -> rgb(f.u8(at + 2), f.u8(at + 1), f.u8(at))
            else -> argb(if (alpha) f.u8(at + 3) else 255, f.u8(at + 2), f.u8(at + 1), f.u8(at))
        }
        val first = f.u16(3)
        val map = if (kind == 1) IntArray(mapSize) { if (mapAt + (it + 1L) * mapBytes <= f.size) color(mapAt + it.toLong() * mapBytes, mapBytes, mapDepth) else OPAQUE } else null
        fun pixel(at: Long): Int = if (map == null) color(at, size, depth) else map.getOrElse((if (size == 1) f.u8(at) else f.u16(at)) - first) { OPAQUE }
        val row = raster.row
        return raster.fill {
            var run = 0
            var same = false
            var color = 0
            for (i in 0 until height) {
                for (x in 0 until width) {
                    if (packed && run == 0) {
                        val b = f.u8(at++)
                        run = (b and 127) + 1
                        same = b > 127
                        if (same) {
                            color = pixel(at)
                            at += size
                        }
                    }
                    val c = if (packed && same) color else pixel(at).also { at += size }
                    if (packed) run--
                    row[if (flags and 0x10 != 0) width - 1 - x else x] = c
                }
                put(if (flags and 0x20 != 0) i else height - 1 - i)
            }
        }
    }
}
