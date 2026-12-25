package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.CellStyle

/** I formati di numeri e date di OpenDocument, che sono elementi XML, tradotti nei codici di Excel. */
internal class OdsFormats(private val styles: Map<String, XmlNode>) {
    private val codes = HashMap<String, String>()

    fun code(name: String?): String = if (name == null) CellStyle.GENERAL else codes.getOrPut(name) { styles[name]?.let(::whole) ?: CellStyle.GENERAL }

    // l'elemento descrive l'ultimo caso; gli altri (positivi, negativi…) stanno in formati a parte, ognuno con la sua condizione
    private fun whole(style: XmlNode): String {
        val others = style.children("map").mapNotNull { m -> styles[m["apply-style-name"]]?.let { (m["condition"].orEmpty().filter { c -> c != ' ' }.removePrefix("value()")) to section(it) } }.take(3)
        if (others.isEmpty()) return section(style)
        val usual = others.map { it.first }.let { it == listOf(">=0") || it == listOf(">0", "<0") || it == listOf(">0", "<0", "=0") }
        return (others.map { (condition, code) -> if (usual) code else "[${condition.replace("!=", "<>")}]$code" } + section(style)).joinToString(";")
    }

    private fun section(style: XmlNode): String = buildString {
        COLORS[style.child("text-properties")?.get("color")?.lowercase()]?.let { append('[').append(it).append(']') }
        // una durata: le ore non ripartono dopo 24
        var elapsed = style["truncate-on-overflow"] == "false"
        fun time(letter: String, part: XmlNode) {
            val text = if (part["style"] == "long") letter + letter else letter
            append(if (elapsed) "[$text]" else text)
            elapsed = false
        }
        for (part in style.children) when (part.name) {
            "number" -> append(number(part))
            "scientific-number" -> append(number(part)).append("E+").append("0".repeat(count(part, "min-exponent-digits", 2)))
            "fraction" -> {
                if (part["min-integer-digits"] != null) append("# ")
                append("?".repeat(count(part, "min-numerator-digits", 1))).append('/')
                append(part["denominator-value"]?.takeIf { v -> v.length < 6 && v.all { it in '0'..'9' } } ?: "?".repeat(count(part, "min-denominator-digits", 1)))
            }
            "text" -> literal(part.text, style.name == "percentage-style")
            "currency-symbol" -> literal(part.text, false)
            "text-content" -> append('@')
            "day" -> append(if (part["style"] == "long") "dd" else "d")
            "month" -> append(if (part["textual"] == "true") "mmm" else "m").append(if (part["style"] == "long") "m" else "")
            "year" -> append(if (part["style"] == "long") "yyyy" else "yy")
            "day-of-week" -> append(if (part["style"] == "long") "dddd" else "ddd")
            "hours" -> time("h", part)
            "minutes" -> time("m", part)
            "seconds" -> {
                time("s", part)
                val decimals = part["decimal-places"]?.toIntOrNull()?.coerceIn(0, 3) ?: 0
                if (decimals > 0) append('.').append("0".repeat(decimals))
            }
            "am-pm" -> append("AM/PM")
        }
    }.ifEmpty { CellStyle.GENERAL }

    private fun number(part: XmlNode): String {
        val zeros = part["min-integer-digits"]?.toIntOrNull()?.coerceIn(0, 20)
        val grouping = part["grouping"] == "true"
        if (part["decimal-places"] == null && !grouping && (zeros ?: 1) <= 1 && part.name == "number") return CellStyle.GENERAL
        val digits = maxOf(zeros ?: 1, if (grouping) 4 else 1)
        return buildString {
            for (i in digits downTo 1) {
                append(if (i > (zeros ?: 1)) '#' else '0')
                if (grouping && i > 1 && i % 3 == 1) append(',')
            }
            val decimals = part["decimal-places"]?.toIntOrNull()?.coerceIn(0, 20) ?: 0
            val fixed = if (part["decimal-replacement"] != null) 0 else part["min-decimal-places"]?.toIntOrNull()?.coerceIn(0, decimals) ?: decimals
            if (decimals > 0) append('.').append("0".repeat(fixed)).append("#".repeat(decimals - fixed))
            // mostrato in migliaia, o in milioni
            var factor = part["display-factor"]?.toDoubleOrNull() ?: 1.0
            while (factor >= 1000 && factor <= 1e12) {
                append(',')
                factor /= 1000
            }
        }
    }

    private fun count(part: XmlNode, name: String, usual: Int) = part[name]?.toIntOrNull()?.coerceIn(1, 10) ?: usual

    /** Un testo fisso; nelle percentuali il segno deve restare un comando, che moltiplica per cento. */
    private fun StringBuilder.literal(text: String, percent: Boolean) {
        for (c in text.take(100)) when {
            c == '%' && percent -> append(c)
            c == ' ' || c == '-' -> append(c)
            else -> append('\\').append(c)
        }
    }

    private companion object {
        val COLORS = mapOf(
            "#000000" to "Black", "#0000ff" to "Blue", "#00ffff" to "Cyan", "#00ff00" to "Green",
            "#ff00ff" to "Magenta", "#ff0000" to "Red", "#ffffff" to "White", "#ffff00" to "Yellow",
        )
    }
}
