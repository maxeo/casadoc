package net.maxeo.casadoc.view.card.barcode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** I quadretti di un codice a barre: veri quelli neri. */
internal class Modules(val width: Int, val height: Int) {
    private val cells = BooleanArray(width * height)

    operator fun get(x: Int, y: Int) = cells[y * width + x]

    operator fun set(x: Int, y: Int, black: Boolean) {
        cells[y * width + x] = black
    }
}

/** I bit che si mettono in fila mentre si scrive un codice. */
internal class Bits {
    private var bits = BooleanArray(256)
    var size = 0
        private set

    operator fun get(i: Int) = bits[i]

    fun add(value: Int, count: Int) {
        if (size + count > bits.size) bits = bits.copyOf(maxOf(bits.size * 2, size + count))
        for (i in count - 1 downTo 0) bits[size++] = value shr i and 1 == 1
    }

    /** I bit divisi in parole di [length]. */
    fun words(length: Int) = IntArray(size / length) { w -> (0 until length).fold(0) { n, i -> n * 2 + if (bits[w * length + i]) 1 else 0 } }
}

/** I codici che si disegnano: i primi quattro sono quelli dei biglietti, gli altri di «Crea un codice». */
internal enum class Barcode(val quiet: Int, val rowHeight: Int, private val encode: (ByteArray) -> Modules?) {
    QR(4, 1, QrCode::encode),
    AZTEC(2, 1, AztecCode::encode),
    PDF417(2, 3, Pdf417::encode),
    CODE128(10, 50, Code128::encode),
    EAN13(11, 60, Ean::ean13),
    EAN8(11, 50, Ean::ean8),
    UPCA(11, 60, Ean::upcA),
    CODE39(10, 50, Code39::encode),
    DATA_MATRIX(2, 1, OtherCodes::dataMatrix),
    ITF(10, 50, OtherCodes::itf),
    UPCE(11, 60, OtherCodes::upcE);

    /** I quadretti; null se il contenuto non ci sta o ha caratteri che questo codice non sa scrivere. */
    fun modules(data: ByteArray): Modules? = if (data.isEmpty()) null else encode(data)

    /** Il disegno, col bordo bianco che serve ai lettori; ogni riga è alta [rowHeight] quadretti. */
    fun svg(data: ByteArray): String? {
        val m = modules(data) ?: return null
        val path = StringBuilder()
        for (y in 0 until m.height) {
            var x = 0
            while (x < m.width) {
                if (!m[x, y]) {
                    x++
                    continue
                }
                val from = x
                while (x < m.width && m[x, y]) x++
                path.append("M${from + quiet} ${y * rowHeight + quiet}h${x - from}v${rowHeight}h-${x - from}z")
            }
        }
        val width = m.width + 2 * quiet
        val height = m.height * rowHeight + 2 * quiet
        return "<svg class=\"barcode ${name.lowercase()}\" viewBox=\"0 0 $width $height\" shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"${tr(R.string.card_scan_code)}\"><path fill=\"#fff\" d=\"M0 0h${width}v${height}H0z\"/><path fill=\"#000\" d=\"$path\"/></svg>"
    }
}

/** La correzione d'errore di Reed e Solomon sui campi 2^n, per QR e Aztec. [first] è l'esponente della prima radice. */
internal class ReedSolomon(polynomial: Int, private val size: Int, private val first: Int) {
    private val exp = IntArray(size * 2)
    private val log = IntArray(size)

    init {
        var x = 1
        for (i in 0 until size - 1) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if (x >= size) x = x xor polynomial
        }
        for (i in size - 1 until size * 2) exp[i] = exp[i - (size - 1)]
    }

    private fun times(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]

    /** Le [count] parole di controllo di [data]. */
    fun check(data: IntArray, count: Int): IntArray {
        // il polinomio generatore, dal grado più alto, senza il primo coefficiente che vale 1
        val generator = IntArray(count).also { it[count - 1] = 1 }
        var root = exp[first]
        repeat(count) {
            for (j in 0 until count) {
                generator[j] = times(generator[j], root)
                if (j + 1 < count) generator[j] = generator[j] xor generator[j + 1]
            }
            root = times(root, 2)
        }
        val rest = IntArray(count)
        for (d in data) {
            val factor = d xor rest[0]
            rest.copyInto(rest, 0, 1)
            rest[count - 1] = 0
            for (j in 0 until count) rest[j] = rest[j] xor times(generator[j], factor)
        }
        return rest
    }
}
