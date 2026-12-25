package net.maxeo.casadoc.photo.decode.jp2

/** Decodifica i piani di bit di un blocco di coefficienti (al più 4096). Uno per thread. */
internal class BlockCoder {
    private val mq = Mq()
    private var stride = 0
    private var width = 0
    private var height = 0

    /** Coefficienti col segno, raddoppiati: il bit in più tiene il mezzo passo di ciò che non è arrivato. */
    var values = IntArray(0)
        private set
    private var significant = BooleanArray(0)
    private var negative = BooleanArray(0)
    private var refined = BooleanArray(0)
    private var visited = BooleanArray(0)

    /** Quali degli otto vicini contano già: un bit ciascuno. */
    private var near = IntArray(0)
    private var zero = ZERO[0]
    private var causal = false

    fun decode(block: CodeBlock, style: Int) {
        width = block.width
        height = block.height
        stride = width + 2
        val size = stride * (height + 2)
        if (size > values.size) {
            values = IntArray(size)
            significant = BooleanArray(size)
            negative = BooleanArray(size)
            refined = BooleanArray(size)
            visited = BooleanArray(size)
            near = IntArray(size)
        } else {
            // i blocchi sono migliaia: i vettori si ripuliscono invece di rifarli
            values.fill(0, 0, size)
            significant.fill(false, 0, size)
            negative.fill(false, 0, size)
            refined.fill(false, 0, size)
            visited.fill(false, 0, size)
            near.fill(0, 0, size)
        }
        zero = ZERO[block.band]
        causal = style and 8 != 0
        mq.reset()
        var plane = block.planes - 1
        var kind = 2
        var pass = 0
        for (s in block.segments) {
            if (plane < 0) return
            val raw = style and 1 != 0 && pass >= 10 && kind < 2
            if (raw) mq.startRaw(s.data, 0, s.length) else mq.start(s.data, 0, s.length)
            repeat(s.passes) {
                if (plane < 0) return
                when (kind) {
                    0 -> significance(plane, raw)
                    1 -> refinement(plane, raw)
                    else -> {
                        cleanup(plane)
                        // quattro bit di controllo
                        if (style and 32 != 0) repeat(4) { mq.bit(Mq.UNIFORM) }
                    }
                }
                if (style and 2 != 0) mq.reset()
                pass++
                if (++kind == 3) {
                    kind = 0
                    plane--
                    visited.fill(false, 0, size)
                }
            }
        }
    }

    fun value(x: Int, y: Int) = values[(y + 1) * stride + x + 1].let { if (negative[(y + 1) * stride + x + 1]) -it else it }

    private inline fun scan(visit: (Int, Boolean) -> Unit) {
        for (top in 0 until height step 4) for (x in 0 until width) for (y in top until minOf(top + 4, height)) visit((y + 1) * stride + x + 1, causal && y and 3 == 3)
    }

    private fun around(i: Int, last: Boolean) = if (last) near[i] and 0x37 else near[i]

    private fun significance(plane: Int, raw: Boolean) = scan { i, last ->
        val n = around(i, last)
        if (n != 0 && !significant[i]) {
            if ((if (raw) mq.raw() else mq.bit(zero[n].toInt())) == 1) appear(i, plane, last, raw)
            visited[i] = true
        }
    }

    private fun refinement(plane: Int, raw: Boolean) {
        val half = 1 shl plane
        scan { i, last ->
            if (significant[i] && !visited[i]) {
                val bit = if (raw) mq.raw() else mq.bit(if (refined[i]) 16 else if (around(i, last) != 0) 15 else 14)
                values[i] += if (bit == 1) half else -half
                refined[i] = true
            }
        }
    }

    private fun cleanup(plane: Int) {
        for (top in 0 until height step 4) for (x in 0 until width) {
            var y = top
            var i = (top + 1) * stride + x + 1
            // una colonna di quattro senza niente attorno si dice con un bit solo
            if (top + 4 <= height && (0..3).all { k -> (i + k * stride).let { !visited[it] && !significant[it] && around(it, causal && k == 3) == 0 } }) {
                if (mq.bit(Mq.RUN) == 0) continue
                y += mq.bit(Mq.UNIFORM) * 2 + mq.bit(Mq.UNIFORM)
                appear((y + 1) * stride + x + 1, plane, causal && y and 3 == 3, false)
                y++
            }
            i = (y + 1) * stride + x + 1
            while (y < minOf(top + 4, height)) {
                val last = causal && y and 3 == 3
                if (!significant[i] && !visited[i] && mq.bit(zero[around(i, last)].toInt()) == 1) appear(i, plane, last, false)
                y++
                i += stride
            }
        }
    }

    /** Il coefficiente [i] diventa diverso da zero: se ne legge il segno e lo sanno i vicini. */
    private fun appear(i: Int, plane: Int, last: Boolean, raw: Boolean) {
        val sign = if (raw) mq.raw() else {
            fun part(j: Int) = if (!significant[j]) 0 else if (negative[j]) -1 else 1
            val h = (part(i - 1) + part(i + 1)).coerceIn(-1, 1)
            val v = (part(i - stride) + if (last) 0 else part(i + stride)).coerceIn(-1, 1)
            // la tabella è simmetrica: cambiando segno a tutti e due cambia segno anche il risultato
            val flip = h < 0 || h == 0 && v < 0
            val along = if (flip) -v else v
            val context = if (h != 0) 12 + along else 9 + along
            mq.bit(context) xor if (flip) 1 else 0
        }
        significant[i] = true
        negative[i] = sign == 1
        values[i] = 3 shl plane
        near[i + 1] = near[i + 1] or 1
        near[i - 1] = near[i - 1] or 2
        near[i + stride] = near[i + stride] or 4
        near[i - stride] = near[i - stride] or 8
        near[i + stride + 1] = near[i + stride + 1] or 16
        near[i + stride - 1] = near[i + stride - 1] or 32
        near[i - stride + 1] = near[i - stride + 1] or 64
        near[i - stride - 1] = near[i - stride - 1] or 128
    }

    private companion object {
        /** Il contesto di «diventa diverso da zero» per ogni combinazione di vicini, nelle quattro bande (LL, HL, LH, HH). */
        val ZERO = Array(4) { band ->
            ByteArray(256) { n ->
                val across = (n and 1) + (n shr 1 and 1)
                val along = (n shr 2 and 1) + (n shr 3 and 1)
                val d = Integer.bitCount(n shr 4)
                val h = if (band == 1) along else across
                val v = if (band == 1) across else along
                (if (band == 3) when {
                    d >= 3 -> 8
                    d == 2 -> if (h + v >= 1) 7 else 6
                    d == 1 -> 3 + minOf(2, h + v)
                    else -> minOf(2, h + v)
                } else when {
                    h == 2 -> 8
                    h == 1 -> if (v >= 1) 7 else if (d >= 1) 6 else 5
                    v > 0 -> 2 + v
                    else -> minOf(2, d)
                }).toByte()
            }
        }
    }
}
