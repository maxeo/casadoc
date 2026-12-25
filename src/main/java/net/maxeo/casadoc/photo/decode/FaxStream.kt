package net.maxeo.casadoc.photo.decode

import java.io.IOException
import java.io.InputStream

/**
 * I fax: CCITT G3 a una o due dimensioni, G4 e la variante senza fine riga. Dà righe di bit, 1 = nero.
 * [mode]: 2 = Huffman senza fine riga, 3 = G3, 4 = G4.
 */
class FaxStream(private val source: InputStream, private val width: Int, private val mode: Int, private val twoWays: Boolean) : ByteFlow() {
    private val line = ByteArray((width + 7) / 8)
    private var at = line.size
    private var changes = IntArray(width + 4)
    private var before = IntArray(width + 4).also { it.fill(width) }
    private var bits = 0L
    private var have = 0
    private var ended = false

    override fun read(): Int {
        if (at == line.size) {
            if (ended || !next()) {
                ended = true
                return -1
            }
            at = 0
        }
        return line[at++].toInt() and 0xff
    }

    private fun peek(n: Int): Int {
        while (have < n) {
            // finito il flusso si leggono zeri, che non sono un codice
            bits = (bits shl 8) or maxOf(0, source.read().also { if (it < 0) missing++ }).toLong()
            have += 8
        }
        return (bits ushr (have - n)).toInt() and (1 shl n) - 1
    }

    private var missing = 0

    private fun skip(n: Int) {
        peek(n)
        have -= n
        if (missing > 4) throw IOException("fine del fax")
    }

    private fun next(): Boolean {
        var flat = mode != 4
        if (mode == 3) {
            // la fine riga (undici zeri e un uno) può essere allineata al byte e mancare
            var zeros = 0
            if (peek(11) == 0) {
                while (peek(1) == 0) {
                    skip(1)
                    if (++zeros > 10_000) return false
                }
                skip(1)
                // due di fila sono la fine della pagina
                if (peek(12) == 1 || twoWays && peek(13) == 0x1001) return false
                if (twoWays) {
                    flat = peek(1) == 1
                    skip(1)
                }
            }
        }
        if (mode == 2) have -= have % 8
        if (mode == 4 && peek(24) == 0x001001) return false
        java.util.Arrays.fill(line, 0)
        val count = try {
            if (flat) flatLine() else dependentLine()
        } catch (e: IOException) {
            // una riga rovinata di un G3 si salta fino alla prossima fine riga
            if (mode != 3 || missing > 0) throw e
            while (peek(12) != 1) skip(1)
            changes.fill(width)
            0
        }
        for (i in count until changes.size) changes[i] = width
        for (i in 0 until count step 2) paint(changes[i], if (i + 1 < count) changes[i + 1] else width)
        val old = before
        before = changes
        changes = old
        return true
    }

    private fun paint(from: Int, to: Int) {
        for (x in from until to) line[x shr 3] = (line[x shr 3].toInt() or (0x80 shr (x and 7))).toByte()
    }

    private fun run(black: Boolean): Int {
        var total = 0
        while (true) {
            val code = (if (black) BLACK else WHITE)[peek(13)].toInt() and 0xffff
            if (code == 0) throw IOException("codice del fax")
            skip(code and 15)
            val n = code shr 4
            total += n
            if (n < 64) return total
            if (total > width) throw IOException("riga del fax")
        }
    }

    private fun flatLine(): Int {
        var x = 0
        var n = 0
        var black = false
        while (x < width) {
            x = minOf(width, x + run(black))
            if (n < changes.size) changes[n++] = x
            black = !black
        }
        return n
    }

    private fun dependentLine(): Int {
        var a0 = -1
        var n = 0
        var black = false
        var b = 0
        fun change(x: Int) {
            if (x < 0 || x > width || n >= changes.size) throw IOException("riga del fax")
            changes[n++] = x
            black = !black
        }
        while (a0 < width) {
            // b1: il primo cambio della riga sopra, dopo a0, del colore opposto a quello di adesso
            b = maxOf(0, b - 3)
            if ((b and 1 == 1) != black) b++
            while (before[b] < width && before[b] <= a0) b += 2
            val b1 = before[b]
            when {
                peek(1) == 1 -> { skip(1); change(b1); a0 = b1 }
                peek(3) == 3 -> { skip(3); change(b1 + 1); a0 = b1 + 1 }
                peek(3) == 2 -> { skip(3); change(b1 - 1); a0 = b1 - 1 }
                peek(3) == 1 -> {
                    skip(3)
                    val one = minOf(width, maxOf(a0, 0) + run(black))
                    val two = minOf(width, one + run(!black))
                    change(one)
                    change(two)
                    a0 = two
                }
                peek(4) == 1 -> { skip(4); a0 = before[b + 1] }
                peek(6) == 3 -> { skip(6); change(b1 + 2); a0 = b1 + 2 }
                peek(6) == 2 -> { skip(6); change(b1 - 2); a0 = b1 - 2 }
                peek(7) == 3 -> { skip(7); change(b1 + 3); a0 = b1 + 3 }
                peek(7) == 2 -> { skip(7); change(b1 - 3); a0 = b1 - 3 }
                else -> throw IOException("codice del fax")
            }
        }
        return n
    }

    private companion object {
        /** Per ogni 13 bit: lunghezza della striscia × 16 + bit del codice; 0 se non è un codice. */
        fun table(short: String, long: String): ShortArray {
            val t = ShortArray(8192)
            fun add(code: String, run: Int) {
                val from = code.toInt(2) shl (13 - code.length)
                for (i in 0 until (1 shl (13 - code.length))) t[from + i] = (run * 16 + code.length).toShort()
            }
            short.split(' ').forEachIndexed { i, c -> add(c, i) }
            long.split(' ').forEachIndexed { i, c -> add(c, (i + 1) * 64) }
            MORE.split(' ').forEachIndexed { i, c -> add(c, 1792 + i * 64) }
            return t
        }

        const val MORE = "00000001000 00000001100 00000001101 000000010010 000000010011 000000010100 000000010101 000000010110 000000010111 000000011100 000000011101 000000011110 000000011111"
        val WHITE = table(
            "00110101 000111 0111 1000 1011 1100 1110 1111 10011 10100 00111 01000 001000 000011 110100 110101 101010 101011 0100111 0001100 0001000 0010111 0000011 0000100 0101000 0101011 0010011 0100100 0011000 " +
                "00000010 00000011 00011010 00011011 00010010 00010011 00010100 00010101 00010110 00010111 00101000 00101001 00101010 00101011 00101100 00101101 00000100 00000101 00001010 00001011 01010010 01010011 " +
                "01010100 01010101 00100100 00100101 01011000 01011001 01011010 01011011 01001010 01001011 00110010 00110011 00110100",
            "11011 10010 010111 0110111 00110110 00110111 01100100 01100101 01101000 01100111 011001100 011001101 011010010 011010011 011010100 011010101 011010110 011010111 011011000 011011001 011011010 011011011 " +
                "010011000 010011001 010011010 011000 010011011")
        val BLACK = table(
            "0000110111 010 11 10 011 0011 0010 00011 000101 000100 0000100 0000101 0000111 00000100 00000111 000011000 0000010111 0000011000 0000001000 00001100111 00001101000 00001101100 00000110111 00000101000 " +
                "00000010111 00000011000 000011001010 000011001011 000011001100 000011001101 000001101000 000001101001 000001101010 000001101011 000011010010 000011010011 000011010100 000011010101 000011010110 000011010111 " +
                "000001101100 000001101101 000011011010 000011011011 000001010100 000001010101 000001010110 000001010111 000001100100 000001100101 000001010010 000001010011 000000100100 000000110111 000000111000 000000100111 " +
                "000000101000 000001011000 000001011001 000000101011 000000101100 000001011010 000001100110 000001100111",
            "0000001111 000011001000 000011001001 000001011011 000000110011 000000110100 000000110101 0000001101100 0000001101101 0000001001010 0000001001011 0000001001100 0000001001101 0000001110010 0000001110011 " +
                "0000001110100 0000001110101 0000001110110 0000001110111 0000001010010 0000001010011 0000001010100 0000001010101 0000001011010 0000001011011 0000001100100 0000001100101")
    }
}
