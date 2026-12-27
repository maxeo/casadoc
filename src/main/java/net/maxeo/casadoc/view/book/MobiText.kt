package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream

/** Le tre compressioni del testo dei libri Kindle, un blocco alla volta. */
fun interface MobiText {
    fun unpack(b: ByteArray, size: Int): ByteArray

    companion object {
        const val PLAIN = 1
        const val PALMDOC = 2
        const val HUFFMAN = 17480

        /** PalmDOC: copie di pezzi già scritti, e spazio più lettera in un byte solo. */
        val palmDoc = MobiText { b, size ->
            val out = Growing(maxOf(4096, size * 2))
            var i = 0
            while (i < size) {
                val c = b.u8(i++)
                when {
                    c == 0 || c in 0x09..0x7F -> out.add(c)
                    c <= 8 -> repeat(c) { if (i < size) out.add(b.u8(i++)) }
                    c >= 0xC0 -> {
                        out.add(0x20)
                        out.add(c xor 0x80)
                    }
                    i < size -> {
                        val pair = c shl 8 or b.u8(i++)
                        val distance = pair shr 3 and 0x7FF
                        if (distance in 1..out.size) repeat((pair and 7) + 3) { out.add(out[out.size - distance].toInt()) }
                    }
                }
            }
            out.toByteArray()
        }

        /** Quanti byte in coda a un blocco non sono testo. */
        fun trailing(b: ByteArray, flags: Int): Int {
            var size = b.size
            repeat(Integer.bitCount(flags shr 1)) {
                var n = 0
                for (i in maxOf(0, size - 4) until size) {
                    if (b.u8(i) and 0x80 != 0) n = 0
                    n = n shl 7 or (b.u8(i) and 0x7F)
                }
                size = maxOf(0, size - n)
            }
            if (flags and 1 != 0 && size > 0) size = maxOf(0, size - (b.u8(size - 1) and 3) - 1)
            return b.size - size
        }
    }

    class Growing(capacity: Int) {
        private var bytes = ByteArray(capacity)
        var size = 0
            private set

        operator fun get(i: Int) = bytes[i]

        fun add(b: Int) {
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            bytes[size++] = b.toByte()
        }

        fun toByteArray() = bytes.copyOf(size)
    }
}

/** HUFF/CDIC: codici di lunghezza variabile per le voci di un dizionario, che a loro volta possono essere compresse. */
class HuffmanText(huff: ByteArray, dictionaries: List<ByteArray>) : MobiText {
    private val lengths = IntArray(256)
    private val final = BooleanArray(256)
    private val tops = LongArray(256)
    private val lowest = LongArray(33)
    private val highest = LongArray(33)

    private class Phrase(var bytes: ByteArray, var ready: Boolean) {
        var busy = false
    }

    private val phrases = ArrayList<Phrase>()
    private var expanded = 0

    init {
        if (!huff.startsWith("HUFF") || dictionaries.isEmpty()) throw broken()
        val first = huff.u32(8).toInt()
        val second = huff.u32(12).toInt()
        for (i in 0 until 256) {
            val v = huff.u32(first + i * 4)
            lengths[i] = (v and 0x1F).toInt()
            final[i] = v and 0x80 != 0L
            tops[i] = top(v shr 8, lengths[i])
        }
        for (n in 1..32) {
            lowest[n] = huff.u32(second + (n - 1) * 8) shl 32 - n
            highest[n] = top(huff.u32(second + (n - 1) * 8 + 4), n)
        }
        val total = dictionaries[0].u32(8)
        var stored = 0L
        for (d in dictionaries) {
            if (!d.startsWith("CDIC")) throw broken()
            val count = minOf(1L shl minOf(20, d.u32(12).toInt()), total - phrases.size).toInt()
            for (i in 0 until count) {
                val at = 16 + d.u16(16 + i * 2)
                val head = d.u16(at)
                val length = head and 0x7FFF
                stored += length
                if (at + 2 + length > d.size || stored > MAX_EXPANDED) throw broken()
                phrases += Phrase(d.copyOfRange(at + 2, at + 2 + length), head and 0x8000 != 0)
            }
        }
    }

    private fun top(v: Long, bits: Int) = (v + 1 shl 32 - bits) - 1

    override fun unpack(b: ByteArray, size: Int): ByteArray = ByteArrayOutputStream(size * 3).also { unpack(b, size, it, 0) }.toByteArray()

    private fun unpack(b: ByteArray, size: Int, out: ByteArrayOutputStream, depth: Int) {
        if (depth > MAX_DEPTH) throw broken()
        var bit = 0L
        val end = size * 8L
        while (bit < end) {
            val at = (bit shr 3).toInt()
            // 32 bit a partire da «bit»; oltre la fine ci sono zeri
            var window = 0L
            for (i in 0 until 5) window = window shl 8 or (if (at + i < size) b.u8(at + i) else 0).toLong()
            val code = window shr (8 - (bit and 7).toInt()) and 0xFFFFFFFFL
            val head = (code shr 24).toInt()
            var length = lengths[head]
            if (length == 0) throw broken()
            var top = tops[head]
            if (!final[head]) {
                while (length < 32 && code < lowest[length]) length++
                top = highest[length]
            }
            bit += length
            if (bit > end) return
            val index = top - code shr 32 - length
            val phrase = if (index in phrases.indices) phrases[index.toInt()] else throw broken()
            if (!phrase.ready) {
                if (phrase.busy) throw broken()
                phrase.busy = true
                val inner = ByteArrayOutputStream()
                unpack(phrase.bytes, phrase.bytes.size, inner, depth + 1)
                phrase.bytes = inner.toByteArray()
                expanded += phrase.bytes.size
                if (expanded > MAX_EXPANDED) throw broken()
                phrase.ready = true
            }
            out.write(phrase.bytes, 0, phrase.bytes.size)
            if (out.size() > MAX_BLOCK) throw broken()
        }
    }

    private fun broken() = UnreadableException(tr(R.string.common_file_damaged))

    private companion object {
        const val MAX_DEPTH = 30
        // un blocco di testo sono 4096 byte
        const val MAX_BLOCK = 1 shl 18
        const val MAX_EXPANDED = 32 shl 20
    }
}
