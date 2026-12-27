package net.maxeo.casadoc.photoedit.zip

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlin.math.abs

/** Un PNG letto una riga per volta, coi colori non moltiplicati e il rosso nel byte più basso. Quelli interlacciati no: qui non capitano. */
internal class PngReader(input: InputStream) : Closeable {
    private val d = DataInputStream(input.buffered(1 shl 16))
    val width: Int
    val height: Int
    private val depth: Int
    private val kind: Int
    private var palette = IntArray(256) { 255 shl 24 }
    private var hidden: IntArray? = null
    private var left = 0

    /** I colori sono Display P3. */
    var wide = false
        private set

    init {
        if (d.readLong() != SIGNATURE) throw IOException("non è un PNG")
        if (d.readInt() != 13 || d.readInt() != IHDR) throw IOException("PNG senza misure")
        width = d.readInt()
        height = d.readInt()
        depth = d.readUnsignedByte()
        kind = d.readUnsignedByte()
        d.readShort()
        if (d.readUnsignedByte() != 0) throw IOException("PNG interlacciato")
        d.readInt()
        if (width !in 1..300_000 || height !in 1..300_000 || depth !in setOf(1, 2, 4, 8, 16) || kind !in setOf(0, 2, 3, 4, 6) || depth < 8 && kind !in setOf(0, 3)) throw IOException("PNG strano")
        while (true) {
            val size = d.readInt()
            val name = d.readInt()
            if (name == IDAT) {
                left = size
                break
            }
            if (size !in 0..(16 shl 20) || name == IEND) throw IOException("PNG senza immagine")
            val b = ByteArray(size).also(d::readFully)
            d.readInt()
            when (name) {
                PLTE -> for (i in 0 until minOf(256, size / 3)) palette[i] = palette[i] and 0xff000000.toInt() or (b[i * 3].toInt() and 255) or (b[i * 3 + 1].toInt() and 255 shl 8) or (b[i * 3 + 2].toInt() and 255 shl 16)
                TRNS -> if (kind == 3) for (i in 0 until minOf(256, size)) palette[i] = palette[i] and 0xffffff or (b[i].toInt() and 255 shl 24) else hidden = IntArray(size / 2) { (b[it * 2].toInt() and 255 shl 8) or (b[it * 2 + 1].toInt() and 255) }
                ICCP -> wide = profile(b)
            }
        }
    }

    private fun profile(b: ByteArray): Boolean {
        val at = b.indexOf(0) + 2
        if (at < 2 || at >= b.size) return false
        val out = ByteArrayOutputStream()
        val part = ByteArray(4096)
        InflaterInputStream(b.inputStream(at, b.size - at)).use { s -> while (out.size() < 8192) s.read(part).let { if (it < 0) return@use else out.write(part, 0, it) } }
        return out.toByteArray().filter { it != 0.toByte() }.toByteArray().toString(Charsets.ISO_8859_1).contains("Display P3")
    }

    /** I pezzi IDAT uno dopo l'altro. */
    private val data = object : InputStream() {
        private fun ready(): Boolean {
            while (left == 0) {
                d.readInt()
                left = d.readInt()
                if (d.readInt() != IDAT || left < 0) return false.also { left = -1 }
            }
            return left > 0
        }

        override fun read(): Int = if (!ready()) -1 else d.read().also { left-- }
        override fun read(b: ByteArray, from: Int, size: Int): Int = if (!ready()) -1 else d.read(b, from, minOf(size, left)).also { if (it > 0) left -= it else throw EOFException() }
    }

    private val inflater = Inflater()
    private val rows = InflaterInputStream(data, inflater, 1 shl 16)
    private val channels = when (kind) { 0, 3 -> 1; 4 -> 2; 2 -> 3; else -> 4 }
    private val step = maxOf(1, channels * depth / 8)
    private var before = ByteArray((width.toLong() * channels * depth + 7).div(8).toInt())
    private var now = ByteArray(before.size)

    /** La riga che segue, in [out]. */
    fun row(out: IntArray) {
        val filter = rows.read()
        if (filter < 0) throw EOFException()
        var n = 0
        while (n < now.size) n += rows.read(now, n, now.size - n).also { if (it < 0) throw EOFException() }
        when (filter) {
            0 -> Unit
            1 -> for (i in step until now.size) now[i] = (now[i] + now[i - step]).toByte()
            2 -> for (i in now.indices) now[i] = (now[i] + before[i]).toByte()
            3 -> for (i in now.indices) now[i] = (now[i] + ((if (i >= step) now[i - step].toInt() and 255 else 0) + (before[i].toInt() and 255)) / 2).toByte()
            4 -> for (i in now.indices) {
                val a = if (i >= step) now[i - step].toInt() and 255 else 0
                val b = before[i].toInt() and 255
                val c = if (i >= step) before[i - step].toInt() and 255 else 0
                val p = a + b - c
                val pa = abs(p - a)
                val pb = abs(p - b)
                val pc = abs(p - c)
                now[i] = (now[i] + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c).toByte()
            }
            else -> throw IOException("PNG rovinato")
        }
        pixels(out)
        before = now.also { now = before }
    }

    private fun raw(i: Int) = when (depth) {
        8 -> now[i].toInt() and 255
        16 -> (now[i * 2].toInt() and 255 shl 8) or (now[i * 2 + 1].toInt() and 255)
        else -> now[i * depth / 8].toInt() and 255 ushr 8 - depth - i * depth % 8 and (1 shl depth) - 1
    }

    private fun pixels(out: IntArray) {
        if (kind == 6 && depth == 8) {
            for (x in 0 until width) out[x] = (now[x * 4].toInt() and 255) or (now[x * 4 + 1].toInt() and 255 shl 8) or (now[x * 4 + 2].toInt() and 255 shl 16) or (now[x * 4 + 3].toInt() shl 24)
            return
        }
        val top = (1 shl depth) - 1
        fun part(v: Int) = if (depth == 8) v else if (depth == 16) (v * 255 + 32767) / 65535 else v * 255 / top
        val h = hidden
        for (x in 0 until width) {
            val i = x * channels
            out[x] = when (kind) {
                3 -> palette[raw(i)]
                0, 4 -> part(raw(i)) * 0x10101 or ((if (kind == 4) part(raw(i + 1)) else if (h != null && h.isNotEmpty() && raw(i) == h[0]) 0 else 255) shl 24)
                else -> part(raw(i)) or (part(raw(i + 1)) shl 8) or (part(raw(i + 2)) shl 16) or
                    ((if (kind == 6) part(raw(i + 3)) else if (h != null && h.size >= 3 && raw(i) == h[0] && raw(i + 1) == h[1] && raw(i + 2) == h[2]) 0 else 255) shl 24)
            }
        }
    }

    override fun close() {
        inflater.end()
        d.close()
    }

    private companion object {
        const val SIGNATURE = -8552249625308161526L
        const val IHDR = 0x49484452
        const val IDAT = 0x49444154
        const val IEND = 0x49454e44
        const val PLTE = 0x504c5445
        const val TRNS = 0x74524e53
        const val ICCP = 0x69434350
    }
}
