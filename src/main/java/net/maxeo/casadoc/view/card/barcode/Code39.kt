package net.maxeo.casadoc.view.card.barcode

/** Code 39 (ISO 16388): cifre, lettere maiuscole e pochi segni, senza cifra di controllo. */
internal object Code39 {
    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%"
    // nove elementi per carattere, barre e spazi alternati: il bit a uno vuol dire largo
    private val PATTERNS = intArrayOf(
        0x034, 0x121, 0x061, 0x160, 0x031, 0x130, 0x070, 0x025, 0x124, 0x064,
        0x109, 0x049, 0x148, 0x019, 0x118, 0x058, 0x00D, 0x10C, 0x04C, 0x01C,
        0x103, 0x043, 0x142, 0x013, 0x112, 0x052, 0x007, 0x106, 0x046, 0x016,
        0x181, 0x0C1, 0x1C0, 0x091, 0x190, 0x0D0, 0x085, 0x184, 0x0C4, 0x0A8,
        0x0A2, 0x08A, 0x02A,
    )
    private const val EDGE = 0x094 // l'asterisco all'inizio e alla fine
    private const val WIDE = 3
    private const val MAX = 48

    fun encode(data: ByteArray): Modules? {
        if (data.size > MAX) return null
        val patterns = listOf(EDGE) + data.map { b -> PATTERNS.getOrNull(CHARS.indexOf(b.toInt().toChar())) ?: return null } + EDGE
        val cells = ArrayList<Boolean>()
        for ((n, p) in patterns.withIndex()) {
            if (n > 0) cells += false
            for (i in 0 until 9) repeat(if (p shr (8 - i) and 1 == 1) WIDE else 1) { cells += i % 2 == 0 }
        }
        return Modules(cells.size, 1).also { m -> cells.forEachIndexed { x, black -> m[x, 0] = black } }
    }
}
