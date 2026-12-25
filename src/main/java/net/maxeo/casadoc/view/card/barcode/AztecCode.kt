package net.maxeo.casadoc.view.card.barcode

/** Aztec (ISO 24778), quello dei biglietti del treno e di molte carte d'imbarco, con un quarto di correzione d'errore. */
internal object AztecCode {
    private const val CHECK_PERCENT = 25
    private const val MAX_LAYERS = 32

    fun encode(data: ByteArray): Modules? {
        val bits = Bits()
        for (part in data.asList().chunked(2078)) {
            // si parte in maiuscolo: 31 dice «seguono byte», poi quanti sono
            bits.add(31, 5)
            if (part.size <= 31) bits.add(part.size, 5) else bits.add(part.size - 31, 16)
            for (b in part) bits.add(b.toInt() and 0xff, 8)
        }
        val check = bits.size * CHECK_PERCENT / 100 + 11
        // i quattro compatti, poi quelli grandi
        for (i in 0..MAX_LAYERS) {
            val compact = i <= 3
            val layers = if (compact) i + 1 else i
            val total = ((if (compact) 88 else 112) + 16 * layers) * layers
            if (bits.size + check > total) continue
            val word = wordSize(layers)
            val stuffed = stuffed(bits, word)
            if (stuffed.size * word + check > total - total % word || compact && stuffed.size > 64) continue
            return draw(compact, layers, message(stuffed, total, word), stuffed.size)
        }
        return null
    }

    private fun wordSize(layers: Int) = if (layers <= 2) 6 else if (layers <= 8) 8 else if (layers <= 22) 10 else 12

    private fun solomon(word: Int) = when (word) {
        4 -> ReedSolomon(0x13, 16, 1)
        6 -> ReedSolomon(0x43, 64, 1)
        8 -> ReedSolomon(0x12d, 256, 1)
        10 -> ReedSolomon(0x409, 1024, 1)
        else -> ReedSolomon(0x1069, 4096, 1)
    }

    // una parola tutta di zeri o tutta di uni non si può scrivere: ci si infila in fondo un bit contrario
    private fun stuffed(bits: Bits, length: Int): IntArray {
        val out = ArrayList<Int>()
        val high = (1 shl length) - 2
        var i = 0
        while (i < bits.size) {
            val word = (0 until length).fold(0) { n, j -> n * 2 + if (i + j >= bits.size || bits[i + j]) 1 else 0 }
            i += length
            when (word and high) {
                high -> {
                    out += high
                    i--
                }
                0 -> {
                    out += 1
                    i--
                }
                else -> out += word
            }
        }
        return out.toIntArray()
    }

    private fun message(words: IntArray, total: Int, length: Int): Bits {
        val out = Bits()
        out.add(0, total % length)
        for (w in words) out.add(w, length)
        for (w in solomon(length).check(words, total / length - words.size)) out.add(w, length)
        return out
    }

    private fun draw(compact: Boolean, layers: Int, message: Bits, words: Int): Modules {
        val base = (if (compact) 11 else 14) + layers * 4
        // nei grandi, ogni quindici quadretti c'è una riga di riferimento da saltare
        val size = if (compact) base else base + 1 + 2 * ((base / 2 - 1) / 15)
        val center = size / 2
        val place = if (compact) IntArray(base) { it } else IntArray(base) { i ->
            val half = base / 2
            if (i < half) (half - 1 - i).let { center - (it + it / 15) - 1 } else (i - half).let { center + (it + it / 15) + 1 }
        }
        val m = Modules(size, size)
        var at = 0
        for (i in 0 until layers) {
            val row = (layers - i) * 4 + if (compact) 9 else 12
            for (j in 0 until row) for (k in 0..1) {
                val low = i * 2
                val far = base - 1 - i * 2
                if (message[at + j * 2 + k]) m[place[low + k], place[low + j]] = true
                if (message[at + row * 2 + j * 2 + k]) m[place[low + j], place[far - k]] = true
                if (message[at + row * 4 + j * 2 + k]) m[place[far - k], place[far - j]] = true
                if (message[at + row * 6 + j * 2 + k]) m[place[far - j], place[low + k]] = true
            }
            at += row * 8
        }
        mode(m, compact, layers, words, center)
        if (!compact) for (line in 0..center / 16) for (k in center and 1 until size step 2) for (sign in listOf(-1, 1)) {
            val fixed = center + sign * line * 16
            if (fixed !in 0 until size) continue
            m[fixed, k] = true
            m[k, fixed] = true
        }
        target(m, center, if (compact) 5 else 7)
        return m
    }

    // intorno al bersaglio: quanti strati e quante parole, con la loro correzione
    private fun mode(m: Modules, compact: Boolean, layers: Int, words: Int, center: Int) {
        val head = Bits()
        head.add(layers - 1, if (compact) 2 else 5)
        head.add(words - 1, if (compact) 6 else 11)
        val nibbles = head.words(4)
        for (w in solomon(4).check(nibbles, (if (compact) 7 else 10) - nibbles.size)) head.add(w, 4)
        val side = if (compact) 7 else 10
        val far = if (compact) 5 else 7
        for (i in 0 until side) {
            val along = if (compact) center - 3 + i else center - 5 + i + i / 5
            if (head[i]) m[along, center - far] = true
            if (head[i + side]) m[center + far, along] = true
            if (head[side * 3 - 1 - i]) m[along, center + far] = true
            if (head[side * 4 - 1 - i]) m[center - far, along] = true
        }
    }

    private fun target(m: Modules, c: Int, size: Int) {
        for (i in 0 until size step 2) for (j in c - i..c + i) {
            m[j, c - i] = true
            m[j, c + i] = true
            m[c - i, j] = true
            m[c + i, j] = true
        }
        // gli angoli dicono da che parte sta il codice
        for ((x, y) in listOf(-size to -size, 1 - size to -size, -size to 1 - size, size to -size, size to 1 - size, size to size - 1)) m[c + x, c + y] = true
    }
}
