package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** Le immagini dell'Amiga: ILBM a piani di bit (anche HAM, EHB e 24 bit) e PBM a byte. */
object IffDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, "FORM") && (input.has(8, "ILBM") || input.has(8, "PBM "))

    override fun decode(job: Job): Pixels {
        val f = job.input
        val chunky = f.has(8, "PBM ")
        var header = -1L
        var map = IntArray(0)
        var mode = 0
        var body = -1L
        var at = 12L
        while (at + 8 <= f.size && body < 0) {
            val length = f.u32(at + 4)
            when (f.text(at, 4)) {
                "BMHD" -> header = at + 8
                "CMAP" -> map = IntArray((length / 3).coerceAtMost(256).toInt()) { rgb(f.u8(at + 8 + it * 3), f.u8(at + 9 + it * 3), f.u8(at + 10 + it * 3)) }
                "CAMG" -> mode = f.s32(at + 8)
                "BODY" -> body = at + 8
            }
            at += 8 + length + (length and 1)
        }
        if (header < 0 || body < 0) throw IOException("pezzi mancanti")
        val raster = Raster(f.u16(header), f.u16(header + 2), job.max)
        val planes = f.u8(header + 8)
        val masking = f.u8(header + 9)
        val packed = f.u8(header + 10)
        val clear = if (masking == 2) f.u16(header + 12) else -1
        if (packed > 1 || planes !in 1..32 || chunky && planes != 8) throw IOException("compressione")
        val ham = mode and 0x800 != 0 && planes in 5..8
        // mezza luminosità: i colori dal 32 al 63 sono quelli da 0 a 31, più scuri
        if (mode and 0x80 != 0 && planes == 6 && map.size in 1..32) map = IntArray(64) { map.getOrElse(it % 32) { OPAQUE }.let { c -> if (it < 32) c else OPAQUE or (c shr 1 and 0x7f7f7f) } }
        val stride = if (chunky) raster.width + (raster.width and 1) else (raster.width + 15) / 16 * 2
        val rows = if (chunky) 1 else planes + if (masking == 1) 1 else 0
        val line = ByteArray(stride * rows)
        var next = body
        return raster.fill {
            for (y in 0 until height) {
                for (p in 0 until rows) next = unpack(f, next, line, p * stride, stride, packed == 1)
                var held = map.getOrElse(0) { OPAQUE }
                for (x in 0 until width) {
                    var v = 0
                    if (chunky) v = line[x].toInt() and 0xff
                    else for (p in 0 until planes) if (line[p * stride + x / 8].toInt() shr (7 - x % 8) and 1 == 1) v = v or (1 shl p)
                    row[x] = when {
                        masking == 1 && !chunky && line[planes * stride + x / 8].toInt() shr (7 - x % 8) and 1 == 0 -> 0
                        planes >= 24 -> argb(if (planes == 32) v ushr 24 else 255, v and 0xff, v shr 8 and 0xff, v shr 16 and 0xff)
                        ham -> hold(v, held, planes - 2, map).also { held = it }
                        v == clear -> 0
                        map.isEmpty() -> gray(v * 255 / ((1 shl planes) - 1))
                        else -> map.getOrElse(v) { OPAQUE }
                    }
                }
                put(y)
            }
        }
    }

    /** Un punto HAM: un colore della tavolozza, o quello prima con un canale cambiato. */
    private fun hold(v: Int, held: Int, bits: Int, map: IntArray): Int {
        val low = v and (1 shl bits) - 1
        val level = if (bits == 4) low * 17 else low shl 2 or (low shr 4)
        return when (v shr bits) {
            0 -> map.getOrElse(low) { OPAQUE }
            1 -> held and 0xff.inv() or level
            2 -> held and (0xff shl 16).inv() or (level shl 16)
            else -> held and (0xff shl 8).inv() or (level shl 8)
        }
    }
}

/** PackBits, il compressore di iff, psd e tiff: riempie [length] byte e dice dove si è fermato nel file. */
fun unpack(f: Input, from: Long, into: ByteArray, offset: Int, length: Int, packed: Boolean = true): Long {
    var at = from
    if (!packed) {
        for (i in 0 until length) into[offset + i] = f.u8(at++).toByte()
        return at
    }
    var n = offset
    val end = offset + length
    while (n < end) {
        val b = f.u8(at++).toByte().toInt()
        if (b >= 0) for (i in 0..b) {
            val v = f.u8(at++).toByte()
            if (n < end) into[n++] = v
        } else if (b != -128) {
            val v = f.u8(at++).toByte()
            for (i in 0..-b) if (n < end) into[n++] = v
        }
    }
    return at
}
