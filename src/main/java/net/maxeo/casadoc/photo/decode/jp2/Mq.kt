package net.maxeo.casadoc.photo.decode.jp2

/** Il decodificatore aritmetico MQ e, per i passi «pigri», i bit scritti così come sono. */
internal class Mq {
    private val index = IntArray(CONTEXTS)
    private val likely = IntArray(CONTEXTS)
    private var b = ByteArray(0)
    private var at = 0
    private var end = 0
    private var a = 0
    private var c = 0
    private var ct = 0

    fun reset() {
        index.fill(0)
        likely.fill(0)
        index[0] = 4
        index[RUN] = 3
        index[UNIFORM] = 46
    }

    private fun byte(i: Int) = if (i < end) b[i].toInt() and 0xff else 0xff

    fun start(data: ByteArray, from: Int, until: Int) {
        b = data
        at = from
        end = until
        c = byte(at) shl 16
        next()
        c = c shl 7
        ct -= 7
        a = 0x8000
    }

    private fun next() {
        if (byte(at) == 0xff) {
            if (byte(at + 1) > 0x8f) {
                c += 0xff00
                ct = 8
            } else {
                at++
                c += byte(at) shl 9
                ct = 7
            }
        } else {
            at++
            c += byte(at) shl 8
            ct = 8
        }
    }

    fun bit(context: Int): Int {
        val i = index[context]
        val q = QE[i]
        var d = likely[context]
        a -= q
        if (c ushr 16 < q) {
            // il pezzo piccolo; se è diventato il più grande i ruoli si scambiano
            if (a < q) index[context] = NEXT_LIKELY[i] else {
                d = 1 - d
                if (SWITCH[i]) likely[context] = d
                index[context] = NEXT_RARE[i]
            }
            a = q
        } else {
            c -= q shl 16
            if (a and 0x8000 != 0) return d
            if (a < q) {
                d = 1 - d
                if (SWITCH[i]) likely[context] = d
                index[context] = NEXT_RARE[i]
            } else index[context] = NEXT_LIKELY[i]
        }
        do {
            if (ct == 0) next()
            a = a shl 1
            c = c shl 1
            ct--
        } while (a and 0x8000 == 0)
        return d
    }

    // ---------------------------------------------------------------- bit scritti così come sono

    fun startRaw(data: ByteArray, from: Int, until: Int) {
        b = data
        at = from
        end = until
        c = 0
        ct = 0
    }

    fun raw(): Int {
        if (ct == 0) {
            // dopo un FF il primo bit non conta
            ct = if (c == 0xff) 7 else 8
            c = byte(at++)
        }
        ct--
        return c shr ct and 1
    }

    companion object {
        const val RUN = 17
        const val UNIFORM = 18
        const val CONTEXTS = 19

        private val QE = intArrayOf(0x5601, 0x3401, 0x1801, 0x0ac1, 0x0521, 0x0221, 0x5601, 0x5401, 0x4801, 0x3801, 0x3001, 0x2401, 0x1c01, 0x1601, 0x5601, 0x5401, 0x5101, 0x4801, 0x3801, 0x3401, 0x3001, 0x2801, 0x2401,
            0x2201, 0x1c01, 0x1801, 0x1601, 0x1401, 0x1201, 0x1101, 0x0ac1, 0x09c1, 0x08a1, 0x0521, 0x0441, 0x02a1, 0x0221, 0x0141, 0x0111, 0x0085, 0x0049, 0x0025, 0x0015, 0x0009, 0x0005, 0x0001, 0x5601)
        private val NEXT_LIKELY = intArrayOf(1, 2, 3, 4, 5, 38, 7, 8, 9, 10, 11, 12, 13, 29, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 45, 46)
        private val NEXT_RARE = intArrayOf(1, 6, 9, 12, 29, 33, 6, 14, 14, 14, 17, 18, 20, 21, 14, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 46)
        private val SWITCH = BooleanArray(47) { it == 0 || it == 6 || it == 14 }
    }
}
