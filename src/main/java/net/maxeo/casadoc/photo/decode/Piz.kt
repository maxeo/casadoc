package net.maxeo.casadoc.photo.decode

import java.io.EOFException
import java.io.IOException

/** La compressione PIZ di OpenEXR: Huffman, wavelet di Haar e una tabella dei valori che ci sono davvero. */
internal object Piz {
    private const val SYMBOLS = 65537

    /** [count] valori a 16 bit; [parts]: per ogni canale larghezza, altezza e quanti valori fa un punto. */
    fun unpack(data: ByteArray, count: Int, parts: List<IntArray>): ShortArray {
        val f = Input(data).also { it.little = true }
        val low = f.u16(0)
        val high = f.u16(2)
        if (high >= 8192) throw IOException("tabella PIZ")
        val table = ShortArray(65536)
        var n = 0
        for (i in 0..65535) {
            val present = i == 0 || i shr 3 in low..high && f.u8(4L + (i shr 3) - low) shr (i and 7) and 1 == 1
            if (present) table[n++] = i.toShort()
        }
        val at = 4L + if (low <= high) high - low + 1 else 0
        val values = huffman(f, at + 4, count)
        var from = 0
        for ((width, height, size) in parts) for (k in 0 until size) {
            waves(values, from + k, width, size, height, width * size, n - 1)
            if (k == size - 1) from += width * height * size
        }
        for (i in values.indices) values[i] = table[values[i].toInt() and 0xffff]
        return values
    }

    private fun huffman(f: Input, start: Long, count: Int): ShortArray {
        val first = f.s32(start)
        val last = f.s32(start + 4)
        val out = ShortArray(count)
        if (count == 0) return out
        if (first !in 0 until SYMBOLS || last !in first until SYMBOLS) throw IOException("codici PIZ")
        var at = start + 20
        var bits = 0L
        var have = 0
        fun take(n: Int): Int {
            while (have < n) {
                bits = (bits shl 8) or f.u8(at++).toLong()
                have += 8
            }
            have -= n
            return (bits ushr have).toInt() and (1 shl n) - 1
        }
        val lengths = ByteArray(SYMBOLS)
        var i = first
        while (i <= last) {
            val l = take(6)
            when {
                l == 63 -> i += take(8) + 6
                l >= 59 -> i += l - 57
                else -> lengths[i++] = l.toByte()
            }
        }
        // codici canonici: per ogni lunghezza il primo codice e i simboli in ordine
        val counts = IntArray(60)
        for (s in first..last) counts[lengths[s].toInt()]++
        counts[0] = 0
        val codes = LongArray(60)
        var c = 0L
        for (l in 58 downTo 1) {
            codes[l] = c
            c = (c + counts[l]) shr 1
        }
        val starts = IntArray(61)
        for (l in 1..59) starts[l + 1] = starts[l] + counts[l]
        val symbols = IntArray(starts[60])
        val fill = starts.copyOf()
        for (s in first..last) lengths[s].toInt().let { if (it > 0) symbols[fill[it]++] = s }
        // i codici corti, che sono quasi tutti, da una tabella
        val quick = IntArray(1 shl QUICK)
        for (l in 1..QUICK) for (k in 0 until counts[l]) {
            val code = (codes[l] + k).toInt() shl (QUICK - l)
            for (j in 0 until (1 shl (QUICK - l))) if (code + j < quick.size) quick[code + j] = symbols[starts[l] + k] shl 6 or l
        }
        have = 0
        bits = 0
        var n = 0
        var over = 0
        fun more() {
            bits = (bits shl 8) or if (at < f.size) f.u8(at++).toLong() else 0L.also { if (++over > 16) throw EOFException() }
            have += 8
        }
        while (n < count) {
            while (have < QUICK) more()
            val q = quick[(bits ushr (have - QUICK)).toInt() and (1 shl QUICK) - 1]
            var symbol = q ushr 6
            if (q != 0) have -= q and 63 else {
                var l = 0
                var code = 0L
                symbol = -1
                while (symbol < 0) {
                    if (++l > 58) throw IOException("codice PIZ")
                    if (have == 0) more()
                    have--
                    code = (code shl 1) or (bits ushr have and 1)
                    if (counts[l] > 0 && code >= codes[l] && code - codes[l] < counts[l]) symbol = symbols[starts[l] + (code - codes[l]).toInt()]
                }
            }
            if (symbol != last) out[n++] = symbol.toShort() else {
                // il simbolo più alto vuol dire «ripeti quello prima»
                while (have < 8) more()
                have -= 8
                val times = (bits ushr have).toInt() and 0xff
                if (n == 0) throw IOException("ripetizione PIZ")
                for (k in 0 until times) if (n < count) out[n] = out[n++ - 1]
            }
        }
        return out
    }

    private fun waves(v: ShortArray, at: Int, nx: Int, ox: Int, ny: Int, oy: Int, max: Int) {
        val small = max < 1 shl 14
        // due valori, media e differenza, in due vicini
        fun undo(i: Int, j: Int) {
            if (small) {
                val h = v[j].toInt()
                val a = v[i] + (h and 1) + (h shr 1)
                v[i] = a.toShort()
                v[j] = (a - h).toShort()
            } else {
                val m = v[i].toInt() and 0xffff
                val d = v[j].toInt() and 0xffff
                val b = m - (d shr 1) and 0xffff
                v[j] = b.toShort()
                v[i] = (d + b - 0x8000).toShort()
            }
        }
        var p2 = Integer.highestOneBit(maxOf(1, minOf(nx, ny)))
        var p = p2 shr 1
        while (p >= 1) {
            var y = 0
            while (y <= ny - p2) {
                var x = 0
                while (x <= nx - p2) {
                    val i = at + y * oy + x * ox
                    undo(i, i + oy * p)
                    undo(i + ox * p, i + ox * p + oy * p)
                    undo(i, i + ox * p)
                    undo(i + oy * p, i + oy * p + ox * p)
                    x += p2
                }
                if (nx and p != 0) (at + y * oy + x * ox).let { undo(it, it + oy * p) }
                y += p2
            }
            if (ny and p != 0) {
                var x = 0
                while (x <= nx - p2) {
                    (at + y * oy + x * ox).let { undo(it, it + ox * p) }
                    x += p2
                }
            }
            p2 = p
            p = p shr 1
        }
    }

    private const val QUICK = 12
}
