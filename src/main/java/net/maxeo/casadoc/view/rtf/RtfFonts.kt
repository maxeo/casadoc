package net.maxeo.casadoc.view.rtf

import java.nio.charset.Charset

/** I caratteri dichiarati nel file, con la code page in cui è scritto il testo di ognuno. */
internal class RtfFonts {
    class Font(val name: String, val charset: Charset?)

    private val fonts = HashMap<Int, Font>()

    /** La code page del testo che non ne ha una sua. */
    var usual: Charset = page(1252)

    /** Il carattere del testo che non ne dice uno. */
    var first = 0

    fun add(number: Int, name: String, set: Int?, page: Int?) {
        val charset = page?.takeIf { it > 0 }?.let(::page) ?: when (set) {
            null, 1 -> null
            // Symbol e Wingdings: i byte sono i numeri dei disegni
            2 -> Charsets.ISO_8859_1
            else -> PAGES[set]?.let(::page)
        }
        if (fonts.size < MAX_FONTS) fonts[number] = Font(name, charset)
    }

    fun name(number: Int): String? = fonts[number]?.name?.takeIf { it.isNotBlank() }

    fun charset(number: Int?): Charset? = fonts[number]?.charset

    companion object {
        private const val MAX_FONTS = 5000
        private val PAGES = mapOf(
            0 to 1252, 77 to 10000, 128 to 932, 129 to 949, 130 to 1361, 134 to 936, 136 to 950, 161 to 1253, 162 to 1254, 163 to 1258,
            177 to 1255, 178 to 1256, 186 to 1257, 204 to 1251, 222 to 874, 238 to 1250, 254 to 437, 255 to 850,
        )

        // il nome di una code page cambia da un sistema all'altro
        private val NAMES = mapOf(
            437 to "IBM437", 708 to "ISO-8859-6", 850 to "IBM850", 852 to "IBM852", 866 to "IBM866", 874 to "x-windows-874 TIS-620", 932 to "windows-31j Shift_JIS", 936 to "GBK GB2312",
            949 to "x-windows-949 EUC-KR", 950 to "x-windows-950 Big5", 1361 to "x-Johab", 10000 to "x-MacRoman macintosh", 65001 to "UTF-8",
        )

        fun page(number: Int): Charset {
            for (name in (NAMES[number] ?: "windows-$number").split(' ') + "windows-1252") try {
                return Charset.forName(name)
            } catch (_: IllegalArgumentException) {
            }
            return Charsets.ISO_8859_1
        }
    }
}
