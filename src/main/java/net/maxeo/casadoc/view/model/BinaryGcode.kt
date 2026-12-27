package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Il G-code binario di Prusa (.bgcode): blocchi compressi, uno dietro l'altro, con note, anteprime e comandi. */
internal class BinaryGcode(file: Content) : Closeable {
    private val input = file.input()
    private class Block(val type: Int, val compression: Int, val unpacked: Int, val size: Int, val kind: Int, val width: Int, val at: Long)

    private val blocks = ArrayList<Block>()
    var thumbnail: PageResource? = null
        private set

    init {
        val h = header(0, 10)
        val checksum = if (h.getShort(8).toInt() == 1) 4 else 0
        var at = 10L
        while (at + 8 <= input.length() && blocks.size < 200_000) {
            val b = header(at, 8)
            val type = b.getShort(0).toInt()
            val compression = b.getShort(2).toInt()
            val unpacked = b.getInt(4)
            at += 8
            val size = if (compression == 0) unpacked else if (at + 4 <= input.length()) header(at, 4).getInt(0).also { at += 4 } else break
            val extra = if (type == THUMBNAIL) 6 else 2
            // un file interrotto: si tengono i blocchi interi
            if (unpacked < 0 || size < 0 || at + extra + size > input.length()) break
            if (unpacked > MAX_BLOCK || size > MAX_BLOCK) damaged()
            val p = header(at, extra)
            blocks += Block(type, compression, unpacked, size, p.getShort(0).toInt(), if (extra == 6) p.getShort(2).toInt() and 0xffff else 0, at + extra)
            at += extra + size + checksum
        }
    }

    /** Dà le note una per una a [note], e i comandi, come testo, a [code]. */
    fun read(note: (String, String) -> Unit, code: (InputStream) -> Unit) {
        for (b in blocks) if (b.type in NOTES) unpack(b).toString(Charsets.UTF_8).lineSequence().forEach { if ('=' in it) note(it.substringBefore('='), it.substringAfter('=')) }
        // le QOI (2) non le mostra nessun browser
        thumbnail = blocks.filter { it.type == THUMBNAIL && it.kind != 2 }.maxByOrNull { it.width }?.let(::unpack)?.let { b -> imageType(b)?.let { PageResource(it, b) } }
        val texts = blocks.asSequence().filter { it.type == CODE }.map { b -> unpack(b).let { if (b.kind == 0) it else MeatPack.unpack(it) }.inputStream() }.iterator()
        code(java.io.SequenceInputStream(object : java.util.Enumeration<InputStream> {
            override fun hasMoreElements() = texts.hasNext()

            override fun nextElement() = texts.next()
        }))
    }

    private fun unpack(b: Block): ByteArray {
        val bytes = ByteArray(b.size)
        input.seek(b.at)
        input.readFully(bytes)
        return when (b.compression) {
            0 -> bytes
            1 -> inflate(bytes, b.unpacked)
            2 -> Heatshrink.unpack(bytes, b.unpacked, 11, 4)
            3 -> Heatshrink.unpack(bytes, b.unpacked, 12, 4)
            else -> damaged()
        }
    }

    private fun inflate(bytes: ByteArray, size: Int): ByteArray {
        val z = Inflater()
        try {
            z.setInput(bytes)
            val out = ByteArray(size)
            var at = 0
            while (at < size) {
                val n = z.inflate(out, at, size - at)
                if (n == 0) damaged()
                at += n
            }
            return out
        } catch (_: DataFormatException) {
            damaged()
        } finally {
            z.end()
        }
    }

    private fun header(at: Long, size: Int): ByteBuffer {
        val b = ByteArray(size)
        input.seek(at)
        input.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    }

    override fun close() = input.close()

    private companion object {
        const val CODE = 1
        const val THUMBNAIL = 5
        val NOTES = setOf(0, 2, 3, 4)
        const val MAX_BLOCK = 32 shl 20

        fun damaged(): Nothing = throw UnreadableException(tr(R.string.common_file_damaged))
    }
}

/** La compressione Heatshrink: un bit dice se segue un byte così com'è, o un pezzo già visto da ripetere. */
internal object Heatshrink {
    fun unpack(b: ByteArray, size: Int, window: Int, lookahead: Int): ByteArray {
        // sedici byte ogni sedici bit, al massimo: [size] può essere sbagliato
        val out = ByteArray(minOf(size.toLong(), b.size * 8L + 16).toInt())
        var bit = 0L
        val end = b.size * 8L
        fun bits(n: Int): Int {
            var v = 0
            repeat(n) {
                v = v shl 1 or (b[(bit shr 3).toInt()].toInt() shr (7 - (bit and 7).toInt()) and 1)
                bit++
            }
            return v
        }
        var at = 0
        while (at < out.size) {
            if (bit + 9 > end) return out.copyOf(at)
            if (bits(1) == 1) out[at++] = bits(8).toByte()
            else {
                if (bit + window + lookahead > end) return out.copyOf(at)
                val back = bits(window) + 1
                repeat(bits(lookahead) + 1) {
                    if (at < out.size) {
                        out[at] = if (at >= back) out[at - back] else 0
                        at++
                    }
                }
            }
        }
        return out
    }
}

/** MeatPack: i caratteri più usati nel G-code stanno in mezzo byte. */
internal object MeatPack {
    private const val COMMON = "0123456789. \nGX"

    fun unpack(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size * 2)
        var packing = false
        var spaces = true
        var signals = 0
        var command = false
        var whole = 0 // quanti caratteri interi devono ancora arrivare
        var waiting = 0 // il secondo carattere, se il primo arriva intero
        fun char(n: Int) = if (n == 11 && !spaces) 'E'.code else COMMON[n].code
        fun take(c: Int) {
            when {
                !packing -> out.write(c)
                whole > 0 -> {
                    out.write(c)
                    if (waiting != 0) out.write(waiting)
                    waiting = 0
                    whole--
                }
                else -> {
                    val first = c and 15
                    val second = c shr 4
                    if (first == 15) {
                        whole = if (second == 15) 2 else 1
                        if (second != 15) waiting = char(second)
                    } else {
                        out.write(char(first))
                        // dopo un a capo la seconda metà è solo riempimento
                        if (first != 12) if (second == 15) whole = 1 else out.write(char(second))
                    }
                }
            }
        }
        for (raw in b) {
            val c = raw.toInt() and 255
            when {
                c == 255 -> if (signals > 0) {
                    command = true
                    signals = 0
                } else signals = 1
                command -> {
                    when (c) {
                        251 -> packing = true
                        250, 249 -> packing = false
                        247 -> spaces = false
                        246 -> spaces = true
                    }
                    command = false
                }
                else -> {
                    if (signals > 0) take(255)
                    signals = 0
                    take(c)
                }
            }
        }
        return out.toByteArray()
    }
}
