package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.ooxml.XmlNode

/** I colori di Excel (RGB, del tema con la tinta, della vecchia tavolozza) come `#RRGGBB`. */
internal class ExcelColors(theme: XmlNode?) {
    private val scheme: List<String> = SCHEME.map { (name, usual) ->
        val color = theme?.path("themeElements", "clrScheme", name)?.children?.firstOrNull()
        hex((if (color?.name == "sysClr") color["lastClr"] else null) ?: color?.get("val")) ?: usual
    }

    /** null se il colore è automatico o non si capisce. */
    fun resolve(color: XmlNode?): String? = color?.let { c -> resolve { c[it] } }

    /** Lo stesso, da un elemento letto a flusso: [attribute] ne dà gli attributi. */
    fun resolve(attribute: (String) -> String?): String? {
        val base = hex(attribute("rgb"))
            // Excel conta prima il chiaro dello scuro, il file al contrario
            ?: attribute("theme")?.toIntOrNull()?.let { scheme.getOrElse(if (it in 0..3) it xor 1 else it) { "000000" } }
            ?: attribute("indexed")?.toIntOrNull()?.let { INDEXED.getOrNull(it) ?: if (it == 64) "000000" else if (it == 65) "FFFFFF" else null }
            ?: return null
        return tint(base, attribute("tint")?.toDoubleOrNull() ?: 0.0)
    }

    /** Il colore d'accento [n], da 1 a 6. */
    fun accent(n: Int) = scheme[3 + n]

    companion object {
        /** [hex] schiarito se [tint] è positiva, scurito se è negativa, col cancelletto davanti. */
        fun tint(hex: String, tint: Double): String {
            if (tint == 0.0) return "#$hex"
            val (r, g, b) = List(3) { hex.substring(it * 2, it * 2 + 2).toInt(16) / 255.0 }
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val light = (max + min) / 2
            val d = max - min
            val saturation = if (d == 0.0) 0.0 else if (light > 0.5) d / (2 - max - min) else d / (max + min)
            val hue = when {
                d == 0.0 -> 0.0
                max == r -> (g - b) / d + if (g < b) 6 else 0
                max == g -> (b - r) / d + 2
                else -> (r - g) / d + 4
            } / 6
            val l = (if (tint < 0) light * (1 + tint) else light * (1 - tint) + tint).coerceIn(0.0, 1.0)
            val q = if (l < 0.5) l * (1 + saturation) else l + saturation - l * saturation
            return listOf(hue + 1.0 / 3, hue, hue - 1.0 / 3).joinToString("", "#") { "%02X".format(Math.rint(channel(2 * l - q, q, it) * 255).toInt()) }
        }

        private fun channel(p: Double, q: Double, hue: Double): Double {
            val t = if (hue < 0) hue + 1 else if (hue > 1) hue - 1 else hue
            return when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 0.5 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }

        // sono finiti in uno stile: niente che non sia un colore. Le due cifre in più davanti sono la trasparenza, che Excel non usa
        private fun hex(value: String?): String? = value?.takeIf { it.length == 6 || it.length == 8 }?.takeLast(6)?.takeIf { v -> v.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' } }

        private val SCHEME = listOf(
            "dk1" to "000000", "lt1" to "FFFFFF", "dk2" to "44546A", "lt2" to "E7E6E6", "accent1" to "4472C4", "accent2" to "ED7D31",
            "accent3" to "A5A5A5", "accent4" to "FFC000", "accent5" to "5B9BD5", "accent6" to "70AD47", "hlink" to "0563C1", "folHlink" to "954F72",
        )

        private val INDEXED = (
            "000000 FFFFFF FF0000 00FF00 0000FF FFFF00 FF00FF 00FFFF 000000 FFFFFF FF0000 00FF00 0000FF FFFF00 FF00FF 00FFFF " +
                "800000 008000 000080 808000 800080 008080 C0C0C0 808080 9999FF 993366 FFFFCC CCFFFF 660066 FF8080 0066CC CCCCFF " +
                "000080 FF00FF FFFF00 00FFFF 800080 800000 008080 0000FF 00CCFF CCFFFF CCFFCC FFFF99 99CCFF FF99CC CC99FF FFCC99 " +
                "3366FF 33CCCC 99CC00 FFCC00 FF9900 FF6600 666699 969696 003366 339966 003300 333300 993300 993366 333399 333333"
            ).split(' ')
    }
}
