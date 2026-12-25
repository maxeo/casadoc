package net.maxeo.casadoc.photo.decode

import java.io.IOException
import java.io.InputStream

/** Un flusso che dà un byte alla volta; la lettura a blocchi la fa in fondo a questa. */
abstract class ByteFlow : InputStream() {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        var n = 0
        try {
            while (n < len) {
                val v = read()
                if (v < 0) break
                b[off + n++] = v.toByte()
            }
        } catch (e: IOException) {
            if (n == 0) throw e
        }
        return if (n == 0 && len > 0) -1 else n
    }
}

/** LZW dei tiff: codici da 9 a 12 bit, dal bit più alto (o dal più basso, nei file dei primi programmi). */
class LzwStream(private val source: InputStream) : ByteFlow() {
    private val prefix = IntArray(4097)
    private val suffix = ByteArray(4097)
    private val length = IntArray(4097)
    private var stack = ByteArray(4098)
    private var left = 0
    private var bits = 0
    private var have = 0
    private var width = 9
    private var next = 258
    private var last = -1
    private var old: Boolean? = null
    private var ended = false

    init {
        for (i in 0..255) {
            suffix[i] = i.toByte()
            length[i] = 1
        }
    }

    override fun read(): Int {
        while (left == 0) if (ended || !step()) return -1
        return stack[--left].toInt() and 0xff
    }

    private fun code(): Int {
        if (old == null) {
            // il primo codice è sempre 256: da come è scritto si capisce il verso
            val a = source.read()
            val b = source.read()
            old = a == 0 && b and 1 == 1
            bits = if (old == true) a or (b shl 8) else (a shl 8) or b
            have = 16
            if (a < 0 || b < 0) return -1
        }
        while (have < width) {
            val b = source.read()
            if (b < 0) return -1
            bits = if (old == true) bits or (b shl have) else (bits shl 8) or b
            have += 8
        }
        have -= width
        return if (old == true) (bits and (1 shl width) - 1).also { bits = bits ushr width } else bits ushr have and (1 shl width) - 1
    }

    private fun step(): Boolean {
        val c = code()
        if (c < 0 || c == 257) {
            ended = true
            return false
        }
        if (c == 256) {
            width = 9
            next = 258
            last = -1
            return true
        }
        if (c > next || c == next && last < 0 || last < 0 && c > 255) throw IOException("codice LZW")
        val from = if (c == next) last else c
        left = 0
        if (c == next) stack[left++] = 0
        var x = from
        while (true) {
            stack[left++] = suffix[x]
            if (x < 256) break
            x = prefix[x]
        }
        val first = stack[left - 1]
        if (c == next) stack[0] = first
        if (last >= 0 && next < 4096) {
            prefix[next] = last
            suffix[next] = first
            next++
        }
        last = c
        val early = if (old == true) 0 else 1
        width = when {
            next + early >= 2048 -> 12
            next + early >= 1024 -> 11
            next + early >= 512 -> 10
            else -> 9
        }
        return true
    }
}

class PackBitsStream(private val source: InputStream) : ByteFlow() {
    private var run = 0
    private var same = -1

    override fun read(): Int {
        while (run == 0) {
            val b = source.read()
            if (b < 0) return -1
            val n = b.toByte().toInt()
            if (n >= 0) {
                run = n + 1
                same = -1
            } else if (n != -128) {
                run = 1 - n
                same = source.read()
                if (same < 0) return -1
            }
        }
        run--
        return if (same >= 0) same else source.read()
    }
}

/** I byte con i bit al contrario (FillOrder 2). */
class ReversedStream(private val source: InputStream) : ByteFlow() {
    override fun read(): Int = source.read().let { if (it < 0) it else Integer.reverse(it) ushr 24 }
}
