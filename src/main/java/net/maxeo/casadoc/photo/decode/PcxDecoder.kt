package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** PC Paintbrush: 1, 2, 4 e 8 bit, a piani o con tavolozza, e 24 bit. */
object PcxDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, 10) && input.size > 128 && input.u8(1) <= 5 && input.u8(2) <= 1 && input.u8(3) in setOf(1, 2, 4, 8) && input.u8(65) in 1..4

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = true
        val packed = f.u8(2) == 1
        val bits = f.u8(3)
        val planes = f.u8(65)
        val stride = f.u16(66)
        val raster = Raster(f.u16(8) - f.u16(4) + 1, f.u16(10) - f.u16(6) + 1, job.max)
        val palette = palette(f, bits * planes)
        if (bits == 8 && planes == 2 || stride == 0) throw IOException("piani")
        val line = ByteArray(stride * planes)
        var at = 128L
        return raster.fill {
            for (y in 0 until height) {
                var n = 0
                while (n < line.size) {
                    val b = f.u8(at++)
                    if (packed && b >= 0xc0) {
                        val v = f.u8(at++).toByte()
                        for (i in 0 until (b and 63)) if (n < line.size) line[n++] = v
                    } else line[n++] = b.toByte()
                }
                fun sample(plane: Int, x: Int): Int {
                    val i = plane * stride + x * bits / 8
                    return if (x * bits / 8 >= stride) 0 else (line[i].toInt() and 0xff) shr (8 - bits - x * bits % 8) and ((1 shl bits) - 1)
                }
                for (x in 0 until width) row[x] = when {
                    bits == 8 && planes >= 3 -> argb(if (planes == 4) sample(3, x) else 255, sample(0, x), sample(1, x), sample(2, x))
                    planes == 1 -> palette[sample(0, x)]
                    else -> palette[(0 until planes).fold(0) { v, p -> v or (sample(p, x) shl p * bits) } and palette.size - 1]
                }
                put(y)
            }
        }
    }

    private fun palette(f: Input, depth: Int): IntArray {
        if (depth == 8) {
            val at = f.size - 769
            return if (at >= 128 && f.u8(at) == 12) IntArray(256) { rgb(f.u8(at + 1 + it * 3), f.u8(at + 2 + it * 3), f.u8(at + 3 + it * 3)) } else IntArray(256) { gray(it) }
        }
        if (depth == 1) return intArrayOf(OPAQUE, OPAQUE or 0xffffff)
        val written = IntArray(16) { rgb(f.u8(16 + it * 3), f.u8(17 + it * 3), f.u8(18 + it * 3)) }
        // le versioni senza tavolozza usano quella delle vecchie schede EGA
        return if (f.u8(1) == 3 || written.all { it == OPAQUE }) IntArray(16) {
            val dark = it and 8 == 0
            fun part(on: Int) = if (it and on != 0) (if (dark) 0xaa else 0xff) else if (dark) 0 else 0x55
            if (it == 6) rgb(0xaa, 0x55, 0) else rgb(part(4), part(2), part(1))
        } else written
    }
}
