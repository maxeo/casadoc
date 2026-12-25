package net.maxeo.casadoc.view.card.barcode

/** PDF417 (ISO 15438), il codice largo a righe delle carte d'imbarco: qui sempre in byte. */
internal object Pdf417 {
    private const val PRIME = 929
    private const val START = 0x1fea8
    private const val STOP = 0x3fa29
    private const val PAD = 900

    fun encode(data: ByteArray): Modules? {
        val words = words(data)
        val level = if (words.size <= 40) 2 else if (words.size <= 160) 3 else if (words.size <= 320) 4 else 5
        val check = 2 shl level
        val total = words.size + 1 + check
        // largo circa tre volte l'altezza, ma non tanto da avere barre troppo sottili sullo schermo del telefono
        val columns = (1..12).filter { (total + it - 1) / it in 3..90 }.minByOrNull { Math.abs((17.0 * it + 69) / (maxOf(3, (total + it - 1) / it) * 3) - 3) } ?: if (total in 3..90) 1 else return null
        val rows = maxOf(3, (total + columns - 1) / columns)
        val length = rows * columns - check
        val all = IntArray(length) { if (it == 0) length else words.getOrElse(it - 1) { PAD } }
        val full = all + check(all, check)
        val out = Modules(17 * columns + 69, rows)
        for (y in 0 until rows) {
            var x = 0
            fun put(pattern: Int, bits: Int) {
                for (i in bits - 1 downTo 0) out[x++, y] = pattern shr i and 1 == 1
            }
            val cluster = y % 3
            val base = 30 * (y / 3)
            // ai lati di ogni riga si ripetono, a turno, righe, colonne e livello di correzione
            val about = listOf((rows - 1) / 3, level * 3 + (rows - 1) % 3, columns - 1)
            put(START, 17)
            put(Pdf417Table.pattern(cluster, base + about[cluster]), 17)
            for (c in 0 until columns) put(Pdf417Table.pattern(cluster, full[y * columns + c]), 17)
            put(Pdf417Table.pattern(cluster, base + about[(cluster + 2) % 3]), 17)
            put(STOP, 18)
        }
        return out
    }

    // sei byte diventano cinque parole in base 900; quelli che avanzano una parola per uno
    private fun words(data: ByteArray): IntArray {
        val out = ArrayList<Int>()
        out += if (data.size % 6 == 0) 924 else 901
        val whole = data.size / 6 * 6
        for (i in 0 until whole step 6) {
            var n = (0 until 6).fold(0L) { n, j -> n shl 8 or (data[i + j].toLong() and 0xff) }
            val five = IntArray(5)
            for (j in 4 downTo 0) {
                five[j] = (n % 900).toInt()
                n /= 900
            }
            out += five.asList()
        }
        for (i in whole until data.size) out += data[i].toInt() and 0xff
        return out.toIntArray()
    }

    // Reed e Solomon sui numeri modulo 929, con radici 3, 9, 27…
    private fun check(data: IntArray, count: Int): IntArray {
        var generator = intArrayOf(1)
        var root = 1
        repeat(count) {
            root = root * 3 % PRIME
            val next = IntArray(generator.size + 1)
            for ((i, g) in generator.withIndex()) {
                next[i] = (next[i] + g) % PRIME
                next[i + 1] = (next[i + 1] + PRIME - g * root % PRIME) % PRIME
            }
            generator = next
        }
        val rest = IntArray(count)
        for (d in data) {
            val factor = (d + rest[0]) % PRIME
            rest.copyInto(rest, 0, 1)
            rest[count - 1] = 0
            for (j in 0 until count) rest[j] = (rest[j] + PRIME - factor * generator[j + 1] % PRIME) % PRIME
        }
        return IntArray(count) { (PRIME - rest[it]) % PRIME }
    }
}
