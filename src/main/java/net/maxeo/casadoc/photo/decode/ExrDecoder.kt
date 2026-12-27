package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException

/** OpenEXR: luci vere a 16 o 32 bit, a righe o a piastrelle; di un file con più immagini la prima. */
object ExrDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, 0x76, 0x2f, 0x31, 0x01)

    override fun decode(job: Job): Pixels = Exr(job).decode()
}

private class Exr(private val job: Job) {
    private class Channel(val name: String, val type: Int, val sx: Int, val sy: Int) {
        val size = if (type == 1) 2 else 4
        var at = 0
    }

    private val f = job.input.also { it.little = true }
    private var channels = emptyList<Channel>()
    private var compression = -1
    private val window = IntArray(4)
    private var tileWidth = 0
    private var tileHeight = 0
    private val multipart: Boolean
    private val table: Long

    init {
        val flags = f.s32(4)
        if (flags and 0x800 != 0) throw PhotoException(UiText(R.string.photo_exr_deep))
        multipart = flags and 0x1000 != 0
        var at = 8L
        fun word(): String {
            val s = StringBuilder()
            while (f.u8(at) != 0) if (s.length < 256) s.append(f.u8(at++).toChar()) else throw IOException("intestazione")
            at++
            return s.toString()
        }
        var part = 0
        while (true) {
            var empty = true
            while (true) {
                val name = word()
                if (name.isEmpty()) break
                empty = false
                word()
                val size = f.u32(at)
                val data = at + 4
                if (part == 0) when (name) {
                    "channels" -> {
                        at = data
                        channels = buildList {
                            while (true) {
                                val c = word()
                                if (c.isEmpty()) break
                                add(Channel(c, f.s32(at), f.s32(at + 8).coerceAtLeast(1), f.s32(at + 12).coerceAtLeast(1)))
                                at += 16
                            }
                        }
                    }
                    "compression" -> compression = f.u8(data)
                    "dataWindow" -> for (i in 0..3) window[i] = f.s32(data + i * 4)
                    "tiles" -> {
                        tileWidth = f.s32(data)
                        tileHeight = f.s32(data + 4)
                    }
                }
                at = data + size
            }
            part++
            if (!multipart || empty) break
        }
        table = at
    }

    fun decode(): Pixels {
        val rows = when (compression) {
            0, 1, 2 -> 1
            3 -> 16
            4 -> 32
            else -> throw PhotoException(UiText(R.string.photo_exr_compression))
        }
        val raster = Raster((window[2].toLong() - window[0] + 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), (window[3].toLong() - window[1] + 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), job.max)
        val tiled = tileWidth > 0
        val w = if (tiled) tileWidth else raster.width
        val h = if (tiled) tileHeight else rows
        if (channels.isEmpty() || channels.size > 1000 || h !in 1..100_000 || raster.width.toLong() * h > 64_000_000) throw IOException("struttura")
        val across = (raster.width + w - 1) / w
        // l'elenco dei blocchi sta in testa: se non c'è tutto le misure sono finte
        if (table + across.toLong() * ((raster.height + h - 1) / h) * 8 > f.size) throw IOException("struttura")
        val buffer = IntArray(raster.width * h)
        return raster.fill {
            var missing: IOException? = null
            for (block in 0 until (height + h - 1) / h) {
                buffer.fill(0)
                for (cx in 0 until across) try {
                    val place = f.s64(table + (block.toLong() * across + cx) * 8) + if (multipart) 4 else 0
                    val head = if (tiled) 16 else 4
                    val columns = minOf(w, width - cx * w)
                    val lineCount = minOf(h, height - block * h)
                    val x0 = window[0] + cx * w
                    val y0 = window[1] + block * h
                    val data = unpack(f.bytes(place + head + 4, f.u32(place + head)), columns, lineCount, x0, y0)
                    draw(data, columns, lineCount, x0, y0, buffer, cx * w, width)
                } catch (e: IOException) {
                    // un blocco rovinato resta vuoto
                    if (block == 0) throw e
                    missing = e
                }
                for (y in 0 until minOf(h, height - block * h)) {
                    System.arraycopy(buffer, y * width, row, 0, width)
                    put(block * h + y)
                }
            }
            missing?.let { throw it }
        }
    }

    private fun samples(from: Int, count: Int, step: Int) = if (step == 1) count else Math.floorDiv(from + count - 1, step) - Math.floorDiv(from - 1, step)

    private fun unpack(data: ByteArray, width: Int, height: Int, x0: Int, y0: Int): ByteArray {
        val size = (0 until height).sumOf { y -> channels.sumOf { c -> if (Math.floorMod(y0 + y, c.sy) == 0) samples(x0, width, c.sx).toLong() * c.size else 0L } }
        if (size > Input.MAX_PIECE) throw IOException("blocco troppo grande")
        val n = size.toInt()
        if (compression == 0 || data.size == n) return data.copyOf(n)
        return when (compression) {
            1 -> shuffle(runs(data, n))
            4 -> piz(data, n, width, height, x0, y0)
            else -> shuffle(inflate(data, n).copyOf(n))
        }
    }

    private fun runs(data: ByteArray, n: Int): ByteArray {
        val out = ByteArray(n)
        var at = 0
        var i = 0
        while (i < data.size - 1 && at < n) {
            val c = data[i++].toInt()
            if (c < 0) for (k in 0 until -c) { if (i < data.size && at < n) out[at++] = data[i++] }
            else {
                for (k in 0..c) if (at < n) out[at++] = data[i]
                i++
            }
        }
        return out
    }

    /** Disfa le differenze e rimette insieme i byte pari e dispari. */
    private fun shuffle(b: ByteArray): ByteArray {
        for (i in 1 until b.size) b[i] = (b[i] + b[i - 1] - 128).toByte()
        val half = (b.size + 1) / 2
        return ByteArray(b.size) { if (it % 2 == 0) b[it / 2] else b[half + it / 2] }
    }

    private fun piz(data: ByteArray, n: Int, width: Int, height: Int, x0: Int, y0: Int): ByteArray {
        val parts = channels.map { c -> intArrayOf(samples(x0, width, c.sx), samples(y0, height, c.sy), c.size / 2) }
        val values = Piz.unpack(data, n / 2, parts)
        // i canali stanno uno dopo l'altro: si rimettono a righe
        val starts = IntArray(parts.size)
        var from = 0
        for ((i, p) in parts.withIndex()) {
            starts[i] = from
            from += p[0] * p[1] * p[2]
        }
        val out = ByteArray(n)
        var at = 0
        for (y in 0 until height) for ((i, c) in channels.withIndex()) if (Math.floorMod(y0 + y, c.sy) == 0) repeat(parts[i][0] * parts[i][2]) {
            val v = values[starts[i]++].toInt()
            out[at++] = v.toByte()
            out[at++] = (v shr 8).toByte()
        }
        return out
    }

    // i colori del primo gruppo di canali che ne ha: «R», o «livello.R»
    private val prefix = listOf("", *channels.map { it.name.substringBeforeLast('.', "").let { p -> if (p.isEmpty()) "" else "$p." } }.toTypedArray())
        .firstOrNull { p -> channels.any { it.name == p + "R" } || channels.any { it.name == p + "Y" } } ?: ""

    private fun find(name: String) = channels.firstOrNull { it.name == prefix + name }

    private val red = find("R")
    private val green = find("G")
    private val blue = find("B")
    private val light = find("Y") ?: if (red == null && green == null && blue == null) channels.firstOrNull { it.name != "A" } else null
    private val alpha = find("A")
    private val warm = find("RY")
    private val cold = find("BY")

    private fun draw(data: ByteArray, width: Int, height: Int, x0: Int, y0: Int, into: IntArray, left: Int, stride: Int) {
        var at = 0
        for (y in 0 until height) {
            for (c in channels) if (Math.floorMod(y0 + y, c.sy) == 0) {
                c.at = at
                at += samples(x0, width, c.sx) * c.size
            }
            fun value(c: Channel?, x: Int): Float {
                if (c == null) return 0f
                val i = c.at + (if (c.sx == 1) x else x / c.sx) * c.size
                if (i + c.size > data.size) return 0f
                val low = (data[i].toInt() and 0xff) or (data[i + 1].toInt() and 0xff shl 8)
                if (c.type == 1) return Colors.half(low)
                val v = low or (data[i + 2].toInt() and 0xff shl 16) or (data[i + 3].toInt() shl 24)
                return if (c.type == 2) Float.fromBits(v) else (v.toLong() and 0xffffffffL).toFloat()
            }
            for (x in 0 until width) {
                var r = value(red, x)
                var g = value(green, x)
                var b = value(blue, x)
                if (light != null && red == null) {
                    val l = value(light, x)
                    r = if (warm != null) (value(warm, x) + 1) * l else l
                    b = if (cold != null) (value(cold, x) + 1) * l else l
                    g = if (warm != null && cold != null) (l - 0.2126f * r - 0.0722f * b) / 0.7152f else l
                }
                val a = if (alpha == null) 1f else value(alpha, x).coerceIn(0f, 1f)
                // i colori sono premoltiplicati
                if (a > 0 && a < 1) {
                    r /= a
                    g /= a
                    b /= a
                }
                into[y * stride + left + x] = argb((a * 255 + 0.5f).toInt(), Colors.tone(r), Colors.tone(g), Colors.tone(b))
            }
        }
    }
}
