package net.maxeo.casadoc.view.powerpoint

/** I punti elenco come si possono scrivere fuori da Windows. */
internal object Bullets {
    /** Il segno [character] del carattere [font]: quelli di Wingdings e Symbol sono lettere che senza il loro carattere non vogliono dire niente. */
    fun symbol(character: String, font: String?): String {
        // gli stessi segni si trovano anche spostati nella zona riservata di Unicode (U+F0A7 è «§»)
        val sign = character.map { if (it in '\uF020'..'\uF0FF') it - 0xF000 else it }.joinToString("")
        val moved = sign != character
        return when {
            font?.startsWith("Wingdings", ignoreCase = true) == true -> WINGDINGS[sign] ?: "•"
            font.equals("Symbol", ignoreCase = true) -> "•"
            moved -> WINGDINGS[sign] ?: "•"
            // così PowerPoint scrive il punto semplice nei disegni degli SmartArt
            character == "••" -> "•"
            character.any { it in '\uE000'..'\uF8FF' } -> "•"
            else -> character
        }
    }

    private val WINGDINGS = mapOf("§" to "▪", "Ø" to "➢", "ü" to "✓", "v" to "❖", "l" to "●", "n" to "■", "q" to "❑", "u" to "◆", "p" to "▪")
}
