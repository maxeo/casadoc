package net.maxeo.casadoc.photoedit.zip

/** L'impronta BLAKE3 di un pezzo di dati: è il nome che hanno i riquadri nei file .pcraft. */
internal object Blake3 {
    fun hash(data: ByteArray): String {
        val out = words(data, 0, data.size, 0, ROOT)
        return buildString { for (w in out) for (s in 0..24 step 8) (w ushr s and 255).let { append(DIGITS[it shr 4]).append(DIGITS[it and 15]) } }
    }

    /** L'impronta di [size] byte da [from], che cominciano al blocco [chunk]: divisa in due finché non resta un blocco solo. */
    private fun words(d: ByteArray, from: Int, size: Int, chunk: Long, last: Int): IntArray {
        if (size <= CHUNK) return chunk(d, from, size, chunk, last)
        val left = Integer.highestOneBit(size - 1)
        val block = IntArray(16)
        words(d, from, left, chunk, 0).copyInto(block)
        words(d, from + left, size - left, chunk + left / CHUNK, 0).copyInto(block, 8)
        return mix(START, block, 0, 64, PARENT or last)
    }

    private fun chunk(d: ByteArray, from: Int, size: Int, count: Long, last: Int): IntArray {
        var now = START
        val block = IntArray(16)
        var at = 0
        do {
            val n = minOf(64, size - at)
            for (i in 0..15) {
                var w = 0
                for (k in 3 downTo 0) w = w shl 8 or (if (i * 4 + k < n) d[from + at + i * 4 + k].toInt() and 255 else 0)
                block[i] = w
            }
            now = mix(now, block, count, n, (if (at == 0) FIRST else 0) or (if (at + n == size) END or last else 0))
            at += n
        } while (at < size)
        return now
    }

    private fun mix(key: IntArray, block: IntArray, count: Long, size: Int, flags: Int): IntArray {
        val v = IntArray(16)
        key.copyInto(v, 0, 0, 8)
        START.copyInto(v, 8, 0, 4)
        v[12] = count.toInt()
        v[13] = (count ushr 32).toInt()
        v[14] = size
        v[15] = flags
        for (o in ORDER) {
            step(v, 0, 4, 8, 12, block[o[0]], block[o[1]])
            step(v, 1, 5, 9, 13, block[o[2]], block[o[3]])
            step(v, 2, 6, 10, 14, block[o[4]], block[o[5]])
            step(v, 3, 7, 11, 15, block[o[6]], block[o[7]])
            step(v, 0, 5, 10, 15, block[o[8]], block[o[9]])
            step(v, 1, 6, 11, 12, block[o[10]], block[o[11]])
            step(v, 2, 7, 8, 13, block[o[12]], block[o[13]])
            step(v, 3, 4, 9, 14, block[o[14]], block[o[15]])
        }
        return IntArray(8) { v[it] xor v[it + 8] }
    }

    private fun step(v: IntArray, a: Int, b: Int, c: Int, d: Int, x: Int, y: Int) {
        v[a] += v[b] + x
        v[d] = Integer.rotateRight(v[d] xor v[a], 16)
        v[c] += v[d]
        v[b] = Integer.rotateRight(v[b] xor v[c], 12)
        v[a] += v[b] + y
        v[d] = Integer.rotateRight(v[d] xor v[a], 8)
        v[c] += v[d]
        v[b] = Integer.rotateRight(v[b] xor v[c], 7)
    }

    private const val CHUNK = 1024
    private const val FIRST = 1
    private const val END = 2
    private const val PARENT = 4
    private const val ROOT = 8
    private const val DIGITS = "0123456789abcdef"
    private val START = intArrayOf(0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(), 0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19)

    /** Ogni giro prende le parole nell'ordine di quello prima, rimescolato. */
    private val ORDER = generateSequence(IntArray(16) { it }) { o -> intArrayOf(2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8).let { m -> IntArray(16) { o[m[it]] } } }.take(7).toList()
}
