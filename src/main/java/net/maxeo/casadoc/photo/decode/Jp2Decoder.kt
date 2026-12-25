package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.photo.decode.jp2.Codestream
import net.maxeo.casadoc.photo.decode.jp2.Plane
import net.maxeo.casadoc.photo.decode.jp2.Tile
import java.io.IOException
import java.util.stream.IntStream

/** JPEG 2000 (jp2, jpx, j2k): le piastrelle si decodificano una alla volta, saltando i livelli che non servono. */
object Jp2Decoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, 0, 0, 0, 12, 0x6a, 0x50, 0x20, 0x20) || input.has(0, 0xff, 0x4f, 0xff, 0x51)

    /** Quello che dice la scatola jp2: i colori, la tavolozza e quale canale è la trasparenza. */
    private class Header {
        var color = 0
        var palette: Array<IntArray>? = null
        var columns: List<Pair<Int, Int>> = emptyList()
        var alpha = -1
        var defined = false
        var stream = 0L
    }

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = false
        val header = Header()
        if (!f.has(0, 0xff, 0x4f)) {
            boxes(f, 0, f.size, header)
            if (header.stream == 0L) throw IOException("nessun flusso")
        }
        val s = Codestream(f, header.stream)
        // in memoria stanno tutte le componenti di una piastrella: si lascia perdere il dettaglio che non ci starebbe
        val possible = Tile.reducible(s)
        var drop = 0
        fun shrunk(v: Long) = (v + (1L shl drop) - 1) shr drop
        while (drop < possible && ((shrunk(s.x1) - shrunk(s.x0)) * (shrunk(s.y1) - shrunk(s.y0)) > job.max ||
                (minOf(s.tileWidth, s.x1 - s.x0) shr drop) * (minOf(s.tileHeight, s.y1 - s.y0) shr drop) * s.components.size > job.max * 3L / 2)) drop++
        val left = shrunk(s.x0)
        val top = shrunk(s.y0)
        val raster = Raster((shrunk(s.x1) - left).toInt(), (shrunk(s.y1) - top).toInt(), job.max)
        val picture = raster.fill {
            for (ty in 0 until s.down) {
                val y0 = maxOf(s.y0, s.tileY + ty * s.tileHeight).let(::shrunk)
                val y1 = minOf(s.y1, s.tileY + (ty + 1) * s.tileHeight).let(::shrunk)
                if (y1 <= y0) continue
                if ((y1 - y0) * width > 80_000_000) throw OutOfMemoryError()
                val lines = IntArray(((y1 - y0) * width).toInt())
                for (tx in 0 until s.across) {
                    if (s.rules(ty * s.across + tx) == null) continue
                    val tile = Tile(s, ty * s.across + tx, drop)
                    val x0 = shrunk(tile.x0)
                    draw(s, header, tile.decode(), x0, y0, drop, lines, ((y1 - y0)).toInt(), (shrunk(tile.x1) - x0).toInt(), (x0 - left).toInt(), width)
                }
                for (y in 0 until (y1 - y0).toInt()) {
                    System.arraycopy(lines, y * width, row, 0, width)
                    put((y0 - top).toInt() + y)
                }
            }
        }
        return Pixels(picture.width, picture.height, picture.argb, (s.x1 - s.x0).toInt(), (s.y1 - s.y0).toInt(), picture.partial)
    }

    private fun boxes(f: Input, from: Long, end: Long, h: Header) {
        var at = from
        while (at + 8 <= end) {
            var size = f.u32(at)
            val kind = f.text(at + 4, 4)
            var d = at + 8
            if (size == 1L) {
                size = f.s64(at + 8)
                d += 8
            } else if (size == 0L) size = end - at
            if (size < 8) return
            when (kind) {
                "jp2h" -> boxes(f, d, at + size, h)
                "colr" -> if (h.color == 0 && f.u8(d) == 1) h.color = f.s32(d + 3)
                "pclr" -> {
                    val entries = f.u16(d)
                    val columns = f.u8(d + 2)
                    val depth = IntArray(columns) { (f.u8(d + 3 + it) and 127) + 1 }
                    var p = d + 3 + columns
                    h.palette = Array(entries) { IntArray(columns) { c -> if (depth[c] > 8) (f.u16(p) shr (depth[c] - 8)).also { p += 2 } else f.u8(p++) * 255 / ((1 shl depth[c]) - 1) } }
                }
                "cmap" -> h.columns = List(((at + size - d) / 4).toInt().coerceAtMost(16)) { i -> f.u16(d + i * 4) to if (f.u8(d + i * 4 + 2) == 1) f.u8(d + i * 4 + 3) else -1 }
                "cdef" -> {
                    h.defined = true
                    for (i in 0 until minOf(f.u16(d), 64)) if (f.u16(d + 4 + i * 6L) in 1..2) h.alpha = f.u16(d + 2 + i * 6L)
                }
                "jp2c" -> {
                    h.stream = d
                    return
                }
            }
            at += size
        }
    }

    private fun draw(s: Codestream, h: Header, planes: List<Plane>, x0: Long, y0: Long, drop: Int, into: IntArray, height: Int, width: Int, left: Int, stride: Int) {
        val palette = h.palette
        // con la tavolozza un canale è una sua colonna
        val columns = if (palette == null) emptyList() else h.columns.ifEmpty { List(palette.firstOrNull()?.size ?: 0) { 0 to it } }
        val count = if (palette != null) columns.size else planes.size
        val alpha = if (h.defined) h.alpha else if (h.color == 12) -1 else if (count == 2 || count == 4) count - 1 else -1
        val colors = if (alpha < 0) count else count - 1
        val starts = s.components.map { c -> (x0 shl drop).let { (it + c.dx - 1) / c.dx }.let { (it + (1L shl drop) - 1) shr drop } to (y0 shl drop).let { (it + c.dy - 1) / c.dy }.let { (it + (1L shl drop) - 1) shr drop } }
        val startX = LongArray(starts.size) { starts[it].first }
        val startY = LongArray(starts.size) { starts[it].second }
        fun sample(c: Int, x: Int, y: Int, whole: Boolean): Int {
            val p = planes[c]
            val k = s.components[c]
            if (p.width == 0 || p.height == 0) return 0
            val px = if (k.dx == 1) x else ((x0 + x) / k.dx - startX[c]).toInt().coerceIn(0, p.width - 1)
            val py = if (k.dy == 1) y else ((y0 + y) / k.dy - startY[c]).toInt().coerceIn(0, p.height - 1)
            if (px >= p.width || py >= p.height) return 0
            val at = py * p.width + px
            var n = if (p.exact) p.ints[at] else Math.round(p.floats[at])
            n += 1 shl (k.precision - 1)
            if (whole) return if (k.signed) n - (1 shl (k.precision - 1)) else n
            return if (k.precision == 8) clamp(n) else if (k.precision > 8) clamp(n shr (k.precision - 8)) else clamp(n * 255 / ((1 shl k.precision) - 1))
        }
        // una riga per volta su tutti i processori: ognuna scrive solo il suo pezzo
        IntStream.range(0, height).parallel().forEach { y ->
            val v = IntArray(maxOf(count, 4))
            for (x in 0 until width) {
                for (c in 0 until count) v[c] = if (palette == null) sample(c, x, y, false) else columns[c].let { (from, column) ->
                    if (from >= planes.size) 0 else if (column < 0) sample(from, x, y, false) else palette.getOrNull(sample(from, x, y, true))?.getOrNull(column) ?: 0
                }
                val i = if (alpha == 0) 1 else 0
                val c = when {
                    colors < 3 -> gray(v[i])
                    h.color == 18 -> Colors.ycc(v[i], v[i + 1], v[i + 2])
                    h.color == 12 && colors >= 4 -> Colors.cmyk(v[i], v[i + 1], v[i + 2], v[i + 3])
                    else -> rgb(v[i], v[i + 1], v[i + 2])
                }
                into[y * stride + left + x] = if (alpha in 0 until count) c and 0xffffff or (v[alpha] shl 24) else c
            }
        }
    }
}
