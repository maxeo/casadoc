package net.maxeo.casadoc.photo.decode

/** I blocchi di 4 × 4 punti delle schede grafiche. */
internal object Blocks {
    fun decode(kind: Int, b: ByteArray, at: Int, out: IntArray) {
        when (kind) {
            1 -> color(b, at, out, true)
            2 -> {
                color(b, at + 8, out, false)
                for (i in 0..15) out[i] = out[i] and 0xffffff or ((b[at + i / 2].toInt() shr (i % 2 * 4) and 15) * 17 shl 24)
            }
            3 -> {
                color(b, at + 8, out, false)
                ramp(b, at) { i, v -> out[i] = out[i] and 0xffffff or (v shl 24) }
            }
            4 -> ramp(b, at) { i, v -> out[i] = gray(v) }
            5 -> {
                // le normali: rosso e verde, il blu si ricava
                ramp(b, at) { i, v -> out[i] = v }
                ramp(b, at + 8) { i, v ->
                    val x = out[i] / 127.5f - 1
                    val y = v / 127.5f - 1
                    out[i] = rgb(out[i], v, clamp(((kotlin.math.sqrt(maxOf(0f, 1 - x * x - y * y)) + 1) * 127.5f + 0.5f).toInt()))
                }
            }
            7 -> Bc7.decode(b, at, out)
        }
    }

    private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or (b[at + 1].toInt() and 0xff shl 8)

    private fun color(b: ByteArray, at: Int, out: IntArray, cut: Boolean) {
        val c0 = u16(b, at)
        val c1 = u16(b, at + 2)
        val r = IntArray(4)
        val g = IntArray(4)
        val bl = IntArray(4)
        for ((i, c) in intArrayOf(c0, c1).withIndex()) {
            r[i] = (c shr 11).let { it shl 3 or (it shr 2) }
            g[i] = (c shr 5 and 63).let { it shl 2 or (it shr 4) }
            bl[i] = (c and 31).let { it shl 3 or (it shr 2) }
        }
        val three = cut && c0 <= c1
        for (p in arrayOf(r, g, bl)) if (three) p[2] = (p[0] + p[1]) / 2 else {
            p[2] = (2 * p[0] + p[1]) / 3
            p[3] = (p[0] + 2 * p[1]) / 3
        }
        for (i in 0..15) {
            val v = b[at + 4 + i / 4].toInt() shr (i % 4 * 2) and 3
            out[i] = if (three && v == 3) 0 else rgb(r[v], g[v], bl[v])
        }
    }

    private inline fun ramp(b: ByteArray, at: Int, set: (Int, Int) -> Unit) {
        val a = b[at].toInt() and 0xff
        val z = b[at + 1].toInt() and 0xff
        var bits = 0L
        for (i in 0..5) bits = bits or ((b[at + 2 + i].toLong() and 0xff) shl (i * 8))
        for (i in 0..15) {
            val v = (bits shr (i * 3)).toInt() and 7
            set(i, when {
                v == 0 -> a
                v == 1 -> z
                a > z -> ((8 - v) * a + (v - 1) * z) / 7
                v == 6 -> 0
                v == 7 -> 255
                else -> ((6 - v) * a + (v - 1) * z) / 5
            })
        }
    }
}

/** BC7: otto modi diversi, scelti blocco per blocco. */
internal object Bc7 {
    private class Mode(val subsets: Int, val partition: Int, val rotation: Int, val select: Int, val color: Int, val alpha: Int, val pair: Boolean, val shared: Boolean, val index: Int, val second: Int)

    private val MODES = listOf(
        Mode(3, 4, 0, 0, 4, 0, true, false, 3, 0), Mode(2, 6, 0, 0, 6, 0, false, true, 3, 0), Mode(3, 6, 0, 0, 5, 0, false, false, 2, 0), Mode(2, 6, 0, 0, 7, 0, true, false, 2, 0),
        Mode(1, 0, 2, 1, 5, 6, false, false, 2, 3), Mode(1, 0, 2, 0, 7, 8, false, false, 2, 2), Mode(1, 0, 0, 0, 7, 7, true, false, 4, 0), Mode(2, 6, 0, 0, 5, 5, true, false, 2, 0),
    )

    private class Bits(val b: ByteArray, var at: Int) {
        fun take(n: Int): Int {
            var v = 0
            for (i in 0 until n) {
                v = v or ((b[at shr 3].toInt() shr (at and 7) and 1) shl i)
                at++
            }
            return v
        }
    }

    fun decode(b: ByteArray, at: Int, out: IntArray) {
        val number = Integer.numberOfTrailingZeros((b[at].toInt() and 0xff) or 0x100)
        // il modo 8 non esiste: blocco vuoto
        if (number > 7) return out.fill(0)
        val m = MODES[number]
        val bits = Bits(b, at * 8 + number + 1)
        val partition = bits.take(m.partition)
        val rotation = bits.take(m.rotation)
        val select = bits.take(m.select)
        val ends = m.subsets * 2
        val e = Array(ends) { IntArray(4) }
        for (c in 0..2) for (i in 0 until ends) e[i][c] = bits.take(m.color)
        if (m.alpha > 0) for (i in 0 until ends) e[i][3] = bits.take(m.alpha)
        var color = m.color
        var alpha = m.alpha
        if (m.pair || m.shared) {
            val p = IntArray(if (m.pair) ends else m.subsets) { bits.take(1) }
            for (i in 0 until ends) for (c in 0..3) e[i][c] = e[i][c] shl 1 or p[if (m.pair) i else i / 2]
            color++
            if (alpha > 0) alpha++
        }
        for (x in e) for (c in 0..3) {
            val n = if (c < 3) color else alpha
            x[c] = if (n == 0) 255 else (x[c] shl (8 - n)).let { it or (it shr n) }
        }
        fun subset(i: Int) = when (m.subsets) {
            1 -> 0
            2 -> TWO[partition] shr i and 1
            else -> (THREE[partition] shr (i * 2)).toInt() and 3
        }
        // il primo indice di ogni gruppo ha un bit in meno: vale sempre zero
        fun anchor(i: Int) = i == 0 || m.subsets == 2 && i == ANCHOR2[partition] || m.subsets == 3 && (i == ANCHOR3A[partition] || i == ANCHOR3B[partition])
        val first = IntArray(16) { bits.take(m.index - if (anchor(it)) 1 else 0) }
        val second = if (m.second > 0) IntArray(16) { bits.take(m.second - if (it == 0) 1 else 0) } else first
        val secondBits = if (m.second > 0) m.second else m.index
        for (i in 0..15) {
            val s = subset(i) * 2
            val swap = select == 1
            val wc = WEIGHTS[if (swap) secondBits else m.index]!![if (swap) second[i] else first[i]]
            val wa = WEIGHTS[if (swap) m.index else secondBits]!![if (swap) first[i] else second[i]]
            fun mix(c: Int, w: Int) = (e[s][c] * (64 - w) + e[s + 1][c] * w + 32) shr 6
            val v = intArrayOf(mix(0, wc), mix(1, wc), mix(2, wc), mix(3, wa))
            if (rotation > 0) v[3] = v[rotation - 1].also { v[rotation - 1] = v[3] }
            out[i] = argb(v[3], v[0], v[1], v[2])
        }
    }

    private val WEIGHTS = mapOf(2 to intArrayOf(0, 21, 43, 64), 3 to intArrayOf(0, 9, 18, 27, 37, 46, 55, 64), 4 to intArrayOf(0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64))

    // le 64 forme in cui un blocco si divide in due o in tre, un bit o due per punto
    private val TWO = intArrayOf(0xcccc, 0x8888, 0xeeee, 0xecc8, 0xc880, 0xfeec, 0xfec8, 0xec80, 0xc800, 0xffec, 0xfe80, 0xe800, 0xffe8, 0xff00, 0xfff0, 0xf000, 0xf710, 0x008e, 0x7100, 0x08ce, 0x008c, 0x7310,
        0x3100, 0x8cce, 0x088c, 0x3110, 0x6666, 0x366c, 0x17e8, 0x0ff0, 0x718e, 0x399c, 0xaaaa, 0xf0f0, 0x5a5a, 0x33cc, 0x3c3c, 0x55aa, 0x9696, 0xa55a, 0x73ce, 0x13c8, 0x324c, 0x3bdc, 0x6996, 0xc33c, 0x9966,
        0x0660, 0x0272, 0x04e4, 0x4e40, 0x2720, 0xc936, 0x936c, 0x39c6, 0x639c, 0x9336, 0x9cc6, 0x817e, 0xe718, 0xccf0, 0x0fcc, 0x7744, 0xee22)
    private val THREE = longArrayOf(0xaa685050, 0x6a5a5040, 0x5a5a4200, 0x5450a0a8, 0xa5a50000, 0xa0a05050, 0x5555a0a0, 0x5a5a5050, 0xaa550000, 0xaa555500, 0xaaaa5500, 0x90909090, 0x94949494, 0xa4a4a4a4,
        0xa9a59450, 0x2a0a4250, 0xa5945040, 0x0a425054, 0xa5a5a500, 0x55a0a0a0, 0xa8a85454, 0x6a6a4040, 0xa4a45000, 0x1a1a0500, 0x0050a4a4, 0xaaa59090, 0x14696914, 0x69691400, 0xa08585a0, 0xaa821414, 0x50a4a450,
        0x6a5a0200, 0xa9a58000, 0x5090a0a8, 0xa8a09050, 0x24242424, 0x00aa5500, 0x24924924, 0x24499224, 0x50a50a50, 0x500aa550, 0xaaaa4444, 0x66660000, 0xa5a0a5a0, 0x50a050a0, 0x69286928, 0x44aaaa44, 0x66666600,
        0xaa444444, 0x54a854a8, 0x95809580, 0x96969600, 0xa85454a8, 0x80959580, 0xaa141414, 0x96960000, 0xaaaa1414, 0xa05050a0, 0xa0a5a5a0, 0x96000000, 0x40804080, 0xa9a8a9a8, 0xaaaaaa44, 0x2a4a5254)
    private val ANCHOR2 = intArrayOf(15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 2, 8, 2, 2, 8, 8, 15, 2, 8, 2, 2, 8, 8, 2, 2, 15, 15, 6, 8, 2, 8, 15, 15, 2, 8, 2, 2, 2, 15, 15, 6, 6, 2, 6, 8, 15, 15, 2, 2, 15, 15, 15, 15, 15, 2, 2, 15)
    private val ANCHOR3A = intArrayOf(3, 3, 15, 15, 8, 3, 15, 15, 8, 8, 6, 6, 6, 5, 3, 3, 3, 3, 8, 15, 3, 3, 6, 10, 5, 8, 8, 6, 8, 5, 15, 15, 8, 15, 3, 5, 6, 10, 8, 15, 15, 3, 15, 5, 15, 15, 15, 15, 3, 15, 5, 5, 5, 8, 5, 10, 5, 10, 8, 13, 15, 12, 3, 3)
    private val ANCHOR3B = intArrayOf(15, 8, 8, 3, 15, 15, 3, 8, 15, 15, 15, 15, 15, 15, 15, 8, 15, 8, 15, 3, 15, 8, 15, 8, 3, 15, 6, 10, 15, 15, 10, 8, 15, 3, 15, 10, 10, 8, 9, 10, 6, 15, 8, 15, 3, 6, 6, 8, 15, 3, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 3, 15, 15, 8)
}
