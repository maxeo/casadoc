package net.maxeo.casadoc.view.card.barcode

/** QR (ISO 18004) in byte, con correzione d'errore M: regge fino al 15% di quadretti rovinati. */
internal object QrCode {
    // per versione: parole di controllo di ogni blocco e numero di blocchi
    private val CHECK = intArrayOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28)
    private val BLOCKS = intArrayOf(1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49)
    private val solomon = ReedSolomon(0x11d, 256, 0)

    fun encode(data: ByteArray): Modules? {
        val version = (1..40).firstOrNull { data.size * 8 + 4 + lengthBits(it) <= capacity(it) * 8 } ?: return null
        val bits = Bits()
        bits.add(4, 4)
        bits.add(data.size, lengthBits(version))
        for (b in data) bits.add(b.toInt() and 0xff, 8)
        val room = capacity(version) * 8
        bits.add(0, minOf(4, room - bits.size))
        bits.add(0, (8 - bits.size % 8) % 8)
        var pad = 0xec
        while (bits.size < room) {
            bits.add(pad, 8)
            pad = pad xor (0xec xor 0x11)
        }
        return Drawing(version, interleaved(bits.words(8), version)).best()
    }

    private fun lengthBits(version: Int) = if (version < 10) 8 else 16

    /** Tutti i quadretti di dati e controllo: quelli che restano tolti i disegni fissi. */
    private fun rawModules(v: Int): Int {
        var n = (16 * v + 128) * v + 64
        if (v >= 2) {
            val marks = v / 7 + 2
            n -= (25 * marks - 10) * marks - 55
            if (v >= 7) n -= 36
        }
        return n
    }

    private fun capacity(v: Int) = rawModules(v) / 8 - CHECK[v - 1] * BLOCKS[v - 1]

    // i blocchi si mescolano, così una macchia ne rovina poco di ognuno
    private fun interleaved(data: IntArray, v: Int): IntArray {
        val blocks = BLOCKS[v - 1]
        val check = CHECK[v - 1]
        val total = rawModules(v) / 8
        val short = blocks - total % blocks
        val shortLength = total / blocks - check
        var at = 0
        val parts = List(blocks) { i -> data.copyOfRange(at, at + shortLength + if (i < short) 0 else 1).also { at += it.size } }
        val out = ArrayList<Int>(total)
        for (i in 0..shortLength) for (p in parts) if (i < p.size) out += p[i]
        val checks = parts.map { solomon.check(it, check) }
        for (i in 0 until check) for (c in checks) out += c[i]
        return out.toIntArray()
    }

    private class Drawing(private val version: Int, private val words: IntArray) {
        private val size = version * 4 + 17
        private val fixed = Modules(size, size)
        private val cells = Modules(size, size)

        fun best(): Modules {
            patterns()
            data()
            return (0..7).map(::masked).minBy(::penalty)
        }

        private fun put(x: Int, y: Int, black: Boolean) {
            cells[x, y] = black
            fixed[x, y] = true
        }

        private fun patterns() {
            for (i in 0 until size) {
                put(6, i, i % 2 == 0)
                put(i, 6, i % 2 == 0)
            }
            for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) {
                val d = maxOf(Math.abs(dx), Math.abs(dy))
                if (cx + dx in 0 until size && cy + dy in 0 until size) put(cx + dx, cy + dy, d != 2 && d != 4)
            }
            val marks = marks()
            for ((i, x) in marks.withIndex()) for ((j, y) in marks.withIndex()) {
                if (i == 0 && j == 0 || i == 0 && j == marks.size - 1 || i == marks.size - 1 && j == 0) continue
                for (dy in -2..2) for (dx in -2..2) put(x + dx, y + dy, maxOf(Math.abs(dx), Math.abs(dy)) != 1)
            }
            format(cells, 0) { x, y, b -> put(x, y, b) }
            if (version >= 7) {
                var rest = version
                repeat(12) { rest = rest shl 1 xor (rest ushr 11) * 0x1f25 }
                val bits = version shl 12 or rest
                for (i in 0 until 18) {
                    val black = bits shr i and 1 == 1
                    put(size - 11 + i % 3, i / 3, black)
                    put(i / 3, size - 11 + i % 3, black)
                }
            }
        }

        private fun marks(): List<Int> {
            if (version == 1) return emptyList()
            val count = version / 7 + 2
            val step = if (version == 32) 26 else (version * 4 + count * 2 + 1) / (count * 2 - 2) * 2
            return listOf(6) + (count - 2 downTo 0).map { size - 7 - it * step }
        }

        // correzione M (00) e maschera, scritte due volte
        private fun format(m: Modules, mask: Int, put: (Int, Int, Boolean) -> Unit = { x, y, b -> m[x, y] = b }) {
            var rest = mask
            repeat(10) { rest = rest shl 1 xor (rest ushr 9) * 0x537 }
            val bits = (mask shl 10 or rest) xor 0x5412
            fun bit(i: Int) = bits shr i and 1 == 1
            for (i in 0..5) put(8, i, bit(i))
            put(8, 7, bit(6))
            put(8, 8, bit(7))
            put(7, 8, bit(8))
            for (i in 9..14) put(14 - i, 8, bit(i))
            for (i in 0..7) put(size - 1 - i, 8, bit(i))
            for (i in 8..14) put(8, size - 15 + i, bit(i))
            put(8, size - 8, true)
        }

        // a serpentina, due colonne per volta, da destra
        private fun data() {
            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (step in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val y = if (right + 1 and 2 == 0) size - 1 - step else step
                    if (!fixed[x, y] && i < words.size * 8) {
                        cells[x, y] = words[i / 8] shr (7 - i % 8) and 1 == 1
                        i++
                    }
                }
                right -= 2
            }
        }

        private fun masked(mask: Int): Modules {
            val out = Modules(size, size)
            for (y in 0 until size) for (x in 0 until size) {
                val flip = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                }
                out[x, y] = cells[x, y] != (flip && !fixed[x, y])
            }
            format(out, mask)
            return out
        }

        /** Quanto un disegno confonde i lettori: file lunghe, macchie, finti riquadri d'angolo, troppo nero o troppo bianco. */
        private fun penalty(m: Modules): Int {
            var total = 0
            var black = 0
            for (across in listOf(true, false)) for (a in 0 until size) {
                var run = 0
                var history = 0
                for (b in 0 until size) {
                    val dark = if (across) m[b, a] else m[a, b]
                    val same = b > 0 && dark == if (across) m[b - 1, a] else m[a, b - 1]
                    run = if (same) run + 1 else 1
                    if (run == 5) total += 3 else if (run > 5) total++
                    history = (history shl 1 or if (dark) 1 else 0) and 0x7ff
                    if (b >= 10 && (history == 0b10111010000 || history == 0b00001011101)) total += 40
                    if (across && dark) black++
                }
            }
            for (y in 0 until size - 1) for (x in 0 until size - 1) if (m[x, y] == m[x + 1, y] && m[x, y] == m[x, y + 1] && m[x, y] == m[x + 1, y + 1]) total += 3
            return total + Math.abs(black * 20 - size * size * 10) / (size * size) * 10
        }
    }
}
