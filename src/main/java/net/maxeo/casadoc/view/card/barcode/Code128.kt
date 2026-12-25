package net.maxeo.casadoc.view.card.barcode

/** Code 128 (ISO 15417): lettere e numeri, con le cifre a coppie quando conviene. */
internal object Code128 {
    // le larghezze di barre e spazi di ogni simbolo, nell'ordine della norma
    private val PATTERNS = ("212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 122231 113222 123122 123221 223211 221132 221231 213212 223112 312131 311222 321122 321221 " +
        "312212 322112 322211 212123 212321 232121 111323 131123 131321 112313 132113 132311 211313 231113 231311 112133 112331 132131 113123 113321 133121 313121 211331 231131 213113 213311 213131 " +
        "311123 311321 331121 312113 312311 332111 314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 111242 " +
        "121142 121241 114212 124112 124211 411212 421112 421211 212141 214121 412121 111143 111341 131141 114113 114311 411113 411311 113141 114131 311141 411131 211412 211214 211232 2331112").split(' ')
    private const val START_B = 104
    private const val START_C = 105
    private const val TO_C = 99
    private const val TO_B = 100
    private const val STOP = 106
    private const val MAX = 80

    fun encode(data: ByteArray): Modules? {
        if (data.size > MAX || data.any { it !in 32..126 }) return null
        fun digits(from: Int) = data.asList().drop(from).takeWhile { it in 48..57 }.size
        val symbols = ArrayList<Int>()
        var pairs = digits(0).let { it >= 4 || it == data.size && it == 2 }
        symbols += if (pairs) START_C else START_B
        var i = 0
        while (i < data.size) {
            if (pairs) {
                if (digits(i) >= 2) {
                    symbols += (data[i] - 48) * 10 + data[i + 1] - 48
                    i += 2
                    continue
                }
                symbols += TO_B
                pairs = false
            } else if (digits(i).let { it >= 6 && it % 2 == 0 }) {
                symbols += TO_C
                pairs = true
                continue
            }
            symbols += data[i++] - 32
        }
        symbols += (symbols[0] + symbols.drop(1).withIndex().sumOf { (n, s) -> (n + 1) * s }) % 103
        symbols += STOP
        val widths = symbols.flatMap { s -> PATTERNS[s].map { it - '0' } }
        val out = Modules(widths.sum(), 1)
        var x = 0
        widths.forEachIndexed { n, w -> repeat(w) { out[x++, 0] = n % 2 == 0 } }
        return out
    }
}
