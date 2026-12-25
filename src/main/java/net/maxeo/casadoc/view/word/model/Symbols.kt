package net.maxeo.casadoc.view.word.model

/** I caratteri Symbol e Wingdings, che sul telefono non ci sono, al posto dei quali si mettono quelli Unicode. */
object Symbols {
    fun isSymbolFont(font: String?): Boolean = font != null && (font.contains("Symbol", true) && !font.contains("Segoe", true) || font.contains("Wingdings", true))

    /** Un testo scritto con [font]; quello dell'area privata si traduce comunque. */
    fun text(s: String, font: String?): String {
        val symbol = isSymbolFont(font)
        if (!symbol && s.none(::private)) return s
        return buildString(s.length) { for (c in s) if (symbol && c in '!'..'\u00FF' || private(c)) append(char(c.code and 0xFF, font)) else append(c) }
    }

    /** Il pallino di un elenco: quello che non si conosce diventa quello normale. */
    fun bullet(s: String, font: String?): String {
        if (s.isEmpty()) return "•"
        val symbol = isSymbolFont(font)
        return buildString {
            for (c in s) append(when {
                private(c) || symbol && c in '\u0080'..'\u00FF' -> WINGDINGS[c.code and 0xFF] ?: '•'
                symbol && c == 'o' -> '◦'
                symbol -> WINGDINGS[c.code] ?: c
                else -> c
            })
        }
    }

    /** Il carattere numero [code] di [font]. */
    fun char(code: Int, font: String?): Char =
        (if (font != null && font.contains("Symbol", true)) SYMBOL[code] else WINGDINGS[code] ?: SYMBOL[code]?.takeIf { font == null }) ?: if (code in 0x20..0x7E) code.toChar() else '•'

    private fun private(c: Char) = c in '\uF000'..'\uF0FF'

    private val WINGDINGS = mapOf(
        0x22 to '✂', 0x28 to '☎', 0x2A to '✉', 0x3F to '✍', 0x4A to '☺', 0x4C to '☹', 0x6C to '●', 0x6D to '❍', 0x6E to '■', 0x6F to '□', 0x71 to '❑', 0x72 to '❒',
        0x73 to '⬧', 0x74 to '⧫', 0x75 to '◆', 0x76 to '❖', 0x77 to '⬥', 0x78 to '☒', 0x9E to '·', 0x9F to '•', 0xA1 to '○', 0xA4 to '◉', 0xA7 to '▪', 0xA8 to '☐',
        0xAB to '★', 0xB7 to '•', 0xD8 to '➢', 0xDF to '←', 0xE0 to '→', 0xE1 to '↑', 0xE2 to '↓', 0xE8 to '➔', 0xF0 to '⇨', 0xFB to '✗', 0xFC to '✓', 0xFD to '☒', 0xFE to '☑',
    )

    private val SYMBOL = HashMap<Int, Char>().apply {
        "ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ".forEachIndexed { i, c -> put(0x41 + i, c) }
        "αβχδεφγηιϕκλμνοπθρστυϖωξψζ".forEachIndexed { i, c -> put(0x61 + i, c) }
        put(0x22, '∀'); put(0x24, '∃'); put(0x27, '∋'); put(0x2D, '−'); put(0x40, '≅'); put(0x5E, '⊥'); put(0x7E, '∼')
        "€ϒ′≤⁄∞ƒ♣♦♥♠↔←↑→↓°±″≥×∝∂•÷≠≡≈…".forEachIndexed { i, c -> put(0xA0 + i, c) }
        put(0xC5, '⊕'); put(0xC4, '⊗'); put(0xC6, '∅'); put(0xC7, '∩'); put(0xC8, '∪'); put(0xCC, '⊂'); put(0xCE, '∈'); put(0xCF, '∉')
        put(0xD0, '∠'); put(0xD1, '∇'); put(0xD2, '®'); put(0xD3, '©'); put(0xD4, '™'); put(0xD5, '∏'); put(0xD6, '√'); put(0xD7, '⋅'); put(0xD8, '¬'); put(0xD9, '∧'); put(0xDA, '∨')
        put(0xDB, '⇔'); put(0xDC, '⇐'); put(0xDE, '⇒'); put(0xE5, '∑'); put(0xF2, '∫')
    }
}
