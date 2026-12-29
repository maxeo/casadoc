package net.maxeo.casadoc.view.card.barcode

/** EAN-13, EAN-8 e UPC-A (ISO 15420), dal numero intero con la cifra di controllo. */
internal object Ean {
    // le cifre nella metà sinistra «L»; «R» è il contrario di L, e «G» è R letto all'indietro
    private val LEFT = listOf("0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011")
    private val RIGHT = LEFT.map { l -> l.map { if (it == '0') '1' else '0' }.joinToString("") }
    private val EVEN = RIGHT.map { it.reversed() }
    // la prima cifra di un EAN-13 non ha barre sue: la dice quali delle sei a sinistra sono «G»
    private val PARITY = listOf("LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL")

    /** La cifra di controllo delle cifre [payload], che non la comprendono. */
    fun check(payload: String): Int = (10 - payload.reversed().withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 3 else 1 } % 10) % 10

    fun ean13(data: ByteArray) = digits(data, 13)?.let { draw13(it) }

    fun upcA(data: ByteArray) = digits(data, 12)?.let { draw13("0$it") }

    fun ean8(data: ByteArray): Modules? {
        val d = digits(data, 8) ?: return null
        return drawn("101" + (0..3).joinToString("") { LEFT[d[it] - '0'] } + "01010" + (4..7).joinToString("") { RIGHT[d[it] - '0'] } + "101")
    }

    private fun digits(data: ByteArray, length: Int): String? {
        if (data.size != length || data.any { it !in '0'.code..'9'.code }) return null
        val text = String(data, Charsets.US_ASCII)
        return text.takeIf { check(text.dropLast(1)) == text.last() - '0' }
    }

    private fun draw13(d: String): Modules {
        val parity = PARITY[d[0] - '0']
        val left = (1..6).joinToString("") { (if (parity[it - 1] == 'L') LEFT else EVEN)[d[it] - '0'] }
        return drawn("101" + left + "01010" + (7..12).joinToString("") { RIGHT[d[it] - '0'] } + "101")
    }

    private fun drawn(bars: String) = Modules(bars.length, 1).also { m -> bars.forEachIndexed { x, c -> m[x, 0] = c == '1' } }
}
