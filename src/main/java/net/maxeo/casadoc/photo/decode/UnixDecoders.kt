package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** Sun raster. */
object RasDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, 0x59, 0xa6, 0x6a, 0x95)

    override fun decode(job: Job): Pixels {
        val f = job.input
        val depth = f.s32(12)
        val kind = f.s32(20)
        val mapLength = f.s32(28)
        if (depth !in setOf(1, 4, 8, 24, 32) || kind !in 0..3 || mapLength !in 0..1_000_000) throw IOException("tipo")
        val raster = Raster(f.s32(4), f.s32(8), job.max)
        val n = mapLength / 3
        val map = if (f.s32(24) == 1 && n > 0) IntArray(n) { rgb(f.u8(32 + it), f.u8(32 + n + it), f.u8(32 + 2 * n + it)) } else null
        val line = ByteArray((((raster.width.toLong() * depth + 15) / 16) * 2).toInt())
        var at = 32L + mapLength
        var run = 0
        var same = 0
        return raster.fill {
            for (y in 0 until height) {
                for (i in line.indices) {
                    if (run > 0) {
                        run--
                        line[i] = same.toByte()
                        continue
                    }
                    val b = f.u8(at++)
                    if (kind == 2 && b == 0x80) {
                        val c = f.u8(at++)
                        if (c == 0) line[i] = 0x80.toByte() else {
                            run = c
                            same = f.u8(at++)
                            line[i] = same.toByte()
                        }
                    } else line[i] = b.toByte()
                }
                fun byte(i: Int) = line[i].toInt() and 0xff
                for (x in 0 until width) row[x] = when (depth) {
                    1 -> (byte(x / 8) shr (7 - x % 8) and 1).let { if (map != null) map.getOrElse(it) { OPAQUE } else gray(255 * (1 - it)) }
                    4 -> (byte(x / 2) shr (if (x % 2 == 0) 4 else 0) and 15).let { map?.getOrElse(it) { OPAQUE } ?: gray(it * 17) }
                    8 -> byte(x).let { map?.getOrElse(it) { OPAQUE } ?: gray(it) }
                    // di norma BGR; il tipo 3 è RGB
                    else -> (depth / 8).let { s -> (x * s + s - 3).let { i -> if (kind == 3) rgb(byte(i), byte(i + 1), byte(i + 2)) else rgb(byte(i + 2), byte(i + 1), byte(i)) } }
                }
                put(y)
            }
        }
    }
}

/** Silicon Graphics: 8 e 16 bit per canale, anche compresso; le righe vanno dal basso in su. */
object SgiDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, 0x01, 0xda) && input.size > 512 && input.u8(2) <= 1 && input.u8(3) in 1..2

    override fun decode(job: Job): Pixels {
        val f = job.input
        val packed = f.u8(2) == 1
        val size = f.u8(3)
        val dimension = f.u16(4)
        val height = if (dimension == 1) 1 else f.u16(8)
        val channels = if (dimension < 3) 1 else f.u16(10)
        if (channels !in 1..64) throw IOException("canali")
        val raster = Raster(f.u16(6), height, job.max)
        val used = minOf(channels, 4)
        val lines = Array(used) { IntArray(raster.width) }
        return raster.fill {
            for (i in 0 until height) {
                for (c in 0 until used) {
                    val line = lines[c]
                    if (packed) {
                        var at = f.u32(512 + (c * height + i) * 4L)
                        var x = 0
                        while (x < width) {
                            val v = if (size == 1) f.u8(at) else f.u16(at)
                            at += size
                            val n = v and 127
                            if (n == 0) break
                            for (k in 0 until n) {
                                // dei 16 bit basta il byte alto
                                val sample = f.u8(at)
                                if (v and 128 != 0 || k == n - 1) at += size
                                if (x < width) line[x++] = sample
                            }
                        }
                    } else for (x in 0 until width) line[x] = f.u8(512 + ((c.toLong() * height + i) * width + x) * size)
                }
                for (x in 0 until width) row[x] = when (used) {
                    1 -> gray(lines[0][x])
                    2 -> argb(lines[1][x], lines[0][x], lines[0][x], lines[0][x])
                    3 -> rgb(lines[0][x], lines[1][x], lines[2][x])
                    else -> argb(lines[3][x], lines[0][x], lines[1][x], lines[2][x])
                }
                put(height - 1 - i)
            }
        }
    }
}

/** X bitmap: un pezzo di C con i bit scritti in esadecimale. */
object XbmDecoder : Decoder {
    private val SIZE = Regex("""#define\s+\S*?(width|height)\s+(\d{1,6})""")

    override fun accepts(input: Input, extension: String) = extension == "xbm" || input.has(0, "#define ") && "_width " in input.text(0, minOf(200, input.size.toInt()))

    override fun decode(job: Job): Pixels {
        val f = job.input
        val head = f.text(0, minOf(4096L, f.size).toInt())
        val sizes = SIZE.findAll(head).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        val raster = Raster(sizes["width"] ?: throw IOException("misure"), sizes["height"] ?: throw IOException("misure"), job.max)
        var at = head.indexOf('{').toLong() + 1
        if (at == 0L) throw IOException("dati")
        val wide = Regex("""\bshort\b""").containsMatchIn(head.substring(0, at.toInt()))
        fun next(): Int {
            while (f.u8(at).toChar() !in '0'..'9') at++
            val s = StringBuilder()
            while (at < f.size && f.u8(at).toChar().isLetterOrDigit() && s.length < 8) s.append(f.u8(at++).toChar())
            return Integer.decode(s.toString())
        }
        val step = if (wide) 16 else 8
        return raster.fill {
            for (y in 0 until height) {
                var bits = 0
                for (x in 0 until width) {
                    if (x % step == 0) bits = next()
                    row[x] = if (bits shr (x % step) and 1 == 1) OPAQUE else gray(255)
                }
                put(y)
            }
        }
    }
}
