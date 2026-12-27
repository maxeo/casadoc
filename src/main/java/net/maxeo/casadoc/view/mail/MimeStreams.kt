package net.maxeo.casadoc.view.mail

import java.io.InputStream
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.input

/** Un pezzo di file, da [start] a [end]. */
fun slice(file: Source, start: Long, end: Long): InputStream {
    val input = file.input().also { it.seek(start) }
    return object : InputStream() {
        private var left = end - start

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            return input.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it < 0) left = 0 else left -= it }
        }

        override fun close() = input.close()
    }.buffered(16 shl 10)
}

/** Un flusso che ne decodifica un altro un po' alla volta: [fill] mette dei byte con [put], o niente quando è finito. */
abstract class Decoder(protected val source: InputStream) : InputStream() {
    private val buffer = ByteArray(4096 + 128)
    private var at = 0
    private var end = 0

    protected val room get() = end < 4096

    protected fun put(b: Int) {
        buffer[end++] = b.toByte()
    }

    protected abstract fun fill()

    private fun ready(): Boolean {
        if (at < end) return true
        at = 0
        end = 0
        fill()
        return end > 0
    }

    override fun read(): Int = if (ready()) buffer[at++].toInt() and 0xff else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!ready()) return -1
        val n = minOf(len, end - at)
        buffer.copyInto(b, off, at, at + n)
        at += n
        return n
    }

    override fun close() = source.close()
}

/** Base64 come lo scrivono le email: righe spezzate, segni estranei e fine mancante non lo fermano. */
class Base64Decoder(source: InputStream) : Decoder(source) {
    private var bits = 0
    private var count = 0

    override fun fill() {
        while (room) {
            val c = source.read()
            if (c < 0) return
            // il segno di fine può stare anche a metà, dove se ne sono attaccati due
            if (c == '='.code) {
                count = 0
                continue
            }
            val v = if (c < 128) VALUES[c] else -1
            if (v < 0) continue
            bits = bits shl 6 or v
            count++
            if (count > 1) put(bits shr (8 - count * 2))
            if (count == 4) count = 0
        }
    }

    private companion object {
        val VALUES = IntArray(128) { -1 }.also { v -> ("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/").forEachIndexed { i, c -> v[c.code] = i } }
    }
}

/** Quoted-printable: un `=` che non è seguito da due cifre resta com'è. */
class QuotedPrintableDecoder(source: InputStream) : Decoder(source) {
    private val pending = ArrayDeque<Int>()

    private fun next() = pending.removeFirstOrNull() ?: source.read()

    override fun fill() {
        while (room) {
            val c = next()
            if (c < 0) return
            if (c != '='.code) {
                put(c)
                continue
            }
            val a = next()
            // un a capo finto: la riga continua
            if (a == '\n'.code || a < 0) continue
            val b = next()
            val high = Character.digit(a, 16)
            val low = Character.digit(b, 16)
            when {
                high >= 0 && low >= 0 -> put(high shl 4 or low)
                a == '\r'.code -> if (b >= 0 && b != '\n'.code) pending.addFirst(b)
                else -> {
                    put(c)
                    if (b >= 0) pending.addFirst(b)
                    pending.addFirst(a)
                }
            }
        }
    }
}
