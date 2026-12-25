package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.Html
import java.nio.charset.Charset

/** Le scritte dei disegni di Windows: lettere di una volta, simboli e nomi dei caratteri. */
internal object MetafileText {
    // il carattere Symbol, usato dalle formule, ha i segni al posto delle lettere
    private const val SYMBOL_LOW = " !∀#∃%&∋()∗+,−./0123456789:;<=>?≅ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ[∴]⊥_‾αβχδεφγηιϕκλμνοπθρστυϖωξψζ{|}∼"
    private const val SYMBOL_HIGH = "€ϒ′≤⁄∞ƒ♣♦♥♠↔←↑→↓°±″≥×∝∂•÷≠≡≈…⏐⎯↵ℵℑℜ℘⊗⊕∅∩∪⊃⊇⊄⊂⊆∈∉∠∇®©™∏√⋅¬∧∨⇔⇐⇑⇒⇓◊〈®©™∑⎛⎜⎝⎡⎢⎣⎧⎨⎩⎪\u00A0〉∫⌠⎮⌡⎞⎟⎠⎤⎥⎦⎫⎬⎭"

    private val PAGES = mapOf(
        77 to "x-MacRoman", 128 to "windows-31j", 129 to "x-windows-949", 134 to "GBK", 136 to "Big5", 161 to "windows-1253", 162 to "windows-1254", 163 to "windows-1258",
        177 to "windows-1255", 178 to "windows-1256", 186 to "windows-1257", 204 to "windows-1251", 222 to "x-windows-874", 238 to "windows-1250",
    )

    /** I byte di una scritta non Unicode, secondo il carattere scelto. */
    fun decode(r: Record, font: Font): String {
        // Symbol e gli altri caratteri di segni: un byte, un segno
        if (font.symbol || font.charset == 2) return String(r.bytes(), Charsets.ISO_8859_1)
        val page = runCatching { Charset.forName(PAGES[font.charset] ?: "windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        return String(r.bytes(), page)
    }

    fun wide(r: Record) = String(r.data, r.start, r.size, Charsets.UTF_16LE)

    fun symbols(text: String) = buildString(text.length) {
        for (c in text) {
            val code = if (c.code in 0xF000..0xF0FF) c.code and 0xFF else c.code
            append(SYMBOL_LOW.getOrNull(code - 0x20) ?: SYMBOL_HIGH.getOrNull(code - 0xA0) ?: c)
        }
    }

    /** Senza i caratteri che in un SVG sono un errore e lo renderebbero illeggibile. */
    fun printable(text: String) = text.filterIndexed { i, c ->
        when {
            c.isHighSurrogate() -> text.getOrNull(i + 1)?.isLowSurrogate() == true
            c.isLowSurrogate() -> text.getOrNull(i - 1)?.isHighSurrogate() == true
            else -> c >= ' ' && c < '\uFFFE' && c.code !in 0x7F..0x9F
        }
    }

    fun family(face: String): String = Html.attribute("'" + printable(face).filter { it != '\'' && it != '\\' }.removePrefix("@").ifBlank { "Arial" } + "', sans-serif")
}
