package net.maxeo.casadoc.view.word.model

/** Come si scrivono i numeri di elenchi, pagine e note. I nomi dei formati sono quelli di Word. */
object Lists {
    fun number(value: Int, format: String): String = when (format) {
        "decimalZero" -> value.toString().padStart(2, '0')
        "lowerLetter" -> letters(value, 'a')
        "upperLetter" -> letters(value, 'A')
        "lowerRoman" -> roman(value).lowercase()
        "upperRoman" -> roman(value)
        "bullet" -> "•"
        "none" -> ""
        else -> value.toString()
    }

    // dopo la z si riparte con le lettere doppie: aa, bb (non ab)
    private fun letters(value: Int, first: Char): String = if (value <= 0) "" else (first + (value - 1) % 26).toString().repeat(minOf((value - 1) / 26 + 1, 40))

    private fun roman(value: Int): String {
        if (value !in 1..3999) return value.toString()
        var left = value
        return buildString {
            for ((n, symbol) in ROMAN) while (left >= n) {
                append(symbol)
                left -= n
            }
        }
    }

    private val ROMAN = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
}
