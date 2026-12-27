package net.maxeo.casadoc.photoedit.zip

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs

/** I dati compressi con Zstandard (RFC 8878), un pezzo intero in memoria per volta. Senza dizionari. */
internal object Zstd {
    /** Scompatta [data], che deve dare proprio [size] byte. */
    fun unpack(data: ByteArray, size: Int): ByteArray = try {
        Reader(data, ByteArray(size)).read()
    } catch (e: IndexOutOfBoundsException) {
        throw IOException("zstd rovinato")
    }

    /** [data] com'è, in una cornice che ogni programma sa leggere: a comprimere ci pensa lo ZIP che la contiene. */
    fun wrap(data: ByteArray): ByteArray = ByteArrayOutputStream(data.size + 32).apply {
        fun low(v: Int, bytes: Int) = repeat(bytes) { write(v ushr it * 8) }
        low(MAGIC, 4)
        write(0xa0)
        low(data.size, 4)
        for (at in data.indices step BLOCK) {
            val n = minOf(BLOCK, data.size - at)
            low((if (at + n == data.size) 1 else 0) or (n shl 3), 3)
            write(data, at, n)
        }
    }.toByteArray()

    private const val MAGIC = 0xfd2fb528.toInt()
    private const val BLOCK = 128 * 1024

    private class Fse(val bits: Int, val symbols: IntArray, val length: IntArray, val base: IntArray)

    private class Huffman(val bits: Int, val symbols: ByteArray, val length: ByteArray)

    /** I bit letti dalla fine, come li scrive zstd; oltre l'inizio ci sono zeri. */
    private class Back(val b: ByteArray, val from: Int, to: Int) {
        var left: Int

        init {
            val last = b[to - 1].toInt() and 255
            if (to <= from || last == 0) throw IOException("zstd rovinato")
            left = (to - from - 1) * 8 + 31 - Integer.numberOfLeadingZeros(last)
        }

        fun peek(n: Int): Int {
            if (n == 0) return 0
            val start = left - n
            var v = 0L
            val first = Math.floorDiv(start, 8)
            for (i in 4 downTo 0) v = v shl 8 or (if (first + i < 0 || (first + i) * 8 >= left) 0 else b[from + first + i].toInt() and 255).toLong()
            return (v ushr start - first * 8 and (1L shl n) - 1).toInt()
        }

        fun take(n: Int) = peek(n).also { left -= n }
    }

    private class Reader(private val b: ByteArray, private val out: ByteArray) {
        private var p = 0
        private var o = 0
        private var huffman: Huffman? = null
        private val tables = arrayOfNulls<Fse>(3)
        private val recent = intArrayOf(1, 4, 8)

        private fun u8() = b[p++].toInt() and 255
        private fun low(n: Int): Long = (0 until n).fold(0L) { v, i -> v or (u8().toLong() shl i * 8) }
        private fun bad(): Nothing = throw IOException("zstd rovinato")

        fun read(): ByteArray {
            while (p < b.size) {
                val magic = low(4).toInt()
                if (magic and 0xfffffff0.toInt() == 0x184d2a50) {
                    val n = low(4)
                    if (n > b.size - p) bad()
                    p += n.toInt()
                } else if (magic == MAGIC) frame() else bad()
            }
            if (o != out.size) bad()
            return out
        }

        private fun frame() {
            val d = u8()
            val single = d and 32 != 0
            if (!single) p++
            if (low(intArrayOf(0, 1, 2, 4)[d and 3]) != 0L) bad()
            p += when (d ushr 6) { 0 -> if (single) 1 else 0; 1 -> 2; 2 -> 4; else -> 8 }
            huffman = null
            tables.fill(null)
            intArrayOf(1, 4, 8).copyInto(recent)
            val start = o
            do {
                val head = low(3).toInt()
                val size = head ushr 3
                when (head ushr 1 and 3) {
                    0 -> {
                        System.arraycopy(b, p, out, o, size)
                        p += size
                        o += size
                    }
                    1 -> {
                        if (size > out.size - o) bad()
                        out.fill(b[p++], o, o + size)
                        o += size
                    }
                    2 -> {
                        if (size > BLOCK || size > b.size - p) bad()
                        val end = p + size
                        block(end, start)
                        p = end
                    }
                    else -> bad()
                }
            } while (head and 1 == 0)
            if (d and 4 != 0) p += 4
        }

        // ---------------------------------------------------------------- un blocco

        private fun block(end: Int, start: Int) {
            val literals = literals(end)
            var from = 0
            val first = u8()
            val count = if (first < 128) first else if (first < 255) (first - 128 shl 8) + u8() else u8() + (u8() shl 8) + 0x7f00
            if (count > 0) {
                val modes = u8()
                val lengths = table(0, modes ushr 6, end)
                val offsets = table(1, modes ushr 4 and 3, end)
                val matches = table(2, modes ushr 2 and 3, end)
                val bits = Back(b, p, end)
                var l = bits.take(lengths.bits)
                var f = bits.take(offsets.bits)
                var m = bits.take(matches.bits)
                for (i in 1..count) {
                    val far = offsets.symbols[f]
                    if (far > 30) bad()
                    val offset = (1 shl far) + bits.take(far)
                    val match = matches.symbols[m].let { MATCH[it] + bits.take(MATCH_BITS[it]) }
                    val literal = lengths.symbols[l].let { LITERAL[it] + bits.take(LITERAL_BITS[it]) }
                    if (i < count) {
                        l = lengths.base[l] + bits.take(lengths.length[l])
                        m = matches.base[m] + bits.take(matches.length[m])
                        f = offsets.base[f] + bits.take(offsets.length[f])
                    }
                    if (bits.left < 0 || literal > literals.size - from || literal.toLong() + match > out.size - o) bad()
                    System.arraycopy(literals, from, out, o, literal)
                    from += literal
                    o += literal
                    copy(back(offset, literal), match, start)
                }
                if (bits.left != 0) bad()
            }
            System.arraycopy(literals, from, out, o, literals.size - from)
            o += literals.size - from
        }

        private fun copy(back: Int, count: Int, start: Int) {
            val at = o - back
            if (back <= 0 || at < start) bad()
            // il pezzo può coprire quello che sta scrivendo
            if (back >= count) System.arraycopy(out, at, out, o, count) else for (i in 0 until count) out[o + i] = out[at + i]
            o += count
        }

        /** Quanto indietro: un numero nuovo, o uno degli ultimi tre. */
        private fun back(v: Int, literal: Int): Int {
            if (v > 3) return (v - 3).also {
                recent[2] = recent[1]
                recent[1] = recent[0]
                recent[0] = it
            }
            val i = v - 1 + if (literal == 0) 1 else 0
            val d = if (i == 3) recent[0] - 1 else recent[i]
            if (i > 1) recent[2] = recent[1]
            if (i > 0) recent[1] = recent[0]
            recent[0] = d
            return d
        }

        private fun table(kind: Int, mode: Int, end: Int): Fse {
            val t = when (mode) {
                0 -> PLAIN[kind]
                1 -> Fse(0, intArrayOf(u8()), intArrayOf(0), intArrayOf(0))
                2 -> numbers(MOST_BITS[kind], end)
                else -> tables[kind] ?: bad()
            }
            if (t.symbols.any { it >= SYMBOLS[kind] }) bad()
            tables[kind] = t
            return t
        }

        /** Una tabella FSE scritta qui: quanto spesso c'è ogni simbolo. */
        private fun numbers(most: Int, end: Int): Fse {
            var bit = p * 8
            fun take(n: Int): Int {
                var v = 0
                for (i in 0 until n) v = v or ((b[bit + i ushr 3].toInt() ushr (bit + i and 7) and 1) shl i)
                bit += n
                return v
            }
            val bits = take(4) + 5
            if (bits > most) bad()
            var left = 1 shl bits
            val all = ArrayList<Int>()
            while (left > 0 && all.size < 256) {
                val n = 32 - Integer.numberOfLeadingZeros(left + 1)
                var v = take(n)
                val low = (1 shl n - 1) - 1
                val limit = (1 shl n) - 2 - left
                if (v and low < limit) {
                    bit--
                    v = v and low
                } else if (v > low) v -= limit
                val chance = v - 1
                left -= abs(chance)
                all += chance
                if (chance == 0) do {
                    val zeros = take(2)
                    repeat(zeros) { all += 0 }
                } while (zeros == 3)
            }
            p = (bit + 7) / 8
            if (left != 0 || all.size > 256 || p > end) bad()
            return spread(bits, all.toIntArray())
        }

        // ---------------------------------------------------------------- i byte che non si ripetono

        private fun literals(end: Int): ByteArray {
            val head = b[p].toInt() and 255
            val kind = head and 3
            val form = head ushr 2 and 3
            if (kind < 2) {
                val size = when (form) { 1 -> low(2).toInt() ushr 4; 3 -> low(3).toInt() ushr 4; else -> u8() ushr 3 }
                if (size > BLOCK) bad()
                return if (kind == 1) ByteArray(size).also { it.fill(b[p++]) } else b.copyOfRange(p, p + size).also { if (p + size > end) bad(); p += size }
            }
            val bits = intArrayOf(10, 10, 14, 18)[form]
            val v = low(intArrayOf(3, 3, 4, 5)[form]) ushr 4
            val size = (v and (1L shl bits) - 1).toInt()
            val packed = (v ushr bits and (1L shl bits) - 1).toInt()
            val stop = p + packed
            if (size > BLOCK || stop > end) bad()
            val h = if (kind == 2) weights(stop).also { huffman = it } else huffman ?: bad()
            val to = ByteArray(size)
            if (form == 0) stream(h, p, stop, to, 0, size) else {
                val sizes = List(3) { low(2).toInt() }
                val each = (size + 3) / 4
                var at = p
                for (i in 0..3) {
                    val until = if (i < 3) at + sizes[i] else stop
                    if (until > stop) bad()
                    stream(h, at, until, to, minOf(size, i * each), if (i < 3) minOf(size, (i + 1) * each) else size)
                    at = until
                }
            }
            p = stop
            return to
        }

        private fun stream(h: Huffman, from: Int, end: Int, to: ByteArray, at: Int, until: Int) {
            val bits = Back(b, from, end)
            for (i in at until until) {
                val v = bits.peek(h.bits)
                to[i] = h.symbols[v]
                bits.left -= h.length[v]
            }
            if (bits.left != 0) bad()
        }

        private fun weights(end: Int): Huffman {
            val head = u8()
            val all = IntArray(256)
            var n = 0
            if (head >= 128) {
                n = head - 127
                for (i in 0 until n) all[i] = (b[p + i / 2].toInt() and 255).let { if (i % 2 == 0) it ushr 4 else it and 15 }
                p += (n + 1) / 2
            } else {
                val stop = p + head
                if (stop > end) bad()
                val t = numbers(6, stop)
                val bits = Back(b, p, stop)
                val states = intArrayOf(bits.take(t.bits), bits.take(t.bits))
                var turn = 0
                while (true) {
                    if (n >= 254) bad()
                    all[n++] = t.symbols[states[turn]]
                    states[turn] = t.base[states[turn]] + bits.take(t.length[states[turn]])
                    turn = 1 - turn
                    if (bits.left < 0) {
                        all[n++] = t.symbols[states[turn]]
                        break
                    }
                }
                p = stop
            }
            var sum = 0
            for (i in 0 until n) if (all[i] > 11) bad() else if (all[i] > 0) sum += 1 shl all[i] - 1
            if (sum == 0) bad()
            // l'ultimo peso non è scritto: è quello che manca a una potenza di due
            val most = 32 - Integer.numberOfLeadingZeros(sum)
            val left = (1 shl most) - sum
            if (most > 11 || Integer.bitCount(left) != 1) bad()
            all[n++] = 32 - Integer.numberOfLeadingZeros(left)
            val symbols = ByteArray(1 shl most)
            val length = ByteArray(1 shl most)
            var at = 0
            for (w in 1..most) for (s in 0 until n) if (all[s] == w) {
                val count = 1 shl w - 1
                symbols.fill(s.toByte(), at, at + count)
                length.fill((most + 1 - w).toByte(), at, at + count)
                at += count
            }
            if (at != symbols.size) bad()
            return Huffman(most, symbols, length)
        }
    }

    private fun spread(bits: Int, chances: IntArray): Fse {
        val size = 1 shl bits
        val symbols = IntArray(size)
        val next = IntArray(chances.size)
        var high = size
        for ((s, c) in chances.withIndex()) if (c == -1) {
            symbols[--high] = s
            next[s] = 1
        }
        val step = (size shr 1) + (size shr 3) + 3
        var at = 0
        for ((s, c) in chances.withIndex()) if (c > 0) {
            next[s] = c
            repeat(c) {
                symbols[at] = s
                do at = at + step and size - 1 while (at >= high)
            }
        }
        if (at != 0) throw IOException("zstd rovinato")
        val length = IntArray(size)
        val base = IntArray(size)
        for (i in 0 until size) {
            val n = next[symbols[i]]++
            length[i] = bits - (31 - Integer.numberOfLeadingZeros(n))
            base[i] = (n shl length[i]) - size
        }
        return Fse(bits, symbols, length, base)
    }

    private val LITERAL = IntArray(36) { if (it < 16) it else intArrayOf(16, 18, 20, 22, 24, 28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536)[it - 16] }
    private val LITERAL_BITS = IntArray(36) { if (it < 16) 0 else intArrayOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)[it - 16] }
    private val MATCH = IntArray(53) { if (it < 32) it + 3 else intArrayOf(35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027, 2051, 4099, 8195, 16387, 32771, 65539)[it - 32] }
    private val MATCH_BITS = IntArray(53) { if (it < 32) 0 else intArrayOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)[it - 32] }

    /** Prima quanti byte nuovi, poi quanto indietro, poi quanti da ripetere. */
    private val SYMBOLS = intArrayOf(36, 32, 53)
    private val MOST_BITS = intArrayOf(9, 8, 9)
    private val PLAIN = listOf(
        spread(6, intArrayOf(4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1)),
        spread(5, intArrayOf(1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1)),
        spread(6, intArrayOf(1, 4, 3, 2, 2, 2, 2, 2, 2) + IntArray(37) { 1 } + IntArray(7) { -1 }),
    )
}
